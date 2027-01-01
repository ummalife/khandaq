package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (wave 1, 30.11.2026): a message held down in a conversation or a group opens its menu next to it, as in
 * Telegram, instead of the selection bar: the quick reactions on top, then the items with their icons (AirMessageMenu
 * decides which), Delete in the danger colour, and under a line, on our own message to one person, when it was read
 * or delivered. Select starts the selection of many (ToolbarActionMode), as the long press did before.
 * <p>
 * The message held down is put in the selection while the menu is up, so the items do what the same items of the
 * selection bar do (ToolbarActionMode.perform). Closing the menu without an item ends that selection. The menu stands
 * on the screen's dimmed scrim, under the message or above it where there is no room, on the side the message stands.
 * It comes in scaled from 0.96 and faded (the state time, the out curve) and goes faded (the tap time); with reduced
 * motion it only fades, at most in the reduced time.
 * <p>
 * KHANDAQ (01.12.2026, inbox #102): the bubble of the message stands in its selected fill from the menu's coming to the
 * moment it begins to go, however it goes; an album whole (AirMenuHighlightUi). The scrim leaves the bubble out, in its
 * own shape, so it is not dimmed with the rest. A message that leaves the log takes its menu with it.
 * <p>
 * KHANDAQ (inbox #186, 21.12.2026): on Android 12 and later what the scrim dims is blurred as well, the bubble kept
 * sharp in the same shape (AirMenuBlur); the blur comes in as the scrim does, once the window is on the display
 * (blurComes), goes at once as the menu begins to go, and the window, its scrim with it, goes only once the screen
 * under it has drawn itself clear (endBlurThen).
 * <p>
 * KHANDAQ (21.12.2026): the menu keeps to the room it has (keepInRoom): in one too short for all of its rows (a small
 * phone, a phone on its side, large text) the card is lower and they scroll in it, the reactions whole over it.
 */
final class AirMessagePopup
{
    private static final String TAG = "trifa.AirMessagePopup";
    /** KHANDAQ (QA 20.12.2026): the longest the menu waits for the keyboard to go (waitForKeyboard). */
    private static final long KEYBOARD_WAIT_MS = 600L;

    /** The menu up, if any: one at a time. Main thread only. */
    @Nullable
    private static AirMessagePopup shown = null;

    private final Activity activity;
    private final Held held;
    private final PopupWindow window;
    private final FrameLayout root;
    private final LinearLayout column;
    private final AirMessageMenu.Motion motion;
    private final View decor;
    private final View.OnAttachStateChangeListener decorGone;
    /** KHANDAQ (01.12.2026, inbox #102): the log the message stands in, or null. */
    @Nullable
    private final RecyclerView list;
    private final Scrim scrim;
    /** The lit rows of the log while the message stands in the selected fill; null before and after. */
    @Nullable
    private AirMenuHighlightUi.Rows lit = null;
    /** The scrim follows the message on every frame of the screen and of the menu. */
    private final ViewTreeObserver.OnPreDrawListener follow = () -> {
        cutScrim();
        return true;
    };
    /** KHANDAQ (QA 20.12.2026): the wait of the menu for the keyboard to go, while it lasts (waitForKeyboard). */
    @Nullable
    private AirMenuAfterKeyboard keyboardWait = null;
    /**
     * KHANDAQ (inbox #186): the blur of what the scrim dims, from the message's light until the menu begins to go; null
     * before and after, and before Android 12 (AirMenuBlur.of).
     */
    @Nullable
    private AirMenuBlur blur = null;
    private final RecyclerView.AdapterDataObserver changes = new RecyclerView.AdapterDataObserver()
    {
        @Override
        public void onChanged()
        {
            checkSoon();
        }

        @Override
        public void onItemRangeInserted(final int positionStart, final int itemCount)
        {
            checkSoon();
        }

        @Override
        public void onItemRangeRemoved(final int positionStart, final int itemCount)
        {
            checkSoon();
        }
    };
    /**
     * An item was picked: it ends the selection itself, or keeps it (Select, the question of Delete). Or the message
     * was let go already.
     */
    private boolean handled = false;
    private boolean closing = false;
    /** KHANDAQ (MSG-07): the seven quick reactions and the card, which the full list of reactions takes the place of. */
    @Nullable
    private View reactionsShown = null;
    @Nullable
    private View cardShown = null;
    /** The full list of reactions once its button was tapped (AirReactionList), else null. */
    @Nullable
    private View fullList = null;
    /**
     * KHANDAQ (21.12.2026): the window of the menu, or the screen under it, got another size once the menu had its
     * place (placeAndEnter): the phone was turned.
     */
    private final View.OnLayoutChangeListener resized =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (((right - left) != (oldRight - oldLeft)) || ((bottom - top) != (oldBottom - oldTop)))
                {
                    view.post(this::placeAgain);
                }
            };

    /** The message held down, as the menu needs it. */
    private static final class Held
    {
        long id;
        boolean group;
        String chatKey;
        /** The words of the message (its caption for a photo); null when it has none. */
        String text;
        /**
         * KHANDAQ (owner task 1, copy link): a group's service line: words that show no link (NAMES.md 6.1). KHANDAQ
         * (C03 Select, 20.12.2026): the auto-delete timer's with a person is one too; neither has Select in its menu.
         */
        boolean serviceLine;
        /** KHANDAQ (owner task 1, copy link): the link Copy link takes from the words; null when they have none. */
        String link;
        boolean canReact;
        /** KHANDAQ (01.12.2026, #102): its bubble stands at the end edge, as ours and whatever counts as ours do. */
        boolean atEnd;
        AirMessageMenu.Facts facts;
        AirMessageMenu.Footer footer = AirMessageMenu.Footer.NONE;
        /** KHANDAQ (task 31): the message's auto-delete end (Unix ms), 0 for none: the line of the time left. */
        long autoDeleteEnd;
        AirConversationModel.EntryStatus status = AirConversationModel.EntryStatus.NONE;
        View row;
        /** The media album the message stands for (owner task 4), or null. */
        MediaAlbumUi.Album album;
        /** KHANDAQ (task 24): the caption of ours Edit changes, of a picture or an album of ours; null for none. */
        Message captionDirect;
        GroupMessage captionGroup;
        /** KHANDAQ (MSG-06): the photo Copy Photo copies, of a photo without words; null for any other. */
        AirPhotoCopy.Source photo;
        /** KHANDAQ (MESSAGE-MENU version 3): the message Save to phone puts into the gallery, a Message or GroupMessage. */
        Object message;
        /**
         * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): in a group, the reactions the chips of the message show
         * (an album's of all its rows), their times with them, for the line of reactions; null for none.
         */
        String whoReacted;
        /** KHANDAQ (MSG-46): the group of the message, for the faces and the names of the line of reactions. */
        String groupId;
        /** KHANDAQ (MSG-46): a private message of a group, which takes no reactions and so has no line of them. */
        boolean privateMessage;

        /** The row a reaction anchors on: item 0 of an album (DESIGN-media-albums.md 5.4), else the message. */
        long reactedId()
        {
            return (album != null) ? album.firstItemId() : id;
        }
    }

    // ---- opening ----

    /**
     * Opens the menu of {@code m}, a message of the conversation on screen held down at {@code row}; the message is in
     * the selection already. False when there is no window for it: the caller starts the selection bar instead.
     */
    static boolean openDirect(final Context context, final View row, final Message m)
    {
        final Activity activity = AirSheet.activityOf(context);
        if (!canShow(activity, row) || m == null)
        {
            return false;
        }
        final boolean saved = FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
        // KHANDAQ (task 31): a service line of the timer is no message either: no text, no reply, no forward.
        final boolean callRow = HelperMessageEdit.isLocalCallLogRow(m) || AutoDeleteFriend.isLine(m);
        final boolean isText = !callRow && m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value;
        final boolean isFile = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
        // KHANDAQ (task 57, NOT-06): a row from a push: Copy only, no reaction and no reply until its message takes it.
        final boolean pushRow = PushRows.isPushRow(m);

        final Held held = new Held();
        held.id = m.id;
        held.group = false;
        held.row = row;
        held.atEnd = AirTranscript.ours(m);
        held.chatKey = MessagePins.directKey(m.tox_friendpubkey);
        held.serviceLine = AutoDeleteFriend.isLine(m);
        if (isText)
        {
            held.text = GroupMentionHelper.cleanForClipboard(m.text);
        }
        else if (isFile && !callRow)
        {
            held.album = MediaAlbumUi.albumOf(false, m.id);
            held.text = (held.album != null) ? held.album.captionText(context) : directCaption(m);
        }
        held.canReact = !pushRow && HelperMessageReaction.canReactToCurrentSelection();
        held.facts = facts(context, m.direction == 1, false, isText, !callRow, held);
        held.facts.saved = saved;
        held.facts.pushRow = pushRow;
        // KHANDAQ (inbox #122): a file of its own whose bytes are here can be forwarded, as its album cell says.
        held.facts.fileHere = isFile && !callRow && (held.album == null) && MediaAlbumUi.Cell.hereDirect(m);
        // KHANDAQ (MSG-06): a photo without words whose bytes are here gives Copy Photo, as on iOS.
        held.photo = (isFile && !callRow && (held.album == null) && !held.facts.hasText) ? AirPhotoCopy.of(context, m)
                                                                                          : null;
        held.facts.photoHere = held.photo != null;
        // KHANDAQ (MESSAGE-MENU version 3): a photo or a video whose bytes are here goes into the gallery from the menu.
        held.message = m;
        // KHANDAQ (MED-29): as its entry draws it, a name that gives no type by its first bytes (PictureHead).
        held.facts.pictureHere = held.facts.fileHere && isPicture(PictureHead.drawnType(context, m));
        held.facts.canReply = !pushRow && HelperReply.canReplyToCurrentSelection();
        // KHANDAQ (task 24): the menu of a photo, a video, a file or an album of ours edits its caption, a text of its
        // own that the chat draws under it.
        if (isFile && !callRow)
        {
            held.captionDirect = HelperMessageEdit.ownDirectCaption((held.album != null) ? held.album.caption
                                                                                         : directCaptionRow(m));
        }
        // KHANDAQ (X-1, X-9): Edit only when the edit would be taken now (docs/MESSAGE-TIME-AND-EDITS.md 3.1), never
        // offered to be refused on the tap.
        final long now = System.currentTimeMillis();
        held.facts.canEdit = (isText && HelperMessageEdit.menuOffersEdit(HelperMessageEdit.directEditWay(m, now)))
                             || ((held.captionDirect != null) && HelperMessageEdit.menuOffersEdit(
                HelperMessageEdit.directEditWay(held.captionDirect, now)));
        held.status = isFile ? AirFileEntry.outgoingDirectStatus(m, AirTranscript.personOnline)
                             : AirTranscript.statusOf(m);
        held.footer = AirMessageMenu.footer(m.direction == 1, false, saved, held.status, HelperMessageSeen.seenAt(m),
                                            deliveredAt(m, isText, isFile));
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9 rule 4): the time it has left, ours and theirs.
        held.autoDeleteEnd = AutoDeleteFriend.expiresOf(m);
        return open(activity, held);
    }

    /** Opens the menu of {@code m}, a message of the group on screen; as {@link #openDirect}. No footer in a group. */
    static boolean openGroup(final Context context, final View row, final GroupMessage m)
    {
        final Activity activity = AirSheet.activityOf(context);
        if (!canShow(activity, row) || m == null)
        {
            return false;
        }
        final boolean isText = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value;
        final boolean isFile = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;

        final Held held = new Held();
        held.id = m.id;
        held.group = true;
        held.row = row;
        held.atEnd = AirTranscript.ours(m);
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): a message of a topic is pinned in its topic, one of General
        // in the group, as its pinned bar reads them (GroupMessageListFragment.refresh_pinned_bar).
        held.chatKey = MessagePins.groupKey(ForumTopicPlace.chatIdOfRow(m));
        if (isText)
        {
            // A service line in its words as the chat shows it, through no parser (#450, NAMES.md 6.1); a member's
            // text without its quote's header and mentions, as before.
            held.text = GroupMessageLayoutHelper.plainTextForMessage(context, m);
            // KHANDAQ (GRP-16): an event of a topic taken too (GroupMessageLayoutHelper.isServiceLine).
            held.serviceLine = GroupMessageLayoutHelper.isServiceLine(m);
        }
        else if (isFile)
        {
            held.album = MediaAlbumUi.albumOf(true, m.id);
            held.text = (held.album != null) ? held.album.captionText(context) : groupCaption(m);
        }
        held.canReact = HelperMessageReaction.canReactToCurrentSelection();
        held.facts = facts(context, m.direction == 1, true, isText, true, held);
        held.facts.fileHere = isFile && (held.album == null) && MediaAlbumUi.Cell.hereGroup(m);
        // KHANDAQ (MSG-06): as in a chat with a person.
        held.photo = (isFile && (held.album == null) && !held.facts.hasText) ? AirPhotoCopy.of(context, m) : null;
        held.facts.photoHere = held.photo != null;
        // KHANDAQ (MESSAGE-MENU version 3): as in a chat with a person.
        held.message = m;
        // KHANDAQ (MED-29): as its entry draws it, a name that gives no type by its first bytes (PictureHead).
        held.facts.pictureHere = held.facts.fileHere && (PictureHead.isGroupPicture(context, m)
                                                         || HelperFiletransfer.isGroupVideoMessage(context, m));
        held.facts.canReply = HelperReply.canReplyToCurrentSelection();
        // KHANDAQ (task 24): as in a chat with a person.
        if (isFile)
        {
            held.captionGroup = HelperMessageEdit.ownGroupCaption((held.album != null) ? held.album.caption
                                                                                       : groupCaptionRow(m));
        }
        // KHANDAQ (X-1, X-9): as in a chat with a person.
        final long now = System.currentTimeMillis();
        // KHANDAQ (GRP-19): none in a group we left (groupEditWayHere).
        held.facts.canEdit = (isText && HelperMessageEdit.menuOffersEdit(HelperMessageEdit.groupEditWayHere(m, now)))
                             || ((held.captionGroup != null) && HelperMessageEdit.menuOffersEdit(
                HelperMessageEdit.groupEditWayHere(held.captionGroup, now)));
        held.facts.canReport = HelperMessageReport.canReportCurrentSelection();
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9 rule 4): the time it has left, ours and a member's.
        held.autoDeleteEnd = AutoDeleteGroup.expiresOf(m);
        // KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): the line of reactions reads what the chips show, never
        // the reactions of a member hidden here.
        held.groupId = m.group_identifier;
        held.privateMessage = m.private_message != 0;
        held.whoReacted = (held.album != null) ? MediaAlbumUi.reactionsOf(held.album)
                                               : GroupHiddenMembers.shownReactions(m);
        return open(activity, held);
    }

    /**
     * KHANDAQ (X-1, docs/MESSAGE-MENU.md 3.3): when our message to a person was delivered, as this device kept it: a
     * text's receipt, a file's end of transfer (HelperMessage.set_message_filedb_from_friendnum_and_filenum); 0 when
     * not kept (a file sent before this version).
     */
    static long deliveredAt(final Message m, final boolean isText, final boolean isFile)
    {
        final boolean kept = (m.direction == 1) && (m.rcvd_timestamp > 0L) && ((isText && m.read) || isFile);
        return kept ? ChatListUiHelper.normalize_message_timestamp_ms(m.rcvd_timestamp) : 0L;
    }

    private static AirMessageMenu.Facts facts(final Context context, final boolean own, final boolean group,
                                              final boolean isText, final boolean pinnable, final Held held)
    {
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.own = own;
        facts.group = group;
        facts.isText = isText;
        facts.serviceLine = held.serviceLine;
        facts.hasText = held.text != null && !held.text.trim().isEmpty();
        // KHANDAQ (owner task 1, copy link): the link held down in the row, else the first of the words.
        held.link = held.serviceLine ? null : AirMessageLinks.linkToCopy(held.text, pressedLink(held.row));
        facts.hasLink = held.link != null;
        facts.canPin = pinnable && held.chatKey != null && held.id > 0L;
        facts.pinned = facts.canPin && MessagePins.isPinned(MessagePins.prefs(context), held.chatKey, held.id);
        facts.canTranslate = facts.hasText && translateIntent(context, held.text) != null;
        MediaAlbumActions.putFacts(context, held.album, facts);
        return facts;
    }

    /**
     * KHANDAQ (owner task 1, copy link): the words of the link the finger holds down in {@code view}, a message's row
     * (EmojiTextViewLinks.pressedLinkText); null when the press is not on a link.
     */
    @Nullable
    static String pressedLink(@Nullable final View view)
    {
        if (view instanceof EmojiTextViewLinks)
        {
            return ((EmojiTextViewLinks) view).pressedLinkText();
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final String pressed = pressedLink(group.getChildAt(i));
                if (pressed != null)
                {
                    return pressed;
                }
            }
        }
        return null;
    }

    private static boolean canShow(@Nullable final Activity activity, @Nullable final View row)
    {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed() && row != null
               && row.isAttachedToWindow() && row.getWindowToken() != null;
    }

    private static boolean open(final Activity activity, final Held held)
    {
        final AirMessagePopup previous = shown;
        shown = null;
        if (previous != null)
        {
            // Its closing must not let go of the selection the new message is in already.
            previous.handled = true;
            previous.dismissNow();
        }
        try
        {
            final AirMessagePopup popup = new AirMessagePopup(activity, held);
            shown = popup;
            popup.show();
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "open:EE:" + e.getMessage());
            shown = null;
            return false;
        }
    }

    /** The menu goes at once, if one is up (its screen goes). */
    static void dismissShown()
    {
        final AirMessagePopup popup = shown;
        shown = null;
        if (popup != null)
        {
            popup.dismissNow();
        }
    }

    // ---- the window ----

    @SuppressLint("ClickableViewAccessibility")
    private AirMessagePopup(final Activity activity, final Held held)
    {
        this.activity = activity;
        this.held = held;
        final Resources res = activity.getResources();
        motion = AirMessageMenu.motion(AirUi.reducedMotion(), res.getInteger(R.integer.kq_dur_state),
                                       res.getInteger(R.integer.kq_dur_tap),
                                       res.getInteger(R.integer.kq_dur_reduced_max));

        list = listOf(held.row);
        scrim = new Scrim(AirUi.color(activity, R.color.kq_scrim));
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);

        LinearLayout reactions = null;
        LinearLayout.LayoutParams reactionParams = null;
        if (held.canReact)
        {
            final int target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
            final int padding = res.getDimensionPixelSize(R.dimen.kq_space_4);
            // KHANDAQ (MSG-07, 12.12.2026): the button at the end of the seven opens the full list (AirReactionList).
            reactions = AirReactionBar.pill(activity, HelperMessageReaction.ownEmojiOf(held.group, held.reactedId()),
                                            this::react, this::openFullList);
            // As wide as its cells, or as the room (AirReactionBar.pill).
            reactionParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, target + 2 * padding);
            reactionParams.bottomMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        }
        root = layers(activity, scrim, reactions, reactionParams, card(), held.atEnd, side,
                      activity.getString(R.string.air_msg_menu_title), this::close);
        root.setAlpha(0f);
        column = (LinearLayout) root.getChildAt(0);
        // The card stands last in the column, under the reactions.
        reactionsShown = reactions;
        cardShown = column.getChildAt(column.getChildCount() - 1);
        column.setVisibility(View.INVISIBLE);

        window = new PopupWindow(root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, true)
        {
            // KHANDAQ (inbox #186): Back, or a touch beside the window, closes the menu at once, as before, but only
            // once the screen under it has drawn itself without the blur (goAtOnce); dismissNow's own goes as it is.
            @Override
            public void dismiss()
            {
                if (closing)
                {
                    super.dismiss();
                }
                else
                {
                    goAtOnce();
                }
            }
        };
        window.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
        window.setOutsideTouchable(true);
        window.setAnimationStyle(0);
        window.setOnDismissListener(this::onDismissed);

        decor = activity.getWindow().getDecorView();
        decorGone = new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(final View v)
            {
            }

            @Override
            public void onViewDetachedFromWindow(final View v)
            {
                dismissNow();
            }
        };
    }

    /**
     * The screen of the menu: the scrim, whose tap closes the menu ({@code close}), and on it the column of the
     * reactions ({@code reactions}, null when the message takes none) over the card of the items, at the side the
     * message stands, {@code side} in from the edges.
     * <p>
     * KHANDAQ (inbox #135): only the reactions and the card keep a tap; the column that stacks them takes none of its
     * own. It is as wide as the wider of the two, so the room beside the narrower one (beside the card, under the
     * reactions: about 130dp on a phone and on a tablet alike) was the column's, and a tap there did nothing. It is the
     * scrim's now, as everywhere else outside the menu.
     */
    static FrameLayout layers(final Context context, final Drawable scrim,
                              @Nullable final View reactions, @Nullable final LinearLayout.LayoutParams reactionParams,
                              final View card, final boolean atEnd, final int side, final CharSequence paneTitle,
                              final Runnable close)
    {
        final FrameLayout root = new FrameLayout(context);
        root.setBackground(scrim);
        root.setOnClickListener(v -> close.run());
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        final LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(atEnd ? Gravity.END : Gravity.START);
        column.setClickable(false);
        ViewCompat.setAccessibilityPaneTitle(column, paneTitle);
        final FrameLayout.LayoutParams columnParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | (atEnd ? Gravity.END : Gravity.START));
        columnParams.setMarginStart(side);
        columnParams.setMarginEnd(side);
        root.addView(column, columnParams);

        if (reactions != null)
        {
            // A tap between two faces, or on the pill's padding, keeps the menu.
            reactions.setClickable(true);
            column.addView(reactions, reactionParams != null ? reactionParams : new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        // A tap on the card's lines keeps the menu; its rows take their own.
        card.setClickable(true);
        column.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private void show()
    {
        decor.addOnAttachStateChangeListener(decorGone);
        // KHANDAQ (QA 20.12.2026): with the keyboard up, it goes first (waitForKeyboard).
        if (keyboardUp(decor))
        {
            keyboardWait = waitForKeyboard();
            hideKeyboard();
        }
        window.showAtLocation(decor, Gravity.NO_GRAVITY, 0, 0);
        // KHANDAQ (task 18, A12b): Block screenshots covers the menu as the screen under it.
        ScreenshotGuard.mark(window);
        light();
        if (keyboardWait != null)
        {
            keyboardWait.start(KEYBOARD_WAIT_MS);
        }
        else
        {
            root.post(this::placeAndEnter);
        }
    }

    /** Whether the keyboard is up over the window of {@code decor}. */
    private static boolean keyboardUp(final View decor)
    {
        final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(decor);
        return (insets != null) && insets.isVisible(WindowInsetsCompat.Type.ime());
    }

    private void hideKeyboard()
    {
        final InputMethodManager input = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if ((input != null) && (decor.getWindowToken() != null))
        {
            input.hideSoftInputFromWindow(decor.getWindowToken(), 0);
        }
    }

    /**
     * KHANDAQ (QA 20.12.2026): a message held down with the keyboard up: the keyboard goes first, then the menu comes
     * in. On Android 11 the keyboard stayed under the menu, which was squeezed into the room above it; on Android 16
     * the keyboard went as the menu came in, but the menu stood where the room above the keyboard had put it. The
     * menu, unseen until it comes in (a tap still closes it), is placed by its message once the keyboard is gone and
     * the log stands in the room it left (AirMenuAfterKeyboard), or after KEYBOARD_WAIT_MS at most. Made while the
     * keyboard is still up: the wait keeps the log's height and the window's room with it.
     * <p>
     * w36 (QA 20.12): placed at the first layout without the keyboard, it still stood by its message where the keyboard
     * had left it. The log had its new height, but it was moving its rows there: the message is lit in that layout.
     */
    private AirMenuAfterKeyboard waitForKeyboard()
    {
        return new AirMenuAfterKeyboard(decor, list, this::heldRowNow, AirMenuAfterKeyboard.keyboard(
                Build.VERSION.SDK_INT, () -> keyboardUp(decor), () -> AirMenuAfterKeyboard.roomBottom(decor)),
                                        this::placeWithoutKeyboard);
    }

    /** The keyboard went and the log is at rest, or the wait is over: the menu by its message as it stands, then in. */
    private void placeWithoutKeyboard()
    {
        if (keyboardWait == null)
        {
            return;
        }
        endKeyboardWait();
        placeAndEnter();
    }

    /**
     * The row of the message held down as the log shows it now, or null. A log that changed meanwhile binds its rows
     * anew: the row held down may stand for another message by now.
     */
    @Nullable
    private View heldRowNow()
    {
        return ((lit == null) || (list == null)) ? null : lit.rowOf(list, held.id);
    }

    /**
     * The message held down as the log shows it now, or as it was held where the log does not. KHANDAQ (21.12.2026):
     * the menu takes its place from the message alone, as it opens and after a turn: its bubble with the reactions
     * under it. Its row holds the gap above it as well, and over the first message of a day the line of the day, which
     * put the menu 31dp higher once the phone was turned. A row without a bubble is taken whole.
     */
    @Nullable
    private View messageNow()
    {
        final View now = heldRowNow();
        final View row = (now == null) ? held.row : now;
        final AirBubbleRow entry = AirBubbleRow.of(row);
        final View message = (entry == null) ? null : entry.message();
        return (message == null) ? row : message;
    }

    private void endKeyboardWait()
    {
        final AirMenuAfterKeyboard wait = keyboardWait;
        keyboardWait = null;
        if (wait != null)
        {
            wait.cancel();
        }
    }

    /**
     * The room the menu has in its window, the top and the bottom in the root's coordinates: what the bars of the system
     * and the keyboard leave of it, a gap in from both ends.
     */
    private int[] room()
    {
        final int gap = activity.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        final int[] rootAt = new int[2];
        root.getLocationOnScreen(rootAt);
        final Rect room = new Rect();
        decor.getWindowVisibleDisplayFrame(room);
        return new int[]{Math.max(0, room.top - rootAt[1]) + gap,
                Math.min(root.getHeight(), room.bottom - rootAt[1]) - gap};
    }

    /**
     * KHANDAQ (21.12.2026): the column is no higher than the room. What stands last in it is lower then, the card of
     * the items (its rows scroll, card) or the full list of reactions; the reactions over the card stay whole. True when
     * the column gets another height by it, with the next layout.
     */
    private boolean keepInRoom()
    {
        final int[] room = room();
        final int most = Math.max(0, room[1] - room[0]);
        final FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) column.getLayoutParams();
        // The translation places the column (columnTop); the margin under it only takes from the height it may have.
        final int beyond = root.getHeight() - most;
        if ((params.bottomMargin == beyond) || ((params.bottomMargin == 0) && (column.getHeight() <= most)))
        {
            return false;
        }
        params.bottomMargin = beyond;
        column.setLayoutParams(params);
        return true;
    }

    /**
     * Where the column stands for its height now: under the message held down, or above it where there is no room
     * (AirMessageMenu.top), in the visible room of the window.
     */
    private int columnTop()
    {
        final int gap = activity.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        final int[] room = room();
        final int[] message = messageSpan();
        return AirMessageMenu.top(message[0], message[1], column.getHeight(), gap, room[0], room[1]);
    }

    /**
     * The top and the bottom of the message held down in the root's coordinates (messageNow), or the top of the room
     * for both when it is not there.
     */
    private int[] messageSpan()
    {
        final View message = messageNow();
        if ((message == null) || !message.isAttachedToWindow())
        {
            final int top = room()[0];
            return new int[]{top, top};
        }
        final int[] rootAt = new int[2];
        root.getLocationOnScreen(rootAt);
        final int[] messageAt = new int[2];
        message.getLocationOnScreen(messageAt);
        final int top = messageAt[1] - rootAt[1];
        return new int[]{top, top + message.getHeight()};
    }

    /** Once the column has its size: under or above the message, then in, as the motion tokens say. */
    private void placeAndEnter()
    {
        if (closing || !window.isShowing())
        {
            return;
        }
        if (keepInRoom())
        {
            root.post(this::placeAndEnter);
            return;
        }
        decor.addOnLayoutChangeListener(resized);
        root.addOnLayoutChangeListener(resized);
        final int top = columnTop();
        column.setTranslationY(top);
        final int messageBottom = messageSpan()[1];

        final Interpolator out = AnimationUtils.loadInterpolator(activity, R.interpolator.kq_ease_out);
        column.setPivotX(held.atEnd ? column.getWidth() : 0f);
        column.setPivotY(top >= messageBottom ? 0f : column.getHeight());
        column.setScaleX(motion.fromScale);
        column.setScaleY(motion.fromScale);
        column.setAlpha(0f);
        column.setVisibility(View.VISIBLE);
        column.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(motion.inMs).setInterpolator(out).start();
        root.animate().alpha(1f).setDuration(motion.inMs).setInterpolator(out)
            .setUpdateListener(dim -> blurComes(out)).start();
        column.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
    }

    /**
     * KHANDAQ (21.12.2026): the phone was turned with the menu up: the menu goes by its message again, as the log shows
     * it now, in the room there is now. It stayed as far down as it was, over the edge of a phone turned on its side.
     */
    private void placeAgain()
    {
        if (closing || !window.isShowing())
        {
            return;
        }
        if (keepInRoom())
        {
            root.post(this::placeAgain);
            return;
        }
        column.setTranslationY(columnTop());
    }

    /**
     * KHANDAQ (MSG-07, 12.12.2026): the button at the end of the quick reactions: the full list of reactions takes the
     * place of the seven and the card, under the message (or above it, as the card stands), over the same dim, as on
     * iOS (B2): one surface at a time. A pick is the reaction and closes it all (react); a tap on the dim beside it
     * closes it (the scrim's close). With no emoji set to draw, the menu stays as it is.
     */
    private void openFullList()
    {
        if (closing || fullList != null || !window.isShowing())
        {
            return;
        }
        final View list = AirReactionList.make(activity, this::react);
        if (list == null)
        {
            return;
        }
        fullList = list;
        if (reactionsShown != null)
        {
            reactionsShown.setVisibility(View.GONE);
        }
        if (cardShown != null)
        {
            cardShown.setVisibility(View.GONE);
        }
        // A tap on the list is the list's, never the dim's under it.
        list.setClickable(true);
        column.animate().cancel();
        column.setScaleX(1f);
        column.setScaleY(1f);
        column.setAlpha(1f);
        list.setAlpha(0f);
        column.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        root.post(this::placeFullList);
    }

    /** Once the list has its size: where the card would stand, then in with a fade in the state time. */
    private void placeFullList()
    {
        final View list = fullList;
        if (closing || list == null || !window.isShowing())
        {
            return;
        }
        if (keepInRoom())
        {
            root.post(this::placeFullList);
            return;
        }
        column.setTranslationY(columnTop());
        list.animate().alpha(1f).setDuration(motion.inMs)
            .setInterpolator(AnimationUtils.loadInterpolator(activity, R.interpolator.kq_ease_out)).start();
        list.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
    }

    /** The menu goes, faded in the tap time (at most the reduced time with reduced motion). */
    private void close()
    {
        if (closing)
        {
            return;
        }
        closing = true;
        letGo();
        column.animate().cancel();
        root.animate().cancel();
        // KHANDAQ (inbox #186): the blur goes at once, as the light of the message does; the dim once the screen under
        // it has drawn itself clear, so it is never seen blurred without its dim.
        endBlurThen(() -> root.animate().alpha(0f).setDuration(motion.outMs).withEndAction(this::dismissNow).start());
    }

    /**
     * KHANDAQ (inbox #186): Back, or a touch beside the window, closes the menu at once, as before: its message is let
     * go at once, and the window goes once the screen under it has drawn itself without the blur.
     */
    private void goAtOnce()
    {
        closing = true;
        letGo();
        column.animate().cancel();
        root.animate().cancel();
        endBlurThen(this::dismissNow);
    }

    private void dismissNow()
    {
        closing = true;
        letGo();
        try
        {
            if (window.isShowing())
            {
                window.dismiss();
            }
        }
        catch (Exception e)
        {
            // The activity went first.
            Log.i(TAG, "dismiss:EE:" + e.getMessage());
        }
        endBlur();
    }

    private void onDismissed()
    {
        endKeyboardWait();
        endBlur();
        decor.removeOnAttachStateChangeListener(decorGone);
        decor.removeOnLayoutChangeListener(resized);
        if (shown == this)
        {
            shown = null;
        }
        letGo();
    }

    /**
     * KHANDAQ (01.12.2026, inbox #102): the menu begins to go, in whichever way: its message is let go at once, without
     * waiting for the fade, out of the selected fill and, when nothing was done, out of the selection. Back, and a
     * screen that goes, close the window without a fade and come here too.
     */
    private void letGo()
    {
        unlight();
        if (!handled)
        {
            // Back, a tap beside the menu: nothing was done, the message is let go.
            ToolbarActionMode.clear_selection();
        }
        handled = true;
    }

    /**
     * KHANDAQ (inbox #186): the blur, if any, comes in as the scrim does, once the window is on the display with the
     * scrim drawn in it (AirMenuBlur.comeIn).
     */
    private void blurComes(final Interpolator curve)
    {
        final AirMenuBlur under = blur;
        if ((under != null) && (root.getAlpha() > 0f))
        {
            under.comeIn(root, motion.inMs, curve);
        }
    }

    /** KHANDAQ (inbox #186): the screen under the menu as it was, whichever way it went; a second time nothing. */
    private void endBlur()
    {
        final AirMenuBlur under = blur;
        blur = null;
        if (under != null)
        {
            under.clear();
        }
    }

    /**
     * KHANDAQ (inbox #186): the screen under the menu as it was at once, and {@code then} once it has drawn itself so
     * (AirMenuBlur.clearThen); at once when nothing is blurred.
     */
    private void endBlurThen(final Runnable then)
    {
        final AirMenuBlur under = blur;
        blur = null;
        if (under == null)
        {
            then.run();
        }
        else
        {
            under.clearThen(then);
        }
    }

    // ---- the message in the selected fill (inbox #102) ----

    /** The list the row stands in, or null. */
    @Nullable
    private static RecyclerView listOf(@Nullable final View row)
    {
        ViewParent parent = (row == null) ? null : row.getParent();
        while ((parent != null) && !(parent instanceof RecyclerView))
        {
            parent = parent.getParent();
        }
        return (RecyclerView) parent;
    }

    /** The message stands in its selected fill and out of the scrim. The menu is up already, so nothing may throw. */
    private void light()
    {
        try
        {
            lit = AirMenuHighlightUi.of(list);
            if (lit != null)
            {
                lit.show(litRows());
                lit.watch(changes);
                decor.getViewTreeObserver().addOnPreDrawListener(follow);
                root.getViewTreeObserver().addOnPreDrawListener(follow);
                // KHANDAQ (inbox #186): what the scrim dims is blurred as well, the lit bubbles kept sharp (cutScrim).
                blur = AirMenuBlur.of(activity, list);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "light:EE:" + e.getMessage());
        }
    }

    /** The bubbles in their own fills again. What the scrim leaves out stays as it is for the fade. */
    private void unlight()
    {
        final AirMenuHighlightUi.Rows rows = lit;
        lit = null;
        if (rows == null)
        {
            return;
        }
        try
        {
            rows.clear();
            rows.unwatch(changes);
            decor.getViewTreeObserver().removeOnPreDrawListener(follow);
            root.getViewTreeObserver().removeOnPreDrawListener(follow);
        }
        catch (Exception e)
        {
            Log.i(TAG, "unlight:EE:" + e.getMessage());
        }
    }

    /** The rows of the message as the log has them now: its own, or all of its album's. */
    private Set<Long> litRows()
    {
        final MediaAlbumUi.Album album = MediaAlbumUi.albumOf(held.group, held.id);
        return AirMenuHighlight.rowsOf(held.id, (album == null) ? null : album.rowIds());
    }

    /** Once the log has told of its change: it may not be changed while it does. */
    private void checkSoon()
    {
        root.post(this::check);
    }

    /** The log changed: a message it holds no more takes its menu with it; an album may have other rows by now. */
    private void check()
    {
        if (lit == null)
        {
            return;
        }
        if (lit.holds(held.id))
        {
            lit.show(litRows());
        }
        else
        {
            close();
        }
    }

    /** The scrim leaves out what the message lights, where it is on the screen now. */
    private void cutScrim()
    {
        if (list == null || !list.isAttachedToWindow() || !root.isAttachedToWindow())
        {
            return;
        }
        final int[] rootAt = new int[2];
        root.getLocationOnScreen(rootAt);
        final int[] decorAt = new int[2];
        decor.getLocationOnScreen(decorAt);
        final List<AirMenuHighlightUi.Cutout> lights = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final AirMenuHighlightUi.Cutout light = AirMenuHighlightUi.seen(list.getChildAt(i));
            if (light != null)
            {
                lights.add(light);
            }
        }
        // KHANDAQ (inbox #186): the blur keeps the same shapes sharp, in the coordinates of the screen's window.
        final AirMenuBlur under = blur;
        if (under != null)
        {
            under.keepSharp(lights);
        }
        for (final AirMenuHighlightUi.Cutout light : lights)
        {
            light.offset(decorAt[0] - rootAt[0], decorAt[1] - rootAt[1]);
        }
        scrim.leaveOut(lights);
        // KHANDAQ (redesign v2, W1): the header stays as it is, undimmed, as the kit's: the dim starts under it.
        final View header = activity.findViewById(R.id.toolbar);
        int clear = 0;
        if ((header != null) && header.isShown())
        {
            final int[] headerAt = new int[2];
            header.getLocationOnScreen(headerAt);
            clear = Math.max(0, headerAt[1] + header.getHeight() - rootAt[1]);
        }
        scrim.clearAbove(clear);
    }

    /** The scrim under the menu, all of the screen but the bubbles the message lights, up to the round of their corners. */
    private static final class Scrim extends ColorDrawable
    {
        private final Paint tipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tips = new Path();
        private List<AirMenuHighlightUi.Cutout> left = Collections.emptyList();
        /** Nothing is dimmed above it, in the scrim's coordinates: the header of the conversation. */
        private int clearAbove = 0;

        Scrim(@ColorInt final int color)
        {
            super(color);
            tipPaint.setColor(color);
        }

        /** {@code lights}, in the scrim's own coordinates, stay undimmed, and nothing else. */
        void leaveOut(final List<AirMenuHighlightUi.Cutout> lights)
        {
            if (!left.equals(lights))
            {
                left = lights;
                tips.reset();
                for (final AirMenuHighlightUi.Cutout light : lights)
                {
                    light.addTips(tips);
                }
                invalidateSelf();
            }
        }

        /** The header, down to {@code top}, stays undimmed. */
        void clearAbove(final int top)
        {
            if (clearAbove != top)
            {
                clearAbove = top;
                invalidateSelf();
            }
        }

        @Override
        public void draw(@NonNull final Canvas canvas)
        {
            final int whole = canvas.save();
            final Rect bounds = getBounds();
            canvas.clipRect(bounds.left, Math.max(bounds.top, clearAbove), bounds.right, bounds.bottom);
            final int saved = canvas.save();
            for (final AirMenuHighlightUi.Cutout light : left)
            {
                canvas.clipOutRect(light.shown());
            }
            super.draw(canvas);
            canvas.restoreToCount(saved);
            // What of each box its bubble does not cover: an edge cut out has no smooth round, one drawn has.
            for (final AirMenuHighlightUi.Cutout light : left)
            {
                final int kept = canvas.save();
                canvas.clipRect(light.shown());
                canvas.drawPath(tips, tipPaint);
                canvas.restoreToCount(kept);
            }
            canvas.restoreToCount(whole);
        }
    }

    // ---- what it shows ----

    /**
     * The card of the items and of the lines under them. KHANDAQ (21.12.2026): its rows scroll in it where the room is
     * too short for all of them (keepInRoom); they ran out of it, the last ones with no height left. A card that holds
     * them all does not scroll.
     */
    private ScrollView card()
    {
        final Resources res = activity.getResources();
        final ScrollView card = new ScrollView(activity)
        {
            // KHANDAQ (21.12.2026): as wide as the room, up to the 400dp of the full list of reactions; on a phone on
            // its side and on a tablet it ran from one side of the screen to the other.
            @Override
            protected void onMeasure(final int widthSpec, final int heightSpec)
            {
                super.onMeasure(AirReactionList.measureWidth(widthSpec, getResources()), heightSpec);
            }
        };
        final GradientDrawable ground = new GradientDrawable();
        ground.setColor(AirUi.color(activity, R.color.kq_raised));
        // KHANDAQ (redesign v2, C03 menu): the kit's box of the menu on Android, radius 24.
        ground.setCornerRadius(res.getDimension(R.dimen.kq_radius_sheet_phone));
        card.setBackground(ground);
        card.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        card.setClipToOutline(true);
        // The elevation token "lift": an overlay, so it casts the shadow of the design.
        card.setElevation(res.getDimension(R.dimen.air_message_menu_elevation));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            card.setOutlineSpotShadowColor(AirUi.color(activity, R.color.kq_shadow));
            card.setOutlineAmbientShadowColor(AirUi.color(activity, R.color.kq_shadow));
        }
        final LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        card.addView(rows, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                      ViewGroup.LayoutParams.WRAP_CONTENT));

        // KHANDAQ (redesign v2, C03 menu): the kit's rows fill the box, a hairline between each two.
        boolean first = true;
        for (final AirMessageMenu.Item item : AirMessageMenu.items(held.facts))
        {
            if (!first)
            {
                rows.addView(hairline(), hairlineParams());
            }
            first = false;
            rows.addView(itemRow(item), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                      ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        // KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): in a group, the line of reactions after the items, where
        // a chat with a person has the line under the menu; the line of the time left goes under it.
        final AirReactionWho.Line line = AirReactionWho.menuLine(held.group, held.privateMessage, held.whoReacted);
        if (line != null)
        {
            rows.addView(hairline(), hairlineParams());
            rows.addView(AirReactionWho.menuRow(activity, line, held.groupId, this::whoReacted),
                         new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                       ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        final String footer = footerText();
        final long now = System.currentTimeMillis();
        final boolean ends = held.autoDeleteEnd > now;
        if (!footer.isEmpty() || ends)
        {
            rows.addView(hairline(), hairlineParams());
        }
        if (!footer.isEmpty())
        {
            rows.addView(footerRow(footer), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (ends)
        {
            // KHANDAQ (task 31): a line of its own under the line of delivery, or alone: "Deletes in 6 days".
            rows.addView(autoDeleteRow(AutoDeleteWords.remaining(activity, held.autoDeleteEnd, now)),
                         new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                       ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return card;
    }

    /** A hairline in the line colour between two rows of the card, as the kit's rows. */
    private View hairline()
    {
        final View line = new View(activity);
        line.setBackgroundColor(AirUi.color(activity, R.color.kq_line));
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return line;
    }

    private LinearLayout.LayoutParams hairlineParams()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.getResources()
                .getDimensionPixelSize(R.dimen.kq_stroke_hairline));
    }

    /**
     * An item: KHANDAQ (redesign v2, C03 menu) the kit's row, 54 at least (menu-row, the kit's .row), 14 in from the
     * sides and 10 over and under, its icon in the action colour 12 before the words; Delete all in the danger colour.
     */
    private View itemRow(final AirMessageMenu.Item item)
    {
        final Resources res = activity.getResources();
        final boolean danger = item == AirMessageMenu.Item.DELETE;
        final LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.air_bg_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
        row.setPaddingRelative(side, vertical, side, vertical);
        row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_menu_row));
        row.setClickable(true);
        row.setFocusable(true);

        final ImageView icon = new ImageView(activity);
        icon.setImageResource(iconOf(item));
        final int tint = danger ? R.color.kq_danger : R.color.kq_accent;
        icon.setImageTintList(ColorStateList.valueOf(AirUi.color(activity, tint)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int iconSize = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        final LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_spacing_row_gap));
        row.addView(icon, iconParams);

        final TextView label = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Body,
                                                 danger ? R.color.kq_danger : R.color.kq_ink);
        label.setText(labelOf(item));
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        AirUi.markAsButton(row);
        row.setContentDescription(activity.getString(labelOf(item)));
        row.setOnClickListener(v -> pick(item));
        return row;
    }

    /**
     * KHANDAQ (MSG-46): the line of reactions tapped: Who reacted opens over the chat with what the line counted, and
     * the menu goes, its message let go as after an item.
     */
    private void whoReacted(final View from)
    {
        if (closing)
        {
            return;
        }
        handled = true;
        AirReactionWho.show(from, held.groupId, held.whoReacted);
        ToolbarActionMode.clear_selection();
        close();
    }

    private View footerRow(final String words)
    {
        final Resources res = activity.getResources();
        final LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_8);
        row.setPaddingRelative(side, vertical, side, vertical);
        // KHANDAQ (21.12.2026): a stop of its own after the items, to which TalkBack scrolls the card.
        ViewCompat.setScreenReaderFocusable(row, true);

        final ImageView mark = new ImageView(activity);
        // The mark the message's own row draws: seen in brand teal, delivered and sending in the muted ink.
        AirTranscript.setMarkIcon(mark, held.status, true);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        final LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(size, size);
        markParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_8));
        row.addView(mark, markParams);

        final TextView text = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        text.setText(words);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** KHANDAQ (task 31): the line of the time left, the clock in the muted ink, as the line of delivery. */
    private View autoDeleteRow(final String words)
    {
        final Resources res = activity.getResources();
        final LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_8);
        row.setPaddingRelative(side, vertical, side, vertical);
        ViewCompat.setScreenReaderFocusable(row, true);
        final ImageView clock = new ImageView(activity);
        clock.setImageResource(R.drawable.kq_ic_clock);
        clock.setImageTintList(ColorStateList.valueOf(AirUi.color(activity, R.color.kq_ink_3)));
        clock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        final LinearLayout.LayoutParams clockParams = new LinearLayout.LayoutParams(size, size);
        clockParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_8));
        row.addView(clock, clockParams);
        final TextView text = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        text.setText(words);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private String footerText()
    {
        final java.util.Locale locale = AirUi.locale(activity);
        final AirMessageMenu.Words words = momentWords(activity, locale);
        // KHANDAQ (X-1): "read", never "seen"; "sent" for one check.
        words.readNoTime = activity.getString(R.string.air_msg_read);
        words.deliveredToday = activity.getString(R.string.air_msg_delivered_today);
        words.deliveredYesterday = activity.getString(R.string.air_msg_delivered_yesterday);
        words.deliveredOn = activity.getString(R.string.air_msg_delivered_on);
        words.deliveredNoTime = activity.getString(R.string.air_delivery_delivered);
        words.sent = activity.getString(R.string.air_delivery_sent);
        words.sending = activity.getString(R.string.air_delivery_sending);
        return AirUi.localDigits(activity, AirMessageMenu.footerText(held.footer, System.currentTimeMillis(),
                                                                     TimeZone.getDefault(), locale, words));
    }

    /** The words a moment is written in, a read's here and a version's in the history of an edit (AirEditHistory). */
    static AirMessageMenu.Words momentWords(final Context context, final java.util.Locale locale)
    {
        final AirMessageMenu.Words words = new AirMessageMenu.Words();
        words.readToday = context.getString(R.string.air_msg_read_today);
        words.readYesterday = context.getString(R.string.air_msg_read_yesterday);
        words.readOn = context.getString(R.string.air_msg_read_on);
        // KHANDAQ (X-9, X-1 3.4): the system's clock in the language's pattern, the day in words, its digits.
        words.timePattern = MessageClock.timePattern(context, locale);
        words.dayPattern = MessageClock.dayPattern(locale, false);
        words.dayYearPattern = MessageClock.dayPattern(locale, true);
        return words;
    }

    /** KHANDAQ (MESSAGE-MENU version 3): a type the chat draws as a picture, a photo or a video. */
    static boolean isPicture(@Nullable final String mime)
    {
        return (mime != null) && (mime.startsWith("image/") || mime.startsWith("video/"));
    }

    @DrawableRes
    static int iconOf(final AirMessageMenu.Item item)
    {
        switch (item)
        {
            case REPLY:
                return R.drawable.ic_msg_action_reply;
            case EDIT:
                return R.drawable.ic_msg_action_edit;
            case PIN:
            case UNPIN:
                return R.drawable.ic_msg_action_pin;
            case COPY_TEXT:
            case COPY_CAPTION:
            case COPY_PHOTO:
                return R.drawable.ic_msg_action_copy;
            case COPY_LINK:
                return R.drawable.ic_msg_action_link;
            case TRANSLATE:
                return R.drawable.ic_msg_action_translate;
            case FORWARD:
                return R.drawable.ic_msg_action_forward;
            case SAVE_TO_SAVED:
                return R.drawable.kq_ic_bookmark;
            case SAVE_TO_PHONE:
            case DOWNLOAD_ALL:
            case SAVE_ALL:
                return R.drawable.ic_msg_action_save;
            case SEND_AGAIN:
                return R.drawable.kq_ic_arrow_up;
            case CANCEL_SENDING:
                return R.drawable.kq_ic_x;
            case DELETE:
                return R.drawable.ic_msg_action_delete;
            case REPORT:
                return R.drawable.ic_msg_action_report;
            case SELECT:
            default:
                return R.drawable.ic_msg_action_select;
        }
    }

    @StringRes
    static int labelOf(final AirMessageMenu.Item item)
    {
        switch (item)
        {
            case REPLY:
                return R.string.chat_reply_action;
            case EDIT:
                return R.string.chat_edit_action;
            case PIN:
                return R.string.air_chat_pin;
            case UNPIN:
                return R.string.air_chat_unpin;
            case COPY_TEXT:
                return R.string.air_msg_copy_text;
            case COPY_LINK:
                return R.string.air_msg_copy_link;
            case COPY_PHOTO:
                return R.string.air_msg_copy_photo;
            case TRANSLATE:
                return R.string.air_msg_translate;
            case FORWARD:
                return R.string.air_msg_forward;
            case SAVE_TO_SAVED:
                return R.string.air_msg_save_to_saved;
            case SAVE_TO_PHONE:
                return R.string.air_file_save;
            case COPY_CAPTION:
                return R.string.album_copy_caption;
            case DOWNLOAD_ALL:
                return R.string.album_download_all;
            case SAVE_ALL:
                return R.string.album_save_all;
            case SEND_AGAIN:
                return R.string.air_file_retry_outgoing;
            case CANCEL_SENDING:
                return R.string.air_tray_cancel;
            case DELETE:
                return R.string.layout___delete;
            case REPORT:
                return R.string.chat_report_action;
            case SELECT:
            default:
                return R.string.air_msg_select;
        }
    }

    // ---- what it does ----

    private void pick(final AirMessageMenu.Item item)
    {
        if (closing)
        {
            return;
        }
        handled = true;
        try
        {
            act(item);
        }
        catch (Exception e)
        {
            Log.i(TAG, "pick:" + item + ":EE:" + e.getMessage());
            ToolbarActionMode.clear_selection();
        }
        close();
    }

    private void act(final AirMessageMenu.Item item)
    {
        final Runnable end = ToolbarActionMode::clear_selection;
        switch (item)
        {
            case REPLY:
                // The quote is built as the selection bar's Reply builds it (HelperReply, ChatReplyPreviewController).
                ToolbarActionMode.perform(activity, R.id.action_reply, end, end);
                break;
            case EDIT:
                // KHANDAQ (task 24): the caption of a picture of ours, by the rules of a text.
                if (held.captionDirect != null)
                {
                    HelperMessageEdit.editDirectCaption(activity, held.captionDirect);
                    end.run();
                    break;
                }
                if (held.captionGroup != null)
                {
                    HelperMessageEdit.editGroupCaption(activity, held.captionGroup);
                    end.run();
                    break;
                }
                ToolbarActionMode.perform(activity, R.id.action_edit, end, end);
                break;
            case DELETE:
                // The question (for me, for everyone) of a person's chat or a group ends the selection when it is
                // answered or let go.
                ToolbarActionMode.perform(activity, R.id.action_delete, end, end);
                break;
            case REPORT:
                // The mail is built from the selection before it ends, as the selection bar's Report does.
                HelperMessageReport.reportSelectedGroupMessage(activity);
                end.run();
                break;
            case PIN:
                MessagePins.pin(MessagePins.prefs(activity), held.chatKey, held.id);
                end.run();
                AirPinnedMessageBar.refreshShown();
                break;
            case UNPIN:
                // KHANDAQ (inbox #110): only this message's pin, of the several the chat may have.
                MessagePins.unpin(MessagePins.prefs(activity), held.chatKey, held.id);
                end.run();
                AirPinnedMessageBar.refreshShown();
                break;
            case COPY_TEXT:
            case COPY_CAPTION:
                copy(activity, held.text, R.string.text_copied_to_clipboard);
                end.run();
                break;
            case COPY_LINK:
                // KHANDAQ (owner task 1, copy link): the link as the message writes it.
                copy(activity, held.link, R.string.link_copied);
                end.run();
                break;
            case COPY_PHOTO:
                // KHANDAQ (MSG-06): the photo itself, through a plain copy the FileProvider hands over (AirPhotoCopy).
                AirPhotoCopy.copy(activity, held.photo);
                end.run();
                break;
            case TRANSLATE:
                translate(activity, held.text);
                end.run();
                break;
            case DOWNLOAD_ALL:
                MediaAlbumActions.downloadAll(activity, held.album);
                end.run();
                break;
            case SAVE_ALL:
                MediaAlbumActions.saveAll(activity, held.album);
                end.run();
                break;
            case SAVE_TO_PHONE:
            {
                // KHANDAQ (docs/MESSAGE-MENU.md 2.2, version 3): asked first as the Save of a file is, then into the
                // gallery the way Save all puts each item there.
                final Object message = held.message;
                final View anchor = held.row;
                end.run();
                if (anchor != null)
                {
                    AirFileEntry.askExport(anchor, () -> MediaAlbumActions.saveOne(activity, message));
                }
                break;
            }
            case SEND_AGAIN:
                MediaAlbumActions.sendAgain(activity, held.album);
                end.run();
                break;
            case CANCEL_SENDING:
                // KHANDAQ (X-1): every item of ours still going or waiting, as the Cancel of each stops it.
                MediaAlbumActions.cancelSending(activity, held.album);
                end.run();
                break;
            case FORWARD:
            {
                // KHANDAQ (inbox #122): to any chats, several at once (AirForwardPicker); an album goes on whole, as one
                // album with its caption. What it is, is taken while the message is still selected.
                final AirForwardSend.Source source = AirForwardSend.sourceOf(activity, held.group,
                                                                             Collections.singletonList(held.id));
                end.run();
                AirForwardPicker.forward(activity, source);
                break;
            }
            case SAVE_TO_SAVED:
            {
                // KHANDAQ (docs/MESSAGE-MENU.md 2.2, version 2): what Forward to Saved Messages would keep there, at
                // once and off the main thread; the person stays in the chat. Taken while the message is selected.
                final AirForwardSend.Source source = AirForwardSend.sourceOf(activity, held.group,
                                                                             Collections.singletonList(held.id));
                end.run();
                AirForwardSend.saveToSaved(activity, source);
                break;
            }
            case SELECT:
            default:
                // The message stays selected: the bar of the selection takes it, and taps add more.
                if (held.group)
                {
                    GroupMessageListActivity.start_selection(activity);
                }
                else
                {
                    MessageListActivity.start_selection(activity);
                }
                break;
        }
    }

    private void react(final String emoji)
    {
        if (closing)
        {
            return;
        }
        handled = true;
        // An album's reaction anchors on item 0 (DESIGN-media-albums.md 5.4).
        HelperMessageReaction.toggleOwnReaction(held.group, held.reactedId(), emoji);
        ToolbarActionMode.clear_selection();
        close();
    }

    /**
     * The whole text, without the reply's header or the mention block, as Copy of the selection copies; or a link of
     * it (owner task 1); or the words of an earlier version (AirEditHistory). {@code copied} is what the toast says.
     */
    static void copy(final Context context, final String original, @StringRes final int copied)
    {
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the removed emoji: Khandaq never hands one on.
        final String text = KhandaqEmojiShown.typed(original);
        if (TextUtils.isEmpty(text) || MainActivity.clipboard == null)
        {
            return;
        }
        MainActivity.clipboard.setPrimaryClip(ClipData.newPlainText("", text));
        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show();
    }

    /** The device translates the text; the app sends it nowhere itself. */
    private static void translate(final Context context, final String text)
    {
        final Intent intent = translateIntent(context, text);
        if (intent == null)
        {
            return;
        }
        try
        {
            context.startActivity(intent);
        }
        catch (ActivityNotFoundException | SecurityException e)
        {
            Log.i(TAG, "translate:EE:" + e.getMessage());
        }
    }

    /**
     * How this device translates {@code text}: Intent.ACTION_TRANSLATE when something takes it (API 29+), else
     * ACTION_PROCESS_TEXT in a chooser of the apps that act on text; null when nothing does (no Translate item).
     */
    @Nullable
    static Intent translateIntent(final Context context, final String text)
    {
        if (context == null || TextUtils.isEmpty(text))
        {
            return null;
        }
        final PackageManager packages = context.getPackageManager();
        Intent translate = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        {
            translate = new Intent(Intent.ACTION_TRANSLATE).putExtra(Intent.EXTRA_TEXT, text);
        }
        final Intent process = new Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain");
        process.putExtra(Intent.EXTRA_PROCESS_TEXT, text);
        process.putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true);
        switch (AirMessageMenu.translation(Build.VERSION.SDK_INT, handled(packages, translate),
                                           handled(packages, process)))
        {
            case TRANSLATE:
                return translate;
            case PROCESS_TEXT:
                return Intent.createChooser(process, context.getString(R.string.air_msg_translate));
            case NONE:
            default:
                return null;
        }
    }

    private static boolean handled(final PackageManager packages, @Nullable final Intent intent)
    {
        if (intent == null)
        {
            return false;
        }
        try
        {
            return !packages.queryIntentActivities(intent, 0).isEmpty();
        }
        catch (Exception e)
        {
            return false;
        }
    }

    // ---- captions ----

    /** The caption of a photo or video of the conversation on screen; null when none. */
    @Nullable
    private static String directCaption(final Message file)
    {
        final Message caption = directCaptionRow(file);
        return caption == null ? null : GroupMentionHelper.cleanForClipboard(caption.text);
    }

    /** KHANDAQ (task 24): the row of the caption the chat draws under {@code file}; null when none. */
    @Nullable
    private static Message directCaptionRow(final Message file)
    {
        final MessageListFragment log = MainActivity.message_list_fragment;
        if (log == null || log.adapter == null)
        {
            return null;
        }
        return log.adapter.captionOf(file);
    }

    /** The caption of a photo or video of the group on screen; null when none. */
    @Nullable
    private static String groupCaption(final GroupMessage file)
    {
        final GroupMessage caption = groupCaptionRow(file);
        return caption == null ? null : GroupMentionHelper.cleanForClipboard(caption.text);
    }

    /** KHANDAQ (task 24): the row of the caption the group draws under {@code file}; null when none. */
    @Nullable
    private static GroupMessage groupCaptionRow(final GroupMessage file)
    {
        final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
        if (log == null || log.adapter == null)
        {
            return null;
        }
        return log.adapter.captionOf(file);
    }
}
