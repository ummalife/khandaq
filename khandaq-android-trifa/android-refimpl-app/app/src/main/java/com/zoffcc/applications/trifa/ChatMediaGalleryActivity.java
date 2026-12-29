package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.ViewCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md): the gallery of a chat, Attachments: its photos and videos, its
 * files and its voice messages, each tab by days, newest first, with what is not on this device marked. The
 * conversation opens it for a result (ChatGalleryReturn) with the chat's key and kind; Show in chat, and a tap on an
 * item that is not here or on a circle, answers RESULT_OK with the message, which the conversation brings up. It reads
 * on a worker (ChatGalleryRead) as it starts and when something tells of a change, at the pace of ChatGalleryPace
 * (PWR-01): it hears what the open chat hears (AirRepository.chatWatcher: a message that came, changed or went, the
 * state of a file; the conversation it covers is stopped meanwhile and takes it back as it comes up again), what a
 * person's chat holds (AutoDeleteFriend.watch), a member of the group hidden or shown, and the next end of an
 * auto-delete. While an item is prepared or comes, its progress alone is read again. Drawing an item reads nothing
 * from the store. As the space locks it closes with every viewer it opened.
 */
public final class ChatMediaGalleryActivity extends AirScreenActivity
        implements GroupHiddenMembers.Listener, ChatVoicePlaybackManager.Listener
{
    private static final String TAG = "trifa.ChatGallery";

    /** The keys of the contract, in one place: ChatGalleryReturn, the conversation's side. */
    static final String EXTRA_MESSAGE_ID = ChatGalleryReturn.EXTRA_MESSAGE_ID;
    static final String EXTRA_CHAT_KEY = ChatGalleryReturn.EXTRA_CHAT_KEY;
    static final String EXTRA_GROUP = ChatGalleryReturn.EXTRA_GROUP;

    private static final int COLUMNS = ChatGalleryMosaic.COLUMNS;

    private static final int TYPE_DAY = 0;
    private static final int TYPE_TILE = 1;
    private static final int TYPE_ROW = 2;
    /** KHANDAQ (redesign v2, W4): the head of the newest day's mosaic, its big tile and the two beside it. */
    private static final int TYPE_MOSAIC = 3;
    /** The stable ids of the heads of mosaics, apart from the days' (-1 less the day) and the items' (their ids). */
    private static final long MOSAIC_IDS = -1_000_000L;
    private static final Object PAYLOAD_PLAYBACK = new Object();
    private static final String STATE_TAB = "chat_gallery_tab";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        final Thread thread = new Thread(r, "air-chat-gallery");
        thread.setDaemon(true);
        return thread;
    });
    /** Reads the length of a voice note once (ChatVoicePlaybackManager keeps it for the session). */
    private final ExecutorService lengths = Executors.newSingleThreadExecutor(r -> {
        final Thread thread = new Thread(r, "air-chat-gallery-length");
        thread.setDaemon(true);
        return thread;
    });
    /** The files of theirs found here by a read: a file once here stays here, and is not looked for again. */
    private final Set<Long> here = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> voiceLengths = new HashMap<>();
    private final Set<String> lengthsAsked = new HashSet<>();
    private final List<WeakReference<Activity>> viewers = new ArrayList<>();
    /** How far an item under way is now, read since the last read of all; by id. */
    private final Map<Long, Integer> progressOf = new HashMap<>();
    /**
     * KHANDAQ (19.12.2026, section 6 item 5): the items whose download a tap started where they stand, drawn coming
     * until the next read says where they are.
     */
    private final Map<Long, ChatGalleryRead.Item> comingNow = new HashMap<>();
    private final ChatGalleryPace pace = new ChatGalleryPace(new ChatGalleryPace.Timer()
    {
        @Override
        public void post(final Runnable step, final long delayMs)
        {
            main.postDelayed(step, delayMs);
        }

        @Override
        public void cancel(final Runnable step)
        {
            main.removeCallbacks(step);
        }
    }, new ChatGalleryPace.Reads()
    {
        @Override
        public void readAll()
        {
            read();
        }

        @Override
        public void readProgress()
        {
            readProgressOnly();
        }
    }, System::currentTimeMillis);
    /** A change told on any thread, posted once to the main thread until it is taken. */
    private final AtomicBoolean changePosted = new AtomicBoolean(false);
    private final Runnable takeChange = () -> {
        changePosted.set(false);
        pace.changed();
    };
    /** What the open chat hears (AirRepository): any message, receipt, file state or chat that changed. */
    private final Runnable chatWatcher = this::changeTold;
    /** What this device holds for a person's chat changed (its timer among it). Called under a lock: it posts. */
    private final AutoDeleteFriend.Watcher heldWatcher = this::heldChanged;

    private String chatKey;
    private boolean group;
    private ChatGallery.Tab tab = ChatGallery.Tab.MEDIA;
    private final TextView[] tabViews = new TextView[ChatGallery.Tab.values().length];
    private RecyclerView list;
    private GridLayoutManager grid;
    private Adapter adapter;
    private RecyclerView.ItemDecoration gaps;
    private RecyclerView.ItemDecoration rules;
    private View message;
    private TextView messageText;
    private View retry;

    @Nullable
    private ChatGalleryRead.Result shown;
    /** Counts the reads of all: a read of the progress begun before the last one is not drawn. */
    private int reads = 0;
    private boolean destroyed = false;
    private boolean closing = false;
    @Nullable
    private String activePath;
    private boolean activePlaying;
    private int activePositionMs;

    /** Closes the gallery and every viewer it opened as the space locks (docs/CHAT-GALLERY.md section 7). */
    private final Application.ActivityLifecycleCallbacks lockWatch = new Application.ActivityLifecycleCallbacks()
    {
        @Override
        public void onActivityCreated(@NonNull final Activity a, @Nullable final Bundle saved)
        {
            if ((a != ChatMediaGalleryActivity.this) && isViewer(a) && (a.getTaskId() == getTaskId()))
            {
                viewers.add(new WeakReference<>(a));
            }
        }

        @Override
        public void onActivityStarted(@NonNull final Activity a)
        {
            // AppLockHelper's own callback ran first: a gate it raised for this start is up already.
            if (!closing && AppLockHelper.isGateUp(a))
            {
                closeForLock();
            }
        }

        @Override
        public void onActivityResumed(@NonNull final Activity a)
        {
        }

        @Override
        public void onActivityPaused(@NonNull final Activity a)
        {
        }

        @Override
        public void onActivityStopped(@NonNull final Activity a)
        {
        }

        @Override
        public void onActivitySaveInstanceState(@NonNull final Activity a, @NonNull final Bundle out)
        {
        }

        @Override
        public void onActivityDestroyed(@NonNull final Activity a)
        {
            for (int i = viewers.size() - 1; i >= 0; i--)
            {
                final Activity viewer = viewers.get(i).get();
                if ((viewer == null) || (viewer == a))
                {
                    viewers.remove(i);
                }
            }
        }
    };

    @Override
    protected int screenTitle()
    {
        return R.string.air_dossier_files;
    }

    @Override
    protected int screenLayout()
    {
        return R.layout.air_chat_gallery;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        final Intent intent = getIntent();
        chatKey = (intent == null) ? null : intent.getStringExtra(EXTRA_CHAT_KEY);
        group = (intent != null) && intent.getBooleanExtra(EXTRA_GROUP, false);
        if (TextUtils.isEmpty(chatKey))
        {
            finish();
            return;
        }
        getApplication().registerActivityLifecycleCallbacks(lockWatch);
        final Toolbar toolbar = findViewById(R.id.air_screen_toolbar);
        toolbar.setSubtitleTextAppearance(this, R.style.TextAppearance_KQ_Caption);
        // KHANDAQ (task 56, level 4): on a person's bars, the bar's second ink.
        toolbar.setSubtitleTextColor(AirBars.colour(this, AirBars.INK_2, R.color.kq_ink_2));
        buildTabs();
        message = findViewById(R.id.chat_gallery_message);
        messageText = findViewById(R.id.chat_gallery_message_text);
        retry = findViewById(R.id.chat_gallery_retry);
        retry.setOnClickListener(v -> {
            message.setVisibility(View.GONE);
            pace.retry();
        });
        list = findViewById(R.id.chat_gallery_list);
        grid = new GridLayoutManager(this, COLUMNS);
        adapter = new Adapter();
        grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup()
        {
            @Override
            public int getSpanSize(final int position)
            {
                // KHANDAQ (redesign v2, W4): a wide last tile of the mosaic takes two columns.
                final Entry entry = adapter.entries.get(position);
                return (entry.type == TYPE_TILE) ? entry.span : COLUMNS;
            }
        });
        list.setLayoutManager(grid);
        list.setAdapter(adapter);
        // A read again changes what it must and nothing moves (reduced motion; a progress stands still).
        list.setItemAnimator(null);
        gaps = new Gaps(mediaGap());
        rules = new AirRowHairline(this);
        list.addItemDecoration(gaps);
        keepTextMeasure(findViewById(R.id.air_screen_root), list);
        if (group)
        {
            GroupHiddenMembers.addListener(this);
        }
        if (savedInstanceState != null)
        {
            final int was = savedInstanceState.getInt(STATE_TAB, 0);
            if ((was > 0) && (was < ChatGallery.Tab.values().length))
            {
                choose(ChatGallery.Tab.values()[was]);
            }
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle out)
    {
        super.onSaveInstanceState(out);
        out.putInt(STATE_TAB, tab.ordinal());
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        if (closing || isFinishing())
        {
            return;
        }
        ChatVoicePlaybackManager.attach(this);
        // The conversation under the gallery let the open chat's watcher go as it paused, and takes it back as it
        // comes up again.
        AirRepository.chatWatcher = chatWatcher;
        if (!group)
        {
            AutoDeleteFriend.watch(heldWatcher);
        }
        pace.start();
    }

    @Override
    protected void onStop()
    {
        pace.stop();
        if (AirRepository.chatWatcher == chatWatcher)
        {
            AirRepository.chatWatcher = null;
        }
        AutoDeleteFriend.unwatch(heldWatcher);
        super.onStop();
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        // A read under way ends by itself and draws nothing; none starts after.
        worker.shutdown();
        lengths.shutdown();
        GroupHiddenMembers.removeListener(this);
        getApplication().unregisterActivityLifecycleCallbacks(lockWatch);
        super.onDestroy();
    }

    @Override
    public void onGroupHiddenMembersChanged(final String groupId, final String memberKey, final boolean hidden)
    {
        if ((groupId != null) && groupId.equalsIgnoreCase(chatKey))
        {
            pace.changed();
        }
    }

    private void heldChanged(@Nullable final String pubkey)
    {
        if ((pubkey != null) && pubkey.equalsIgnoreCase(chatKey))
        {
            changeTold();
        }
    }

    /** A change was told, on any thread: the pace hears of it once on the main thread. */
    private void changeTold()
    {
        if (changePosted.compareAndSet(false, true))
        {
            main.post(takeChange);
        }
    }

    // ---- the tabs ----

    /** The kit's Android tabs: equal, at least 48dp high, the current one in the accent over its 3dp line. */
    private void buildTabs()
    {
        final LinearLayout row = findViewById(R.id.chat_gallery_tabs);
        row.setBackground(line(R.color.kq_line, R.dimen.kq_stroke_hairline));
        final int[] words = {R.string.chat_gallery_tab_media, R.string.air_dossier_files_title,
                             R.string.chat_filter_voice_only};
        for (final ChatGallery.Tab each : ChatGallery.Tab.values())
        {
            final TextView view = new TextView(this);
            view.setText(words[each.ordinal()]);
            view.setGravity(Gravity.CENTER);
            view.setMinHeight(getResources().getDimensionPixelSize(R.dimen.kq_size_target_android));
            final int side = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
            final int top = getResources().getDimensionPixelSize(R.dimen.kq_space_4);
            view.setPadding(side, top, side, top);
            view.setOnClickListener(v -> choose(each));
            tabViews[each.ordinal()] = view;
            row.addView(view, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        markTabs();
    }

    private void markTabs()
    {
        for (final ChatGallery.Tab each : ChatGallery.Tab.values())
        {
            final TextView view = tabViews[each.ordinal()];
            final boolean current = each == tab;
            view.setTextAppearance(current ? R.style.TextAppearance_KQ_Air_LabelStrong
                                           : R.style.TextAppearance_KQ_Air_LabelMedium);
            view.setTextColor(AirUi.color(this, current ? R.color.kq_accent : R.color.kq_ink_2));
            view.setBackground(current ? line(R.color.kq_accent, R.dimen.kq_stroke_rule) : null);
            view.setSelected(current);
        }
    }

    /** A line of the colour {@code colour}, {@code height} high, along the bottom of what it is the ground of. */
    private Drawable line(final int colour, final int height)
    {
        final GradientDrawable fill = new GradientDrawable();
        fill.setColor(AirUi.color(this, colour));
        final LayerDrawable layers = new LayerDrawable(new Drawable[]{fill});
        layers.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        layers.setLayerHeight(0, getResources().getDimensionPixelSize(height));
        return layers;
    }

    private void choose(final ChatGallery.Tab next)
    {
        if (next == tab)
        {
            return;
        }
        tab = next;
        markTabs();
        list.removeItemDecoration(gaps);
        list.removeItemDecoration(rules);
        list.addItemDecoration((tab == ChatGallery.Tab.MEDIA) ? gaps : rules);
        draw();
        list.scrollToPosition(0);
    }

    // ---- reading ----

    /** Reads every item of the chat on the worker; the answer goes to the screen and to the pace. */
    private void read()
    {
        if (destroyed || closing)
        {
            return;
        }
        reads++;
        final Context context = this;
        final String key = chatKey;
        final boolean ofGroup = group;
        final long now = System.currentTimeMillis();
        final TimeZone zone = TimeZone.getDefault();
        try
        {
            worker.execute(() -> {
                ChatGalleryRead.Result result = null;
                try
                {
                    result = ChatGalleryRead.read(context, key, ofGroup, now, zone, here);
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "read:EE:" + e);
                }
                final ChatGalleryRead.Result found = result;
                main.post(() -> {
                    if (!destroyed)
                    {
                        take(found);
                    }
                });
            });
        }
        catch (java.util.concurrent.RejectedExecutionException ignored)
        {
            // Destroyed meanwhile.
        }
    }

    private void take(@Nullable final ChatGalleryRead.Result result)
    {
        if (result == null)
        {
            if (shown == null)
            {
                say(R.string.chat_gallery_read_failed, true);
            }
            pace.allFailed();
            return;
        }
        if (result.gone)
        {
            // The chat went (section 2, item 5): nothing of it stays open.
            finish();
            return;
        }
        final boolean changed = (shown == null) || !shown.signature.equals(result.signature) || !progressOf.isEmpty()
                                || !comingNow.isEmpty();
        progressOf.clear();
        comingNow.clear();
        shown = result;
        final Toolbar toolbar = findViewById(R.id.air_screen_toolbar);
        toolbar.setSubtitle(result.title);
        if (changed)
        {
            draw();
        }
        pace.allRead(result.underWay, result.nextEndMs);
    }

    /** Reads how far the items under way are, they alone, on the worker (PWR-01). */
    private void readProgressOnly()
    {
        final ChatGalleryRead.Result base = shown;
        if (destroyed || closing || (base == null) || base.moving.isEmpty())
        {
            pace.progressRead(false, false);
            return;
        }
        final int read = reads;
        final Context context = this;
        final boolean ofGroup = group;
        try
        {
            worker.execute(() -> {
                ChatGalleryRead.Progress progress = null;
                try
                {
                    progress = ChatGalleryRead.progress(context, ofGroup, base.moving, here);
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "progress:EE:" + e);
                }
                final ChatGalleryRead.Progress found = progress;
                main.post(() -> {
                    if (destroyed)
                    {
                        return;
                    }
                    if (found == null)
                    {
                        // Not read this time: again at the next step.
                        pace.progressRead(false, true);
                        return;
                    }
                    if (read == reads)
                    {
                        showProgress(found.percents);
                    }
                    pace.progressRead(found.stateChanged, found.underWay);
                });
            });
        }
        catch (java.util.concurrent.RejectedExecutionException ignored)
        {
            // Destroyed meanwhile.
        }
    }

    /** The marks of the items whose progress moved say it, and nothing else is drawn again. */
    private void showProgress(final Map<Long, Integer> percents)
    {
        for (final Map.Entry<Long, Integer> each : percents.entrySet())
        {
            final Integer was = progressOf.get(each.getKey());
            if (each.getValue().equals(was))
            {
                continue;
            }
            progressOf.put(each.getKey(), each.getValue());
            adapter.itemChanged(each.getKey());
        }
    }

    private void draw()
    {
        if (shown == null)
        {
            return;
        }
        final List<ChatGallery.Section<ChatGalleryRead.Item>> sections = shown.tabs.get(tab.ordinal());
        adapter.show(entries(sections));
        if (sections.isEmpty())
        {
            say(R.string.chat_gallery_empty, false);
        }
        else
        {
            message.setVisibility(View.GONE);
        }
    }

    private void say(final int words, final boolean withRetry)
    {
        messageText.setText(words);
        retry.setVisibility(withRetry ? View.VISIBLE : View.GONE);
        message.setVisibility(View.VISIBLE);
    }

    /** One entry of the list: a day's mark over the tiles, a tile, or a row with its day's mark when it is the first. */
    private static final class Entry
    {
        final int type;
        final long stableId;
        @Nullable
        final ChatGalleryRead.Item item;
        @Nullable
        final String day;
        /** A tile: its column, its row in its day's block, and the corners of the block it stands at. */
        int column;
        int rowInDay;
        /** KHANDAQ (redesign v2, W4): the columns it takes, 2 for a wide one, one row high (ChatGalleryMosaic). */
        int span = 1;
        boolean wide;
        /** The head of a mosaic: its big tile and the two beside it. */
        @Nullable
        Entry[] trio;
        boolean topStart;
        boolean topEnd;
        boolean bottomStart;
        boolean bottomEnd;

        Entry(final int type, final long stableId, @Nullable final ChatGalleryRead.Item item,
              @Nullable final String day)
        {
            this.type = type;
            this.stableId = stableId;
            this.item = item;
            this.day = day;
        }
    }

    private List<Entry> entries(final List<ChatGallery.Section<ChatGalleryRead.Item>> sections)
    {
        final List<Entry> out = new ArrayList<>();
        // KHANDAQ (redesign v2, W4): the newest day is the kit's mosaic (ChatGalleryMosaic), the days newest first.
        boolean newest = true;
        for (final ChatGallery.Section<ChatGalleryRead.Item> section : sections)
        {
            final String day = AirTranscript.dayText(this, section.timeMs);
            if (tab == ChatGallery.Tab.MEDIA)
            {
                out.add(new Entry(TYPE_DAY, -1L - section.day, null, day));
                final List<ChatGalleryMosaic.Place> places = ChatGalleryMosaic.places(section.items.size(), newest);
                Entry[] trio = null;
                for (int i = 0; i < places.size(); i++)
                {
                    final ChatGalleryMosaic.Place place = places.get(i);
                    final ChatGalleryRead.Item item = shownAs(section.items.get(i));
                    final Entry tile = new Entry(TYPE_TILE, item.id, item, day);
                    tile.column = place.column;
                    tile.rowInDay = place.row;
                    tile.span = place.span;
                    tile.wide = place.wide;
                    tile.topStart = place.topStart;
                    tile.topEnd = place.topEnd;
                    tile.bottomStart = place.bottomStart;
                    tile.bottomEnd = place.bottomEnd;
                    if (place.big)
                    {
                        trio = new Entry[ChatGalleryMosaic.LEAST];
                    }
                    if ((trio != null) && (i < ChatGalleryMosaic.LEAST))
                    {
                        // The big tile and the two beside it stand together, as one entry the width of the grid.
                        trio[i] = tile;
                        if (i == ChatGalleryMosaic.LEAST - 1)
                        {
                            final Entry head = new Entry(TYPE_MOSAIC, MOSAIC_IDS - section.day, trio[0].item, day);
                            head.trio = trio;
                            out.add(head);
                        }
                        continue;
                    }
                    out.add(tile);
                }
            }
            else
            {
                boolean first = true;
                for (final ChatGalleryRead.Item read : section.items)
                {
                    final ChatGalleryRead.Item item = shownAs(read);
                    out.add(new Entry(TYPE_ROW, item.id, item, first ? day : null));
                    first = false;
                }
            }
            newest = false;
        }
        return out;
    }

    // ---- a tap, and Show in chat ----

    private void tap(final ChatGalleryRead.Item item)
    {
        switch (item.tap)
        {
            case VIEW:
                view(item);
                break;
            case OPEN:
                open(item);
                break;
            case PLAY:
                play(item);
                break;
            case MESSAGE:
            default:
                final ChatGallery.InPlace action = ChatGallery.inPlace(item.state);
                if (action == null)
                {
                    // A circle (section 6, item 4).
                    toMessage(item);
                }
                else
                {
                    inPlace(action, item);
                }
                break;
        }
    }

    /** The item as the screen draws it: coming, where a tap started its download since the last read. */
    private ChatGalleryRead.Item shownAs(final ChatGalleryRead.Item item)
    {
        final ChatGalleryRead.Item coming = comingNow.get(item.id);
        return (coming != null) ? coming : item;
    }

    /**
     * KHANDAQ (19.12.2026, section 6 item 1; Khandaq Testers 9617, inbox #233): a photo or a video opens in the viewer,
     * which pages through every photo and video of Photos and videos that is here, in the gallery's order; an album's
     * item says its place among the album's items that are here, with the album's caption. It paged through an album
     * only, and an item alone did not page.
     */
    private void view(final ChatGalleryRead.Item item)
    {
        final List<ChatGallery.Section<ChatGalleryRead.Item>> media = (shown == null)
                                                                       ? null
                                                                       : shown.tabs.get(ChatGallery.Tab.MEDIA.ordinal());
        final List<ChatGallery.Page<ChatGalleryRead.Item>> pages = (media == null)
                ? new ArrayList<>()
                : ChatGallery.viewerPages(media, ChatMediaGalleryActivity::viewable, each -> each.album);
        final List<Object> rows = new ArrayList<>(pages.size());
        final List<int[]> places = new ArrayList<>(pages.size());
        final List<String> captions = new ArrayList<>(pages.size());
        final Map<MediaAlbumUi.Album, String> captionOf = new HashMap<>();
        int at = -1;
        for (final ChatGallery.Page<ChatGalleryRead.Item> page : pages)
        {
            if (page.item.id == item.id)
            {
                at = rows.size();
            }
            rows.add(page.item.row);
            places.add((page.count > 0) ? new int[]{page.place, page.count} : null);
            final MediaAlbumUi.Album album = page.item.album;
            if (album == null)
            {
                captions.add(null);
            }
            else
            {
                // One read of each album's caption for all its items.
                if (!captionOf.containsKey(album))
                {
                    captionOf.put(album, album.captionText(this));
                }
                captions.add(captionOf.get(album));
            }
        }
        if (at < 0)
        {
            open(item);
            return;
        }
        MediaAlbumViewer.pages(this, rows, places, captions, at);
    }

    /** A page of the viewer: a photo or a video that is here. */
    static boolean viewable(final ChatGalleryRead.Item item)
    {
        return (item.tap == ChatGallery.Tap.VIEW) && (item.state == ChatGallery.State.HERE)
               && ((item.kind == ChatGallery.Kind.PHOTO) || (item.kind == ChatGallery.Kind.VIDEO));
    }

    /**
     * KHANDAQ (19.12.2026, section 6 item 5; Khandaq Testers 9617, inbox #233): an item that is not here does where it
     * stands what its entry offers, the gallery staying open; it went to its message. Show in chat stays the way there.
     */
    private void inPlace(final ChatGallery.InPlace action, final ChatGalleryRead.Item item)
    {
        switch (action)
        {
            case WAIT:
                // On its way: its ring says how far it came.
                return;
            case SHOW:
                // A file of Khandaq Community held before its Show: Android holds none (it is not shown before its
                // bytes come), so it goes to its entry, whose Show shows it.
                toMessage(item);
                return;
            case DOWNLOAD:
            default:
                download(item);
        }
    }

    /**
     * The download its entry's Download or Download again starts, only with room for it here (docs/LARGE-FILES.md
     * section 2; the words of the conversation's no room): a person's file accepted (it waits for the person while they
     * are away and goes on when they are back: the gallery says so), or asked of its sender again; a member's file asked
     * of its sender alone, not while they are offline (the words of its entry's note). The item stands coming at once.
     */
    private void download(final ChatGalleryRead.Item item)
    {
        final String noRoom = noRoomWords(item);
        if (noRoom != null)
        {
            sayOver(noRoom);
            return;
        }
        if (item.row instanceof GroupMessage)
        {
            final GroupMessage g = (GroupMessage) item.row;
            if (!HelperGroup.is_group_message_sender_online(g))
            {
                sayOver(senderOfflineWords(this, g));
                return;
            }
            // The entry's Accept and Download again (AirFileEntry.applyGroupState): one call.
            ChatTransferProgressHelper.groupCallbacks(this, g, false).onRetry();
        }
        else if (item.row instanceof Message)
        {
            final Message m = (Message) item.row;
            if (item.state == ChatGallery.State.WAITING)
            {
                // The entry's Accept (MessageListHolder_file_incoming_state_pause_not_yet_accepted).
                final FileRowFacts.Facts drawn = FileRowFacts.drawnFrom(m);
                FileRowFacts.whenKnown(m, drawn, () -> HelperFiletransfer.accept_incoming_filetransfer_by_person(m));
            }
            else
            {
                // The entry's Download again.
                ChatTransferProgressHelper.directCallbacks(this, list, m, false).onRetry();
            }
            if (!HelperFiletransfer.is_dm_sender_online(m.tox_friendpubkey))
            {
                sayOver(getString(R.string.air_file_waits_connection));
            }
        }
        else
        {
            return;
        }
        comingNow.put(item.id, item.coming());
        draw();
        pace.changed();
    }

    /** The words of no room for the rest of {@code item}'s bytes here, as the conversation says them; null with room. */
    @Nullable
    private String noRoomWords(final ChatGalleryRead.Item item)
    {
        final long needed = Math.max(0L, item.sizeBytes - item.doneBytes);
        final long free = OutgoingFileLimit.freeBytes(getDir("vfs", MODE_PRIVATE).getAbsolutePath());
        if ((item.sizeBytes <= 0L) || !OutgoingFileLimit.noSpace(needed, free))
        {
            return null;
        }
        return OutgoingFileLimit.noSpaceWords(getString(R.string.air_file_no_space_format), item.fileName,
                                              AirByteSize.text(this, LargeFileRules.freeSpaceNeeded(needed)),
                                              AirByteSize.text(this, free));
    }

    /** Words over the gallery, where the person is, as the conversation says them: a toast. */
    private void sayOver(final String words)
    {
        AirToast.show(findViewById(R.id.air_screen_root), words);
    }

    /**
     * What a tap on a member's file says while its sender is offline: the note of its entry (AirFileEntry.stoppedText),
     * by the member's name, or by "its sender" for a row of the history whose author nobody confirmed, which names
     * nobody outside its bubble (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5).
     */
    static String senderOfflineWords(final Context context, final GroupMessage g)
    {
        return AirFileEntry.stoppedText(context, LargeFileRules.StoppedNote.SENDER_OFFLINE,
                                        AirFileEntry.groupSenderNamed(context, g));
    }

    /** Opens a file that is here as a tap on its entry does: the viewer, the PDF reader or another app. */
    private void open(final ChatGalleryRead.Item item)
    {
        if (item.row instanceof Message)
        {
            ChatMediaHelper.openMessageMedia(this, (Message) item.row, item.exportPath);
        }
        else if (item.row instanceof GroupMessage)
        {
            // Here already: the opener of a group's file starts no download for it.
            ChatMediaHelper.openGroupMessageMedia(this, (GroupMessage) item.row, null);
        }
    }

    /** A voice note or an audio file plays in its row with the one player of the app, or pauses. */
    private void play(final ChatGalleryRead.Item item)
    {
        if (item.path == null)
        {
            toMessage(item);
            return;
        }
        if (ChatVoicePlaybackManager.isActivePath(item.path) && ChatVoicePlaybackManager.isPlaying())
        {
            ChatVoicePlaybackManager.pause();
        }
        else
        {
            ChatVoicePlaybackManager.play(item.path, item.vfs);
        }
    }

    /** The gallery closes and the conversation brings the message up (section 6, item 7). */
    private void toMessage(final ChatGalleryRead.Item item)
    {
        setResult(RESULT_OK, result(item.id, chatKey, group));
        finish();
    }

    /** The answer of Show in chat: the message {@code id} of the chat {@code chatKey}, a group's or not. */
    static Intent result(final long id, final String chatKey, final boolean group)
    {
        return new Intent().putExtra(EXTRA_MESSAGE_ID, id).putExtra(EXTRA_CHAT_KEY, chatKey)
                           .putExtra(EXTRA_GROUP, group);
    }

    /** The menu of an item: one choice, Show in chat. */
    private void menu(final View anchor, final ChatGalleryRead.Item item)
    {
        final PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(Menu.NONE, R.id.chat_gallery_show_in_chat, Menu.NONE, R.string.chat_gallery_show_in_chat);
        popup.setOnMenuItemClickListener(choice -> {
            toMessage(item);
            return true;
        });
        popup.show();
    }

    /** A long press, a context click, the keyboard's menu key and the screen reader's action offer the menu. */
    private void offerMenu(final View view, final ChatGalleryRead.Item item)
    {
        view.setOnLongClickListener(v -> {
            menu(v, item);
            return true;
        });
        view.setOnContextClickListener(v -> {
            menu(v, item);
            return true;
        });
        view.setOnKeyListener((v, keyCode, event) -> {
            if ((keyCode == KeyEvent.KEYCODE_MENU) && (event.getAction() == KeyEvent.ACTION_UP))
            {
                menu(v, item);
                return true;
            }
            return false;
        });
        final Object was = view.getTag(R.id.chat_gallery_show_in_chat);
        if (was instanceof Integer)
        {
            ViewCompat.removeAccessibilityAction(view, (Integer) was);
        }
        final int action = ViewCompat.addAccessibilityAction(view, getString(R.string.chat_gallery_show_in_chat),
                                                             (v, arguments) -> {
                                                                 toMessage(item);
                                                                 return true;
                                                             });
        view.setTag(R.id.chat_gallery_show_in_chat, action);
    }

    // ---- the lock ----

    private static boolean isViewer(final Activity a)
    {
        return (a instanceof MediaViewerActivity) || (a instanceof ImageviewerActivity)
               || (a instanceof ImageviewerActivity_SD) || (a instanceof PdfViewerActivity);
    }

    /** The space locked: the viewers this gallery opened and the gallery close; after the PIN the chat is there. */
    private void closeForLock()
    {
        closing = true;
        for (final WeakReference<Activity> ref : new ArrayList<>(viewers))
        {
            final Activity viewer = ref.get();
            if ((viewer != null) && !viewer.isFinishing())
            {
                viewer.finish();
            }
        }
        viewers.clear();
        finish();
    }

    // ---- the player ----

    @Override
    public void onVoicePlaybackTick(final String path, final boolean playing, final int positionMs)
    {
        if (destroyed || (adapter == null))
        {
            return;
        }
        final String before = activePath;
        final boolean changed = !TextUtils.equals(before, path) || (playing != activePlaying)
                                || ((positionMs / 1000) != (activePositionMs / 1000));
        activePath = path;
        activePlaying = playing;
        activePositionMs = positionMs;
        if (changed && (tab != ChatGallery.Tab.MEDIA))
        {
            adapter.playbackOf(before);
            if (!TextUtils.equals(before, path))
            {
                adapter.playbackOf(path);
            }
        }
    }

    private void askLength(final ChatGalleryRead.Item item)
    {
        final String path = item.path;
        if ((path == null) || voiceLengths.containsKey(path) || !lengthsAsked.add(path))
        {
            return;
        }
        final boolean vfs = item.vfs;
        try
        {
            lengths.execute(() -> {
                final int ms = ChatVoicePlaybackManager.durationMs(path, vfs);
                main.post(() -> {
                    if (!destroyed)
                    {
                        voiceLengths.put(path, ms);
                        adapter.playbackOf(path);
                    }
                });
            });
        }
        catch (java.util.concurrent.RejectedExecutionException ignored)
        {
            // Destroyed meanwhile.
        }
    }

    // ---- the words of an item ----

    @Nullable
    private String percentText(final ChatGalleryRead.Item item)
    {
        final Integer now = progressOf.get(item.id);
        final int percent = (now != null) ? now : item.percent;
        return (percent < 0) ? null : AirUi.localDigits(this, String.format(Locale.ROOT, "%d%%", percent));
    }

    /** Its state as its entry says it, for the screen reader; null for one that is here. */
    @Nullable
    private String stateWords(final ChatGalleryRead.Item item)
    {
        switch (item.state)
        {
            case PREPARING:
                return join(SpokenJoin.of(this), getString(R.string.air_file_preparing), percentText(item));
            case WAITING:
                return getString(R.string.air_file_accept);
            case COMING:
                return percentText(item);
            case STOPPED:
                return getString(R.string.air_file_failed_incoming);
            case HERE:
            case UNSHOWN:
            default:
                return null;
        }
    }

    /** What an item is, as its entry says it. */
    private String kindWords(final ChatGalleryRead.Item item)
    {
        switch (item.kind)
        {
            case PHOTO:
                return getString(R.string.media_label_photo);
            case VIDEO:
                return getString(R.string.media_label_video);
            case VOICE:
                return getString(R.string.voice_message_label);
            case CIRCLE:
                return getString(R.string.circle_kind);
            case FILE:
            default:
                return item.name;
        }
    }

    @Nullable
    private String lengthOf(final ChatGalleryRead.Item item)
    {
        if (item.kind == ChatGallery.Kind.CIRCLE)
        {
            return (item.circleMs > 0L) ? AirUi.localDigits(this, MediaAlbum.videoLength(item.circleMs)) : null;
        }
        final Integer ms = (item.path == null) ? null : voiceLengths.get(item.path);
        return ((ms == null) || (ms <= 0)) ? null : AirUi.localDigits(this, MediaAlbum.videoLength(ms));
    }

    private static String join(final SpokenJoin separators, final String... parts)
    {
        final StringBuilder out = new StringBuilder();
        for (final String part : parts)
        {
            if (TextUtils.isEmpty(part))
            {
                continue;
            }
            if (out.length() > 0)
            {
                out.append(separators.parts);
            }
            out.append(part);
        }
        return out.toString();
    }

    @DrawableRes
    private static int markGlyph(final ChatGallery.State state)
    {
        switch (state)
        {
            case STOPPED:
                return R.drawable.kq_ic_refresh_cw;
            case UNSHOWN:
                return R.drawable.kq_ic_eye;
            case WAITING:
            default:
                return R.drawable.kq_ic_download;
        }
    }

    // ---- the list ----

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private List<Entry> entries = Collections.emptyList();

        Adapter()
        {
            setHasStableIds(true);
        }

        void show(final List<Entry> next)
        {
            entries = next;
            notifyDataSetChanged();
        }

        /** The entries of the item {@code id} draw again (its progress moved). */
        void itemChanged(final long id)
        {
            for (int i = 0; i < entries.size(); i++)
            {
                if (holds(entries.get(i), id))
                {
                    notifyItemChanged(i, PAYLOAD_PLAYBACK);
                }
            }
        }

        /** Whether {@code entry} shows the item {@code id}: itself, or one of the tiles of a mosaic's head. */
        private boolean holds(final Entry entry, final long id)
        {
            if (entry.trio != null)
            {
                for (final Entry tile : entry.trio)
                {
                    if ((tile.item != null) && (tile.item.id == id))
                    {
                        return true;
                    }
                }
                return false;
            }
            return (entry.item != null) && (entry.item.id == id);
        }

        /** The rows of the file at {@code path} draw their Play and length again. */
        void playbackOf(@Nullable final String path)
        {
            if (path == null)
            {
                return;
            }
            for (int i = 0; i < entries.size(); i++)
            {
                final ChatGalleryRead.Item item = entries.get(i).item;
                if ((entries.get(i).type == TYPE_ROW) && (item != null) && path.equals(item.path))
                {
                    notifyItemChanged(i, PAYLOAD_PLAYBACK);
                }
            }
        }

        @Override
        public int getItemCount()
        {
            return entries.size();
        }

        @Override
        public int getItemViewType(final int position)
        {
            return entries.get(position).type;
        }

        @Override
        public long getItemId(final int position)
        {
            return entries.get(position).stableId;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int type)
        {
            if (type == TYPE_TILE)
            {
                return new TileHolder(new TileView(parent.getContext()));
            }
            if (type == TYPE_MOSAIC)
            {
                return new MosaicHolder(new MosaicView(parent.getContext(), mediaGap()));
            }
            if (type == TYPE_ROW)
            {
                return new RowHolder(LayoutInflater.from(parent.getContext())
                                                   .inflate(R.layout.air_chat_gallery_row, parent, false));
            }
            final TextView day = new TextView(parent.getContext());
            day.setTextAppearance(R.style.TextAppearance_KQ_Air_BodyStrong);
            day.setTextColor(AirUi.color(parent.getContext(), R.color.kq_ink));
            day.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            day.setPaddingRelative(0, getResources().getDimensionPixelSize(R.dimen.kq_space_20), 0,
                                   getResources().getDimensionPixelSize(R.dimen.kq_space_10));
            ViewCompat.setAccessibilityHeading(day, true);
            day.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerView.ViewHolder(day)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position,
                                     @NonNull final List<Object> payloads)
        {
            if (payloads.contains(PAYLOAD_PLAYBACK) && (holder instanceof RowHolder))
            {
                ((RowHolder) holder).playback(entries.get(position));
                return;
            }
            onBindViewHolder(holder, position);
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final Entry entry = entries.get(position);
            if (holder instanceof TileHolder)
            {
                ((TileHolder) holder).bind(entry);
            }
            else if (holder instanceof MosaicHolder)
            {
                ((MosaicHolder) holder).bind(entry);
            }
            else if (holder instanceof RowHolder)
            {
                ((RowHolder) holder).bind(entry);
            }
            else
            {
                ((TextView) holder.itemView).setText(entry.day);
            }
        }
    }

    /** A tile of Photos and videos. */
    private final class TileHolder extends RecyclerView.ViewHolder
    {
        private final TileView tile;

        TileHolder(final TileView tile)
        {
            super(tile);
            this.tile = tile;
        }

        void bind(final Entry entry)
        {
            // KHANDAQ (redesign v2, W4): a wide last tile of the mosaic is one row high.
            tile.wide(entry.wide ? mediaGap() : -1);
            bindTile(tile, entry);
        }
    }

    /** KHANDAQ (redesign v2, W4): the head of the newest day's mosaic, its three tiles each as a tile of its own. */
    private final class MosaicHolder extends RecyclerView.ViewHolder
    {
        private final MosaicView mosaic;

        MosaicHolder(final MosaicView mosaic)
        {
            super(mosaic);
            this.mosaic = mosaic;
        }

        void bind(final Entry entry)
        {
            if (entry.trio == null)
            {
                return;
            }
            for (int i = 0; i < mosaic.tiles.length; i++)
            {
                bindTile(mosaic.tiles[i], entry.trio[i]);
            }
        }
    }

    /** A tile shows its item: its corners, its picture or plate, what TalkBack says, a tap and its menu. */
    private void bindTile(final TileView tile, @Nullable final Entry entry)
    {
        final ChatGalleryRead.Item item = (entry == null) ? null : entry.item;
        if (item == null)
        {
            return;
        }
        tile.corners(entry.topStart, entry.topEnd, entry.bottomStart, entry.bottomEnd);
        final boolean isHere = item.state == ChatGallery.State.HERE;
        final String spoken = join(SpokenJoin.of(this), kindWords(item), stateWords(item),
                                   item.preview ? getString(R.string.air_history_preview_only) : null,
                                   entry.day, item.time);
        tile.show(item, isHere, isHere ? null : percentText(item), spoken);
        tile.setOnClickListener(v -> tap(item));
        offerMenu(tile, item);
    }

    /** The gap between the tiles (spacing.media-gap). */
    private int mediaGap()
    {
        return getResources().getDimensionPixelSize(R.dimen.kq_spacing_media_gap);
    }

    /**
     * KHANDAQ (redesign v2, W4): the head of the kit's mosaic (.mm-large-grid): the big tile, two columns and two rows
     * with the gap between them, at the start; the two others one above the other at the end, as wide as a column.
     */
    private static final class MosaicView extends ViewGroup
    {
        final TileView[] tiles = new TileView[ChatGalleryMosaic.LEAST];
        private final int gap;

        MosaicView(final Context context, final int gap)
        {
            super(context);
            this.gap = gap;
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
            for (int i = 0; i < tiles.length; i++)
            {
                tiles[i] = new TileView(context);
                addView(tiles[i]);
            }
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            final int cell = Math.max(0, (width - (COLUMNS - 1) * gap) / COLUMNS);
            final int big = Math.max(0, width - cell - gap);
            tiles[0].measure(MeasureSpec.makeMeasureSpec(big, MeasureSpec.EXACTLY),
                             MeasureSpec.makeMeasureSpec(big, MeasureSpec.EXACTLY));
            for (int i = 1; i < tiles.length; i++)
            {
                tiles[i].measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                                 MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(width, big);
        }

        @Override
        protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
        {
            final boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            final int width = r - l;
            final int big = tiles[0].getMeasuredWidth();
            final int cell = tiles[1].getMeasuredWidth();
            final int bigLeft = rtl ? width - big : 0;
            tiles[0].layout(bigLeft, 0, bigLeft + big, big);
            final int smallLeft = rtl ? 0 : width - cell;
            tiles[1].layout(smallLeft, 0, smallLeft + cell, cell);
            tiles[2].layout(smallLeft, big - cell, smallLeft + cell, big);
        }
    }

    /** A row of Files or Voice messages. */
    private final class RowHolder extends RecyclerView.ViewHolder
    {
        private final TextView day;
        private final View row;
        private final ImageView glyph;
        private final ImageView circle;
        private final TextView progress;
        private final TextView name;
        private final TextView meta;
        @Nullable
        private String circleShown;

        RowHolder(final View view)
        {
            super(view);
            day = view.findViewById(R.id.chat_gallery_day);
            row = view.findViewById(R.id.chat_gallery_row);
            glyph = view.findViewById(R.id.chat_gallery_glyph);
            circle = view.findViewById(R.id.chat_gallery_circle);
            progress = view.findViewById(R.id.chat_gallery_progress);
            name = view.findViewById(R.id.chat_gallery_name);
            meta = view.findViewById(R.id.chat_gallery_meta);
            ViewCompat.setAccessibilityHeading(day, true);
            circle.setClipToOutline(true);
            circle.setOutlineProvider(new ViewOutlineProvider()
            {
                @Override
                public void getOutline(final View v, final Outline outline)
                {
                    outline.setOval(0, 0, v.getWidth(), v.getHeight());
                }
            });
        }

        void bind(final Entry entry)
        {
            final ChatGalleryRead.Item item = entry.item;
            if (item == null)
            {
                return;
            }
            day.setVisibility((entry.day != null) ? View.VISIBLE : View.GONE);
            day.setText(entry.day);
            name.setText(kindWords(item));
            final boolean isHere = item.state == ChatGallery.State.HERE;
            if ((item.kind == ChatGallery.Kind.CIRCLE) && isHere && (item.mediaPath != null))
            {
                final String key = item.id + ":" + item.mediaPath;
                if (!key.equals(circleShown))
                {
                    circleShown = key;
                    // KHANDAQ (task 47): the circle's cover, as the conversation shows it.
                    ChatMediaHelper.bindCirclePreview(row.getContext(), item.mediaPath, item.id, item.exportPath,
                                                      circle, durationMs -> {
                                                      }, false);
                }
                circle.setVisibility(View.VISIBLE);
            }
            else
            {
                if (circleShown != null)
                {
                    GlideApp.with(row.getContext()).clear(circle);
                    circle.setImageDrawable(null);
                    circleShown = null;
                }
                circle.setVisibility(View.GONE);
            }
            if (isHere && (item.tap == ChatGallery.Tap.PLAY) && (item.kind == ChatGallery.Kind.VOICE))
            {
                askLength(item);
            }
            row.setOnClickListener(v -> tap(item));
            offerMenu(row, item);
            playback(entry);
        }

        /** What changes as the player plays: Play or Pause, the length or how far it is, and the words. */
        void playback(final Entry entry)
        {
            final ChatGalleryRead.Item item = entry.item;
            if (item == null)
            {
                return;
            }
            final boolean isHere = item.state == ChatGallery.State.HERE;
            final boolean active = (item.path != null) && item.path.equals(activePath);
            final boolean playing = active && activePlaying;
            final String percent = isHere ? null : percentText(item);
            progress.setVisibility((percent != null) ? View.VISIBLE : View.GONE);
            progress.setText(percent);
            final boolean pictured = isHere && (item.kind == ChatGallery.Kind.CIRCLE);
            glyph.setVisibility(((percent == null) && !pictured) ? View.VISIBLE : View.GONE);
            final int icon;
            if (!isHere)
            {
                icon = markGlyph(item.state);
            }
            else if (item.tap == ChatGallery.Tap.PLAY)
            {
                icon = playing ? R.drawable.kq_ic_pause : R.drawable.kq_ic_play;
            }
            else if (item.kind == ChatGallery.Kind.VOICE)
            {
                icon = R.drawable.kq_ic_mic;
            }
            else
            {
                icon = item.glyph;
            }
            glyph.setImageResource(icon);
            ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(AirUi.color(row.getContext(),
                                                                                         R.color.kq_accent)));
            String length = lengthOf(item);
            if (active && (activePositionMs > 0) && (item.kind == ChatGallery.Kind.VOICE))
            {
                length = AirUi.localDigits(row.getContext(), MediaAlbum.videoLength(activePositionMs));
            }
            final boolean file = item.kind == ChatGallery.Kind.FILE;
            final String shownMeta;
            if (file)
            {
                shownMeta = TextUtils.isEmpty(item.kindAndSize) ? item.time : item.kindAndSize + AirForward.DOT + item.time;
            }
            else
            {
                final StringBuilder words = new StringBuilder();
                for (final String part : new String[]{length, item.time, item.author})
                {
                    if (!TextUtils.isEmpty(part))
                    {
                        if (words.length() > 0)
                        {
                            words.append(AirForward.DOT);
                        }
                        words.append(part);
                    }
                }
                shownMeta = words.toString();
            }
            meta.setText(shownMeta);
            row.setContentDescription(join(SpokenJoin.of(row.getContext()), kindWords(item), stateWords(item),
                                           file ? item.kindAndSize : length, entry.day, item.time, item.author));
        }
    }

    /**
     * A square tile (a wide one in the mosaic, W4): its picture cut to its middle, the mark of one that is not here in its middle, the length of a
     * video with the play glyph at its bottom end corner, and the corners of its day's block rounded in the page's
     * ground.
     */
    private static final class TileView extends FrameLayout
    {
        final ImageView picture;
        final TextView mark;
        final TextView length;
        private final Paint ground = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path corners = new Path();
        private final float radius;
        private boolean topStart;
        private boolean topEnd;
        private boolean bottomStart;
        private boolean bottomEnd;
        private boolean cornersShaped = false;
        /** What the picture shows now: the same again is not loaded again. */
        @Nullable
        private String shownKey;
        @Nullable
        private String lengthLabel;
        private boolean lengthFits = true;
        private String spokenBase = "";
        /** KHANDAQ (redesign v2, W4): the gap of a wide tile, two columns and one row; -1 for a square. */
        private int wideGap = -1;

        TileView(final Context context)
        {
            super(context);
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
            setFocusable(true);
            setClickable(true);
            final TypedValue press = new TypedValue();
            context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, press, true);
            setForeground(AppCompatResources.getDrawable(context, press.resourceId));
            radius = getResources().getDimension(R.dimen.air_gallery_block_radius);
            ground.setColor(AirUi.color(context, R.color.kq_bg));
            picture = new ImageView(context);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(picture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            mark = new TextView(context);
            mark.setTextAppearance(R.style.TextAppearance_KQ_Air_CaptionStrong);
            mark.setTextColor(AirUi.color(context, R.color.kq_fixed_white));
            mark.setFontFeatureSettings("tnum");
            mark.setGravity(Gravity.CENTER);
            mark.setBackgroundResource(R.drawable.air_bg_media_plate);
            final int pad = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
            mark.setPadding(pad * 2, pad, pad * 2, pad);
            mark.setCompoundDrawableTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_fixed_white)));
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            mark.setVisibility(View.GONE);
            addView(mark, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            length = new TextView(context);
            length.setTextAppearance(R.style.TextAppearance_KQ_Time);
            length.setTextColor(AirUi.color(context, R.color.kq_fixed_white));
            length.setFontFeatureSettings("tnum");
            length.setSingleLine(true);
            // "1:02:03" reads the same in every language, and the play glyph stays before it.
            length.setTextDirection(View.TEXT_DIRECTION_LTR);
            length.setBackgroundResource(R.drawable.air_bg_media_plate);
            length.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    AppCompatResources.getDrawable(context, R.drawable.air_media_length_play), null, null, null);
            length.setCompoundDrawableTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_fixed_white)));
            final int side = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
            final int vertical = getResources().getDimensionPixelSize(R.dimen.kq_space_2);
            length.setPadding(side, vertical, side, vertical);
            length.setCompoundDrawablePadding(getResources().getDimensionPixelSize(R.dimen.kq_space_4));
            length.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            length.setVisibility(View.GONE);
            final LayoutParams at = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                                                     Gravity.BOTTOM | Gravity.END);
            at.setMargins(side, side, side, side);
            addView(length, at);
        }

        /** KHANDAQ (redesign v2, W4): {@code gap} for a wide tile, as high as a column is wide; -1 for a square. */
        void wide(final int gap)
        {
            if (gap != wideGap)
            {
                wideGap = gap;
                requestLayout();
            }
        }

        void corners(final boolean topStart, final boolean topEnd, final boolean bottomStart,
                     final boolean bottomEnd)
        {
            if ((topStart != this.topStart) || (topEnd != this.topEnd) || (bottomStart != this.bottomStart)
                || (bottomEnd != this.bottomEnd))
            {
                this.topStart = topStart;
                this.topEnd = topEnd;
                this.bottomStart = bottomStart;
                this.bottomEnd = bottomEnd;
                cornersShaped = false;
                invalidate();
            }
        }

        /** Shows {@code item}: its picture once here, else the plate of a picture before its bytes and its mark. */
        void show(final ChatGalleryRead.Item item, final boolean isHere, @Nullable final String percent,
                  final String spoken)
        {
            final Context context = getContext();
            spokenBase = spoken;
            setContentDescription(spoken);
            if (!isHere)
            {
                clearPicture();
                setBackgroundColor(AirUi.color(context, R.color.kq_bubble_other_plate));
                showLength(null);
                mark.setVisibility(View.VISIBLE);
                mark.setText(percent);
                mark.setCompoundDrawablesRelativeWithIntrinsicBounds(
                        (percent == null) ? AppCompatResources.getDrawable(context, markGlyph(item.state)) : null,
                        null, null, null);
                return;
            }
            setBackgroundColor(AirUi.color(context, R.color.kq_sunken));
            mark.setVisibility(View.GONE);
            final String key = item.id + ":" + item.mediaPath;
            if (key.equals(shownKey))
            {
                return;
            }
            clearPicture();
            showLength(null);
            shownKey = key;
            try
            {
                if (item.kind == ChatGallery.Kind.VIDEO)
                {
                    // The frame alone: the length and its play glyph stand in their plate.
                    ChatMediaHelper.bindVideoPreview(context, item.mediaPath, item.id, item.exportPath, picture,
                                                     durationMs -> {
                                                         if (key.equals(shownKey))
                                                         {
                                                             showLength(MediaAlbum.videoLength(durationMs));
                                                         }
                                                     }, false);
                    return;
                }
                if (item.model != null)
                {
                    GlideApp.with(context).load(item.model).apply(new RequestOptions().centerCrop())
                            .diskCacheStrategy(DiskCacheStrategy.NONE).priority(Priority.LOW).into(picture);
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "tile:EE:" + e.getMessage());
            }
        }

        private void clearPicture()
        {
            if (shownKey != null)
            {
                GlideApp.with(getContext()).clear(picture);
                picture.setImageDrawable(null);
                shownKey = null;
            }
        }

        /** The length of its video in its plate, or none for null; said by the screen reader with the rest. */
        private void showLength(@Nullable final String label)
        {
            lengthLabel = (label == null) ? null : AirUi.localDigits(getContext(), label);
            lengthFits = true;
            length.setText(lengthLabel);
            length.setVisibility((lengthLabel != null) ? View.VISIBLE : View.GONE);
            setContentDescription((lengthLabel == null) ? spokenBase
                                                        : spokenBase + SpokenJoin.of(getContext()).parts + lengthLabel);
            requestLayout();
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int side = MeasureSpec.getSize(widthMeasureSpec);
            if (lengthLabel != null)
            {
                // Where the length does not fit at a large size of text, the glyph alone (section 5).
                final Drawable glyph = length.getCompoundDrawablesRelative()[0];
                final float words = length.getPaint().measureText(lengthLabel);
                final int inset = ((LayoutParams) length.getLayoutParams()).getMarginStart() * 2;
                final boolean fits = words + ((glyph == null) ? 0 : glyph.getIntrinsicWidth())
                                     + length.getCompoundDrawablePadding() + length.getPaddingLeft()
                                     + length.getPaddingRight() + inset <= side;
                if (fits != lengthFits)
                {
                    lengthFits = fits;
                    length.setText(fits ? lengthLabel : "");
                    length.setCompoundDrawablePadding(fits ? getResources().getDimensionPixelSize(R.dimen.kq_space_4)
                                                           : 0);
                }
            }
            // A square, or a wide tile of the mosaic as high as a column is wide (W4).
            final int high = (wideGap >= 0) ? Math.max(0, (side - wideGap) / 2) : side;
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY));
        }

        @Override
        protected void onSizeChanged(final int w, final int h, final int oldw, final int oldh)
        {
            super.onSizeChanged(w, h, oldw, oldh);
            cornersShaped = false;
        }

        @Override
        public void onRtlPropertiesChanged(final int layoutDirection)
        {
            super.onRtlPropertiesChanged(layoutDirection);
            cornersShaped = false;
        }

        /** The ground outside the rounded corners its tile has at its day's block. */
        private void shapeCorners(final int w, final int h)
        {
            corners.reset();
            if ((w <= 0) || (h <= 0) || !(topStart || topEnd || bottomStart || bottomEnd))
            {
                return;
            }
            final boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            final float topLeft = (rtl ? topEnd : topStart) ? radius : 0f;
            final float topRight = (rtl ? topStart : topEnd) ? radius : 0f;
            final float bottomRight = (rtl ? bottomStart : bottomEnd) ? radius : 0f;
            final float bottomLeft = (rtl ? bottomEnd : bottomStart) ? radius : 0f;
            final Path square = new Path();
            square.addRect(0f, 0f, w, h, Path.Direction.CW);
            final Path rounded = new Path();
            rounded.addRoundRect(new RectF(0f, 0f, w, h), new float[]{topLeft, topLeft, topRight, topRight,
                                                                      bottomRight, bottomRight, bottomLeft,
                                                                      bottomLeft}, Path.Direction.CW);
            corners.op(square, rounded, Path.Op.DIFFERENCE);
        }

        @Override
        public void onDrawForeground(final Canvas canvas)
        {
            super.onDrawForeground(canvas);
            if (!cornersShaped)
            {
                shapeCorners(getWidth(), getHeight());
                cornersShaped = true;
            }
            if (!corners.isEmpty())
            {
                canvas.drawPath(corners, ground);
            }
        }
    }

    /** The 3dp between the tiles of a day's block, across and down, in either direction of the layout. */
    private final class Gaps extends RecyclerView.ItemDecoration
    {
        private final int gap;

        Gaps(final int gap)
        {
            this.gap = gap;
        }

        @Override
        public void getItemOffsets(@NonNull final android.graphics.Rect outRect, @NonNull final View view,
                                   @NonNull final RecyclerView parent, @NonNull final RecyclerView.State state)
        {
            final int position = parent.getChildAdapterPosition(view);
            if ((position < 0) || (position >= adapter.entries.size()))
            {
                outRect.set(0, 0, 0, 0);
                return;
            }
            final Entry entry = adapter.entries.get(position);
            if (entry.type != TYPE_TILE)
            {
                // The head of a mosaic keeps its gaps inside (MosaicView).
                outRect.set(0, 0, 0, 0);
                return;
            }
            final int start = entry.column * gap / COLUMNS;
            final int end = gap - (entry.column + entry.span) * gap / COLUMNS;
            final boolean rtl = parent.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            outRect.set(rtl ? end : start, (entry.rowInDay > 0) ? gap : 0, rtl ? start : end, 0);
        }
    }
}
