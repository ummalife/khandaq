package com.zoffcc.applications.trifa;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongFunction;

import static com.zoffcc.applications.trifa.TRIFAGlobals.LOGFRIEND_ON_STARTUP_DONE_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOGFRIEND_TOXID_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOG_FRIEND_TOXID;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (redesign, stage 2): everything around the transcript of the conversation with one person
 * (02-plan.md, screens 5, 6, 7, 10 and 16), as the Air parts of ChatPrivateController on iOS: the header
 * with the presence line under the name, the "In transit" tray, the line under the field with its counter,
 * and the dossier. MessageListActivity owns the screen and calls in at its lifecycle points. KHANDAQ (task
 * 19A, MSG-22): the person's presence is said in that one line of the title; no band under the bar.
 *
 * <p>What the panel shows is read on its own worker thread ({@link Snapshot}) and drawn on the main
 * thread. It hears of changes through {@link AirRepository#chatWatcher}, which every message, receipt and
 * friend change already notifies, through the contact marks, and once every 30 seconds for the words
 * that age ("offline for 25 minutes").
 *
 * <p>While the person is away, our texts without a receipt and our files they have not taken wait in the tray, one
 * entry a message (KHANDAQ, 16.12.2026), not in the log ({@link AirTranscript#isTrayRow}); when they come online the
 * tray empties, one row 90 ms after the other, and the messages rise into the log in the same order.
 */
final class AirChatPanel implements AirDossier.Listener, AirContactMarks.Listener
{
    private static final String TAG = "trifa.AirChatPanel";

    /**
     * The tray edits and cancels a queued text, and the service loop sends one, only while holding this
     * lock, each reading the row again first: a text is changed either before it leaves or not at all.
     */
    static final Object UNSENT_LOCK = new Object();

    private static final long READ_DEBOUNCE_MS = 150L;
    /**
     * KHANDAQ (ANR, 16.12.2026): how long the main thread waits for a chat's first look before the first frame
     * (FirstRead). A database that answers reads it in a few milliseconds.
     */
    static final long FIRST_LOOK_WAIT_MS = 100L;
    /** The words that age with the clock ("offline for 25 minutes"). */
    private static final long TICK_MS = 30_000L;
    /** The tray's list stops growing at this share of the screen and scrolls, as on iOS. */
    private static final float TRAY_MAX_SCREEN_SHARE = 0.28f;
    /**
     * KHANDAQ (redesign v2, queue): from this text size the tray's reason goes under its count and each entry takes
     * its time and pencil on a line above its text (the kit's large text, as the dossier and a file's actions stack).
     */
    static final float TRAY_STACK_FONT_SCALE = 1.3f;
    /** A guard on the tray's query, which normally returns a handful of rows. */
    private static final int TRAY_ROWS_MAX = 200;
    private static final int KEY_LENGTH = 64;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object WORKER_LOCK = new Object();
    private static Handler worker = null;

    // ---- what the worker reads ----

    /** One of our texts in the tray, with the words a row shows. */
    /**
     * One entry of the tray. KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): a message as the conversation
     * shows it, a text, a photo or a video with its caption, an album, a file.
     */
    static final class TrayItem
    {
        /** Its first row: its first file, or its text. */
        final long id;
        /**
         * The text as the row shows it: without the reply header, a location as its coordinates; an album as what it
         * holds with its caption on a second line; a file by its name and size.
         */
        final String text;
        /** What the editor starts with. */
        final String body;
        /** KHANDAQ (owner, 28.11): the reply header before the words, which a correction keeps and counts. */
        final String markup;
        final String time;
        /** Never handed to toxcore: no other device can hold a copy yet. */
        final boolean neverLeft;
        final boolean editable;
        /** Every row of the message, its first included: the log leaves them out, Cancel takes them all. */
        final long[] rows;
        /** What a screen reader says for it when its words alone do not say what it is: "Photo, Dunes at noon". */
        @Nullable
        final String spoken;
        /** The file of a photo or a video it shows small before its words; null for any other entry. */
        @Nullable
        final Message picture;
        final boolean pictureIsVideo;

        TrayItem(final long id, final String text, final String body, final String markup, final String time,
                 final boolean neverLeft, final boolean editable, final long[] rows, @Nullable final String spoken,
                 @Nullable final Message picture, final boolean pictureIsVideo)
        {
            this.id = id;
            this.text = text;
            this.body = body;
            this.markup = markup;
            this.time = time;
            this.neverLeft = neverLeft;
            this.editable = editable;
            this.rows = rows;
            this.spoken = spoken;
            this.picture = picture;
            this.pictureIsVideo = pictureIsVideo;
        }

        long pictureId()
        {
            return (picture == null) ? -1L : picture.id;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof TrayItem))
            {
                return false;
            }
            final TrayItem that = (TrayItem) other;
            return id == that.id && neverLeft == that.neverLeft && editable == that.editable
                   && text.equals(that.text) && body.equals(that.body) && markup.equals(that.markup)
                   && time.equals(that.time) && Arrays.equals(rows, that.rows) && Objects.equals(spoken, that.spoken)
                   && pictureId() == that.pictureId() && pictureIsVideo == that.pictureIsVideo;
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(id, text, body, markup, time, neverLeft, editable, Arrays.hashCode(rows), spoken,
                                pictureId(), pictureIsVideo);
        }
    }

    /** Everything the panel shows about the person, read in one go off the main thread. */
    private static final class Snapshot
    {
        /** False once the contact was removed: no dossier, no tray, no line under the field. */
        final boolean exists;
        final String name;
        /** Their own name when a nickname hides it; empty otherwise. */
        final String ownName;
        final String status;
        /** The nickname, empty when there is none. */
        final String alias;
        final AirModel.Reach reach;
        final long verifiedMs;
        final boolean hasPush;
        /** KHANDAQ (sounds v2, 30.11): the contact's muted_until (rule 11). */
        final long mutedUntil;
        /** KHANDAQ (sounds v2, 30.11): the contact's own sound (rule 10), "" for Default. */
        final String chatSound;
        final ChatBubbleUiHelper.AvatarMeta photo;
        /** Online, and their app puts long texts back together: a long text goes whole, in pieces. */
        final boolean canChunk;
        final List<TrayItem> tray;
        /** KHANDAQ (29.11.2026): their whole ID, 76 characters, what Copy puts; empty while only the key is known. */
        final String address;
        /**
         * KHANDAQ (inbox #81): the group they are online in while not linked to us (AirConversationModel.groupSeenIn);
         * empty when there is none.
         */
        final String groupSeen;

        Snapshot(final boolean exists, final String name, final String ownName, final String status,
                 final String alias, final AirModel.Reach reach,
                 final long verifiedMs, final boolean hasPush, final long mutedUntil,
                 final ChatBubbleUiHelper.AvatarMeta photo, final boolean canChunk, final List<TrayItem> tray)
        {
            this(exists, name, ownName, status, alias, reach, verifiedMs, hasPush, mutedUntil, photo,
                 canChunk, tray, null);
        }

        Snapshot(final boolean exists, final String name, final String ownName, final String status,
                 final String alias, final AirModel.Reach reach,
                 final long verifiedMs, final boolean hasPush, final long mutedUntil,
                 final ChatBubbleUiHelper.AvatarMeta photo, final boolean canChunk, final List<TrayItem> tray,
                 final String address)
        {
            this(exists, name, ownName, status, alias, reach, verifiedMs, hasPush, mutedUntil, photo,
                 canChunk, tray, address, null);
        }

        Snapshot(final boolean exists, final String name, final String ownName, final String status,
                 final String alias, final AirModel.Reach reach,
                 final long verifiedMs, final boolean hasPush, final long mutedUntil,
                 final ChatBubbleUiHelper.AvatarMeta photo, final boolean canChunk, final List<TrayItem> tray,
                 final String address, final String groupSeen)
        {
            this(exists, name, ownName, status, alias, reach, verifiedMs, hasPush, mutedUntil, photo,
                 canChunk, tray, address, groupSeen, ChatSound.DEFAULT);
        }

        Snapshot(final boolean exists, final String name, final String ownName, final String status,
                 final String alias, final AirModel.Reach reach,
                 final long verifiedMs, final boolean hasPush, final long mutedUntil,
                 final ChatBubbleUiHelper.AvatarMeta photo, final boolean canChunk, final List<TrayItem> tray,
                 final String address, final String groupSeen, final String chatSound)
        {
            this.exists = exists;
            this.name = name == null ? "" : name;
            this.ownName = ownName == null ? "" : ownName;
            this.status = status == null ? "" : status;
            this.alias = alias == null ? "" : alias;
            this.reach = reach == null ? AirModel.Reach.AWAY_LONG_AGO : reach;
            this.verifiedMs = verifiedMs;
            this.hasPush = hasPush;
            this.mutedUntil = mutedUntil;
            this.chatSound = ChatSound.of(chatSound);
            this.photo = photo;
            this.canChunk = canChunk;
            this.tray = tray == null ? Collections.<TrayItem>emptyList() : tray;
            this.address = address == null ? "" : address;
            this.groupSeen = groupSeen == null ? "" : groupSeen;
        }

        /** This look, with the group they are online in while not linked to us (empty for none). */
        Snapshot seenIn(final String group)
        {
            return new Snapshot(exists, name, ownName, status, alias, reach, verifiedMs, hasPush, mutedUntil, photo,
                                canChunk, tray, address, group, chatSound);
        }

        boolean sameAs(final Snapshot other)
        {
            return other != null && exists == other.exists && name.equals(other.name)
                   && ownName.equals(other.ownName) && status.equals(other.status) && alias.equals(other.alias)
                   && reach.equals(other.reach) && verifiedMs == other.verifiedMs && hasPush == other.hasPush
                   && mutedUntil == other.mutedUntil && canChunk == other.canChunk && samePhoto(photo, other.photo)
                   && tray.equals(other.tray) && address.equals(other.address) && groupSeen.equals(other.groupSeen)
                   && chatSound.equals(other.chatSound);
        }

        private static boolean samePhoto(final ChatBubbleUiHelper.AvatarMeta a, final ChatBubbleUiHelper.AvatarMeta b)
        {
            if (a == b)
            {
                return true;
            }
            return a != null && b != null && a.loadable == b.loadable && a.updateTs == b.updateTs
                   && Objects.equals(a.path, b.path) && Objects.equals(a.filename, b.filename);
        }
    }

    // ---- views ----

    private final MessageListActivity activity;
    /** Upper case, as the activity keeps it; null when the chat could not tell whose it is. */
    private final String publicKey;
    private final boolean saved;
    private final Interpolator easeOut;

    private final View root;
    private final Toolbar toolbar;
    private final View profileTap;
    private final AirTileView tile;
    /** KHANDAQ (task 31): the small timer at the picture while the chat's auto-delete timer is on. */
    private final ImageView autoDeleteMark;
    private final TextView name;
    private final ImageButton phone;
    private final ImageButton video;
    /** The line under the name: "online", "typing", "offline for 25 minutes". */
    private final TextView presence;
    private final View conversation;
    private final LinearLayout tray;
    private final View trayHead;
    private final TextView trayTitle;
    private final ImageView trayChevron;
    private final TextView trayDetail;
    private final AirCappedScrollView trayScroll;
    private final LinearLayout trayItems;
    private final View composer;
    private final EditText field;
    private final ImageButton micSend;
    private final View hintRow;
    /** KHANDAQ (MSG-13): the bar of the steps of a search holds the place of the field (searchHoldsTheField). */
    private boolean searchHolds = false;
    private final View hintDot;
    private final TextView hint;
    /** E21: what the composer refused or what failed to send, on the line of the hint for a while. */
    private final AirComposerNotice notice;
    private final TextView counter;
    private final AirDossier dossier;
    private final OnBackPressedCallback backCallback;
    private final int trayBottomMargin;

    // ---- state (main thread) ----

    private final boolean friendExists;
    private Snapshot shown = null;
    /** The dossier unfolds once the first snapshot is drawn (openDossierWhenShown). */
    private boolean dossierOnFirstShow = false;
    /** Whether the header opens the dossier, as last set; null before the first bind. */
    private Boolean headerOpens = null;
    private String trayHeadAction = null;
    private boolean resumed = false;
    private boolean destroyed = false;
    private String headerTileTitle = null;
    private String headerPhotoKey = null;
    /** The header said the person's presence once: a later change of the dot fades (AirTileView.setPresence). */
    private boolean presenceBound = false;
    private List<Long> trayIds = new ArrayList<>();
    private final Map<Long, TrayItem> trayItemsById = new HashMap<>();
    private final Map<Long, View> trayRows = new HashMap<>();
    /** The reason under the tray's heading: folded, the one sentence; open, with the push's when it has one. */
    private String trayReasonFolded = "";
    private String trayReasonOpen = "";
    private boolean trayExpanded = false;
    private boolean trayDeparting = false;
    private ValueAnimator trayHeight = null;
    private boolean keyboardUp = false;
    private boolean replyActive = false;
    private boolean editActive = false;
    /** KHANDAQ (UX-1, NET-01): whether our own node was online when the dossier was last filled. */
    private boolean dossierNodeOnline = true;

    private final AtomicBoolean readScheduled = new AtomicBoolean(false);
    /** AirRepository calls it on whatever thread changed something; it only schedules a read. */
    private final Runnable watcher = this::scheduleRead;
    private final Runnable read = this::readOnWorker;
    private final Runnable tick = new Runnable()
    {
        @Override
        public void run()
        {
            if (!resumed || destroyed)
            {
                return;
            }
            scheduleRead();
            MAIN.postDelayed(this, TICK_MS);
        }
    };
    private final Runnable foldTray = this::foldDepartedTray;
    /** KHANDAQ (task 31, section 11 rule 3): the row's `waiting` turns `unsupported` a minute after our change went. */
    private final Runnable autoDeleteNoticeDue = this::showDossierAutoDelete;
    private final AutoDeleteFriend.Watcher autoDeleteWatcher = this::autoDeleteHeldChanged;
    private final Runnable finishDepart = this::finishDepart;

    private final ViewTreeObserver.OnGlobalLayoutListener layoutListener = this::onLayoutPass;

    private final TextWatcher fieldWatcher = new TextWatcher()
    {
        @Override
        public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
        {
        }

        @Override
        public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
        {
        }

        @Override
        public void afterTextChanged(final Editable s)
        {
            // A change of the words answers a refusal: the line says who gets the message again.
            notice.end();
            updateCounter();
            describeSendButton();
        }
    };

    AirChatPanel(final MessageListActivity activity, final String publicKey)
    {
        this.activity = activity;
        this.publicKey = TextUtils.isEmpty(publicKey) ? null : publicKey.toUpperCase(Locale.ROOT);
        saved = FavoritesChatHelper.isFavoritesChat(this.publicKey);
        easeOut = AnimationUtils.loadInterpolator(activity, R.interpolator.kq_ease_out);

        root = activity.findViewById(android.R.id.content);
        toolbar = activity.findViewById(R.id.toolbar);
        profileTap = activity.findViewById(R.id.ml_header_profile_tap);
        tile = activity.findViewById(R.id.air_chat_tile);
        autoDeleteMark = activity.findViewById(R.id.air_chat_autodelete);
        name = activity.findViewById(R.id.ml_maintext);
        // One line that ends in an ellipsis: with maxLines alone a name cut at a space shows its first word
        // and nothing after it, as if that were the whole name.
        name.setSingleLine(true);
        phone = activity.findViewById(R.id.ml_phone_icon);
        video = activity.findViewById(R.id.ml_video_icon);
        presence = activity.findViewById(R.id.ml_presence_status);
        conversation = activity.findViewById(R.id.air_chat_conversation);
        tray = activity.findViewById(R.id.air_tray);
        trayHead = activity.findViewById(R.id.air_tray_head);
        trayTitle = activity.findViewById(R.id.air_tray_title);
        trayChevron = activity.findViewById(R.id.air_tray_chevron);
        trayDetail = activity.findViewById(R.id.air_tray_detail);
        trayScroll = activity.findViewById(R.id.air_tray_scroll);
        trayItems = activity.findViewById(R.id.air_tray_items);
        composer = activity.findViewById(R.id.emoji_bar);
        field = activity.findViewById(R.id.ml_new_message);
        micSend = activity.findViewById(R.id.ml_button_recaudio);
        hintRow = activity.findViewById(R.id.air_compose_hint_row);
        hintDot = activity.findViewById(R.id.air_compose_dot);
        hint = activity.findViewById(R.id.air_compose_hint);
        counter = activity.findViewById(R.id.air_compose_counter);
        notice = new AirComposerNotice(hint, hintDot, this::redrawComposeHint);
        trayBottomMargin = ((ViewGroup.MarginLayoutParams) tray.getLayoutParams()).bottomMargin;

        // Both before the activity binds its helpers: the microphone keeps the design's tint between the
        // send arrow's turns, and the reply and edit bar takes the design's colours.
        // KHANDAQ (task 42, compact composer): the microphone is a bare glyph in the paperclip's tint, and only Send
        // takes the round plate of the action colour (ChatInputBarHelper.applyLook).
        micSend.setTag(R.id.air_mic_tint, bareTint(activity));
        micSend.setTag(R.id.air_mic_plate, Boolean.TRUE);
        final View replyBar = activity.findViewById(R.id.chat_reply_preview_bar);
        if (replyBar != null)
        {
            replyBar.setTag(R.id.air_reply_style, Boolean.TRUE);
        }
        // KHANDAQ (redesign v2, registry C03 editPending): Cancel sending under the plate of an edit in transit.
        final View cancelSending = activity.findViewById(R.id.chat_reply_cancel_sending);
        if (cancelSending != null)
        {
            cancelSending.setOnClickListener(v -> cancelSendingOfTheEdit());
        }
        // KHANDAQ (QA 20.12.2026): in Saved Messages the band of no network says the notes need no network.
        final AirNoNetworkBand band = activity.findViewById(R.id.air_no_network_band);
        if (band != null)
        {
            band.setSavedNotes(saved);
        }

        dossier = (saved || this.publicKey == null) ? null : new AirDossier(activity, this);
        backCallback = new OnBackPressedCallback(false)
        {
            @Override
            public void handleOnBackPressed()
            {
                closeDossier(true);
            }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, backCallback);

        // Before the transcript loads its first page: whose texts wait in the tray instead of the log.
        FriendList friend = null;
        boolean online = false;
        if (!saved && this.publicKey != null)
        {
            try
            {
                friend = HelperFriend.main_get_friend(this.publicKey);
                online = friend != null && AirRepository.friendReachNow(friend).isLive();
            }
            catch (Exception e)
            {
                Log.i(TAG, "friend:EE:" + e.getMessage());
            }
        }
        friendExists = saved || friend != null;
        AirTranscript.personKey = this.publicKey;
        AirTranscript.personName = saved ? "" : displayName(friend, this.publicKey);
        AirTranscript.personOnline = online;
    }

    // ---- lifecycle, called by MessageListActivity ----

    /** At the end of the activity's onCreate, once its own helpers are bound. */
    void start()
    {
        styleWindow(activity, root);
        styleHeader();
        styleComposer(activity, composer, field, micSend);
        styleReplyBar(activity);
        styleVoiceBar(activity, MessageListActivity.voiceRecordingUiHelper);

        // The title and the line under the field each read as one sentence.
        presence.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        counter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        ViewCompat.setScreenReaderFocusable(hintRow, true);
        // A line longer than the row wraps rather than being cut (a long name or translation, a large text
        // size), as the iOS line does (AirComposeHintView).
        hint.setMaxLines(Integer.MAX_VALUE);

        AirUi.markAsButton(trayHead);
        trayHead.setOnClickListener(v -> setTrayExpanded(!trayExpanded, true));
        // KHANDAQ (redesign v2, queue): what is pressed in the tray keeps its round corners.
        tray.setClipToOutline(true);
        if (trayStacked())
        {
            // At large text the reason goes under the count, and each entry takes two lines, a hairline between.
            final LinearLayout words = activity.findViewById(R.id.air_tray_words);
            words.setOrientation(LinearLayout.VERTICAL);
            final LinearLayout.LayoutParams under = (LinearLayout.LayoutParams) trayDetail.getLayoutParams();
            under.width = ViewGroup.LayoutParams.MATCH_PARENT;
            under.weight = 0f;
            under.setMarginStart(0);
            trayDetail.setLayoutParams(under);
            trayItems.setDividerDrawable(ContextCompat.getDrawable(activity, R.drawable.air_tray_rule));
            trayItems.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        }
        trayScroll.setMaxHeight(Math.round(activity.getResources().getDisplayMetrics().heightPixels
                                           * TRAY_MAX_SCREEN_SHARE));
        field.addTextChangedListener(fieldWatcher);
        root.getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);
        describeSendButton();

        // The first look is read before the transcript's first page and the first frame, so the line under the
        // name, the tray and the line under the field do not pop in a moment later. KHANDAQ (ANR, 16.12.2026; Play:
        // "Input dispatching timed out" at a chat's open): it is read on the worker, and the main thread waits for it
        // FIRST_LOOK_WAIT_MS at most: a look read later (the database's lock held by a long write) comes when it is.
        final FirstRead<Snapshot> look = readFirstLook(activity, publicKey, saved);
        if (look.awaitInTime(FIRST_LOOK_WAIT_MS, MAIN::post, this::showFirstLook))
        {
            showFirstLook(look.value());
        }
        else
        {
            bindHeaderOnly();
        }
    }

    /** The first look, read on the worker; null when the read failed. */
    static FirstRead<Snapshot> readFirstLook(final Context context, final String key, final boolean saved)
    {
        return FirstRead.start(worker()::post, () -> {
            try
            {
                return read(context, key, saved);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "start:read:EE:" + e.getMessage());
                return null;
            }
        });
    }

    /** The first look, read in time or after; none read (a half-read database), the usual read follows. */
    private void showFirstLook(@Nullable final Snapshot first)
    {
        if (destroyed)
        {
            return;
        }
        if (first != null)
        {
            apply(first);
        }
        else
        {
            bindHeaderOnly();
            scheduleRead();
        }
    }

    void onResume()
    {
        resumed = true;
        if (shown != null)
        {
            AirTranscript.personKey = publicKey;
            AirTranscript.personName = shown.name;
            AirTranscript.personOnline = shown.reach.isLive();
        }
        AirRepository.chatWatcher = watcher;
        AirContactMarks.addListener(this);
        AutoDeleteFriend.watch(autoDeleteWatcher);
        MAIN.removeCallbacks(tick);
        MAIN.postDelayed(tick, TICK_MS);
        scheduleRead();
        // The button follows what the field holds now: a draft put back while away shows the arrow.
        ChatInputBarHelper.updateMicSendIcon(micSend, micIcon(activity), sendIcon(activity),
                                             ChatInputBarHelper.showsSend(field.getText()));
        describeSendButton();
        // What a viewer or a picker in front could not do, said here now that this conversation is back.
        AirComposerNotice.deliverOnReturn(this::sayAtComposer);
        // KHANDAQ (0.2.57): from now on what this conversation shows counts as seen (HelperMessageSeen).
        if (!saved)
        {
            HelperMessageSeen.onChatShown(activity, publicKey);
        }
        // KHANDAQ (task 16, stage 3, part 2): an open dossier says the wallpaper chosen while the screen was away.
        if (dossier != null && dossier.isOpen() && shown != null)
        {
            dossier.bind(dossierContent(shown));
        }
    }

    /**
     * KHANDAQ (0.2.57): the window has the focus again. A conversation resumed behind the keyguard is seen
     * only once the keyguard has gone, which no lifecycle call of its own tells.
     */
    void onWindowFocused()
    {
        if (resumed && !saved)
        {
            HelperMessageSeen.onChatShown(activity, publicKey);
        }
    }

    void onPause()
    {
        resumed = false;
        // KHANDAQ (0.2.57): nothing that arrives from now on counts as seen.
        HelperMessageSeen.onChatHidden(publicKey);
        if (AirRepository.chatWatcher == watcher)
        {
            AirRepository.chatWatcher = null;
        }
        AirContactMarks.removeListener(this);
        MAIN.removeCallbacks(tick);
        AutoDeleteFriend.unwatch(autoDeleteWatcher);
        MAIN.removeCallbacks(autoDeleteNoticeDue);
    }

    void onDestroy()
    {
        onPause();
        destroyed = true;
        notice.release();
        MAIN.removeCallbacks(foldTray);
        MAIN.removeCallbacks(finishDepart);
        if (trayHeight != null)
        {
            trayHeight.cancel();
            trayHeight = null;
        }
        for (final View row : trayRows.values())
        {
            row.animate().cancel();
        }
        field.removeTextChangedListener(fieldWatcher);
        root.getViewTreeObserver().removeOnGlobalLayoutListener(layoutListener);
        backCallback.remove();
        if (dossier != null)
        {
            dossier.release();
        }
        if (publicKey != null && publicKey.equals(AirTranscript.personKey))
        {
            AirTranscript.personKey = null;
            AirTranscript.personName = "";
            AirTranscript.personOnline = false;
        }
    }

    /** The person's presence or typing changed (toxcore's callbacks for the open chat). */
    void requestUpdate()
    {
        scheduleRead();
    }

    /** The person started or stopped typing (AirRepository.isTyping): the presence words follow at once. */
    void onTypingChanged()
    {
        if (shown != null && !destroyed)
        {
            bindHeader(shown);
        }
    }

    boolean hasDossier()
    {
        return dossier != null && (shown == null ? friendExists : shown.exists);
    }

    /**
     * KHANDAQ (redesign, E10): unfold the dossier as soon as the conversation has been read (Information in
     * a row's menu opens the chat this way); at once when it already has been.
     */
    void openDossierWhenShown()
    {
        if (shown != null)
        {
            dossierOnFirstShow = false;
            openDossier();
        }
        else
        {
            dossierOnFirstShow = true;
        }
    }

    void toggleDossier()
    {
        if (dossier == null)
        {
            return;
        }
        if (dossier.isOpen())
        {
            closeDossier(true);
        }
        else
        {
            openDossier();
        }
    }

    void closeDossier(final boolean animated)
    {
        if (dossier == null || !dossier.isOpen())
        {
            return;
        }
        dossier.close(animated);
        backCallback.setEnabled(false);
        AirDossier.describeToggle(profileTap, false);
    }

    /** Esc closes the dossier, as on iOS with a keyboard. True when the key was taken. */
    boolean handleKey(final KeyEvent event)
    {
        if (event.getKeyCode() != KeyEvent.KEYCODE_ESCAPE || dossier == null || !dossier.isOpen())
        {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_UP)
        {
            closeDossier(true);
        }
        return true;
    }

    private void openDossier()
    {
        if (!hasDossier() || shown == null || dossier.isOpen())
        {
            return;
        }
        hideKeyboard();
        // A focused composer keeps the keyboard a dossier dialog (rename) raised after that dialog closes,
        // and the keyboard then types into the field behind the dossier; with no editor focused, it goes.
        field.clearFocus();
        if (activity.emojiPopup != null)
        {
            activity.emojiPopup.dismiss();
        }
        dossier.bind(dossierContent(shown));
        dossier.open();
        backCallback.setEnabled(true);
        AirDossier.describeToggle(profileTap, true);
    }

    // ---- reading ----

    private static Handler worker()
    {
        synchronized (WORKER_LOCK)
        {
            if (worker == null)
            {
                final HandlerThread thread = new HandlerThread("air-chat", Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            return worker;
        }
    }

    private void scheduleRead()
    {
        if (destroyed)
        {
            return;
        }
        if (readScheduled.compareAndSet(false, true))
        {
            worker().postDelayed(read, READ_DEBOUNCE_MS);
        }
    }

    private void readOnWorker()
    {
        readScheduled.set(false);
        if (destroyed)
        {
            return;
        }
        final Snapshot next;
        try
        {
            if (!saved)
            {
                // KHANDAQ (29.11.2026): the IDs the group exchange kept before contacts' own IDs were: once per run,
                // here and not in the first read, which the main thread waits for.
                GroupContactExchange.adoptExchangedIds();
            }
            final Snapshot look = read(activity, publicKey, saved);
            // KHANDAQ (inbox #81): where they are online while not linked to us, here and not in the first read,
            // which the main thread waits for.
            next = saved || !look.exists ? look : look.seenIn(readGroupSeen(activity, publicKey, look.reach));
        }
        catch (Throwable e)
        {
            // A half-read database (a profile switching, a migration) must never take the chat down.
            Log.i(TAG, "read:EE:" + e.getMessage());
            return;
        }
        MAIN.post(() -> apply(next));
    }

    private static Snapshot read(final Context context, final String key, final boolean saved)
    {
        if (saved)
        {
            return new Snapshot(true, FavoritesChatHelper.displayName(context), "", "", "", AirModel.Reach.LOCAL,
                                0L, false, 0L, null, false, null);
        }
        final FriendList friend = (key == null || TrifaToxService.orma == null) ? null : HelperFriend.main_get_friend(key);
        if (friend == null)
        {
            return new Snapshot(false, displayName(null, key), "", "", "", AirModel.Reach.AWAY_LONG_AGO, 0L,
                                false, 0L, null, false, null);
        }
        final String shownName = displayName(friend, key);
        // KHANDAQ (docs/NAMES.md §5): the contact's own name beside an alias, cleaned.
        String ownName = HelperFriend.clean_friend_name(friend.name, key);
        if (ownName.equals(shownName))
        {
            ownName = "";
        }
        final AirModel.Reach reach = AirRepository.friendReachNow(friend);
        final boolean live = reach.isLive();
        boolean canChunk = false;
        if (live)
        {
            final long friendNumber = HelperFriend.tox_friend_by_public_key__wrapper(key);
            canChunk = friendNumber >= 0 && MessageChunker.canReassemble(friendNumber);
        }
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): the status as drawn, without the emoji the rules hide.
        return new Snapshot(true, shownName, ownName,
                            friend.status_message == null ? "" : KhandaqEmojiShown.lineOrNothing(friend.status_message).trim(),
                            friend.alias_name, reach, AirContactMarks.verifiedMs(key), HelperFriend.can_wake_address(key, friend.push_url),
                            friend.muted_until, ChatBubbleUiHelper.peer_avatar_meta(friend), canChunk,
                            live ? null : readTray(context, key), ContactIds.addressOf(key), null, friend.chat_sound);
    }

    /**
     * KHANDAQ (inbox #81): the group the person is online in while they are not linked to us, the first such in the
     * order of the chat list (AirConversationModel.groupSeenIn); empty when there is none. Only a member behind the
     * contact (the exchange of IDs through a group) counts: a contact made by ID or QR has none, and costs one read.
     * It asks toxcore and the database, so it runs on the worker only. KHANDAQ (PRS-02, docs/DESIGN-online-badge.md
     * 12.6, rule 4): only while neither they nor the member who stands for them there is approximate.
     */
    private static String readGroupSeen(final Context context, final String key, final AirModel.Reach reach)
    {
        // The profile closed: toxcore has no groups to ask (the screen goes with it). KHANDAQ (UX-1, NET-01): our own
        // node not online, nobody is known to be online in a group either.
        if (reach.isLive() || reach.kind == AirModel.Reach.Kind.OWN_NODE || !TrifaToxService.is_tox_started
            || TrifaToxService.orma == null || reach.approximate)
        {
            return "";
        }
        try
        {
            final List<AirModel.Entry> groups = new ArrayList<>();
            final Map<String, AirConversationModel.GroupSighting> sightings = new HashMap<>();
            final Map<String, String> entryOf = new HashMap<>();
            for (final GroupContactExchange.MemberOfContact member : GroupContactExchange.membersOfContact(key))
            {
                final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(member.groupId);
                if (groupNum < 0)
                {
                    // A group we left, or one toxcore does not have.
                    continue;
                }
                final boolean connected = MainActivity.tox_group_is_connected(groupNum)
                        == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
                boolean online = false;
                if (connected && AirPresence.named(OnlineAsks.setting(), OnlineAsks.contactAsks(key),
                                                   OnlineAsks.memberAsks(member.groupId, member.memberKey)))
                {
                    final long peerId = MainActivity.tox_group_peer_by_public_key(groupNum, member.memberKey);
                    online = peerId >= 0 && HelperGroup.is_group_peer_online(
                            MainActivity.tox_group_peer_get_connection_status(groupNum, peerId));
                }
                final String id = entryOf.get(member.groupId);
                if (id != null)
                {
                    // Another member of the same group behind the contact (they joined it again).
                    final AirConversationModel.GroupSighting known = sightings.get(id);
                    if (online && known != null && !known.memberOnline)
                    {
                        sightings.put(id, new AirConversationModel.GroupSighting(known.name, connected, true));
                    }
                    continue;
                }
                final List<GroupDB> rows =
                        TrifaToxService.orma.selectFromGroupDB().group_identifierEq(member.groupId).toList();
                if (rows == null || rows.isEmpty())
                {
                    continue;
                }
                final AirModel.Entry entry = AirRepository.groupEntry(context, rows.get(0), 0);
                groups.add(entry);
                entryOf.put(member.groupId, entry.id);
                sightings.put(entry.id, new AirConversationModel.GroupSighting(entry.title, connected, online));
            }
            final List<AirConversationModel.GroupSighting> inOrder =
                    AirConversationModel.inListOrder(groups, sightings);
            final int seen = AirConversationModel.groupSeenIn(reach, inOrder);
            return seen < 0 ? "" : inOrder.get(seen).name;
        }
        catch (Throwable e)
        {
            // A group gone from toxcore while it was read: the header says what it said without one.
            Log.i(TAG, "readGroupSeen:EE:" + e.getMessage());
            return "";
        }
    }

    private static String displayName(final FriendList friend, final String key)
    {
        final String fromList = HelperFriend.display_name_from_friendlist(friend, key);
        if (!TextUtils.isEmpty(fromList))
        {
            return fromList;
        }
        return key == null ? "" : HelperFriend.contact_fallback_label(key);
    }

    /**
     * Our messages that wait for the person, oldest first. KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"):
     * one entry a message, as the row of the list and its pill count them (AirRepository.directTransitMessages): a
     * text, a photo or a video with its caption, an album with its items and its caption, a file.
     */
    private static List<TrayItem> readTray(final Context context, final String key)
    {
        final List<AirRepository.TransitMessage> messages =
                AirRepository.directTransitMessages(context, AirRepository.directTransitRows(key));
        if (messages.isEmpty())
        {
            return Collections.emptyList();
        }
        final long now = System.currentTimeMillis();
        final TrayWords words = TrayWords.of(context);
        final List<TrayItem> items = new ArrayList<>(Math.min(messages.size(), TRAY_ROWS_MAX));
        for (final AirRepository.TransitMessage message : messages)
        {
            final TrayItem item = trayItemOf(context, words, message, now);
            if (item != null)
            {
                items.add(item);
            }
        }
        return items.size() <= TRAY_ROWS_MAX ? items : new ArrayList<>(items.subList(items.size() - TRAY_ROWS_MAX,
                                                                                     items.size()));
    }

    /** The words of the entries of the tray, in the app's language; a test gives its own. */
    static final class TrayWords
    {
        /** "%1$s, %2$s": a file's name, then its size. */
        String file;
        /** A voice message's name in the tray. */
        String voice;
        String photo;
        String video;
        MediaAlbum.Words album;
        /** "2.3 MB". */
        LongFunction<String> size;
        /** The separators TalkBack hears between the parts of an entry (docs/SPOKEN.md). */
        SpokenJoin join;

        static TrayWords of(final Context context)
        {
            final TrayWords words = new TrayWords();
            words.file = context.getString(R.string.air_file_send_what_format);
            words.voice = context.getString(R.string.air_voice_spoken);
            words.photo = context.getString(R.string.media_label_photo);
            words.video = context.getString(R.string.media_label_video);
            words.album = MediaAlbumUi.words(context);
            words.size = bytes -> AirByteSize.text(context, bytes);
            words.join = SpokenJoin.of(context);
            return words;
        }
    }

    /**
     * The entry of {@code message}: a text as its words; a photo or a video as its picture with its caption, or with
     * its name and size when it has none; an album as what it holds with its caption on a second line; any other file
     * by its name and size. Null for a message with nothing to show.
     */
    @Nullable
    static TrayItem trayItemOf(final Context context, final TrayWords words, final AirRepository.TransitMessage message,
                               final long now)
    {
        final Message head = message.head();
        if (head == null)
        {
            return null;
        }
        final List<Message> all = message.rows();
        final long[] rows = new long[all.size()];
        for (int i = 0; i < rows.length; i++)
        {
            rows[i] = all.get(i).id;
        }
        final String time = HelperGeneric.format_chat_message_time(head, true);
        if (head.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
        {
            return textItem(head, time, now, rows);
        }
        final String caption = ((message.text == null) || TextUtils.isEmpty(message.text.text))
                               ? null : shownWords(message.text.text);
        if (message.album != null)
        {
            final String holds = MediaAlbum.albumText(message.album.count, message.album.videos, words.album);
            return new TrayItem(head.id, (caption == null) ? holds : holds + "\n" + caption, "", "", time, false, false,
                                rows, (caption == null) ? holds : holds + words.join.parts + caption, null,
                                false);
        }
        final String fileName = AirFileEntry.directFileName(head);
        final String name = HelperFiletransfer.isVoiceMessage(head) ? words.voice
                                                                    : ((fileName == null) ? "" : fileName);
        final long bytes = CircleRows.directSize(head);
        final String named = AirFileSendQuestion.what(words.file, name, (bytes > 0) ? words.size.apply(bytes) : null);
        if (!ChatCaptionHelper.file_shows_inline_media(context, head))
        {
            return new TrayItem(head.id, named, "", "", time, false, false, rows, null, null, false);
        }
        final String mime = HelperFiletransfer.guess_message_file_mime_type(context, head);
        final boolean video = (mime != null) && mime.startsWith("video/");
        final String shown = (caption == null) ? named : caption;
        return new TrayItem(head.id, shown, "", "", time, false, false, rows,
                            (video ? words.video : words.photo) + words.join.parts + shown, head, video);
    }

    /** A text of ours as an entry, editable by the rules of the log; null for one without words. */
    @Nullable
    private static TrayItem textItem(final Message m, final String time, final long now, final long[] rows)
    {
        if (TextUtils.isEmpty(m.text))
        {
            return null;
        }
        final MessageReplyHelper.ParsedMessage parsed = MessageReplyHelper.parse(m.text);
        final String body = parsed.bodyText == null ? "" : parsed.bodyText;
        final double[] location = HelperLocationMessage.parse(body);
        final String shownText = location != null
                                 ? String.format(Locale.ROOT, "%.5f, %.5f", location[0], location[1]) : body;
        final boolean neverLeft = neverLeft(m);
        // As in the log: a reply keeps its quote (KHANDAQ, owner, 28.11), a location is not corrected. KHANDAQ
        // (inbox #154): a forwarded text never. KHANDAQ (redesign v2, registry C03 editPending, 19.12.2026): by the
        // rule the menu asks (HelperMessageEdit.editWay, docs/MESSAGE-TIME-AND-EDITS.md 3.1), as iOS's tray does
        // (canEditTrayMessage): a text that never left is changed where it waits; one that left and waits for its
        // receipt has no Edit (it had the correction before).
        final String markup = HelperMessageEdit.keptMarkup(m.text, body);
        final boolean editable = markup != null && location == null
                                 && HelperMessageEdit.menuOffersEdit(HelperMessageEdit.directEditWay(m, now));
        return new TrayItem(m.id, shownText, body, markup == null ? "" : markup, time, neverLeft, editable, rows, null,
                            null, false);
    }

    /** The words of a caption as the tray shows a text: without a reply header, a location as its coordinates. */
    private static String shownWords(final String raw)
    {
        final MessageReplyHelper.ParsedMessage parsed = MessageReplyHelper.parse(raw);
        final String body = parsed.bodyText == null ? "" : parsed.bodyText;
        final double[] location = HelperLocationMessage.parse(body);
        return location != null ? String.format(Locale.ROOT, "%.5f, %.5f", location[0], location[1]) : body;
    }

    /** Never handed to toxcore: no message number and no msgV3 id. */
    private static boolean neverLeft(final Message m)
    {
        return m.message_id < 0L && (m.msg_idv3_hash == null || m.msg_idv3_hash.length() < KEY_LENGTH);
    }

    // ---- drawing ----

    private void apply(final Snapshot next)
    {
        // KHANDAQ (CNT-04): nor while the chat closes: a read that lands once the person was removed would draw them
        // as somebody unknown under the dossier still open.
        if (destroyed || next == null || activity.isFinishing())
        {
            return;
        }
        final Snapshot before = shown;
        final boolean same = before != null && before.sameAs(next);
        shown = next;
        final boolean online = next.reach.isLive();
        final boolean onlineChanged = before == null ? online != AirTranscript.personOnline
                                                     : online != before.reach.isLive();
        final boolean nameChanged = before == null ? !TextUtils.equals(AirTranscript.personName, next.name)
                                                   : !next.name.equals(before.name);
        // KHANDAQ (PRS-02): the files of theirs that wait or stopped say it in other words.
        final boolean shownChanged = before != null && before.reach.approximate != next.reach.approximate;
        AirTranscript.personKey = publicKey;
        AirTranscript.personName = next.name;
        AirTranscript.personOnline = online;

        // Cheap, and each change-guarded: the words that age move on even when nothing else did.
        bindHeader(next);
        bindComposeHint(next);
        updateCounter();
        if (dossierOnFirstShow)
        {
            dossierOnFirstShow = false;
            openDossier();
        }
        if (same)
        {
            // KHANDAQ (UX-1, NET-01): our own node is in no snapshot: the open dossier follows it all the same.
            if (dossier != null && dossier.isOpen()
                && AirConversationModel.nodeOnline(AirNetworkActivity.stateNow()) != dossierNodeOnline)
            {
                dossier.bind(dossierContent(next));
            }
            return;
        }
        boolean reloaded = false;
        if (!trayDeparting)
        {
            reloaded = bindTray(next, before != null);
        }
        if (onlineChanged && !reloaded)
        {
            // The log takes the tray's texts back, or hands them to it, and our marks follow the person.
            reloadLog();
        }
        else if ((nameChanged || shownChanged) && !reloaded)
        {
            refreshEntries();
        }
        if (dossier != null && dossier.isOpen())
        {
            dossier.bind(dossierContent(next));
        }
    }

    /** Before the first read: at least the name the activity already knows. */
    private void bindHeaderOnly()
    {
        final String title = saved ? FavoritesChatHelper.displayName(activity) : AirTranscript.personName;
        setText(name, title);
        tile.bind(saved ? AirTileView.Kind.SAVED : AirTileView.Kind.PERSON, title, AirModel.Tone.index(publicKey));
        if (saved)
        {
            // KHANDAQ (redesign v2, C09): Saved Messages say where they are kept, in the presence line's place.
            setText(presence, activity.getString(R.string.air_hint_saved));
            presence.setTextColor(AirBars.colour(activity, AirBars.INK_2, R.color.kq_ink_2));
            presence.setVisibility(View.VISIBLE);
        }
        else
        {
            presence.setVisibility(View.GONE);
        }
        AirBars.presence(tile, activity, false, false);
    }

    private void bindHeader(final Snapshot s)
    {
        setText(name, s.name);
        if (saved)
        {
            if (tile.kind() != AirTileView.Kind.SAVED)
            {
                tile.bind(AirTileView.Kind.SAVED, s.name, 0);
            }
        }
        else
        {
            if (!TextUtils.equals(headerTileTitle, s.name) || tile.kind() != AirTileView.Kind.PERSON)
            {
                headerTileTitle = s.name;
                tile.bind(AirTileView.Kind.PERSON, s.name, AirModel.Tone.index(publicKey));
                headerPhotoKey = null;
            }
            final String photoKey = photoKey(s.photo);
            if (!TextUtils.equals(headerPhotoKey, photoKey))
            {
                headerPhotoKey = photoKey;
                if (photoKey != null)
                {
                    tile.showPhoto(true);
                    ChatBubbleUiHelper.load_peer_photo(activity, s.photo, tile.photoView());
                }
                else
                {
                    tile.showPhoto(false);
                    try
                    {
                        GlideApp.with(activity).clear(tile.photoView());
                    }
                    catch (Exception ignored)
                    {
                    }
                }
            }
        }

        // KHANDAQ (task 19A, MSG-22): the person's presence, in this one line under the name.
        final AirModel.NetworkState own = AirNetworkActivity.stateNow();
        final AirConversationModel.PresenceLine line = presenceLine(s, own);
        // KHANDAQ (redesign v2, C09): Saved Messages have no presence; the line says where they are kept, as the kit's
        // saved ("only on this device", the words of their row in the list).
        final String spokenPresence = saved ? activity.getString(R.string.air_hint_saved) : presenceText(s, own, line);
        setText(presence, spokenPresence);
        presence.setVisibility(spokenPresence.isEmpty() ? View.GONE : View.VISIBLE);
        // KHANDAQ (redesign v2, PRS-01, docs/DESIGN-online-badge.md section 3): "online" in live, every other line in
        // ink-2; and while the person is online (typing too) the dot on the photo, with the words. The tile is hidden
        // from TalkBack, so the presence is said once, in the title. KHANDAQ (PRS-02): somebody whose presence shows
        // approximately may be typing, for that has a switch of its own, and still has no dot.
        final AirConversationModel.PresenceLine.Kind kind = line == null ? null : line.kind;
        // KHANDAQ (task 56, level 4): on a person's bars in the bar's online and second ink, the dot cut into the bar.
        presence.setTextColor(kind == AirConversationModel.PresenceLine.Kind.ONLINE
                              ? AirBars.colour(activity, AirBars.LIVE, R.color.kq_live)
                              : AirBars.colour(activity, AirBars.INK_2, R.color.kq_ink_2));
        AirBars.presence(tile, activity, kind == AirConversationModel.PresenceLine.Kind.ONLINE
                                         || (kind == AirConversationModel.PresenceLine.Kind.TYPING
                                             && !s.reach.approximate), presenceBound);
        presenceBound = true;
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9 rule 3): a small timer at the picture while the chat's
        // auto-delete timer is on; a screen reader says it after the presence.
        final long autoDelete = saved || publicKey == null ? 0L : AutoDeleteFriend.held(publicKey).timer.period;
        final String spokenTimer = autoDelete > 0
                                   ? activity.getString(R.string.air_autodelete_spoken,
                                                        AutoDeleteWords.name(activity, autoDelete))
                                   : "";
        if (autoDeleteMark != null)
        {
            // KHANDAQ (task 56, level 4): a bar has no third ink; on a person's bars the timer takes the second.
            autoDeleteMark.setImageTintList(ColorStateList.valueOf(AirBars.colour(activity, AirBars.INK_2,
                                                                                  R.color.kq_ink_3)));
            autoDeleteMark.setVisibility(autoDelete > 0 ? View.VISIBLE : View.GONE);
        }
        // KHANDAQ (UX-1): the name isolated before our words of presence (docs/NAMES.md §6.2).
        final StringBuilder spoken = new StringBuilder(spokenPresence.isEmpty() && spokenTimer.isEmpty()
                                                       ? s.name : NameRules.isolate(s.name));
        final String stop = SpokenJoin.of(activity).sentences;
        for (final String part : new String[]{spokenPresence, spokenTimer})
        {
            if (!part.isEmpty())
            {
                spoken.append(stop).append(part);
            }
        }
        setDescription(profileTap, spoken.toString());
        final boolean opens = hasDossier();
        if (headerOpens == null || headerOpens != opens)
        {
            // Notes to yourself, and a contact removed meanwhile: the name is a heading, not a button. KHANDAQ (task
            // 19A, APP-09): not even in what TalkBack says of it. KHANDAQ (redesign v2, W1): no chevron for any, as the
            // kit's header: a tap on the name opens the dossier.
            headerOpens = opens;
            profileTap.setClickable(opens);
            if (opens)
            {
                AirUi.markAsButton(profileTap);
            }
            else
            {
                ViewCompat.setAccessibilityDelegate(profileTap, null);
            }
            ViewCompat.setAccessibilityHeading(profileTap, !opens);
            if (opens)
            {
                AirDossier.describeToggle(profileTap, dossier.isOpen());
            }
            else
            {
                ViewCompat.replaceAccessibilityAction(profileTap,
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, null, null);
            }
        }
    }

    private static String photoKey(final ChatBubbleUiHelper.AvatarMeta photo)
    {
        return photo != null && photo.loadable ? photo.path + "/" + photo.filename + "@" + photo.updateTs : null;
    }

    /**
     * The kind of the person's line under the name; null for notes to yourself, a contact removed meanwhile, and while
     * our own node is not online (then nothing of the person is known).
     */
    @Nullable
    private AirConversationModel.PresenceLine presenceLine(final Snapshot s, final AirModel.NetworkState own)
    {
        if (saved || !s.exists || !AirConversationModel.nodeOnline(own))
        {
            return null;
        }
        // KHANDAQ (task 28): the person's typing as the list keeps it, by key. The flag the callback set for the open
        // chat was cleared at every pause and set only by a change, so a chat opened, or back on the screen, while the
        // person typed said "online".
        return AirConversationModel.PresenceLine.of(
                s.reach, AirRepository.isTyping(publicKey), s.groupSeen);
    }

    /**
     * "online", "offline for 25 minutes", "typing"; empty for notes to yourself. While our own node is not online, the
     * title of the Network screen in their place ("No network", "Connecting"). {@code line} is
     * {@link #presenceLine}'s.
     */
    private String presenceText(final Snapshot s, final AirModel.NetworkState own,
                                @Nullable final AirConversationModel.PresenceLine line)
    {
        if (saved || !s.exists)
        {
            return "";
        }
        if (!AirConversationModel.nodeOnline(own))
        {
            return activity.getString(AirNetworkActivity.titleOf(own));
        }
        if (line == null)
        {
            return "";
        }
        switch (line.kind)
        {
            case TYPING:
                return activity.getString(R.string.air_presence_typing);
            case ONLINE:
                return activity.getString(R.string.air_reach_live);
            case PENDING:
                return activity.getString(R.string.air_presence_pending);
            case CONNECTING:
                return activity.getString(R.string.air_reach_connecting);
            case AWAY:
                return awayText(line.away);
            case APPROXIMATE:
                return activity.getString(line.word.text);
            case IN_GROUP:
                return activity.getString(R.string.air_presence_in_group_format, NameRules.isolate(line.group));
            case EMPTY:
            default:
                return "";
        }
    }

    private String awayText(final AirModel.AwayWords words)
    {
        if (words == null)
        {
            return activity.getString(R.string.air_presence_away_long);
        }
        final int amount = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, words.amount));
        switch (words.unit)
        {
            case JUST_NOW:
                return activity.getString(R.string.air_presence_away_just_now);
            case MINUTES:
                return quantity(R.plurals.air_presence_away_minutes, amount);
            case HOURS:
                return quantity(R.plurals.air_presence_away_hours, amount);
            case DAYS:
                return quantity(R.plurals.air_presence_away_days, amount);
            case LONG_AGO:
            default:
                return activity.getString(R.string.air_presence_away_long);
        }
    }

    // ---- the line under the field ----

    /**
     * E21: a refusal ("The file is over 4 GB") or a failed send ("Not sent: ..."), on the line under the
     * field; false when this conversation has no field on screen to say it under.
     */
    boolean sayAtComposer(final CharSequence text, final boolean failed)
    {
        return sayAtComposer(text, failed, null);
    }

    /** {@link #sayAtComposer} for a failure with a code for support, opened from Details under the field. */
    boolean sayAtComposer(final CharSequence text, final boolean failed,
                          @androidx.annotation.Nullable final String code)
    {
        if (destroyed || composer.getVisibility() != View.VISIBLE)
        {
            return false;
        }
        notice.show(text, failed, code);
        updateHintRow();
        return true;
    }

    /** The line's own words once a notice is over. */
    private void redrawComposeHint()
    {
        final Snapshot s = shown;
        if (s != null)
        {
            updateCounter();
            bindComposeHint(s);
        }
        else
        {
            setText(hint, "");
            hintDot.setVisibility(View.GONE);
            updateHintRow();
        }
    }

    private void bindComposeHint(final Snapshot s)
    {
        if (notice.isShown())
        {
            // The notice has the line until it ends; it draws the hint again then.
            return;
        }
        // KHANDAQ (UX-1, 02.12.2026): our own node first: offline or connecting, nothing leaves the phone. Saved
        // Messages never leave it, and nothing goes to a removed contact. KHANDAQ (task 19A, MSG-22): nothing about
        // the person here; the line under the name says it.
        final AirConversationModel.ComposeHint ownNode = saved || !s.exists ? null
                : AirConversationModel.ComposeHint.ownNode(AirNetworkActivity.stateNow());
        final AirConversationModel.ComposeHint composeHint = ownNode != null ? ownNode
                : AirConversationModel.ComposeHint.make(saved);
        final String text;
        switch (composeHint.kind)
        {
            case SAVED:
                text = activity.getString(R.string.air_compose_hint_saved);
                break;
            case SELF_CONNECTING:
            case SELF_OFFLINE:
                text = activity.getString(ownNodeText(composeHint));
                break;
            case EMPTY:
            default:
                text = "";
                break;
        }
        setText(hint, text);
        switch (composeHint.dot)
        {
            case LIVE:
                showDot(R.color.kq_live);
                break;
            case TRANSIT:
                showDot(R.color.kq_transit);
                break;
            case NONE:
            default:
                hintDot.setVisibility(View.GONE);
                break;
        }
        updateHintRow();
    }

    /**
     * KHANDAQ (UX-1, 02.12.2026): the words of a line of our own node
     * ({@link AirConversationModel.ComposeHint#ownNode}), in a person's chat and in a group alike.
     */
    static int ownNodeText(final AirConversationModel.ComposeHint ownNode)
    {
        return ownNode.kind == AirConversationModel.ComposeHint.Kind.SELF_OFFLINE
               ? R.string.air_compose_hint_self_offline : R.string.air_compose_hint_self_connecting;
    }

    private void showDot(final int colorRes)
    {
        ViewCompat.setBackgroundTintList(hintDot, ColorStateList.valueOf(AirUi.color(activity, colorRes)));
        hintDot.setVisibility(View.VISIBLE);
    }

    /**
     * The room left in the message once only a tenth of it remains; a correction holds less than a message.
     * KHANDAQ (QA live, F13): past the limit a new text goes as several messages (MessageSplitter), so the
     * counter says how many; it said the end would be cut. A correction is still refused past its limit.
     * KHANDAQ (task 50, docs/LONG-TEXTS.md section 3): a new text, in Saved Messages too, counts its characters
     * against the 4096 of one message, whoever it goes to; the reply header is not counted. The edit of a note has
     * no limit and no counter.
     */
    private void updateCounter()
    {
        final Snapshot s = shown;
        String text = null;
        boolean over = false;
        final boolean edit = ChatReplyPreviewController.isEditActive();
        if (s != null && s.exists && !(saved && edit))
        {
            final String body = HelperGeneric.normalize_chat_input_text(String.valueOf(field.getText()));
            if (!body.isEmpty() && edit)
            {
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 3 and 6.1): a correction counts the characters of its words, the
                // reply header it keeps not counted, against 4096, whether it goes as the packet or changes a text still
                // in transit where it waits (HelperMessageEdit.isDirectEditTooLong); past them Save does nothing.
                final AirConversationModel.TextCounter said = AirConversationModel.textCounter(body, 0, true);
                if (said != null)
                {
                    over = said.shows == AirConversationModel.TextCounter.Shows.OVER;
                    text = over ? quantity(R.plurals.air_compose_chars_over_edit, said.n)
                                : quantity(R.plurals.air_compose_chars_left, said.n);
                }
            }
            else if (!body.isEmpty())
            {
                // The reply header travels in the first message and is not counted.
                final String outgoing = MessageReplyHelper.encode(ChatReplyPreviewController.peekPending(), body);
                final AirConversationModel.TextCounter said = AirConversationModel.textCounter(
                        outgoing, outgoing.length() - body.length(), false);
                if (said != null)
                {
                    text = (said.shows == AirConversationModel.TextCounter.Shows.LEFT)
                           ? quantity(R.plurals.air_compose_chars_left, said.n)
                           : quantity(R.plurals.air_compose_parts, said.n);
                }
            }
        }
        if (text == null)
        {
            if (counter.getVisibility() != View.GONE)
            {
                counter.setVisibility(View.GONE);
            }
        }
        else
        {
            setText(counter, text);
            counter.setTextColor(AirUi.color(activity, over ? R.color.kq_danger : R.color.kq_ink_3));
            if (counter.getVisibility() != View.VISIBLE)
            {
                counter.setVisibility(View.VISIBLE);
            }
        }
        giveCounterTheLine(over);
        updateHintRow();
    }

    /**
     * Over the limit the counter takes the line under the field: it is then the one thing to act on.
     * Beside the hint a long sentence was clipped, because a weighted hint makes LinearLayout measure
     * the counter as if the row were empty.
     */
    private void giveCounterTheLine(final boolean over)
    {
        hint.setVisibility(over && !notice.isShown() ? View.GONE : View.VISIBLE);
        if (over)
        {
            hintDot.setVisibility(View.GONE);
        }
        else if (shown != null)
        {
            bindComposeHint(shown);
        }
        fitCounter(counter, over);
    }

    /** The counter fills the line when it has it alone, and keeps to its words beside the hint. */
    static void fitCounter(final TextView counter, final boolean alone)
    {
        final LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) counter.getLayoutParams();
        final int width = alone ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        final float weight = alone ? 1f : 0f;
        if (params.width != width || params.weight != weight)
        {
            params.width = width;
            params.weight = weight;
            counter.setLayoutParams(params);
        }
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 4): the bar of the steps of a search holds the place of the field
     * (ChatSearchSession): the line under the field gives way while it is open, and comes back as the chat's state says
     * once it closes.
     */
    void searchHoldsTheField(final boolean holds)
    {
        if (searchHolds == holds)
        {
            return;
        }
        searchHolds = holds;
        updateHintRow();
    }

    private void updateHintRow()
    {
        final boolean hasHint = hint.getVisibility() == View.VISIBLE && hint.getText().length() > 0;
        final boolean hasCounter = counter.getVisibility() == View.VISIBLE;
        final int visibility = !searchHolds && (hasHint || hasCounter) ? View.VISIBLE : View.GONE;
        if (hintRow.getVisibility() != visibility)
        {
            hintRow.setVisibility(visibility);
        }
        final StringBuilder spoken = new StringBuilder();
        final SpokenJoin join = SpokenJoin.of(activity);
        if (hasHint)
        {
            appendSentence(spoken, hint.getText().toString(), join);
        }
        if (hasCounter)
        {
            appendSentence(spoken, counter.getText().toString(), join);
        }
        setDescription(hintRow, spoken.toString());
    }

    private void describeSendButton()
    {
        setDescription(micSend, activity.getString(ChatInputBarHelper.showsSend(field.getText())
                                                   ? R.string.air_compose_send : CircleButton.label(activity)));
    }

    /** Layout passes: the keyboard coming and going, and the reply or edit bar opening and closing. */
    private void onLayoutPass()
    {
        if (destroyed)
        {
            return;
        }
        final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        final boolean ime = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
        if (ime != keyboardUp)
        {
            keyboardUp = ime;
            // The words under the tray's heading step aside while the keyboard is up, as on iOS.
            if (!trayDeparting)
            {
                applyTrayExpanded(false);
            }
        }
        final boolean edit = ChatReplyPreviewController.isEditActive();
        final boolean reply = ChatReplyPreviewController.peekPending() != null;
        if (edit != editActive || reply != replyActive)
        {
            editActive = edit;
            replyActive = reply;
            updateCounter();
        }
    }

    // ---- the tray ----

    /**
     * Brings the tray in line with the messages. Returns true when it started to empty, which also
     * reloads the log.
     */
    private boolean bindTray(final Snapshot s, final boolean animate)
    {
        final List<TrayItem> items = s.tray;
        final List<Long> ids = new ArrayList<>(items.size());
        for (final TrayItem item : items)
        {
            ids.add(item.id);
        }
        if (animate && ids.isEmpty() && !trayIds.isEmpty() && s.reach.isLive() && tray.getVisibility() == View.VISIBLE
            && tray.isAttachedToWindow())
        {
            departTray();
            return true;
        }

        trayReasonFolded = trayReason(s, false);
        trayReasonOpen = trayReason(s, true);
        final Set<Long> before = new HashSet<>(trayIds);
        final boolean idsChanged = !ids.equals(trayIds);
        trayIds = ids;
        trayItemsById.clear();
        for (final TrayItem item : items)
        {
            trayItemsById.put(item.id, item);
        }
        updateEditInTransit();
        final boolean shownBefore = tray.getVisibility() == View.VISIBLE;
        final boolean showNow = !ids.isEmpty();
        final Runnable change = () -> {
            fillTrayRows(items, animate && shownBefore && trayExpanded, before);
            if (!showNow)
            {
                trayExpanded = false;
            }
            tray.setVisibility(showNow ? View.VISIBLE : View.GONE);
            applyTrayExpanded(false);
        };
        // The height moves when the tray comes or goes, or when its open list gains or loses a row.
        changeTray(change, animate && (shownBefore != showNow || (trayExpanded && idsChanged)));
        followRetry();
        return false;
    }

    /**
     * KHANDAQ (APP-13 a9, docs/SPOKEN.md section 4, the third way): a text whose Retry held a focus left the log for
     * the tray, the person away; the focus follows it here (AirRetryFocus) once the tray stands still, its height
     * and a row that rises into it moved: to the text's entry, or to the heading while the tray is folded.
     */
    private void followRetry()
    {
        final long id = AirRetryFocus.followed();
        if (id < 0L || !trayIds.contains(id))
        {
            return;
        }
        final Runnable give = () -> {
            final View row = trayRows.get(id);
            if (!destroyed)
            {
                AirRetryFocus.cameTo(id, trayExpanded && row != null ? row : trayHead);
            }
        };
        final ValueAnimator moving = trayHeight;
        if (moving == null)
        {
            OneShotPreDrawListener.add(tray, give);
            return;
        }
        // A change that cuts this one short binds the tray again, and asks again.
        moving.addListener(new AnimatorListenerAdapter()
        {
            private boolean cancelled = false;

            @Override
            public void onAnimationCancel(final Animator animation)
            {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(final Animator animation)
            {
                if (!cancelled)
                {
                    give.run();
                }
            }
        });
    }

    /**
     * Why the texts wait: "They go on their own once Amina comes online."; open, with what the push adds when the
     * person has one (the folded heading keeps to the one sentence, as the kit's).
     */
    private String trayReason(final Snapshot s, final boolean open)
    {
        if (saved || !s.exists)
        {
            return "";
        }
        return activity.getString(open && s.hasPush ? R.string.air_tray_wait_push_format
                                                     : R.string.air_tray_wait_format,
                                  AirConversationModel.shortName(s.name));
    }

    /** KHANDAQ (redesign v2, queue): at large text the tray stacks its heading and its entries. */
    private boolean trayStacked()
    {
        return activity.getResources().getConfiguration().fontScale >= TRAY_STACK_FONT_SCALE;
    }

    private void fillTrayRows(final List<TrayItem> items, final boolean riseNew, final Set<Long> before)
    {
        final Map<Long, View> kept = new HashMap<>();
        trayItems.removeAllViews();
        final float rise = activity.getResources().getDimension(R.dimen.air_reveal_rise);
        for (final TrayItem item : items)
        {
            View row = trayRows.get(item.id);
            if (row == null)
            {
                row = newTrayRow(item.id);
            }
            bindTrayRow(row, item);
            row.animate().cancel();
            row.setAlpha(1f);
            row.setTranslationY(0f);
            trayItems.addView(row);
            kept.put(item.id, row);
            if (riseNew && !before.contains(item.id) && !AirUi.reducedMotion())
            {
                // A text just sent while the person is away rises into the open tray, as into the log.
                row.setAlpha(0f);
                row.setTranslationY(rise);
                row.animate().alpha(1f).translationY(0f).setInterpolator(easeOut)
                   .setDuration(activity.getResources().getInteger(R.integer.kq_dur_state)).start();
            }
        }
        trayRows.clear();
        trayRows.putAll(kept);
    }

    private View newTrayRow(final long id)
    {
        final View row = LayoutInflater.from(activity).inflate(trayStacked() ? R.layout.air_tray_item_stacked
                                                                            : R.layout.air_tray_item, trayItems, false);
        row.findViewById(R.id.air_tray_item_picture).setClipToOutline(true);
        AirUi.markAsButton(row);
        row.setOnClickListener(v -> showTrayActions(id));
        // KHANDAQ (redesign v2, queue): the pencil of an entry that can be edited opens its edit at once.
        row.findViewById(R.id.air_tray_item_edit).setOnClickListener(v -> {
            final TrayItem current = trayItemsById.get(id);
            if (current != null && current.editable && !trayDeparting)
            {
                editTrayItem(current);
            }
        });
        return row;
    }

    private void bindTrayRow(final View row, final TrayItem item)
    {
        final TextView time = row.findViewById(R.id.air_tray_item_time);
        final TextView text = row.findViewById(R.id.air_tray_item_text);
        setText(time, AirUi.localDigits(activity, item.time));
        final int column = AirTranscript.timeColumnWidth(time);
        final ViewGroup.LayoutParams timeParams = time.getLayoutParams();
        if (timeParams.width != column)
        {
            timeParams.width = column;
            time.setLayoutParams(timeParams);
        }
        setText(text, item.text);
        bindTrayPicture(row.findViewById(R.id.air_tray_item_picture), item);
        // No clock on the row (the heading says it once); the status is still said, below.
        row.findViewById(R.id.air_tray_item_edit).setVisibility(item.editable ? View.VISIBLE : View.GONE);

        final StringBuilder spoken = new StringBuilder();
        final SpokenJoin join = SpokenJoin.of(activity);
        appendPart(spoken, (item.spoken != null) ? item.spoken : item.text, join);
        appendPart(spoken, item.time, join);
        appendPart(spoken, AirTranscript.statusWord(activity, AirConversationModel.EntryStatus.TRANSIT), join);
        appendSentence(spoken, activity.getString(R.string.air_tray_item_hint), join);
        setDescription(row, spoken.toString());

        // The same two actions without the dialog, as custom actions.
        final Object previous = row.getTag(R.id.air_tray_actions);
        if (previous instanceof int[])
        {
            for (final int actionId : (int[]) previous)
            {
                ViewCompat.removeAccessibilityAction(row, actionId);
            }
        }
        final List<Integer> added = new ArrayList<>(2);
        final long id = item.id;
        if (item.editable)
        {
            added.add(ViewCompat.addAccessibilityAction(row, activity.getString(R.string.air_tray_edit), (view, arguments) -> {
                final TrayItem current = trayItemsById.get(id);
                if (current != null && !trayDeparting)
                {
                    editTrayItem(current);
                }
                return true;
            }));
        }
        added.add(ViewCompat.addAccessibilityAction(row, activity.getString(R.string.air_tray_cancel), (view, arguments) -> {
            if (!trayDeparting)
            {
                cancelTrayItem(id);
            }
            return true;
        }));
        final int[] ids = new int[added.size()];
        for (int i = 0; i < ids.length; i++)
        {
            ids[i] = added.get(i);
        }
        row.setTag(R.id.air_tray_actions, ids);
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the picture of an entry of a photo or a video, as a
     * cell of an album draws it; gone for any other entry.
     */
    private void bindTrayPicture(final ImageView picture, final TrayItem item)
    {
        final Object shown = picture.getTag(R.id.air_tray_item_picture);
        if (item.picture == null)
        {
            if (shown != null)
            {
                GlideApp.with(activity).clear(picture);
                picture.setImageDrawable(null);
                picture.setTag(R.id.air_tray_item_picture, null);
            }
            picture.setVisibility(View.GONE);
            return;
        }
        picture.setVisibility(View.VISIBLE);
        if (Long.valueOf(item.picture.id).equals(shown))
        {
            return;
        }
        picture.setTag(R.id.air_tray_item_picture, item.picture.id);
        try
        {
            final MediaAlbumUi.Cell cell = MediaAlbumUi.Cell.drawnDirect(activity, item.picture);
            if (item.pictureIsVideo)
            {
                ChatMediaHelper.bindVideoPreviewSavedLater(activity, cell.path, cell.id, cell.exportPathLater(),
                                                           picture, durationMs -> {
                                                           }, false);
                return;
            }
            final Object model = cell.model();
            if (model == null)
            {
                picture.setImageDrawable(null);
                return;
            }
            GlideApp.with(activity).load(model).apply(new RequestOptions().centerCrop())
                    .diskCacheStrategy(DiskCacheStrategy.NONE).priority(Priority.LOW).into(picture);
        }
        catch (Exception e)
        {
            Log.i(TAG, "trayPicture:EE:" + e.getMessage());
        }
    }

    /** The heading, the words under it and the list follow the open state; the chevron turns over. */
    private void applyTrayExpanded(final boolean turnChevron)
    {
        final int count = trayIds.size();
        final String title = trayExpanded ? quantity(R.plurals.air_tray_head_format, count)
                                          : activity.getString(R.string.air_transit_format, count);
        setText(trayTitle, title);
        // KHANDAQ (redesign v2, queue): the heading as the kit's, folded and open: the clock, the count, the reason
        // (stepping aside while the keyboard is up), the chevron up to open, down to fold.
        final String reason = trayExpanded ? trayReasonOpen : trayReasonFolded;
        final boolean reasonShown = !keyboardUp && !reason.isEmpty();
        setText(trayDetail, reason);
        trayDetail.setVisibility(reasonShown ? View.VISIBLE : View.GONE);
        trayScroll.setVisibility(trayExpanded && count > 0 ? View.VISIBLE : View.GONE);
        final float rotation = trayExpanded ? 0f : 180f;
        trayChevron.animate().cancel();
        if (turnChevron && !AirUi.reducedMotion())
        {
            trayChevron.animate().rotation(rotation).setInterpolator(easeOut)
                       .setDuration(activity.getResources().getInteger(R.integer.kq_dur_state)).start();
        }
        else
        {
            trayChevron.setRotation(rotation);
        }
        setDescription(trayHead, reasonShown ? title + SpokenJoin.of(activity).sentences + reason : title);
        final String action = activity.getString(trayExpanded ? R.string.air_tray_collapse_hint
                                                              : R.string.air_tray_expand_hint);
        if (!action.equals(trayHeadAction))
        {
            trayHeadAction = action;
            ViewCompat.replaceAccessibilityAction(trayHead,
                    AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, action, null);
        }
    }

    private void setTrayExpanded(final boolean expanded, final boolean animate)
    {
        if (trayDeparting || expanded == trayExpanded || trayIds.isEmpty())
        {
            return;
        }
        trayExpanded = expanded;
        changeTray(() -> applyTrayExpanded(animate), animate);
    }

    /**
     * Runs {@code change} on the tray and moves its height from where it was to where the change leaves it,
     * over the layout duration; at once under reduced motion.
     */
    private void changeTray(final Runnable change, final boolean animate)
    {
        final boolean wasShown = tray.getVisibility() == View.VISIBLE;
        final int from = wasShown ? tray.getHeight() : 0;
        if (trayHeight != null)
        {
            final ValueAnimator running = trayHeight;
            trayHeight = null;
            running.cancel();
        }
        setTrayLayout(ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        change.run();
        final boolean shownNow = tray.getVisibility() == View.VISIBLE;
        if (!animate || AirUi.reducedMotion() || !tray.isAttachedToWindow() || conversation.getWidth() <= 0
            || (!wasShown && !shownNow))
        {
            return;
        }
        final int to = shownNow ? measureTray() : 0;
        if (to == from)
        {
            return;
        }
        tray.setVisibility(View.VISIBLE);
        final boolean grows = !wasShown;
        setTrayLayout(from, grows ? 0f : 1f);
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(activity.getResources().getInteger(R.integer.kq_dur_layout));
        animator.setInterpolator(easeOut);
        animator.addUpdateListener(a -> {
            final float f = (float) a.getAnimatedValue();
            final float margin = grows ? f : (shownNow ? 1f : 1f - f);
            setTrayLayout(Math.round(from + (to - from) * f), margin);
        });
        animator.addListener(new AnimatorListenerAdapter()
        {
            private boolean cancelled = false;

            @Override
            public void onAnimationCancel(final Animator animation)
            {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(final Animator animation)
            {
                if (trayHeight == animator)
                {
                    trayHeight = null;
                }
                if (cancelled || destroyed)
                {
                    return;
                }
                if (!shownNow)
                {
                    tray.setVisibility(View.GONE);
                }
                setTrayLayout(ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            }
        });
        trayHeight = animator;
        animator.start();
    }

    private void setTrayLayout(final int height, final float marginFraction)
    {
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) tray.getLayoutParams();
        final int margin = Math.round(trayBottomMargin * Math.max(0f, Math.min(1f, marginFraction)));
        if (params.height != height || params.bottomMargin != margin)
        {
            params.height = height;
            params.bottomMargin = margin;
            tray.setLayoutParams(params);
        }
    }

    private int measureTray()
    {
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) tray.getLayoutParams();
        final int width = Math.max(0, conversation.getWidth() - params.getMarginStart() - params.getMarginEnd());
        tray.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return tray.getMeasuredHeight();
    }

    /**
     * The person came online: the rows leave the tray one by one, 90 ms apart, fading up, and rise into the
     * log in the same order; then the tray folds. Under reduced motion they go together, without moving.
     */
    private void departTray()
    {
        final List<Long> leaving = new ArrayList<>(trayIds);
        trayDeparting = true;
        trayHead.setEnabled(false);
        trayIds = new ArrayList<>();
        updateEditInTransit();
        // KHANDAQ (01.12.2026, #102): only with the end of the log in view.
        for (final Long id : leaving)
        {
            if (MessageListFragment.is_at_bottom)
            {
                // KHANDAQ (16.12.2026): every row of the message, its caption and the items of an album too.
                final TrayItem item = trayItemsById.get(id);
                for (final long row : (item == null) ? new long[]{id} : item.rows)
                {
                    AirTranscript.markUnloaded(activity, row);
                }
            }
        }
        reloadLog();

        final Resources res = activity.getResources();
        final boolean reduce = AirUi.reducedMotion();
        final long step = reduce ? 0L : res.getInteger(R.integer.kq_dur_stagger);
        final long duration = AirUi.duration(activity, R.integer.kq_dur_state);
        final float rise = res.getDimension(R.dimen.air_reveal_rise);
        int index = 0;
        // A folded tray shows only its heading: it folds away at once, the log shows the texts rising.
        if (trayExpanded)
        {
            for (final Long id : leaving)
            {
                final View row = trayRows.get(id);
                if (row == null)
                {
                    continue;
                }
                row.animate().cancel();
                row.animate().alpha(0f).translationY(reduce ? 0f : -rise).setStartDelay(step * index)
                   .setDuration(duration).setInterpolator(easeOut).start();
                index++;
            }
        }
        MAIN.postDelayed(foldTray, index == 0 ? 0L : step * (index - 1) + duration);
        announce(R.string.air_tray_departed);
    }

    private void foldDepartedTray()
    {
        if (destroyed)
        {
            return;
        }
        changeTray(() -> tray.setVisibility(View.GONE), true);
        // A frame after the fold, so the next tray (the person may already be gone again) starts clean.
        MAIN.postDelayed(finishDepart, AirUi.duration(activity, R.integer.kq_dur_layout) + 16L);
    }

    private void finishDepart()
    {
        if (destroyed)
        {
            return;
        }
        trayDeparting = false;
        trayHead.setEnabled(true);
        trayExpanded = false;
        for (final View row : trayRows.values())
        {
            row.animate().cancel();
        }
        trayRows.clear();
        trayItemsById.clear();
        trayItems.removeAllViews();
        applyTrayExpanded(false);
        if (shown != null)
        {
            bindTray(shown, true);
        }
    }

    private void showTrayActions(final long id)
    {
        final TrayItem item = trayItemsById.get(id);
        if (item == null || trayDeparting)
        {
            return;
        }
        final List<CharSequence> labels = new ArrayList<>(2);
        final List<Runnable> actions = new ArrayList<>(2);
        if (item.editable)
        {
            labels.add(activity.getString(R.string.air_tray_edit));
            actions.add(() -> editTrayItem(item));
        }
        labels.add(AirUi.inDanger(activity, activity.getString(R.string.air_tray_cancel)));
        actions.add(() -> cancelTrayItem(id));
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(activity)
                .setItems(labels.toArray(new CharSequence[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton(R.string.cancel, null)
                .create();
        showDialog(dialog, false);
    }

    /**
     * KHANDAQ (redesign v2, registry C03 editPending, 19.12.2026): the edit of an entry is made in the field, as the
     * edit of a sent text is, under the plate of an edit in transit (the clock, "In transit" and its words, Cancel
     * sending under it), as iOS makes it (presentMessageEditor, updateEditInTransit); it was a dialog. Its row is read
     * by its id off the main thread first. Save is the field's (MessageListActivity.send_text_message): the rule is
     * asked again on the row as it is then, by its id (HelperMessageEdit.saveDirectEdit): a text that never left
     * changes where it waits, under the lock its queue sends under (UNSENT_LOCK), so it never leaves with its old words
     * in between and nothing goes twice; one that left and got its receipt meanwhile takes the edit packet; one that
     * left without it takes nothing, the field keeping the words (section 3.2).
     */
    private void editTrayItem(final TrayItem item)
    {
        final long id = item.id;
        worker().post(() -> {
            final Message m = readMessage(id);
            MAIN.post(() -> {
                if (destroyed)
                {
                    return;
                }
                if (m == null || !trayIds.contains(id)
                    || !HelperMessageEdit.menuOffersEdit(HelperMessageEdit.directEditWay(m, System.currentTimeMillis())))
                {
                    sayTrayProblem(R.string.air_tray_already_left);
                    return;
                }
                ChatReplyPreviewController.startEditDirectMessage(activity, m);
                ChatReplyPreviewController.setEditInTransit(true);
                updateCounter();
            });
        });
    }

    /**
     * KHANDAQ (redesign v2, registry C03 editPending): the plate of the open edit says In transit, with Cancel sending
     * under it, while the text edited still waits in the tray; once it left, the plate of an edit again, and Save takes
     * the way the rule gives it then (no second copy, no receipt made up), as on iOS.
     */
    private void updateEditInTransit()
    {
        final Message edited = ChatReplyPreviewController.peekEditDirect();
        if (edited != null)
        {
            ChatReplyPreviewController.setEditInTransit(trayIds.contains(edited.id));
            // Its limit is the way's: a new message's while it waits, the packet's once it left.
            updateCounter();
        }
    }

    /**
     * KHANDAQ (redesign v2, registry C03 editPending): Cancel sending under the plate: the edit ends first with nothing
     * of it saved, the draft back in the field, then the message is called off as the tray's Cancel sending calls it
     * off (cancelTrayItem), as on iOS (cancelSendingOfTheEdit).
     */
    private void cancelSendingOfTheEdit()
    {
        final Message edited = ChatReplyPreviewController.peekEditDirect();
        if (edited == null || !ChatReplyPreviewController.isEditInTransit() || trayDeparting)
        {
            return;
        }
        ChatReplyPreviewController.clear();
        cancelTrayItem(edited.id);
    }

    /** What Cancel of an entry of the tray takes (trayCancelOf). */
    static final class TrayCancel
    {
        /** Our files to the person that still wait: called off, they stay in the log as "Not sent". */
        final List<Message> files = new ArrayList<>();
        /** Our texts the person has not got: deleted, and taken back if a copy ever went out. */
        final List<Message> texts = new ArrayList<>();
        /** Why nothing is taken, or 0: a text of the message has reached the person already. */
        int problem;
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): what Cancel takes of an entry whose message is kept in
     * {@code rows}, as they read now (the rows of {@link TrayItem#rows}: every file of an album by its tag or of a
     * picture, and its caption by its msgV3): the whole message, as it went, never a part of it. Of ours to the person
     * {@code key} only; a row gone meanwhile (null), a file the person has taken or that was called off, stay as they
     * are. Nothing is taken when a text of it has reached the person already.
     */
    static TrayCancel trayCancelOf(final String key, final List<Message> rows)
    {
        final TrayCancel cancel = new TrayCancel();
        for (final Message m : rows)
        {
            if ((m == null) || (m.direction != 1) || TextUtils.isEmpty(key) || !key.equals(m.tox_friendpubkey))
            {
                continue;
            }
            if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                if (AirRepository.isWaitingDirectFile(m))
                {
                    cancel.files.add(m);
                }
            }
            else if (m.read)
            {
                cancel.problem = R.string.air_tray_already_left;
            }
            else
            {
                cancel.texts.add(m);
            }
        }
        if (cancel.problem != 0)
        {
            cancel.files.clear();
            cancel.texts.clear();
        }
        return cancel;
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): Cancel takes the whole message, as it went, never a
     * part of it (trayCancelOf): its texts are deleted, its files are called off and stay in the log as "Not sent".
     */
    private void cancelTrayItem(final long id)
    {
        final TrayItem item = trayItemsById.get(id);
        final long[] rows = (item == null) ? new long[]{id} : item.rows;
        final String key = publicKey;
        worker().post(() -> {
            final List<Message> removed = new ArrayList<>();
            final List<Message> files = new ArrayList<>();
            int problem = 0;
            try
            {
                synchronized (UNSENT_LOCK)
                {
                    final List<Message> current = new ArrayList<>(rows.length);
                    for (final long row : rows)
                    {
                        current.add(readMessage(row));
                    }
                    final TrayCancel cancel = trayCancelOf(key, current);
                    problem = cancel.problem;
                    files.addAll(cancel.files);
                    for (final Message m : cancel.texts)
                    {
                        // Gone here, and taken back from the person's device if a copy ever went out. KHANDAQ (task 57):
                        // also a text that never left, by the id it waited under: a row its preview put in the
                        // person's chat goes with it.
                        HelperMessageDelete.sendOwnFriendDelete(m);
                        // KHANDAQ (inbox #10, 27.11): a reply to it says it was deleted.
                        HelperReply.rememberDeletedReplyTarget(m);
                        TrifaToxService.orma.deleteFromMessage().idEq(m.id).execute();
                        // Task 19 B: its marks go with it.
                        ChatBadgeBook.friendMessageGone(m.tox_friendpubkey, m.id);
                        removed.add(m);
                    }
                }
                // A file never left: its transfer is called off, as the Cancel of its entry in the log does.
                for (final Message file : files)
                {
                    HelperFiletransfer.cancel_outgoing_filetransfer(file);
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "trayCancel:EE:" + e.getMessage());
            }
            AirRepository.requestRefresh();
            if (!removed.isEmpty())
            {
                try
                {
                    HelperFriend.update_single_friend_in_friendlist_view(
                            HelperFriend.main_get_friend(removed.get(0).tox_friendpubkey));
                }
                catch (Exception ignored)
                {
                }
            }
            final int message = problem;
            MAIN.post(() -> {
                // The person may have come online meanwhile and the texts stood in the log already.
                final MessageListFragment fragment = fragment();
                if (fragment != null && fragment.adapter != null)
                {
                    for (final Message gone : removed)
                    {
                        fragment.adapter.remove_item(gone);
                    }
                }
                // KHANDAQ (redesign v2, registry C03 editPending): an edit of one called off from its entry ends, the
                // field keeping its words (as an edit of a message that went at its end, task 31).
                for (final Message gone : removed)
                {
                    ChatReplyPreviewController.messageGone(false, gone.id);
                }
                if (message != 0)
                {
                    sayTrayProblem(message);
                }
            });
        });
    }

    private static Message readMessage(final long id)
    {
        if (TrifaToxService.orma == null)
        {
            return null;
        }
        final List<Message> rows = TrifaToxService.orma.selectFromMessage().idEq(id).toList();
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    // ---- statics for the activity and the transcript ----

    /**
     * Stores a text as unsent (message id -1) without touching toxcore, for the service loop to send once
     * our own node and the person are online. Returns the row id, or -1 when nothing could be stored.
     * KHANDAQ (QA live, F13): the caller gives the sent time, so the parts of a long text wait, and
     * leave, in their order.
     */
    static long queueUnsentText(final String friendPublicKey, final String text, final long sentTimestamp)
    {
        return queueUnsentText(friendPublicKey, text, sentTimestamp, true);
    }

    /**
     * As above. KHANDAQ (0.2.56): showInList false for a text of a chat that may not be the one on screen (a
     * caption that goes once its files are queued): its row then joins no list now, and its own chat reads it.
     */
    static long queueUnsentText(final String friendPublicKey, final String text, final long sentTimestamp,
                                final boolean showInList)
    {
        return queueUnsentText(friendPublicKey, text, sentTimestamp, showInList, null);
    }

    /**
     * As above. KHANDAQ (owner task 4): {@code captionId}, an album caption's tag, is the row's msgV3 id while it
     * waits and when it goes (TrifaToxService passes it again); such a caption wakes nobody, item 0 of its album did.
     */
    static long queueUnsentText(final String friendPublicKey, final String text, final long sentTimestamp,
                                final boolean showInList, final String captionId)
    {
        if (TrifaToxService.orma == null || TextUtils.isEmpty(friendPublicKey) || TextUtils.isEmpty(text))
        {
            return -1L;
        }
        final Message m = new Message();
        m.tox_friendpubkey = friendPublicKey;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.rcvd_timestamp = 0L;
        m.is_new = false;
        m.sent_timestamp = sentTimestamp;
        m.read = false;
        m.text = text;
        m.msg_version = 0;
        m.resend_count = 0;
        m.sent_push = (captionId != null) ? TrifaToxService.PUSH_WAKE_MAX_ATTEMPTS : 0;
        m.msg_idv3_hash = (captionId != null) ? captionId : "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        m.message_id = -1L;
        final long rowId = HelperMessage.insert_into_message_db(m, showInList);
        m.id = rowId;
        // KHANDAQ (NOT-03, docs/WAKE.md W1): the text waits: a check soon, which wakes them when the plan says so.
        WakeService.get().poke();
        return rowId;
    }

    /**
     * "Retry" on a text the delivery watchdog gave up on. With the person online it goes again now; with
     * them away it returns to the tray with a fresh resend budget and leaves with the rest when they come
     * online. The row is read again first: it may have been delivered meanwhile.
     */
    static void retryEntry(final Context context, final Message entry)
    {
        if (context == null || entry == null || entry.id <= 0L)
        {
            return;
        }
        final Context app = context.getApplicationContext();
        final long id = entry.id;
        worker().post(() -> {
            try
            {
                final Message m = readMessage(id);
                if (m == null)
                {
                    return;
                }
                if (!MessageDeliveryRetryHelper.isDirectFailed(m))
                {
                    HelperMessage.update_single_message(m, true);
                    return;
                }
                final long friendNumber = HelperFriend.tox_friend_by_public_key__wrapper(m.tox_friendpubkey);
                if (friendNumber >= 0 && HelperFriend.is_friend_online_real(friendNumber) != 0)
                {
                    MessageDeliveryRetryHelper.retryDirectMessage(app, m);
                    return;
                }
                TrifaToxService.orma.updateMessage().idEq(id).send_retries(0).resend_count(1).execute();
                m.send_retries = 0;
                m.resend_count = 1;
                if (m.message_id < -1L)
                {
                    // KHANDAQ (fix/android-refused-resend, 20.12.2026): toxcore refused its last send (its number the
                    // error), and that mark goes too: 0 is no number toxcore gives, nor the -1 of a text that waits for
                    // its first send (resend_unsent_text_messages sends that anew, under a new hash). Its hash stays:
                    // the pass of the person's return sends it again under it (MessageDeliveryWatchdog).
                    TrifaToxService.orma.updateMessage().idEq(id).message_idLt(-1L).message_id(0L).execute();
                    m.message_id = 0L;
                }
                if (!HelperFriend.is_self_tox_connected_to_dht())
                {
                    TrifaToxService.requestManualReconnect();
                }
                HelperMessage.update_single_message(m, true);
                AirRepository.requestRefresh();
            }
            catch (Exception e)
            {
                Log.i(TAG, "retryEntry:EE:" + e.getMessage());
            }
        });
    }

    /**
     * KHANDAQ (task 42, compact composer, 22.12.2026): the microphone of the composer stands bare in its 48dp target,
     * as the paperclip does: no plate at rest, the round press and the focus ring of the composer's buttons. Before
     * task 42 it stood on the round 48 of the action colour, as Send did.
     */
    static final int MIC_PLATE = R.drawable.air_bg_composer_button;

    /**
     * KHANDAQ (task 42, compact composer, 22.12.2026): Send in the composer and the microphone of the recording bar
     * stand on the round plate of the action colour (kit `accent`, air_bg_accent_round), 36 across (size `control`)
     * in the 48dp target.
     */
    static final int SEND_PLATE = R.drawable.air_bg_composer_send;

    /**
     * The send button's glyph, in the colour on the action plate (SEND_PLATE) it stands on, the size of the
     * microphone it replaces, in the middle of the button. KHANDAQ (redesign v2, C04): the kit's paper plane of
     * Android (send-horizontal; was the arrow up), pointing the way the words run: mirrored right to left, as the
     * preview's Send.
     */
    static Drawable sendIcon(final Context context)
    {
        final Drawable arrow = Objects.requireNonNull(
                ContextCompat.getDrawable(context, R.drawable.kq_ic_send_horizontal)).mutate();
        final LayerDrawable layers = new LayerDrawable(new Drawable[]{arrow});
        layers.setAutoMirrored(true);
        // KHANDAQ (0.2.60): the arrow drew in its own black, a black square on the ink plate. In send mode
        // ChatInputBarHelper clears the button's image tint (setImageTintList(null)); the ImageView mutates the
        // drawable and hands the cleared tint to every layer, so a tint on the arrow went. A colour filter outlives
        // a cleared tint, but not the first mutate() of a LayerDrawable: that makes the layers again from their
        // constant states, and a colour filter is not part of one. Mutated here first, the layers stay the ones the
        // filter is set on (AirSendIconTest).
        layers.mutate();
        layers.getDrawable(0).setColorFilter(new PorterDuffColorFilter(AirUi.color(context, R.color.kq_on_accent),
                                                                       PorterDuff.Mode.SRC_IN));
        return layers;
    }

    /** The microphone; its tint comes from the button (R.id.air_mic_tint). */
    static Drawable micIcon(final Context context)
    {
        return Objects.requireNonNull(ContextCompat.getDrawable(context, R.drawable.kq_ic_mic)).mutate();
    }

    /**
     * KHANDAQ (redesign v2, C04): the glyph of the emoji button inside the field, the kit's smile, or the keyboard
     * while the emoji panel stands in the keyboard's place; its colour comes from the button's tint.
     */
    static Drawable emojiGlyph(final Context context, final boolean panelOpen)
    {
        return Objects.requireNonNull(ContextCompat.getDrawable(
                context, panelOpen ? R.drawable.kq_ic_keyboard : R.drawable.kq_ic_smile)).mutate();
    }

    // ---- the look of the parts the activity binds ----

    /** The bars and the ground of a conversation: the surface, with dark icons in the light theme. */
    @SuppressWarnings("deprecation")
    static void styleWindow(final Activity activity, final View root)
    {
        final int surface = AirUi.color(activity, R.color.kq_surface);
        final boolean night = HelperGeneric.is_nightmode_active(activity);
        final Window window = activity.getWindow();
        window.setStatusBarColor(surface);
        window.setNavigationBarColor(surface);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(!night);
        bars.setAppearanceLightNavigationBars(!night);
        root.setBackgroundColor(surface);
        // KHANDAQ (task 56, level 4): on a person's bars the status bar takes the bar of the header under it, its icons
        // the bar's side whatever the mode; the navigation bar stays on the surface, under the composer.
        final int[] custom = KqPalette.barsOf(activity);
        if (custom != null)
        {
            final int bar = custom[KqDerive.barIndex(AirBars.BAR)];
            window.setStatusBarColor(bar);
            bars.setAppearanceLightStatusBars(AirBars.light(bar));
            barGrounds(activity, bar, surface);
        }
    }

    /**
     * KHANDAQ (task 56, level 4): the grounds behind a conversation on a person's bars, whichever root styleWindow was
     * given (the window's content as the conversation starts, the layout as a group's call screen goes). Edge to edge
     * the content paints the two strips (AirBarStrips), as a page's frame does. The layout is the bar from its top
     * down to the bottom of the header (AirBars.TopBand): the head of a choice stands over the header from the top and
     * is lower than it, and the header hides under it.
     */
    static void barGrounds(final Activity activity, @ColorInt final int bar, @ColorInt final int surface)
    {
        final View content = activity.findViewById(android.R.id.content);
        if (content != null)
        {
            content.setBackground(new AirBarStrips(content, bar, surface));
        }
        final View header = activity.findViewById(R.id.toolbar);
        if (header != null && header.getParent() instanceof View)
        {
            final View screen = (View) header.getParent();
            screen.setBackground(new AirBars.TopBand(header, screen, bar, surface));
        }
    }

    /**
     * KHANDAQ (task 56, PARITY APP-15, Android level 4, design/DESIGN.md "Colours of the whole app"): the header of a
     * conversation, a person's or a group's, on a person's bars: its ground the bar and the hairline under it
     * {@code bar-line}, the name in the bar's ink and {@code line}, the counts of a group, in its second ink; the tap
     * on the name on the plate of the bar, the way back and the menu in its ink, as the chat bar's theme draws them in
     * ink, the {@code buttons} in its second ink. Nothing without bars.
     */
    static void barsOnHeader(final Context context, final Toolbar toolbar, @Nullable final View rule,
                             final TextView name, @Nullable final TextView line, final View tap,
                             final ImageView... buttons)
    {
        if (KqPalette.barsOf(context) == null)
        {
            return;
        }
        AirBars.ground(toolbar, context, AirBars.BAR);
        AirBars.ground(rule, context, AirBars.LINE);
        AirBars.text(name, context, AirBars.INK);
        AirBars.text(line, context, AirBars.INK_2);
        AirBars.plate(tap, context);
        for (final ImageView button : buttons)
        {
            AirBars.iconButton(button, context, AirBars.INK_2);
        }
        AirScreenKit.barsOnButtons(toolbar, AirBars.INK);
    }

    /** The header in the design's colours; MessageListActivity.apply_chat_header calls it. */
    void styleHeader()
    {
        final int ink = AirUi.color(activity, R.color.kq_ink);
        toolbar.setBackgroundColor(AirUi.color(activity, R.color.kq_surface));
        final Drawable navigation = toolbar.getNavigationIcon();
        if (navigation != null)
        {
            DrawableCompat.setTint(navigation.mutate(), ink);
        }
        final Drawable overflow = toolbar.getOverflowIcon();
        if (overflow != null)
        {
            DrawableCompat.setTint(overflow.mutate(), ink);
        }
        final ActionBar bar = activity.getSupportActionBar();
        if (bar != null)
        {
            bar.setDisplayShowTitleEnabled(false);
        }
        name.setTextColor(ink);
        profileTap.setBackgroundResource(R.drawable.air_bg_icon_button);
        final ColorStateList iconTint = ContextCompat.getColorStateList(activity, R.color.air_icon_button_tint);
        phone.setImageResource(R.drawable.kq_ic_phone);
        ImageViewCompat.setImageTintList(phone, iconTint);
        video.setImageResource(R.drawable.kq_ic_video);
        ImageViewCompat.setImageTintList(video, iconTint);
        // KHANDAQ (task 56, level 4): on a person's bars; the line under the name takes its colour as it is bound, and
        // the timer of auto-delete stands on a disc of the bar.
        barsOnHeader(activity, toolbar, activity.findViewById(R.id.air_chat_rule), name, null, profileTap, phone,
                     video);
        AirBars.disc(autoDeleteMark, activity);
    }

    /**
     * KHANDAQ (task 42, compact composer): the tint of the composer's bare glyphs, the paperclip's as its layout gives
     * it (ink-2 at rest, ink while pressed); the microphone takes it between the turns of Send (R.id.air_mic_tint).
     */
    static ColorStateList bareTint(final Activity activity)
    {
        final View clip = activity.findViewById(R.id.ml_button_01);
        return clip instanceof ImageView ? ImageViewCompat.getImageTintList((ImageView) clip) : null;
    }

    /** The composer of a conversation, one person's or a group's, over what the activity bound. */
    static void styleComposer(final Activity activity, final View composer, final TextView field, final View micSend)
    {
        composer.setBackgroundResource(R.drawable.air_bg_composer);
        field.setTextColor(AirUi.color(activity, R.color.kq_ink));
        field.setHintTextColor(AirUi.color(activity, R.color.kq_ink_3));
        // KHANDAQ (task 16, stage 4): the composer is a use of the message size, so what you type looks like what
        // you send; its emoji take the line of its new size.
        AirTranscript.useFace(field, KqType.REGULAR);
        AirTranscript.useSize(field, R.dimen.kq_text_body, R.dimen.kq_line_body);
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): a removed emoji typed with the system keyboard or pasted does not
        // enter the field, so Khandaq never sends one.
        final android.text.InputFilter[] filters = field.getFilters();
        final android.text.InputFilter[] withRules = java.util.Arrays.copyOf(filters, filters.length + 1);
        withRules[filters.length] = new KhandaqEmojiShown.FieldFilter();
        field.setFilters(withRules);
        if (field instanceof com.vanniktech.emoji.EmojiEditText)
        {
            final Paint.FontMetrics metrics = field.getPaint().getFontMetrics();
            ((com.vanniktech.emoji.EmojiEditText) field).setEmojiSize(Math.round(metrics.descent - metrics.ascent));
        }
        // KHANDAQ (task 42): the microphone bare in the paperclip's tint, Send on the plate of the action colour, as
        // the button stands now; ChatInputBarHelper changes both with the glyph from then on.
        if (micSend instanceof ImageButton)
        {
            ChatInputBarHelper.applyLook((ImageButton) micSend);
        }
        final View emoji = activity.findViewById(R.id.insert_emoji);
        if (emoji != null)
        {
            emoji.setContentDescription(activity.getString(R.string.emoji));
        }
        // KHANDAQ (redesign v2, C04): the composer's glyphs are the kit's 22 (icon-composer), centred in their 48.
        final Resources res = activity.getResources();
        final int inset = (res.getDimensionPixelSize(R.dimen.kq_size_target_android)
                           - res.getDimensionPixelSize(R.dimen.kq_size_icon_composer)) / 2;
        for (final View button : new View[]{activity.findViewById(R.id.ml_button_01), emoji, micSend})
        {
            if (button instanceof ImageView)
            {
                ((ImageView) button).setScaleType(ImageView.ScaleType.FIT_CENTER);
                button.setPaddingRelative(inset, inset, inset, inset);
            }
        }
    }

    /**
     * KHANDAQ (redesign v2, C03 reply and edit): the kit's quote over the field (chat_reply_preview_bar.xml): the glyph
     * of what the field does and the stripe in the action colour, the name in it and the words in the second ink, the X
     * a round 48. Its colours read in the palette in force; ChatReplyPreviewController keeps the bar's and the words'.
     */
    static void styleReplyBar(final Activity activity)
    {
        final View bar = activity.findViewById(R.id.chat_reply_preview_bar);
        if (bar == null)
        {
            return;
        }
        final int accent = AirUi.color(activity, R.color.kq_accent);
        final View stripe = activity.findViewById(R.id.chat_reply_accent_bar);
        if (stripe != null)
        {
            stripe.setBackgroundColor(accent);
        }
        final ImageView glyph = activity.findViewById(R.id.chat_reply_glyph);
        if (glyph != null)
        {
            ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(accent));
        }
        final TextView header = activity.findViewById(R.id.chat_reply_header);
        if (header != null)
        {
            header.setTextColor(accent);
        }
        final TextView preview = activity.findViewById(R.id.chat_reply_preview_text);
        if (preview != null)
        {
            preview.setTextColor(AirUi.color(activity, R.color.kq_ink_2));
        }
        final ImageButton close = activity.findViewById(R.id.chat_reply_cancel);
        if (close != null)
        {
            ImageViewCompat.setImageTintList(close, ContextCompat.getColorStateList(activity,
                                                                                  R.color.air_icon_button_tint));
        }
    }

    /**
     * The recording bar: a still red dot, the time in ink, "Cancel" in the second ink, the microphone on the action
     * plate as the composer's Send.
     */
    static void styleVoiceBar(final Activity activity, final ChatVoiceRecordingUiHelper helper)
    {
        if (helper != null)
        {
            helper.airStyle = true;
        }
        final View bar = activity.findViewById(R.id.voice_recording_bar);
        if (bar == null)
        {
            return;
        }
        bar.setBackgroundColor(AirUi.color(activity, R.color.kq_surface));
        final View emoji = activity.findViewById(R.id.voice_recording_emoji);
        if (emoji != null)
        {
            emoji.setVisibility(View.GONE);
        }
        final View dot = activity.findViewById(R.id.voice_recording_dot);
        if (dot != null)
        {
            dot.setBackgroundResource(R.drawable.air_bg_dot);
            ViewCompat.setBackgroundTintList(dot, ColorStateList.valueOf(AirUi.color(activity, R.color.kq_danger)));
            final ViewGroup.LayoutParams params = dot.getLayoutParams();
            final int side = activity.getResources().getDimensionPixelSize(R.dimen.kq_size_dot);
            params.width = side;
            params.height = side;
            dot.setLayoutParams(params);
        }
        final TextView timer = activity.findViewById(R.id.voice_recording_timer);
        if (timer != null)
        {
            // KHANDAQ (redesign v2, C04): the kit's record: the timer in the action colour, as the wave beside it.
            TextViewCompat.setTextAppearance(timer, R.style.TextAppearance_KQ_Body);
            timer.setFontFeatureSettings("tnum");
            timer.setTextColor(AirUi.color(activity, R.color.kq_accent));
        }
        final TextView cancel = activity.findViewById(R.id.voice_recording_cancel);
        if (cancel != null)
        {
            TextViewCompat.setTextAppearance(cancel, R.style.TextAppearance_KQ_Label);
            cancel.setTextColor(AirUi.color(activity, R.color.kq_ink_2));
            cancel.setBackgroundResource(R.drawable.air_bg_icon_button);
            // The kit's chevrons toward the start edge, where the slide that cancels goes (mirrored right to left).
            barGlyphs(cancel, R.drawable.kq_ic_chevrons_left, 0);
        }
        final TextView lock = activity.findViewById(R.id.voice_recording_lock);
        if (lock != null)
        {
            // KHANDAQ (redesign v2, C04): the kit's Lock: the chevron up the slide that locks goes, and the lock.
            TextViewCompat.setTextAppearance(lock, R.style.TextAppearance_KQ_Label);
            lock.setTextColor(AirUi.color(activity, R.color.kq_ink_2));
            lock.setBackgroundResource(R.drawable.air_bg_icon_button);
            barGlyphs(lock, R.drawable.kq_ic_chevron_up, R.drawable.kq_ic_lock_keyhole);
        }
        final ImageButton send = activity.findViewById(R.id.voice_recording_send);
        if (send != null)
        {
            // The round plate of the action colour, 36 in the 48 target of the button it stands over (SEND_PLATE), as
            // the composer's Send (task 42; the round 48 before it).
            final Resources res = activity.getResources();
            final int target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
            send.setBackgroundResource(SEND_PLATE);
            send.setImageResource(R.drawable.kq_ic_mic);
            send.setScaleType(ImageView.ScaleType.CENTER);
            send.setPadding(0, 0, 0, 0);
            ImageViewCompat.setImageTintList(send, AirGlyphButton.words(activity, R.color.kq_on_accent));
            final ViewGroup.LayoutParams params = send.getLayoutParams();
            params.width = target;
            params.height = target;
            send.setLayoutParams(params);
            if (send.getParent() instanceof View)
            {
                ((View) send.getParent()).setBackground(null);
            }
        }
    }

    /**
     * KHANDAQ (redesign v2, C04): the small glyphs of the recording bar's words, {@code start} before them and
     * {@code end} after them (0 for none), in their ink, 4 apart; mirrored in a right-to-left interface.
     */
    private static void barGlyphs(final TextView words, @DrawableRes final int start, @DrawableRes final int end)
    {
        final Context context = words.getContext();
        final Resources res = context.getResources();
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        final Drawable[] glyphs = new Drawable[2];
        final int[] ids = {start, end};
        for (int i = 0; i < ids.length; i++)
        {
            final Drawable glyph = (ids[i] == 0) ? null : AppCompatResources.getDrawable(context, ids[i]);
            if (glyph != null)
            {
                final Drawable tinted = DrawableCompat.wrap(glyph.mutate());
                DrawableCompat.setTint(tinted, words.getCurrentTextColor());
                tinted.setAutoMirrored(true);
                tinted.setBounds(0, 0, size, size);
                glyphs[i] = tinted;
            }
        }
        TextViewCompat.setCompoundDrawablesRelative(words, glyphs[0], null, glyphs[1], null);
        words.setCompoundDrawablePadding(res.getDimensionPixelSize(R.dimen.kq_space_4));
    }

    // ---- the dossier ----

    private AirDossier.Content dossierContent(final Snapshot s)
    {
        final String shortName = AirConversationModel.shortName(s.name);
        // KHANDAQ (UX-1, NET-01): as the header, the dossier shows no link while our own node is not online
        // (head-and-field, "Our own node is off or connecting").
        final AirModel.NetworkState own = AirNetworkActivity.stateNow();
        dossierNodeOnline = AirConversationModel.nodeOnline(own);
        final AirModel.Reach reach = s.reach.known(own);
        final AirConversationModel.LinkState link = AirConversationModel.LinkState.of(reach);
        final String linkText;
        switch (link)
        {
            case DIRECT:
                linkText = activity.getString(R.string.air_dossier_link_direct);
                break;
            case RELAY:
                linkText = activity.getString(R.string.air_dossier_link_relay);
                break;
            case NONE:
            default:
                linkText = activity.getString(R.string.air_dossier_link_none);
                break;
        }
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): the approximate words, none while our own node is not
        // online.
        final AirPresence.Word word = reach.word();
        final String approximately = !reach.approximate ? null : word == null ? "" : activity.getString(word.text);
        final StringBuilder statusLines = new StringBuilder(s.ownName);
        if (!s.status.isEmpty())
        {
            if (statusLines.length() > 0)
            {
                statusLines.append('\n');
            }
            statusLines.append(s.status);
        }
        final String notifications = s.hasPush ? activity.getString(R.string.air_dossier_push_on_format, NameRules.isolate(shortName))
                                               : activity.getString(R.string.air_dossier_push_off);
        final String verification = s.verifiedMs > 0L
                                    ? activity.getString(R.string.air_dossier_verified_format, dayText(s.verifiedMs))
                                    : activity.getString(R.string.air_dossier_not_verified);
        // KHANDAQ (29.11.2026): "Copy ID" once their whole ID is known, else "Copy key" with the line beside it
        // (DESIGN-contact-ids.md §2). The key above and the QR code stay on the key.
        final ContactIds.Copy copy = ContactIds.copyFor(publicKey, s.address);
        showDossierAutoDelete();
        return new AirDossier.Content(s.name, statusLines.toString(), AirModel.Tone.index(publicKey), s.photo, link,
                                      approximately, linkText, notifications, s.mutedUntil, s.chatSound, verification,
                                      s.verifiedMs > 0L, publicKey,
                                      activity.getString(copy.label()), !copy.wholeId,
                                      AirWallpapers.dossierValue(activity, ProfileAppearance.chatBackground(publicKey)));
    }

    /** The month in words, as the day marks write it: "11 November 2026" reads the same everywhere. */
    private String dayText(final long ms)
    {
        final Locale locale = AirUi.locale(activity);
        return new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMMy"), locale).format(new Date(ms));
    }

    @Override
    public void onDossierCloseRequested()
    {
        closeDossier(true);
    }

    /**
     * KHANDAQ (sounds v2, 30.11): the row Notifications opens Mute notifications (docs/SOUNDS.md, rule 11), with the
     * mute the dossier shows; the choice lands through ChatMuteStore, which refreshes the screens.
     */
    @Override
    public void onDossierNotifications(final View anchor)
    {
        final Snapshot s = shown;
        ChatMuteMenu.show(activity, anchor, new ChatMuteMenu.Chat(ChatMuteStore.Kind.CONTACT, publicKey,
                                                                  (s == null) ? 0L : s.mutedUntil,
                                                                  (s == null) ? ChatSound.DEFAULT : s.chatSound), () -> {
            final FriendListFragment list = MainActivity.friend_list_fragment;
            if (list != null)
            {
                list.add_all_friends_clear(0);
            }
        });
    }

    /**
     * KHANDAQ (task 31): the row Auto-delete messages shows the chat's timer, and under it, while the person has not
     * sent our change back, that it waits for them or that their app does not support it (section 11, rule 3; the
     * audit of MSG-34, 2e); `waiting` is shown again as `unsupported` once its minute is over.
     */
    private void showDossierAutoDelete()
    {
        MAIN.removeCallbacks(autoDeleteNoticeDue);
        if (dossier != null && publicKey != null)
        {
            final AutoDeleteBook.Held held = AutoDeleteFriend.held(publicKey);
            final long now = System.currentTimeMillis();
            dossier.showAutoDelete(AutoDeleteWords.name(activity, held.timer.period), autoDeleteNotice(held, now));
            // While the panel is in sight: a paused one binds the dossier again as it comes back.
            if (resumed && held.sentAtMs > 0
                && AutoDeleteFriend.unconfirmed(held, now) == AutoDeleteFriend.WAITING)
            {
                MAIN.postDelayed(autoDeleteNoticeDue,
                                 Math.max(0L, held.sentAtMs + AutoDelete.UNCONFIRMED_AFTER_MS - now) + 1000L);
            }
        }
        if (shown != null)
        {
            // The header's timer follows the row (section 9 rule 3).
            bindHeader(shown);
        }
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md sections 9 and 11): the choices of the chat's timer, with the notes: it
     * applies to both, older apps keep the messages, and while the person has not sent our change back, that it waits
     * for them or that their app does not support it. A pick goes as a change (AutoDeleteFriend.change).
     */
    @Override
    public void onDossierAutoDelete()
    {
        final String key = publicKey;
        if (key == null)
        {
            return;
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the choices never open on a timer that did not read, nor does a pick
        // go over one.
        final AutoDeleteBook.Held held;
        try
        {
            held = AutoDeleteFriend.heldOrFail(key);
        }
        catch (AutoDeleteBook.NotRead e)
        {
            toast(R.string.add_friend_failed_not_ready);
            return;
        }
        final StringBuilder notes = new StringBuilder(activity.getString(R.string.air_autodelete_note_person));
        notes.append('\n').append(activity.getString(R.string.air_autodelete_note_old));
        final String notice = autoDeleteNotice(held, System.currentTimeMillis());
        if (notice != null)
        {
            notes.append('\n').append(notice);
        }
        AutoDeleteWords.choose(activity, activity.getString(R.string.air_autodelete_title), notes, held.timer.period,
                               period -> new Thread(() -> {
                                   try
                                   {
                                       AutoDeleteFriend.change(key, period, false);
                                   }
                                   catch (AutoDeleteBook.NotRead e)
                                   {
                                       activity.runOnUiThread(() -> toast(R.string.add_friend_failed_not_ready));
                                   }
                                   activity.runOnUiThread(this::showDossierAutoDelete);
                               }, "kq-autodelete-set").start());
    }

    /**
     * KHANDAQ (task 31, section 11 rule 3): our change taken, sent back or waiting again (AutoDeleteFriend.Watcher, on
     * the thread that changed it): the row says it at once.
     */
    private void autoDeleteHeldChanged(final String key)
    {
        if (key != null && key.equalsIgnoreCase(publicKey))
        {
            MAIN.post(autoDeleteNoticeDue);
        }
    }

    /** KHANDAQ (task 31, section 11 rule 3): `waiting` or `unsupported` with the person's name; null once confirmed. */
    @Nullable
    private String autoDeleteNotice(final AutoDeleteBook.Held held, final long now)
    {
        final Snapshot s = shown;
        final String name = NameRules.isolate(AirConversationModel.shortName(s == null ? "" : s.name));
        switch (AutoDeleteFriend.unconfirmed(held, now))
        {
            case AutoDeleteFriend.WAITING:
                return activity.getString(R.string.air_autodelete_waiting, name);
            case AutoDeleteFriend.UNSUPPORTED:
                return activity.getString(R.string.air_autodelete_unsupported, name);
            default:
                return null;
        }
    }

    @Override
    public void onDossierVerify()
    {
        if (publicKey == null)
        {
            return;
        }
        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(dialogText(AirUi.localDigits(activity, activity.getString(R.string.air_verify_message)),
                                   R.style.TextAppearance_KQ_Body, R.color.kq_ink_2));
        final TextView key = dialogText(AirConversationModel.keyLines(publicKey, 4), R.style.TextAppearance_KQ_Mono,
                                        R.color.kq_ink);
        key.setTextDirection(View.TEXT_DIRECTION_LTR);
        key.setContentDescription(activity.getString(R.string.air_dossier_key_title) + SpokenJoin.of(activity).label
                                  + TextUtils.join(" ", AirConversationModel.keyGroups(publicKey)));
        final LinearLayout.LayoutParams keyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        keyParams.topMargin = activity.getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        content.addView(key, keyParams);
        final String marked = publicKey;
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(activity)
                .setTitle(R.string.air_verify_title)
                .setView(dialogBox(content))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.air_verify_match, (d, which) -> worker().post(() -> {
                    // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): refused while the marks do not read.
                    if (!AirContactMarks.setVerified(marked, System.currentTimeMillis()))
                    {
                        activity.runOnUiThread(() -> toast(R.string.add_friend_failed_not_ready));
                    }
                }))
                .create();
        showDialog(dialog, false);
    }

    @Override
    public void onDossierUnverify()
    {
        final String key = publicKey;
        if (key != null)
        {
            worker().post(() -> {
                // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): refused while the marks do not read.
                if (!AirContactMarks.setVerified(key, 0L))
                {
                    activity.runOnUiThread(() -> toast(R.string.add_friend_failed_not_ready));
                }
            });
        }
    }

    /** KHANDAQ (29.11.2026): their whole ID once it is known, else their key (DESIGN-contact-ids.md §2). */
    @Override
    public void onDossierCopy()
    {
        final ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        final Snapshot s = shown;
        final ContactIds.Copy copy = ContactIds.copyFor(publicKey, s == null ? null : s.address);
        if (clipboard == null || copy.text.isEmpty())
        {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(copy.clipName()), copy.text));
        // From Android 13 the system shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            toast(copy.done());
        }
        else
        {
            announce(copy.done());
        }
    }

    @Override
    public void onDossierShowQr()
    {
        final Snapshot s = shown;
        final String key = publicKey;
        if (s == null || key == null)
        {
            return;
        }
        if (destroyed || activity.isFinishing())
        {
            return;
        }
        final String heading = activity.getString(R.string.air_qr_key_heading_format,
                                                  AirConversationModel.shortName(s.name));
        AirKeyQr.show(activity, key, key, heading,
                      AirUi.localDigits(activity, activity.getString(R.string.air_qr_key_subtitle)));
    }

    @Override
    public void onDossierRename()
    {
        final Snapshot s = shown;
        final String key = publicKey;
        if (s == null || key == null || destroyed || activity.isFinishing())
        {
            return;
        }
        showRenameDialog(activity, key, s);
    }

    /**
     * KHANDAQ (0.2.60): "Rename" in the menu of a contact's row (FriendListHolder.show_row_menu), with the dossier's
     * dialog. Renaming took opening the chat and its dossier first; the row is where people look for it. The contact
     * is read on the worker, the dialog shown on the main thread while the screen is still there.
     */
    static void renameContact(final Activity activity, final String key)
    {
        if (activity == null || TextUtils.isEmpty(key))
        {
            return;
        }
        final Context app = activity.getApplicationContext();
        worker().post(() -> {
            final Snapshot s;
            try
            {
                s = read(app, key, false);
            }
            catch (Exception e)
            {
                Log.i(TAG, "renameContact:EE:" + e.getMessage());
                return;
            }
            MAIN.post(() -> {
                if (s.exists && !activity.isFinishing() && !activity.isDestroyed())
                {
                    showRenameDialog(activity, key, s);
                }
            });
        });
    }

    /**
     * The nickname of a contact, for its dossier and for the menu of its row. KHANDAQ (redesign v2, registry C08,
     * 19.12.2026): no mockup, so the kit's card from below as the block question has it: their tile over the title, the
     * field with the error under it, Save filled in the action colour and Cancel as a link.
     */
    private static void showRenameDialog(final Activity activity, final String key, final Snapshot s)
    {
        final AirSheet sheet = AirSheet.card(activity, personHero(activity, key, s),
                                             activity.getString(R.string.air_dossier_rename_title), null);
        if (sheet == null)
        {
            return;
        }
        final AirStepKit.LineField line = new AirStepKit.LineField(sheet.context, null, false);
        final EditText input = line.edit;
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setText(s.alias);
        input.setSelection(input.length());
        // The name an empty field brings back: theirs, under the nickname or in its place.
        input.setHint(s.alias.isEmpty() ? s.name : s.ownName);
        input.setContentDescription(activity.getString(R.string.air_dossier_rename_title));
        sheet.add(line, R.dimen.kq_space_16);
        // KHANDAQ (docs/NAMES.md §3.3): a nickname follows the rules of an own name; its error stands under the field.
        final TextView error = sheet.add(AirScreenKit.text(sheet.context, R.style.TextAppearance_KQ_Caption,
                                                           R.color.kq_ink_2), R.dimen.kq_space_6);
        error.setVisibility(View.GONE);
        final OwnNameField[] watching = new OwnNameField[1];
        final TextView save = sheet.fillVerb(activity.getString(R.string.air_tray_save), R.drawable.kq_ic_check, false,
                                             v -> {
            // An empty nickname brings their own name back; any other is kept only when valid, normalized.
            final String alias = OwnNameField.nameToKeep(String.valueOf(input.getText()), true);
            if (alias == null)
            {
                return;
            }
            sheet.dismissThen(() -> worker().post(() -> {
                try
                {
                    TrifaToxService.orma.updateFriendList().tox_public_key_stringEq(key).alias_name(alias).execute();
                    final FriendListFragment list = MainActivity.friend_list_fragment;
                    if (list != null)
                    {
                        list.add_all_friends_clear(0);
                    }
                }
                catch (Exception e)
                {
                    Log.i(TAG, "rename:EE:" + e.getMessage());
                }
                AirRepository.requestRefresh();
            }));
        });
        sheet.cancelLink();
        watching[0] = OwnNameField.watchAlias(input, new OwnNameField.Listener()
        {
            @Override
            public void onValid(final boolean valid)
            {
                // The filled verb has its own look while it waits (sunken, the quiet ink).
                save.setEnabled(valid);
            }

            @Override
            public void onError(@androidx.annotation.Nullable final CharSequence text)
            {
                error.setText(text);
                error.setVisibility(text == null ? View.GONE : View.VISIBLE);
            }
        });
        // Save, Cancel, Back, a tap outside and a swipe down all end the watch: Save's close runs after this one.
        sheet.dialog.setOnDismissListener(d -> watching[0].stop());
        if (!sheet.withKeyboard().show())
        {
            watching[0].stop();
            return;
        }
        AirStepKit.showKeyboard(input);
    }

    /**
     * The kit's hero of a question about a person (Block, Remove, Rename): their tile with the initials at the display
     * size, or their photo, a picture only (the question names them).
     */
    private static View personHero(final Activity activity, final String key, final Snapshot s)
    {
        final AirTileView hero = new AirTileView(activity);
        hero.setLargeInitials(activity.getResources().getDimension(R.dimen.kq_text_display));
        hero.bind(AirTileView.Kind.PERSON, s.name, AirModel.Tone.index(key));
        if (s.photo != null && s.photo.loadable)
        {
            hero.showPhoto(true);
            ChatBubbleUiHelper.load_peer_photo(activity, s.photo, hero.photoView());
        }
        hero.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        final int side = activity.getResources().getDimensionPixelSize(R.dimen.kq_size_hero_disc);
        return AirScreenKit.centred(hero, side, side);
    }

    /** KHANDAQ (docs/NAMES.md §3.3): a Save that waits for a valid name, as the system draws a disabled button. */
    static final float DISABLED_ALPHA = 0.38f;

    /**
     * KHANDAQ (task 16, stage 3, part 2): the row Wallpaper of the dossier opens the screen of this chat's own
     * wallpaper; the dossier stays, and says the wallpaper again when the conversation comes back.
     */
    @Override
    public void onDossierWallpaper()
    {
        openWallpaper();
    }

    /** The screen of this person's own wallpaper, titled with their name (the menu's Wallpaper and the dossier's). */
    void openWallpaper()
    {
        final String key = AirWallpapers.personChat(publicKey);
        if (key == null)
        {
            return;
        }
        final Snapshot s = shown;
        activity.startActivity(AirWallpaperActivity.forChat(activity, key, (s == null) ? AirTranscript.personName
                                                                                       : s.name));
    }

    /** Redesign v2 (C08): Call on the contact's profile page, the same call as the header's phone. */
    @Override
    public void onDossierCall()
    {
        activity.start_audio_call_to_friend(null);
    }

    /** Redesign v2 (C08): Video call on the contact's profile page, the same call as the header's camera. */
    @Override
    public void onDossierVideoCall()
    {
        activity.start_call_to_friend(null);
    }

    @Override
    public void onDossierFiles()
    {
        closeDossier(true);
        // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 10): the chat's gallery, opened for a result.
        ChatGalleryReturn.open(activity, activity.get_friend_pubkey(), false);
    }

    @Override
    public void onDossierRemove()
    {
        final Snapshot s = shown;
        final String key = publicKey;
        if (s == null || key == null)
        {
            return;
        }
        // E21: asked from below, the verb in the danger colour. Redesign v2 (registry C08, 19.12.2026): the block's
        // card, their tile over the question, the verb filled with the bin of the dossier's row; the same words and
        // answer.
        AirQuestion.confirm(activity, personHero(activity, key, s),
                            activity.getString(R.string.air_dossier_remove_title_format, NameRules.isolate(s.name)),
                            activity.getString(R.string.air_dossier_remove_message),
                            activity.getString(R.string.air_dossier_remove), R.drawable.kq_ic_trash_2, true,
                            () -> removeContact(key));
    }

    /**
     * KHANDAQ (task 19C, CNT-12): Clear history, as in a group's dossier: asked from below in the danger colour, then
     * the conversation's messages and their files go from this device; the contact stays, the other person keeps
     * theirs. The log is read again, empty.
     */
    @Override
    public void onDossierClearHistory()
    {
        final String key = publicKey;
        if (key == null)
        {
            return;
        }
        // Redesign v2 (registry C08, 19.12.2026): the kit's question card, the bin of the dossier's row over the
        // question in the danger colour and on the filled verb; the same words and answer.
        AirQuestion.confirm(activity, AirScreenKit.heroDisc(activity, R.drawable.kq_ic_trash, R.color.kq_sunken,
                                                            R.color.kq_danger, R.dimen.air_hero_disc_glyph),
                            activity.getString(R.string.air_dossier_clear_history_title),
                            activity.getString(R.string.air_dossier_clear_history_message),
                            activity.getString(R.string.air_dossier_clear_history), R.drawable.kq_ic_trash, true,
                            () -> {
                    closeDossier(true);
                    new Thread(() -> {
                        FriendHistory.clearHere(key);
                        activity.runOnUiThread(() -> {
                            if (!activity.isFinishing() && !activity.isDestroyed())
                            {
                                reloadLog();
                            }
                        });
                    }, "air-clear-history").start();
                });
    }

    @Override
    public void onDossierBlock()
    {
        final Snapshot s = shown;
        final String key = publicKey;
        if (s == null || key == null)
        {
            return;
        }
        // E21: asked from below, the verb on the button in the danger colour. Redesign v2 (the kit's block, C08): the
        // card with their tile over the question, the verb with the ban glyph; the same words and the same answer.
        AirQuestion.confirm(activity, personHero(activity, key, s),
                            activity.getString(R.string.air_dossier_block_title_format, NameRules.isolate(s.name)),
                            activity.getString(R.string.air_dossier_block_message),
                            activity.getString(R.string.air_dossier_block), R.drawable.kq_ic_ban, true, () -> {
                    // The key goes on the list first, so a request that lands while the contact is being
                    // removed is already dropped; then the contact goes the way Remove takes it. KHANDAQ
                    // (docs/KEEP-HISTORY.md, SYS-08): all or nothing: a list that does not read blocks no one, and
                    // then neither the request nor the contact goes.
                    if (!AirBlockList.block(key, System.currentTimeMillis()))
                    {
                        toast(R.string.add_friend_failed_not_ready);
                        return;
                    }
                    AirRequestStore.remove(key);
                    removeContact(key);
                });
    }

    /**
     * As the contacts list removes one: messages, files and the contact itself, then the chat closes. KHANDAQ (CNT-04):
     * with the dossier still open over it, which closed first showed the chat again for a moment; the list it closes
     * onto has lost the person already (delete_friend_now, AirRepository.forgetPerson).
     */
    private void removeContact(final String key)
    {
        // KHANDAQ (inbox #99): nor the message a draft answered; first, as an edit it ends gives the field back its
        // draft (ChatReplyPreviewController.clear).
        ChatReplyPreviewController.clear();
        // Leaving with an empty field, so onPause stores no draft for a contact that is gone.
        HelperGeneric.clear_chat_input_field(field);
        ChatDraftHelper.clear_friend_draft(key);
        if (LOG_FRIEND_TOXID != null && key.equalsIgnoreCase(LOG_FRIEND_TOXID))
        {
            HelperGeneric.del_g_opts(LOGFRIEND_ON_STARTUP_DONE_DB_KEY);
            HelperGeneric.del_g_opts(LOGFRIEND_TOXID_DB_KEY);
        }
        FriendListHolder.delete_friend_now(key);
        activity.finish();
    }

    @Override
    public void onAirContactMarksChanged()
    {
        scheduleRead();
    }

    // ---- small helpers ----

    private MessageListFragment fragment()
    {
        final Fragment found = activity.getSupportFragmentManager().findFragmentById(R.id.ml_fragment);
        return found instanceof MessageListFragment ? (MessageListFragment) found : null;
    }

    private void reloadLog()
    {
        final MessageListFragment current = fragment();
        if (current != null)
        {
            current.update_all_messages_async(false, true);
        }
    }

    /** The authors over the runs follow a new name without reloading the log. */
    private void refreshEntries()
    {
        final MessageListFragment current = fragment();
        if (current != null)
        {
            current.refresh_air_entries();
        }
    }

    private void hideKeyboard()
    {
        final InputMethodManager input = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (input != null)
        {
            input.hideSoftInputFromWindow(field.getWindowToken(), 0);
        }
    }

    /**
     * A dialog with a field opens with the keyboard. The conversation's window keeps a keyboard it did not
     * ask for (it is STATE_HIDDEN, and while the dossier is open no field there has focus), so the dialog
     * takes the keyboard down itself before it closes (hideKeyboardFrom in its buttons; Back closes the
     * keyboard first), and a tap outside does not close it, as with an alert with a field on iOS.
     */
    static void showKeyboardWith(final AlertDialog dialog)
    {
        final Window window = dialog.getWindow();
        if (window != null)
        {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.setCanceledOnTouchOutside(false);
    }

    /** Takes the keyboard down from the dialog field it serves, while that dialog is still showing. */
    static void hideKeyboardFrom(final Context context, final View dialogField)
    {
        final InputMethodManager input = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (input != null)
        {
            input.hideSoftInputFromWindow(dialogField.getWindowToken(), 0);
        }
    }

    /** Shows a dialog with its buttons in the design's inks: danger for a destructive answer. */
    private void showDialog(final AlertDialog dialog, final boolean destructive)
    {
        if (destroyed || activity.isFinishing())
        {
            return;
        }
        AirUi.showDialog(activity, dialog, destructive);
    }

    static EditText dialogField(final Context context, final String text, final boolean multiLine)
    {
        final Resources res = context.getResources();
        final EditText input = new EditText(context);
        TextViewCompat.setTextAppearance(input, R.style.TextAppearance_KQ_Body);
        input.setTextColor(AirUi.color(context, R.color.kq_ink));
        input.setHintTextColor(AirUi.color(context, R.color.kq_ink_3));
        input.setBackgroundResource(R.drawable.air_bg_field);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_12);
        final int top = res.getDimensionPixelSize(R.dimen.kq_space_8);
        input.setPaddingRelative(side, top, side, top);
        input.setMinHeight(res.getDimensionPixelSize(R.dimen.kq_size_field));
        input.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        if (multiLine)
        {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                               | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            input.setMaxLines(6);
        }
        else
        {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        }
        input.setText(text == null ? "" : text);
        input.setSelection(input.length());
        return input;
    }

    private TextView dialogText(final String text, final int appearance, final int colorRes)
    {
        final TextView view = new TextView(activity);
        TextViewCompat.setTextAppearance(view, appearance);
        view.setTextColor(AirUi.color(activity, colorRes));
        view.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        view.setText(text);
        return view;
    }

    /** The dialog's own side margins around a custom view. */
    private View dialogBox(final View content)
    {
        return dialogBox(activity, content);
    }

    static View dialogBox(final Context context, final View content)
    {
        final Resources res = context.getResources();
        final FrameLayout box = new FrameLayout(context);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_24);
        box.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_8), side, 0);
        box.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private void toast(final int message)
    {
        if (!destroyed)
        {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * E21: an edit or a cancel of a tray entry that did not happen is said on the line under the field,
     * below the tray: "already left" is the rule, an edit that did not reach the person a failure. Only
     * with no field on screen does it come as a toast.
     */
    private void sayTrayProblem(final int message)
    {
        if (destroyed)
        {
            return;
        }
        if (!sayAtComposer(activity.getString(message), message == R.string.chat_edit_failed))
        {
            toast(message);
        }
    }

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): through the lock's gate (ToastGate.say): the tray of messages
     * not sent goes by itself as the person comes online, also as a lock comes over the chat; it is said once the lock
     * goes, if the chat is on the screen then.
     */
    private void announce(final int message)
    {
        ToastGate.say(root, activity.getString(message));
    }

    private String quantity(final int plural, final int count)
    {
        return activity.getResources().getQuantityString(plural, count, count);
    }

    /** Sets a text only when it differs, so an unchanged read neither lays out nor speaks. */
    private static void setText(final TextView view, final CharSequence text)
    {
        if (!TextUtils.equals(view.getText(), text))
        {
            view.setText(text);
        }
    }

    private static void setDescription(final View view, final CharSequence text)
    {
        if (!TextUtils.equals(view.getContentDescription(), text))
        {
            view.setContentDescription(text);
        }
    }

    static void appendSentence(final StringBuilder sentence, final String part, final SpokenJoin join)
    {
        if (part == null || part.trim().isEmpty())
        {
            return;
        }
        if (sentence.length() > 0)
        {
            sentence.append(join.sentences);
        }
        sentence.append(part);
    }

    private static void appendPart(final StringBuilder sentence, final String part, final SpokenJoin join)
    {
        if (part == null || part.trim().isEmpty())
        {
            return;
        }
        if (sentence.length() > 0)
        {
            sentence.append(join.parts);
        }
        sentence.append(part);
    }
}
