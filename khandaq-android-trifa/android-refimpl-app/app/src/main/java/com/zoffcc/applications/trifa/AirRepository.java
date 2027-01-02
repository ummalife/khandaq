package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.ConferenceDB;
import com.zoffcc.applications.sorm.ConferenceMessage;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_NOW;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;

/**
 * KHANDAQ (redesign, design/redesign/02-plan.md, screens 1 and 2): turns friends, groups, conferences,
 * saved messages and pending requests into the plain values of {@link AirModel}, off the main thread.
 *
 * <p>The old chat and contact lists stay alive, hidden, under the Air screen: every toxcore callback
 * already tells them when something changed, and their refresh methods call {@link #requestRefresh()}.
 * A refresh is cheap to ask for: requests within a short window fold into one, and nothing runs while
 * the Air screen is not started (it refreshes once it starts again).
 *
 * <p>The rules for "in transit", the delivery marks and "waiting for reply" are the ones the bubbles
 * in a conversation use (MessageStatusHelper, the outgoing file holders), so a row never contradicts
 * the chat it opens.
 */
final class AirRepository
{
    private static final String TAG = "trifa.AirRepository";

    /** The entry id of saved messages. */
    static final String SAVED_ID = "saved";
    static final String FRIEND_PREFIX = "f:";
    static final String GROUP_PREFIX = "g:";
    static final String CONFERENCE_PREFIX = "c:";

    private static final long REFRESH_DEBOUNCE_MS = 120L;
    private static final long REFRESH_MIN_GAP_MS = 400L;
    /** File progress ticks: the row only shows whether a file is still on its way, not how far. */
    private static final long LOW_PRIORITY_DELAY_MS = 1500L;
    private static final long RETRY_WITHOUT_DATABASE_MS = 1000L;
    /** Our own node counts as just online (contacts still "connecting") for this long. */
    private static final long SELF_LINK_SETTLING_MS = 60_000L;
    private static final int MESSAGE_HITS_MAX = 40;
    /** A guard on the "in transit" queries, which normally return a handful of rows. */
    private static final int TRANSIT_ROWS_MAX = 5000;
    private static final int SNIPPET_MAX_CHARS = 160;

    interface Listener
    {
        void onAirData(Data data);

        /** Messages that matched {@code query}; the screen drops them when the line has moved on. */
        void onAirMessageHits(String query, List<AirModel.MessageHit> hits);
    }

    /** What an entry stands for, to open it and to build its menu. Exactly one field is set, or none for saved messages. */
    static final class Source
    {
        final FriendList friend;
        final GroupDB group;
        final ConferenceDB conference;

        Source(final FriendList friend, final GroupDB group, final ConferenceDB conference)
        {
            this.friend = friend;
            this.group = group;
            this.conference = conference;
        }
    }

    static final class Data
    {
        static final Data EMPTY = new Data(Collections.<AirModel.Entry>emptyList(),
                                           Collections.<AirModel.Request>emptyList(),
                                           AirModel.NetworkState.CONNECTING, "", null,
                                           Collections.<String, ChatBubbleUiHelper.AvatarMeta>emptyMap(),
                                           Collections.<String, Source>emptyMap(), false, OnlineSeenBy.EVERYONE);

        final List<AirModel.Entry> entries;
        final List<AirModel.Request> requests;
        final AirModel.NetworkState network;
        /** Our own name, or "" when none is set. */
        final String selfName;
        /** Our own photo, or null when there is none. */
        final ProfileTabAvatarHelper.OwnPhoto selfPhoto;
        /** Friends' photos by {@link AirModel.Entry#photoKey}. */
        final Map<String, ChatBubbleUiHelper.AvatarMeta> photos;
        /** By {@link AirModel.Entry#id}. */
        final Map<String, Source> sources;
        /** False until the database has been read once: the screen does not show "nobody here" before. */
        final boolean loaded;
        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): who sees that we are online, as these rows were read:
         * under
         * Nobody they show nobody's presence, and the list does not go by it.
         */
        final OnlineSeenBy seenBy;

        Data(final List<AirModel.Entry> entries, final List<AirModel.Request> requests,
             final AirModel.NetworkState network, final String selfName,
             final ProfileTabAvatarHelper.OwnPhoto selfPhoto,
             final Map<String, ChatBubbleUiHelper.AvatarMeta> photos, final Map<String, Source> sources,
             final boolean loaded, final OnlineSeenBy seenBy)
        {
            this.entries = Collections.unmodifiableList(entries);
            this.requests = Collections.unmodifiableList(requests);
            this.network = network;
            this.selfName = selfName;
            this.selfPhoto = selfPhoto;
            this.photos = Collections.unmodifiableMap(photos);
            this.sources = Collections.unmodifiableMap(sources);
            this.loaded = loaded;
            this.seenBy = seenBy;
        }

        AirModel.Entry entry(final String id)
        {
            for (final AirModel.Entry entry : entries)
            {
                if (entry.id.equals(id))
                {
                    return entry;
                }
            }
            return null;
        }

        /**
         * True when {@code other} draws exactly the same screen. Group maintenance alone asks for a
         * refresh about once a second with nothing new to show, and redrawing for it keeps the
         * window from ever going idle. The sources are left out on purpose: they are fresh copies
         * of the same rows, and a tap reads whichever data arrived last.
         */
        boolean sameScreen(final Data other)
        {
            return other != null && loaded == other.loaded && network == other.network && seenBy == other.seenBy
                   && selfName.equals(other.selfName) && Objects.equals(selfPhoto, other.selfPhoto)
                   && sameRows(entries, other.entries) && requests.equals(other.requests)
                   && samePhotos(photos, other.photos);
        }

        /** KHANDAQ (PRS-01): by what the rows draw and say, not by the seconds since each person was last seen. */
        private static boolean sameRows(final List<AirModel.Entry> mine, final List<AirModel.Entry> theirs)
        {
            if (mine.size() != theirs.size())
            {
                return false;
            }
            for (int i = 0; i < mine.size(); i++)
            {
                if (!mine.get(i).sameRow(theirs.get(i)))
                {
                    return false;
                }
            }
            return true;
        }

        private static boolean samePhotos(final Map<String, ChatBubbleUiHelper.AvatarMeta> mine,
                                          final Map<String, ChatBubbleUiHelper.AvatarMeta> theirs)
        {
            if (mine.size() != theirs.size())
            {
                return false;
            }
            for (final Map.Entry<String, ChatBubbleUiHelper.AvatarMeta> item : mine.entrySet())
            {
                final ChatBubbleUiHelper.AvatarMeta a = item.getValue();
                final ChatBubbleUiHelper.AvatarMeta b = theirs.get(item.getKey());
                if (a == b)
                {
                    continue;
                }
                if (a == null || b == null || a.loadable != b.loadable || a.updateTs != b.updateTs
                    || !Objects.equals(a.path, b.path) || !Objects.equals(a.filename, b.filename))
                {
                    return false;
                }
            }
            return true;
        }
    }

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /**
     * Who is typing to us, by public key. KHANDAQ (task 28): no time ends a mark, only the person's stop or the end of
     * their link (onFriendConnection), as on iOS: someone typing for long on an iPhone, which says it once, types on.
     */
    private static final Set<String> TYPING = ConcurrentHashMap.newKeySet();

    private static Handler worker = null;
    private static volatile Listener listener = null;
    /**
     * The open one-to-one chat (redesign, stage 2) hears every change the list hears, so its header
     * and tray follow the same messages without a second set of hooks. Called on the caller's thread;
     * it only schedules its own refresh.
     */
    static volatile Runnable chatWatcher = null;
    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): the lists of contacts open outside Air ({@link #watchReach}); how
     * long a change waits, so that changes in a row are one read; and how often they read without one: "connecting" and
     * "3 min ago" move with the clock, as Air's own rows do every minute.
     */
    private static final Set<Consumer<AirContactReach>> REACH_WATCHERS = new CopyOnWriteArraySet<>();
    private static final long REACH_DEBOUNCE_MS = 400L;
    private static final long REACH_TICK_MS = 60_000L;
    private static final AtomicBoolean REACH_SCHEDULED = new AtomicBoolean(false);
    private static final Runnable REACH_TICK = () -> readReachIn(0L);
    /** The screen's context while it is started: its resources carry the language the user picked. */
    private static volatile Context uiContext = null;
    private static volatile boolean dirty = true;
    private static volatile Data latest = Data.EMPTY;
    /**
     * KHANDAQ (CNT-04): the people removed here by their key in upper case, each with when (elapsedRealtime), so that
     * a list whose read began before cannot bring them back ({@link #publishBuilt}). Kept a minute, far longer than a
     * read takes. Guarded by itself; {@link #latest} is written under it too.
     */
    private static final Map<String, Long> FORGOTTEN = new HashMap<>();
    private static final long FORGOTTEN_KEPT_MS = 60_000L;
    /** Worker thread only. */
    private static long lastRefreshAt = 0L;
    /** A refresh is posted to the worker and has not started yet (Handler.hasCallbacks needs API 29). */
    private static final AtomicBoolean SCHEDULED = new AtomicBoolean(false);
    private static final AtomicBoolean LOW_SCHEDULED = new AtomicBoolean(false);
    /**
     * KHANDAQ (PRS-03, the owner's task 36, docs/DESIGN-online-badge.md section 4): our own node as the list shows it,
     * held in the first seconds after it came online while the contacts come up one after another, so that their dots
     * come together. Builds on the worker; reports from toxcore's thread ({@link #presenceReported}).
     */
    private static final AirPresenceSettling.Tracker OWN_NODE_SHOWN = new AirPresenceSettling.Tracker();
    /** The hold's end: the list builds with our node as it is then. */
    private static final Runnable SETTLED = AirRepository::settledOnWorker;
    /** KHANDAQ (PRS-03): the log of what the list shows of presence (logPresence). */
    private static final String PRESENCE_TAG = "trifa.AirPresence";
    /** What the list showed of presence, as logged last; worker thread. */
    private static String presenceLogged = "";

    private static final Runnable REFRESH = new Runnable()
    {
        @Override
        public void run()
        {
            SCHEDULED.set(false);
            refreshOnWorker();
        }
    };

    /**
     * KHANDAQ (redesign v2, C02): a mute for a time ran out (ChatMute.nextChange of the rows' muted_until): the rows
     * read again, so the bell off goes. Nothing else runs when a time runs out.
     */
    private static final Runnable MUTE_ENDED = AirRepository::requestRefresh;

    private static final Runnable LOW_REFRESH = new Runnable()
    {
        @Override
        public void run()
        {
            LOW_SCHEDULED.set(false);
            requestRefresh();
        }
    };

    private AirRepository()
    {
    }

    // ---- lifecycle (main thread) ----

    /** The Air screen started: data flows to {@code next} until {@link #stop}. */
    static void start(final Context context, final Listener next)
    {
        uiContext = context;
        listener = next;
        // KHANDAQ (GRP-25): a group's photo that came or went here builds the list again (its rows and the band).
        GroupPhotos.addListener(GROUP_PHOTO_CHANGED);
        final Data current = latest;
        if (current.loaded)
        {
            next.onAirData(current);
        }
        // KHANDAQ (PRS-03): the screen that comes shows our own node as it is; only a list on the screen holds it.
        worker().post(AirRepository::forgetOwnNodeOnWorker);
        requestRefreshNow();
    }

    /** A group's photo changed here: the list's rows of groups read it again. */
    private static final GroupPhotos.Listener GROUP_PHOTO_CHANGED = groupId -> requestRefresh();

    static void stop(final Listener previous)
    {
        if (listener == previous)
        {
            listener = null;
            uiContext = null;
        }
    }

    /** KHANDAQ (wave 1, 30.11.2026): the list Air built last; not loaded before the first build of this process. */
    static Data snapshot()
    {
        return latest;
    }

    /**
     * KHANDAQ (CNT-04): a person removed here, once their row has left the database (FriendListHolder's
     * delete_friend_now, for Remove or Block in their dossier, Remove in the menu of a row and a contact a group's
     * proof made). The list Air built last loses them at once, so that a list that comes (Chats, Contacts, the one a
     * chat closes onto) no longer shows them; a list whose read began before never brings them back
     * ({@link #publishBuilt}). Done on the UI thread, where the screens take the list: a call from another thread is
     * done there.
     */
    static void forgetPerson(final String publicKey)
    {
        forgetPerson(publicKey, SystemClock.elapsedRealtime());
    }

    /** As {@link #forgetPerson(String)}, removed at {@code removedAt} (elapsedRealtime). */
    static void forgetPerson(final String publicKey, final long removedAt)
    {
        if (TextUtils.isEmpty(publicKey))
        {
            return;
        }
        if (Looper.myLooper() != Looper.getMainLooper())
        {
            MAIN.post(() -> forgetPerson(publicKey, removedAt));
            return;
        }
        final String key = publicKey.trim().toUpperCase(Locale.ROOT);
        synchronized (FORGOTTEN)
        {
            FORGOTTEN.put(key, removedAt);
            latest = withoutPeople(latest, Collections.singleton(key));
        }
    }

    /**
     * A list built on the worker from a read that began at {@code startedAt} (elapsedRealtime): the list Air shows from
     * now on, told to the screen on the UI thread. KHANDAQ (CNT-04): without anybody removed since that read began,
     * then and when it is told.
     */
    static void publishBuilt(final Data data, final long startedAt)
    {
        final Data shown;
        synchronized (FORGOTTEN)
        {
            shown = withoutPeople(data, forgottenSince(startedAt));
            latest = shown;
        }
        MAIN.post(() -> {
            final Listener current = listener;
            if (current != null)
            {
                final Data told;
                synchronized (FORGOTTEN)
                {
                    told = withoutPeople(shown, forgottenSince(startedAt));
                }
                current.onAirData(told);
            }
        });
    }

    /** The keys removed at or after {@code startedAt}; those removed long before it are let go. Under FORGOTTEN. */
    private static Set<String> forgottenSince(final long startedAt)
    {
        final Set<String> keys = new HashSet<>();
        for (final Iterator<Map.Entry<String, Long>> it = FORGOTTEN.entrySet().iterator(); it.hasNext(); )
        {
            final Map.Entry<String, Long> removed = it.next();
            if (removed.getValue() < startedAt - FORGOTTEN_KEPT_MS)
            {
                it.remove();
            }
            else if (removed.getValue() >= startedAt)
            {
                keys.add(removed.getKey());
            }
        }
        return keys;
    }

    /**
     * {@code data} without the people of {@code keys} (upper case): their rows, what each stood for and their photos;
     * the same object when none of them is in it.
     */
    private static Data withoutPeople(final Data data, final Set<String> keys)
    {
        if (keys.isEmpty())
        {
            return data;
        }
        final List<AirModel.Entry> entries = new ArrayList<>(data.entries.size());
        final Map<String, Source> sources = new HashMap<>(data.sources);
        final Map<String, ChatBubbleUiHelper.AvatarMeta> photos = new HashMap<>(data.photos);
        for (final AirModel.Entry entry : data.entries)
        {
            if (entry.id.startsWith(FRIEND_PREFIX)
                && keys.contains(entry.id.substring(FRIEND_PREFIX.length()).toUpperCase(Locale.ROOT)))
            {
                sources.remove(entry.id);
                if (entry.photoKey != null)
                {
                    photos.remove(entry.photoKey);
                }
                continue;
            }
            entries.add(entry);
        }
        if (entries.size() == data.entries.size())
        {
            return data;
        }
        return new Data(entries, data.requests, data.network, data.selfName, data.selfPhoto, photos, sources,
                        data.loaded, data.seenBy);
    }

    /**
     * KHANDAQ (wave 1, 30.11.2026): the chats for a screen other than Air (the choice of a chat to forward to) when Air
     * has not built them in this process yet: built once on Air's worker, as a refresh is, and handed to {@code then}
     * on the main thread. {@code context} carries the language the user picked.
     */
    static void buildThen(final Context context, final java.util.function.Consumer<Data> then)
    {
        worker().post(() -> {
            Data data = Data.EMPTY;
            if (TrifaToxService.orma != null)
            {
                try
                {
                    data = build(context, System.currentTimeMillis());
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "buildThen:EE:" + e);
                }
            }
            final Data built = data;
            MAIN.post(() -> then.accept(built));
        });
    }

    /** Something changed somewhere: friends, groups, messages, our node. Safe from any thread. */
    static void requestRefresh()
    {
        dirty = true;
        notifyChatWatcher();
        readReachIn(REACH_DEBOUNCE_MS);
        if (listener == null)
        {
            return;
        }
        if (SCHEDULED.compareAndSet(false, true))
        {
            worker().postDelayed(REFRESH, REFRESH_DEBOUNCE_MS);
        }
    }

    /**
     * KHANDAQ (PRS-03, the owner's task 36): what shows of a contact's presence changed, their link or what they ask
     * of it. In the first seconds after our own node came online the list waits for the others' reports
     * (AirPresenceSettling); what is open over it follows at once, as for any change. Safe from any thread.
     */
    static void presenceReported()
    {
        OWN_NODE_SHOWN.presenceChanged(SystemClock.elapsedRealtime());
        requestRefresh();
    }

    /**
     * KHANDAQ (inbox #81): only the open conversation reads again: something it shows changed and the list's rows
     * did not (a group's connection went, a member behind the contact was kept). Safe from any thread.
     */
    static void requestChatRefresh()
    {
        notifyChatWatcher();
    }

    /**
     * For changes that come in a stream, such as file transfer progress: at most one refresh every
     * {@link #LOW_PRIORITY_DELAY_MS}, so a long transfer does not rebuild the list several times a second.
     * Safe from any thread.
     */
    static void requestRefreshLowPriority()
    {
        // Transfer progress: nothing the open chat's header or tray shows, so the chat watcher is left out.
        if (listener == null)
        {
            dirty = true;
            return;
        }
        if (LOW_SCHEDULED.compareAndSet(false, true))
        {
            worker().postDelayed(LOW_REFRESH, LOW_PRIORITY_DELAY_MS);
        }
    }

    /** As {@link #requestRefresh()}, without the debounce: the screen just appeared or a minute passed. */
    static void requestRefreshNow()
    {
        dirty = true;
        notifyChatWatcher();
        if (listener == null)
        {
            return;
        }
        final Handler handler = worker();
        handler.removeCallbacks(REFRESH);
        SCHEDULED.set(true);
        handler.post(REFRESH);
    }

    /**
     * KHANDAQ (PRS-01): {@code watcher}, a list of contacts open outside Air (Forward, Invite, New group), hears who is
     * online now: at once, and after every change until {@link #unwatchReach}. Main thread. Nothing is read while no
     * such list is open.
     */
    static void watchReach(final Consumer<AirContactReach> watcher)
    {
        REACH_WATCHERS.add(watcher);
        readReachIn(0L);
    }

    static void unwatchReach(final Consumer<AirContactReach> watcher)
    {
        REACH_WATCHERS.remove(watcher);
    }

    private static void readReachIn(final long delayMs)
    {
        if (!REACH_WATCHERS.isEmpty() && REACH_SCHEDULED.compareAndSet(false, true))
        {
            worker().postDelayed(AirRepository::readReachOnWorker, delayMs);
        }
    }

    private static void readReachOnWorker()
    {
        REACH_SCHEDULED.set(false);
        worker().removeCallbacks(REACH_TICK);
        if (REACH_WATCHERS.isEmpty() || TrifaToxService.orma == null)
        {
            return;
        }
        worker().postDelayed(REACH_TICK, REACH_TICK_MS);
        final AirContactReach read;
        try
        {
            read = contactReach(System.currentTimeMillis());
        }
        catch (Throwable e)
        {
            // A half-read database (a profile switching): the lists keep what they show until the next change.
            Log.i(TAG, "readReach:EE:" + e);
            return;
        }
        MAIN.post(() -> {
            for (final Consumer<AirContactReach> watcher : REACH_WATCHERS)
            {
                watcher.accept(read);
            }
        });
    }

    /** The contacts in one query, each by the rule of the rows ({@link #friendReach}). Not on the main thread. */
    static AirContactReach contactReach(final long now)
    {
        final AirModel.NetworkState network = AirNetworkActivity.stateNow();
        final boolean selfLinkSettling = selfLinkSettling(now);
        final Map<String, AirModel.Reach> byKey = new HashMap<>();
        for (final FriendList friend : TrifaToxService.orma.selectFromFriendList().is_relayNotEq(true).toList())
        {
            final String publicKey = friend.tox_public_key_string;
            if (!TextUtils.isEmpty(publicKey))
            {
                byKey.put(publicKey.toUpperCase(Locale.ROOT),
                          friendReach(friend, publicKey, now / 1000L, selfLinkSettling).known(network));
            }
        }
        return new AirContactReach(network, byKey);
    }

    private static void notifyChatWatcher()
    {
        final Runnable watcher = chatWatcher;
        if (watcher != null)
        {
            try
            {
                watcher.run();
            }
            catch (Throwable e)
            {
                Log.i(TAG, "chatWatcher:EE:" + e.getMessage());
            }
        }
    }

    /**
     * From the toxcore typing callback: the row of the list and the title of the open chat. KHANDAQ (task 28): toxcore
     * calls back only when the person starts or stops, so the mark is kept here for the chat opened later too.
     */
    static void onFriendTyping(final long friendNumber, final int typing)
    {
        try
        {
            final String publicKey = HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
            if (TextUtils.isEmpty(publicKey))
            {
                return;
            }
            if (markTyping(publicKey, typing != 0))
            {
                requestRefresh();
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onFriendTyping:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 28): from the toxcore connection callback. A link that ends ends the person's typing: toxcore
     * neither clears it nor calls back then, and gives it again on the next link (iOS does the same).
     */
    static void onFriendConnection(final long friendNumber, final int connection)
    {
        if (connection != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value)
        {
            return;
        }
        try
        {
            final String publicKey = HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
            if (!TextUtils.isEmpty(publicKey) && markTyping(publicKey, false))
            {
                requestRefresh();
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onFriendConnection:EE:" + e.getMessage());
        }
    }

    /** KHANDAQ (task 28): keeps whether the person types to us; true when what a row or a title says of it changes. */
    static boolean markTyping(final String publicKey, final boolean typing)
    {
        final String key = publicKey.toUpperCase(Locale.ROOT);
        return typing ? TYPING.add(key) : TYPING.remove(key);
    }

    /**
     * KHANDAQ (task 28): whether the person types to us now, for the title of their chat as for its row. Kept by key,
     * so it holds for a chat opened while they type and for one that comes back to the screen.
     */
    static boolean isTyping(@Nullable final String publicKey)
    {
        return publicKey != null && TYPING.contains(publicKey.toUpperCase(Locale.ROOT));
    }

    /**
     * KHANDAQ (inbox #61): a message of a one-to-one chat was deleted, here (for me or for everyone) or by the person
     * who wrote it. Its row is built again from the messages left: their newest gives the words, the time and the
     * place in the list, and the unread count is counted again. A person's newest message is read from the database
     * at every build (lastDirectMessage), so only the count is cached. Safe from any thread.
     */
    static void onFriendMessageDeleted(final String publicKey)
    {
        AirEditHistory.messageGone(); // inbox #185: the sheet of its earlier words closes
        ChatListUiHelper.invalidate_unread_count_friend(publicKey);
        requestRefresh();
    }

    /**
     * KHANDAQ (inbox #61): as {@link #onFriendMessageDeleted}, in a group, also when the group's history or its
     * system messages are removed here (AirGroupDossierActivity). The group's newest message comes from a
     * cache that keeps it for a second, so that goes too. Nothing told the list of a member's delete before: the row
     * kept the deleted message's words and time until something else changed. Safe from any thread.
     */
    static void onGroupMessageDeleted(final String groupId)
    {
        AirEditHistory.messageGone(); // inbox #185, as above
        ChatListUiHelper.invalidate_group_last_message(groupId);
        ChatListUiHelper.invalidate_unread_count_group(groupId);
        requestRefresh();
    }

    /** Messages whose text holds {@code query}, newest first; the answer comes through the listener. */
    static void searchMessages(final String query)
    {
        final String needle = query == null ? "" : query.trim();
        final Listener target = listener;
        if (target == null)
        {
            return;
        }
        if (needle.isEmpty())
        {
            target.onAirMessageHits("", Collections.<AirModel.MessageHit>emptyList());
            return;
        }
        worker().post(() -> {
            final List<AirModel.MessageHit> hits = findMessages(needle);
            MAIN.post(() -> {
                final Listener current = listener;
                if (current != null)
                {
                    current.onAirMessageHits(needle, hits);
                }
            });
        });
    }

    private static Handler worker()
    {
        synchronized (LOCK)
        {
            if (worker == null)
            {
                final HandlerThread thread = new HandlerThread("air-repository", Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            return worker;
        }
    }

    // ---- building (worker thread) ----

    private static void refreshOnWorker()
    {
        final Context context = uiContext;
        if (listener == null || context == null || !dirty)
        {
            return;
        }
        final long now = System.currentTimeMillis();
        final long sinceLast = now - lastRefreshAt;
        if (sinceLast < REFRESH_MIN_GAP_MS)
        {
            reschedule(REFRESH_MIN_GAP_MS - sinceLast);
            return;
        }
        if (TrifaToxService.orma == null)
        {
            reschedule(RETRY_WITHOUT_DATABASE_MS);
            return;
        }

        dirty = false;
        lastRefreshAt = now;
        final long startedAt = SystemClock.elapsedRealtime();
        final Data data;
        try
        {
            data = build(context, now);
        }
        catch (Throwable e)
        {
            // A half-read database (a profile switching, a migration) must never take the screen down.
            Log.i(TAG, "refresh:EE:" + e);
            dirty = true;
            reschedule(RETRY_WITHOUT_DATABASE_MS);
            return;
        }
        publishBuilt(data, startedAt);
    }

    private static void reschedule(final long delayMs)
    {
        if (SCHEDULED.compareAndSet(false, true))
        {
            worker().postDelayed(REFRESH, delayMs);
        }
    }

    /** KHANDAQ (PRS-03): the screen came (back); see {@link #start}. Worker thread. */
    private static void forgetOwnNodeOnWorker()
    {
        worker().removeCallbacks(SETTLED);
        OWN_NODE_SHOWN.forget();
    }

    /**
     * KHANDAQ (PRS-03): after a build while our own node is held (build): the list builds again at the hold's end,
     * which a contact's report may have moved since. Worker thread.
     */
    private static void settleLaterOnWorker()
    {
        final long ends = OWN_NODE_SHOWN.ends();
        if (ends < 0L)
        {
            return;
        }
        worker().removeCallbacks(SETTLED);
        worker().postDelayed(SETTLED, Math.max(0L, ends - SystemClock.elapsedRealtime()));
    }

    private static void settledOnWorker()
    {
        final long ends = OWN_NODE_SHOWN.ends();
        if (ends < 0L)
        {
            return;
        }
        final long left = ends - SystemClock.elapsedRealtime();
        if (left > 0L)
        {
            // A report moved the end.
            worker().postDelayed(SETTLED, left);
            return;
        }
        dirty = true;
        reschedule(0L);
    }

    /**
     * KHANDAQ (PRS-03, the owner's task 36): what the list shows of presence goes to the log of a debug build when it
     * changes: our own node as shown and whether it is held, how many tiles have the dot, and how many people whose
     * link is up show only approximately (PRS-02); no name, key or text. The first seconds after a start read from it.
     * Worker thread.
     */
    private static void logPresence(final AirModel.NetworkState shown, final List<AirModel.Entry> entries)
    {
        if (!BuildConfig.DEBUG)
        {
            return;
        }
        int dots = 0;
        int approximate = 0;
        for (final AirModel.Entry entry : entries)
        {
            if (entry.presenceDot())
            {
                dots++;
            }
            else if (entry.reach.isLive() && entry.reach.approximate)
            {
                approximate++;
            }
        }
        final String now = "list:own=" + shown + (OWN_NODE_SHOWN.ends() >= 0L ? ":held" : "") + ":dots=" + dots
                           + ":approximate=" + approximate;
        if (!now.equals(presenceLogged))
        {
            presenceLogged = now;
            HelperGeneric.logI(PRESENCE_TAG, now);
        }
    }

    /** KHANDAQ (redesign v2, C02): the muted_until of a row's chat; 0 for none (Saved Messages, a request). */
    private static long mutedUntil(@Nullable final Source source)
    {
        if (source == null)
        {
            return 0L;
        }
        if (source.friend != null)
        {
            return source.friend.muted_until;
        }
        if (source.group != null)
        {
            return source.group.muted_until;
        }
        return (source.conference != null) ? source.conference.muted_until : 0L;
    }

    /** Our own node came online less than a minute ago, so a friend's link may still be on its way. */
    static boolean selfLinkSettling(final long now)
    {
        return TRIFAGlobals.global_self_connection_status != 0
               && TRIFAGlobals.global_self_last_went_online_timestamp > 0L
               && now - TRIFAGlobals.global_self_last_went_online_timestamp < SELF_LINK_SETTLING_MS;
    }

    /**
     * How a friend can be reached right now, by the rules of the list rows: the chat header says the
     * same as the row it was opened from. Reads the database, so call it off the main thread.
     */
    static AirModel.Reach friendReachNow(final FriendList friend)
    {
        if (friend == null || TextUtils.isEmpty(friend.tox_public_key_string))
        {
            return AirModel.Reach.AWAY_LONG_AGO;
        }
        // KHANDAQ (UX-1, NET-01): as this device knows it: while our own node is not online the person's presence is
        // not known, and the conversation keeps what waits for her in the tray, in transit (head-and-field, "Our own
        // node is off or connecting"). toxcore keeps her link for a while after the network goes.
        return friendReachRead(friend).known(AirNetworkActivity.stateNow());
    }

    /**
     * KHANDAQ (PRS-02): as {@link #friendReachNow}, whatever our own node does: for a list that keeps the reach its
     * rows
     * came with, and knows of our node itself (AirContactReach.now).
     */
    static AirModel.Reach friendReachRead(final FriendList friend)
    {
        if (TextUtils.isEmpty(friend.tox_public_key_string))
        {
            return AirModel.Reach.AWAY_LONG_AGO;
        }
        final long now = System.currentTimeMillis();
        return friendReach(friend, friend.tox_public_key_string, now / 1000L, selfLinkSettling(now));
    }

    private static Data build(final Context context, final long now)
    {
        final long nowSeconds = now / 1000L;
        final boolean selfLinkSettling = selfLinkSettling(now);
        // KHANDAQ (UX-1, NET-01): our own node, read once for the whole list. While it is not online nothing of the
        // others' presence is known: a row says nothing of it (head-and-field, "Our own node is off or connecting"),
        // and what waits for a person counts in transit, with the mark of waiting. KHANDAQ (PRS-03, the owner's task
        // 36): as the list shows it, as it was in the first seconds after it came online, until the contacts' reports
        // settle (AirPresenceSettling); then every dot of that moment comes in one build. KHANDAQ (Android NET-09): as
        // the app reads it everywhere, with the check of a return of battery saving (ReturnCheck).
        final AirModel.NetworkState network = OWN_NODE_SHOWN.ownNode(AirNetworkActivity.stateNow(), latest.loaded,
                                                                     SystemClock.elapsedRealtime());
        settleLaterOnWorker();
        final OnlineSeenBy seenBy = OnlineAsks.setting();

        final List<AirModel.Entry> entries = new ArrayList<>();
        final Map<String, ChatBubbleUiHelper.AvatarMeta> photos = new HashMap<>();
        final Map<String, Source> sources = new HashMap<>();
        final Set<String> friendKeys = new HashSet<>();
        final Map<String, FriendList> friendsByKey = new HashMap<>();

        final Map<String, Integer> directTransit = directTransitCounts(context);
        final Map<String, Integer> groupTransit = groupTransitCounts(context);

        // KHANDAQ (docs/KEEP-HISTORY.md, H1): each list of chats read with its failure told.
        final ListReads reads = new ListReads();
        final FriendList friendRows = TrifaToxService.orma.selectFromFriendList().is_relayNotEq(true);
        final List<FriendList> friends = reads.rows(friendRows::toListOrFail, friendRows::toList);
        final Map<String, Integer> nameUses = new HashMap<>();
        for (final FriendList friend : friends)
        {
            final String publicKey = friend.tox_public_key_string;
            if (TextUtils.isEmpty(publicKey) || HelperFriend.is_own_public_key(publicKey)
                || FavoritesChatHelper.isFavoritesChat(publicKey))
            {
                continue;
            }
            final String shown = HelperFriend.display_name_from_friendlist(friend, publicKey);
            if (!TextUtils.isEmpty(shown))
            {
                countName(nameUses, shown);
            }
        }
        for (final FriendList friend : friends)
        {
            final String publicKey = friend.tox_public_key_string;
            if (TextUtils.isEmpty(publicKey) || HelperFriend.is_own_public_key(publicKey)
                || FavoritesChatHelper.isFavoritesChat(publicKey))
            {
                continue;
            }
            friendKeys.add(publicKey.toUpperCase(Locale.ROOT));
            friendsByKey.put(publicKey.toUpperCase(Locale.ROOT), friend);
            final AirModel.Entry entry = friendEntry(context, friend, publicKey, now, nowSeconds, selfLinkSettling,
                                                     network, count(directTransit, publicKey), photos, nameUses);
            entries.add(entry);
            sources.put(entry.id, new Source(friend, null, null));
        }

        final GroupDB groupRows = TrifaToxService.orma.selectFromGroupDB();
        final List<GroupDB> groups = reads.rows(groupRows::toListOrFail, groupRows::toList);
        final Set<String> memberOf = new HashSet<>();
        for (final GroupDB group : groups)
        {
            if (TextUtils.isEmpty(group.group_identifier)
                || HelperGroup.is_removed_legacy_public_community_group(group.group_identifier))
            {
                continue;
            }
            final AirModel.Entry entry = groupEntry(context, group,
                                                    count(groupTransit, group.group_identifier.toLowerCase(Locale.ROOT)),
                                                    photos);
            entries.add(entry);
            sources.put(entry.id, new Source(null, group, null));
            try
            {
                // In toxcore means a member; a group we left keeps its row but takes new invitations.
                if (HelperGroup.tox_group_by_groupid__wrapper(group.group_identifier) >= 0)
                {
                    memberOf.add(group.group_identifier);
                }
            }
            catch (Throwable ignored)
            {
                // The native side may not be up yet: the cards wait for the next build.
            }
        }

        final ConferenceDB conferenceRows = TrifaToxService.orma.selectFromConferenceDB();
        final List<ConferenceDB> conferences = reads.rows(conferenceRows::toListOrFail, conferenceRows::toList);
        for (final ConferenceDB conference : conferences)
        {
            if (TextUtils.isEmpty(conference.conference_identifier))
            {
                continue;
            }
            final AirModel.Entry entry = conferenceEntry(context, conference);
            entries.add(entry);
            sources.put(entry.id, new Source(null, null, conference));
        }

        entries.add(savedEntry(context));
        pinEntries(context, entries, sources, reads.whole());
        // KHANDAQ (redesign v2, C02): the bell off of a muted chat, on the clock of this read; the list reads again
        // when the first mute for a time runs out.
        final long nowSec = now / 1000L;
        final List<Long> mutedUntils = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++)
        {
            entries.set(i, entries.get(i).known(network));
            // KHANDAQ (task 19 B): the marks of the row, from the summary of its chat in memory.
            entries.set(i, entries.get(i).withBadges(ChatBadgeBook.summaryOf(entries.get(i).id)));
            final long mutedUntil = mutedUntil(sources.get(entries.get(i).id));
            mutedUntils.add(mutedUntil);
            entries.set(i, entries.get(i).withMuted(ChatMute.isMuted(mutedUntil, nowSec)));
        }
        final long muteEnds = ChatMute.nextChange(nowSec, mutedUntils);
        worker().removeCallbacks(MUTE_ENDED);
        if (muteEnds > 0L)
        {
            worker().postDelayed(MUTE_ENDED, (muteEnds - nowSec) * 1000L);
        }

        // A request from someone who is a contact by now (accepted here or on another path) is answered.
        AirRequestStore.forget(friendKeys);
        // KHANDAQ (CNT-11): an offer from a member whose name came after it takes that name now, and keeps it.
        GroupContactExchange.learnWaitingNames();
        final List<AirModel.Request> requests = new ArrayList<>();
        for (final AirRequestStore.Pending pending : AirRequestStore.snapshot())
        {
            final String time = ChatListUiHelper.format_chat_list_time(context, pending.receivedMs);
            requests.add(pending.group != null
                         ? AirModel.Request.groupContact(pending.publicKey,
                                                         shownMemberName(pending.group.memberName,
                                                                         pending.group.memberKey),
                                                         pending.group.groupName, time, pending.receivedMs)
                         : new AirModel.Request(pending.publicKey, pending.message, time, pending.receivedMs));
        }
        // E12: invitations to groups wait beside the requests; Join goes through the contact who invites.
        // One to a group we are in by now (joined from another card or by ID) is answered.
        AirInviteStore.forgetGroups(memberOf);
        for (final AirInviteStore.Invite invite : AirInviteStore.snapshot())
        {
            final FriendList inviter = friendsByKey.get(invite.inviterKey);
            String inviterName = inviter == null ? "" : HelperFriend.display_name_from_friendlist(inviter, invite.inviterKey);
            if (TextUtils.isEmpty(inviterName))
            {
                inviterName = HelperFriend.contact_fallback_label(invite.inviterKey);
            }
            // The same presence the contact's own row shows, so the card never says "once online" beside
            // a row that says "online", nor of a contact whose presence shows approximately (PRS-02).
            requests.add(AirModel.Request.invite(invite.id, invite.inviterKey,
                                                 NameRules.sanitizeDisplayText(invite.groupName), inviterName,
                                                 FriendPresenceHelper.is_friend_online(inviter),
                                                 inviter != null && contactApproximate(invite.inviterKey),
                                                 ChatListUiHelper.format_chat_list_time(context, invite.receivedMs),
                                                 invite.receivedMs));
        }

        // KHANDAQ (docs/NAMES.md §7): our own name through the same display path as any other, cleaned.
        final String name = NameRules.sanitizeIncomingName(TRIFAGlobals.global_my_name);
        logPresence(network, entries);
        return new Data(entries, requests, network, name, ProfileTabAvatarHelper.ownPhoto(), photos, sources, true,
                        seenBy);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1): the lists of chats of one build, each read with its failure told
     * (toListOrFail), and whether all of them went through. sorm's toList swallows a read that fails and gives what it
     * had by then, none or some, so a chat that did not read looked like a chat that is not there. A list whose read
     * failed is read again as before (toList), and its rows show as they did.
     */
    static final class ListReads
    {
        /** A read of rows that tells its failure (toListOrFail). */
        interface OrFail<T>
        {
            List<T> read() throws SQLException;
        }

        private boolean whole = true;

        /** The rows of {@code orFail}; when it fails, those of {@code asBefore}, and the build is not whole. */
        <T> List<T> rows(final OrFail<T> orFail, final Supplier<List<T>> asBefore)
        {
            try
            {
                return orFail.read();
            }
            catch (SQLException e)
            {
                whole = false;
                Log.i(TAG, "build: a list of chats did not read: " + e.getClass().getSimpleName());
                return asBefore.get();
            }
        }

        /** Whether every list read so far went through. */
        boolean whole()
        {
            return whole;
        }
    }

    /**
     * KHANDAQ (wave 1, 30.11.2026): the rows pinned to the top (ChatPins): Saved Messages until the person unpins it,
     * then the chats the person pinned, the one pinned last first; Khandaq Community keeps the place the product gives
     * it. A pinned chat that is no longer among the rows (deleted, or gone from the database) drops out of the store.
     * KHANDAQ (docs/KEEP-HISTORY.md, H1): only after a build whose lists of chats all went through ({@code whole},
     * ListReads): a chat that a list which did not read left out is not known to be gone, and keeps its pin.
     * KHANDAQ (docs/KEEP-HISTORY.md, H1b): nor while an import over the profile holds its chats (ImportHold): their
     * tables are wiped until a start loads them from toxcore, and none of them is known to be gone.
     */
    static void pinEntries(final Context context, final List<AirModel.Entry> entries, final Map<String, Source> sources,
                           final boolean whole)
    {
        final SharedPreferences prefs = ChatPins.prefs(context);
        final Set<String> existing = new HashSet<>();
        for (final AirModel.Entry entry : entries)
        {
            final String key = pinKey(entry.id, sources.get(entry.id));
            if (key != null)
            {
                existing.add(key);
            }
        }
        if (whole && !ImportHold.holds(context))
        {
            ChatPins.retain(prefs, existing);
        }
        final List<String> pinned = ChatPins.pinned(prefs);
        final boolean savedPinned = ChatPins.savedPinned(prefs);
        for (int i = 0; i < entries.size(); i++)
        {
            final AirModel.Entry entry = entries.get(i);
            final int rank = entry.kind == AirModel.EntryKind.SAVED
                             ? (savedPinned ? AirModel.Entry.PIN_SAVED : AirModel.Entry.PIN_NONE)
                             : ChatPins.rank(pinned, pinKey(entry.id, sources.get(entry.id)));
            entries.set(i, entry.withPin(rank));
        }
    }

    /** The key a chat is pinned and starred by (ChatFavoritesHelper); null for Saved Messages and for no chat. */
    static String pinKey(final String entryId, final Source source)
    {
        if (source == null || SAVED_ID.equals(entryId))
        {
            return null;
        }
        if (source.friend != null)
        {
            return ChatFavoritesHelper.friendKey(source.friend.tox_public_key_string);
        }
        if (source.group != null)
        {
            return ChatFavoritesHelper.groupKey(source.group.group_identifier);
        }
        if (source.conference != null)
        {
            return ChatFavoritesHelper.conferenceKey(source.conference.conference_identifier);
        }
        return null;
    }

    /**
     * KHANDAQ (docs/NAMES.md §5.5): two contacts with the same name, or with names that look alike, are told apart by
     * key: each shows " #A1B2C3" (the end of the key) next to it. {@code nameUses} is what {@link #countName} counted.
     */
    static String sameNameTagged(final String shown, final String publicKey, final Map<String, Integer> nameUses)
    {
        final Integer seen = nameUses.get(NameRules.sharedNameKey(shown));
        return seen != null && seen > 1 ? shown + " #" + NameRules.fallbackKeyTag(publicKey) : shown;
    }

    /** One more contact of the name {@code shown}, by what names are compared by (docs/NAMES.md §5.5). */
    static void countName(final Map<String, Integer> nameUses, final String shown)
    {
        final String key = NameRules.sharedNameKey(shown);
        final Integer seen = nameUses.get(key);
        nameUses.put(key, seen == null ? 1 : seen + 1);
    }

    /**
     * KHANDAQ (docs/NAMES.md §5): the member's name an offer card keeps, as shown: a label of the member's key as it
     * is, any other name cleaned, a name of nothing the key's label. Cards stored by an earlier version included.
     */
    static String shownMemberName(@Nullable final String stored, @Nullable final String memberKey)
    {
        if (stored != null && NameRules.isKeyLabel(stored, memberKey))
        {
            return stored.trim();
        }
        final String cleaned = NameRules.sanitizeIncomingName(stored);
        return cleaned.isEmpty() ? HelperFriend.member_fallback_label(memberKey) : cleaned;
    }

    /**
     * KHANDAQ (UX-1, NET-01): {@code network}, our own node: while it is not online the person's presence is not known
     * (AirModel.Reach#known), and the row's count in transit and the mark of its last text go by that, as the
     * conversation's tray and marks do (friendReachNow).
     */
    private static AirModel.Entry friendEntry(final Context context, final FriendList friend, final String publicKey,
                                              final long now, final long nowSeconds, final boolean selfLinkSettling,
                                              final AirModel.NetworkState network, final int transitCount,
                                              final Map<String, ChatBubbleUiHelper.AvatarMeta> photos,
                                              final Map<String, Integer> nameUses)
    {
        String title = HelperFriend.display_name_from_friendlist(friend, publicKey);
        if (TextUtils.isEmpty(title))
        {
            title = HelperFriend.contact_fallback_label(publicKey);
        }
        else
        {
            title = sameNameTagged(title, publicKey, nameUses);
        }

        final AirModel.Reach reach = friendReach(friend, publicKey, nowSeconds, selfLinkSettling).known(network);
        final List<Message> near = new ArrayList<>(ChatListMediaLine.NEAR);
        final DirectLast read = directLast(publicKey, near);
        final Message last = read.shown;
        final long activity = read.activityMs;
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): a draft with no words is none, as an empty one.
        final String draft = ChatDraftHelper.shown_draft(ChatDraftHelper.load_friend_draft(publicKey));

        String preview = "";
        AirModel.PreviewStyle style = AirModel.PreviewStyle.MESSAGE;
        AirModel.PreviewMedia media = AirModel.PreviewMedia.NONE;
        String spokenKind = "";
        if (isTyping(publicKey))
        {
            preview = context.getString(R.string.chat_presence_typing);
            style = AirModel.PreviewStyle.TYPING;
        }
        else if (!TextUtils.isEmpty(draft))
        {
            preview = ChatDraftHelper.format_draft_preview(context, draft);
            style = AirModel.PreviewStyle.DRAFT;
        }
        else if (last != null)
        {
            // KHANDAQ (owner task 4): an album says its caption, or "Album: 5 photos".
            // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): a photo, a video or an album says the words
            // of its caption after the glyph of its kind, else what it is; any other message its own line
            // (ChatListMediaLine).
            final ChatListUiHelper.Preview shown =
                    ChatListMediaLine.direct(context, lineLog(publicKey, last, near), last).preview;
            preview = shown.text;
            media = shown.media;
            spokenKind = shown.kind;
        }
        else
        {
            preview = context.getString(reach.requestSent() ? R.string.air_hint_request_sent
                                                            : R.string.air_hint_no_messages);
            style = AirModel.PreviewStyle.HINT;
        }

        String photoKey = null;
        final ChatBubbleUiHelper.AvatarMeta photo = ChatBubbleUiHelper.peer_avatar_meta(friend);
        if (photo.loadable)
        {
            // The update time is part of the key, so a new photo rebinds the row.
            photoKey = publicKey + "@" + photo.updateTs;
            photos.put(photoKey, photo);
        }

        final boolean hasConversation = last != null || !TextUtils.isEmpty(draft);
        return new AirModel.Entry(FRIEND_PREFIX + publicKey,
                                  hasConversation ? AirModel.EntryKind.DIRECT : AirModel.EntryKind.CONTACT,
                                  title, reach, preview, style,
                                  last == null ? null : directDelivery(last, reach.isLive()),
                                  last == null ? "" : ChatListUiHelper.format_chat_list_time(context, shownMs(last)),
                                  activity, reach.messagesInTransit(transitCount),
                                  ChatListUiHelper.cached_friend_unread_count(publicKey),
                                  ChatFavoritesHelper.isFavorite(context, ChatFavoritesHelper.friendKey(publicKey)),
                                  photoKey, AirModel.Tone.index(publicKey)).withPreview("", media, spokenKind);
    }

    private static AirModel.Reach friendReach(final FriendList friend, final String publicKey, final long nowSeconds,
                                              final boolean selfLinkSettling)
    {
        final AirModel.Reach link = friendLink(friend, publicKey, nowSeconds, selfLinkSettling);
        return link.shownAs(link.approximate || contactApproximate(publicKey));
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 1): whether what shows of a contact's presence is
     * approximate now: they asked for it, we ask it of contacts, or all this device has of them is the time the profile
     * file of a restore or an import kept (12.9, rule 3). From memory once read, on any thread.
     */
    static boolean contactApproximate(@Nullable final String publicKey)
    {
        return AirPresence.ofContact(OnlineAsks.setting(), OnlineAsks.contactAsks(publicKey),
                                     AirRequestStore.restoredSeenMs(publicKey) > 0L);
    }

    /** The link with a friend, or since when there is none. */
    private static AirModel.Reach friendLink(final FriendList friend, final String publicKey, final long nowSeconds,
                                             final boolean selfLinkSettling)
    {
        if (FriendPresenceHelper.is_friend_online(friend))
        {
            return AirModel.Reach.friend(friend.TOX_CONNECTION == AirModel.TOX_CONNECTION_UDP
                                         ? AirModel.TOX_CONNECTION_UDP : AirModel.TOX_CONNECTION_TCP,
                                         0L, nowSeconds, selfLinkSettling);
        }
        // KHANDAQ (QA live, F2; PRS-02, docs/DESIGN-online-badge.md 12.9, rule 3): only our own request waits for a
        // reply. A contact whose request we accepted is away since that request reached us, and one a restored or
        // imported profile file brought since the time it kept, until the first link.
        final boolean neverLinked = neverConnected(friend, publicKey);
        return AirModel.Reach.unlinked(neverLinked, neverLinked ? AirRequestStore.acceptedRequestMs(publicKey)
                                                                : AirRequestStore.NOT_ACCEPTED,
                                       AirRequestStore.restoredSeenMs(publicKey),
                                       FriendPresenceHelper.resolve_last_seen_ms(friend), nowSeconds, selfLinkSettling);
    }

    /**
     * Added, and the other side never answered: no capabilities ever exchanged, never seen online,
     * and nothing ever received from them. One of these alone can be missing on an old peer.
     */
    private static boolean neverConnected(final FriendList friend, final String publicKey)
    {
        if (friend.capabilities != 0L || friend.msgv3_capability == 1L)
        {
            return false;
        }
        final long seen = friend.last_online_timestamp_real;
        if (seen > 0L && seen != LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE && seen != LAST_ONLINE_TIMSTAMP_ONLINE_NOW)
        {
            return false;
        }
        return !HelperFriend.has_incoming_dm_messages(publicKey);
    }

    /**
     * What the row of a chat takes from its newest messages ({@link DirectLast}). An outgoing message keeps
     * rcvd_timestamp at 0 until its receipt, so ordering by that column alone misses what we just sent: ask by both
     * columns. KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): {@code near} gets the newest
     * ChatListMediaLine.NEAR by the time they were sent, as that read takes them: they tell whether a picture may stand
     * beside the last, with no read of their own (lineLog). KHANDAQ (inbox #285, docs/CHATLIST-LINE.md rule 8): the row
     * shows the message of those read that stands last in the conversation, where a person's text that came late
     * stands at the second it says (DirectTextPlace), and keeps its place in the list by the later time of the newest
     * by either column (effectiveTimeMs): when its chat last had something.
     */
    static DirectLast directLast(final String publicKey, final List<Message> near)
    {
        // KHANDAQ (task 48, PWR-03): each read by index_newest_sent_on_Message or index_newest_rcvd_on_Message, from
        // the newest row on, not a sort of every message of the person (Message.tox_friendpubkeyNewestEq).
        List<Message> bySent = TrifaToxService.orma.selectFromMessage().tox_friendpubkeyNewestEq(publicKey)
                .orderBySent_timestampDesc().limit(ChatListMediaLine.NEAR).toList();
        near.addAll(bySent);
        List<Message> byReceived = TrifaToxService.orma.selectFromMessage().tox_friendpubkeyNewestEq(publicKey)
                .orderByRcvd_timestampDesc().limit(1).toList();
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 4): a message past its end is no preview, before the
        // sweep took it too: the newest one still shown is.
        if (!bySent.isEmpty() && AutoDeleteFriend.hidden(bySent.get(0)))
        {
            bySent = firstShown(TrifaToxService.orma.selectFromMessage().tox_friendpubkeyNewestEq(publicKey)
                                        .orderBySent_timestampDesc().limit(HIDDEN_LOOKAHEAD).toList());
        }
        if (!byReceived.isEmpty() && AutoDeleteFriend.hidden(byReceived.get(0)))
        {
            byReceived = firstShown(TrifaToxService.orma.selectFromMessage().tox_friendpubkeyNewestEq(publicKey)
                                            .orderByRcvd_timestampDesc().limit(HIDDEN_LOOKAHEAD).toList());
        }
        final Message first = bySent.isEmpty() ? null : bySent.get(0);
        final Message second = byReceived.isEmpty() ? null : byReceived.get(0);
        if ((first == null) && (second == null))
        {
            return new DirectLast(null, 0L);
        }
        final Message newest = (first != null) ? first : second;
        final List<Message> read = new ArrayList<>(near);
        read.addAll(bySent);
        read.addAll(byReceived);
        // The conversation's order: by the time each was sent, a person's text that came live where it came.
        final List<Message> ordered = ChatListMediaLine.inLogOrder(read, newest);
        final long activity = Math.max((first == null) ? 0L : effectiveTimeMs(first),
                                       (second == null) ? 0L : effectiveTimeMs(second));
        return new DirectLast(ordered.isEmpty() ? newest : ordered.get(ordered.size() - 1), activity);
    }

    /**
     * KHANDAQ (inbox #285, docs/CHATLIST-LINE.md rule 8): what the row of a chat with a person, or of Saved Messages,
     * takes from its newest messages.
     */
    static final class DirectLast
    {
        /** The message whose words, mark and time the row shows; null for none. */
        @Nullable
        final Message shown;
        /** When the chat last had something, the row's place in the list; 0 for nothing. */
        final long activityMs;

        DirectLast(@Nullable final Message shown, final long activityMs)
        {
            this.shown = shown;
            this.activityMs = activityMs;
        }
    }

    /** The message the line of the chat with {@code publicKey} shows (directLast). */
    static Message lastDirectMessage(final String publicKey, final List<Message> near)
    {
        return directLast(publicKey, near).shown;
    }

    /** How far a preview looks past messages that ended and wait for the sweep (task 31). */
    static final int HIDDEN_LOOKAHEAD = 64;

    /**
     * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the newest messages of the chat with {@code publicKey}
     * among which the line of its last, {@code last}, finds the album or the caption of a picture
     * (ChatListMediaLine): {@code near}, the newest two lastDirectMessage read with it, when no picture may stand
     * among them, with no read of its own (task 48, PWR-03); else the newest ChatListMediaLine.LOOK.
     */
    static List<Message> lineLog(final String publicKey, final Message last, final List<Message> near)
    {
        try
        {
            return ChatListMediaLine.mayShowAPicture(last, near) ? newestBySent(publicKey, ChatListMediaLine.LOOK)
                                                                 : near;
        }
        catch (Exception e)
        {
            return Collections.singletonList(last);
        }
    }

    /** The newest {@code count} messages of the chat with {@code publicKey} by the time they were sent. */
    private static List<Message> newestBySent(final String publicKey, final int count)
    {
        // KHANDAQ (task 48, PWR-03): by index_newest_sent_on_Message, as lastDirectMessage reads its last.
        return TrifaToxService.orma.selectFromMessage().tox_friendpubkeyNewestEq(publicKey)
                .orderBySent_timestampDesc().limit(count).toList();
    }

    private static List<Message> firstShown(final List<Message> newestFirst)
    {
        final List<Message> shown = AutoDeleteFriend.shown(newestFirst);
        return shown.isEmpty() ? shown : shown.subList(0, 1);
    }

    /**
     * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the moment the row says, the one the bubble of its last
     * message shows (MessageClock.shownMs): a text that came late says when it was sent. The row keeps its place in the
     * list by when it came (its activity), so a late text still lifts its chat.
     */
    static long shownMs(final Message message)
    {
        return ChatListUiHelper.normalize_message_timestamp_ms(MessageClock.shownMs(message));
    }

    /** The same for the last message of a group. */
    static long shownMs(final GroupMessage message)
    {
        return ChatListUiHelper.normalize_message_timestamp_ms(MessageClock.shownMs(message));
    }

    private static long effectiveTimeMs(final Message message)
    {
        final long precise = Math.max(message.rcvd_timestamp_ms, message.sent_timestamp_ms);
        final long time = precise > 0L ? precise : Math.max(message.rcvd_timestamp, message.sent_timestamp);
        return ChatListUiHelper.normalize_message_timestamp_ms(time);
    }

    /**
     * Null for an incoming message, a call note or a cancelled file: those carry no mark. A text follows
     * the conversation's rule ({@link AirModel.Delivery#ofDirectText}): in transit while the person is
     * away, sent or leaving while they are online. KHANDAQ (0.2.57): seen once the person's watermark
     * covers it, as in the conversation: a text sent or delivered, a file once it arrived.
     */
    static AirModel.Delivery directDelivery(final Message message, final boolean personOnline)
    {
        if (message.direction != 1 || HelperMessageEdit.isLocalCallLogRow(message) || AutoDeleteFriend.isLine(message))
        {
            return null;
        }
        if (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // The outgoing file holders' states: waiting for the other side is a clock, accepted or
            // running is one check, finished is two; a cancelled transfer has no mark.
            if (message.state == TOX_FILE_CONTROL_CANCEL.value)
            {
                return message.filedb_id == -1 ? null : AirModel.Delivery.DELIVERED.seenIf(
                        HelperMessageSeen.coveredBySeen(message));
            }
            if (isFileInTransit(message))
            {
                return AirModel.Delivery.TRANSIT;
            }
            // Still running: the conversation shows it leaving (AirFileEntry), so it is not seen yet here either.
            return AirModel.Delivery.SENT;
        }
        return AirModel.Delivery.ofDirectText(message.read, MessageDeliveryRetryHelper.isDirectFailed(message),
                                              message.message_id, personOnline)
                                .seenIf(HelperMessageSeen.coveredBySeen(message));
    }

    /**
     * One of our 1:1 texts that goes on its own once the person is online: no receipt yet, and the
     * delivery watchdog has not given up on it (that one says "not sent" and offers Retry). Call notes,
     * notes to yourself and system rows never wait. The conversation's tray and the list's count both
     * use it, and both only while the person is away.
     */
    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): one of our 1:1 files that the person has not taken yet,
     * queued or offered. With the texts of {@link #isWaitingDirectText} it waits in the conversation's tray while they
     * are away, and the list counts it.
     */
    static boolean isWaitingDirectFile(final Message m)
    {
        return m != null && m.direction == 1 && m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value && isFileInTransit(m)
               && !HelperMessageEdit.isLocalCallLogRow(m) && !TextUtils.isEmpty(m.tox_friendpubkey)
               && !FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
    }

    static boolean isWaitingDirectText(final Message m)
    {
        return m != null && m.direction == 1 && m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value && !m.read
               && !MessageDeliveryRetryHelper.isDirectFailed(m) && !HelperMessageEdit.isLocalCallLogRow(m)
               && !TextUtils.isEmpty(m.tox_friendpubkey) && !FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey)
               && !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_friendpubkey);
    }

    static AirModel.Delivery groupDelivery(final GroupMessage message)
    {
        if (message == null || message.direction != 1)
        {
            return null;
        }
        if (message.private_message == 0 && message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // KHANDAQ (0.2.56): our group file never gets a message id (it is not a toxcore message), so every one
            // of them counted as in transit, for good. The list says what the file's row says.
            return AirModel.Delivery.ofGroupFile(
                    ChatTransferProgressHelper.outgoingGroupPhase(message.group_identifier, message.msg_id_hash));
        }
        return mapStatus(MessageStatusHelper.resolveGroupOutgoing(message));
    }

    private static AirModel.Delivery mapStatus(final MessageStatusHelper.OutgoingStatus status)
    {
        switch (status)
        {
            case FAILED:
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, The mark): a row of our caption that did not go
                // with its file, the one group row that stands so (resolveGroupOutgoing): no mark, as a file of ours
                // that did not go (AirModel.Delivery.ofGroupFile), and in no count of the messages in transit.
                return null;
            case SENDING:
            case NOT_DELIVERED:
                return AirModel.Delivery.TRANSIT;
            case DELIVERED:
            case READ:
                return AirModel.Delivery.DELIVERED;
            case SENT:
            default:
                return AirModel.Delivery.SENT;
        }
    }

    private static boolean isFileInTransit(final Message message)
    {
        if (message.state == TOX_FILE_CONTROL_CANCEL.value)
        {
            return false;
        }
        return message.ft_outgoing_queued || (message.state == TOX_FILE_CONTROL_PAUSE.value && !message.ft_accepted);
    }

    /**
     * Our 1:1 messages and files that have not reached the person yet, counted per public key: texts
     * without a receipt ({@link #isWaitingDirectText}) and files the other side has not taken. A row
     * shows the count only while the person is away ({@link AirModel.Reach#messagesInTransit}), as the
     * conversation's tray does. KHANDAQ (inbox #163): as messages the conversation shows
     * ({@link #directTransitEntries}), a picture with its caption once, an album once. KHANDAQ (MSG-34): none past
     * its end ({@link #collectDirectTransit}).
     */
    static Map<String, Integer> directTransitCounts(final Context context)
    {
        final Map<String, Map<Long, Message>> byKey = new HashMap<>();
        // Text without a receipt, whether toxcore has taken it or not: it waits for the person.
        collectDirectTransit(byKey, transitTexts(null).limit(TRANSIT_ROWS_MAX).toList());
        // Files the other side has not accepted yet, and files still queued behind another transfer.
        collectDirectTransit(byKey, transitFilesNotTaken(null).limit(TRANSIT_ROWS_MAX).toList());
        collectDirectTransit(byKey, transitFilesQueued(null).limit(TRANSIT_ROWS_MAX).toList());
        final Map<String, Integer> counts = new HashMap<>();
        for (final Map.Entry<String, Map<Long, Message>> entry : byKey.entrySet())
        {
            counts.put(entry.getKey(), directTransitEntries(context, new ArrayList<>(entry.getValue().values())));
        }
        return counts;
    }

    /**
     * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" behind the database's lock): the queries of our
     * messages in transit, of the person {@code key} or of every person (null), for the chat list's counts and a chat's
     * tray. Their terms are those only index_transit_on_Message (MainActivity, schema 10256) serves, so they read the
     * rows in transit and not nearly all of Message, as the indexes of TRIFA_MESSAGE_TYPE and ft_accepted had them do
     * (sorm Message.directionInTransitEq). Texts without a receipt, whether toxcore has taken them or not.
     */
    static Message transitTexts(@Nullable final String key)
    {
        return messagesOf(key).directionInTransitEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).readEq(false);
    }

    /** Files the other side has not accepted yet; see {@link #transitTexts}. */
    static Message transitFilesNotTaken(@Nullable final String key)
    {
        return messagesOf(key).directionInTransitEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value)
                .stateInTransitEq(TOX_FILE_CONTROL_PAUSE.value).ft_acceptedInTransitEq(false);
    }

    /**
     * Files still queued behind another transfer. Its query is as it was: the index of ft_outgoing_queued, which holds
     * only the queued ones, serves it.
     */
    static Message transitFilesQueued(@Nullable final String key)
    {
        return messagesOf(key).directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).ft_outgoing_queuedEq(true)
                .stateNotEq(TOX_FILE_CONTROL_CANCEL.value);
    }

    private static Message messagesOf(@Nullable final String key)
    {
        final Message query = TrifaToxService.orma.selectFromMessage();
        return key == null ? query : query.tox_friendpubkeyEq(key);
    }

    private static void collectDirectTransit(final Map<String, Map<Long, Message>> byKey, final List<Message> rows)
    {
        for (final Message message : rows)
        {
            final boolean waiting = message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value ? isWaitingDirectFile(message)
                                                                                    : isWaitingDirectText(message);
            // KHANDAQ (MSG-34, docs/AUTO-DELETE.md section 7, rule 4): one past its end, here until the sweep takes
            // it, is in no tray and no count, as the chat, the list, search and notifications leave it out.
            if (!waiting || AutoDeleteFriend.hidden(message))
            {
                continue;
            }
            final String key = message.tox_friendpubkey.toUpperCase(Locale.ROOT);
            Map<Long, Message> ofPerson = byKey.get(key);
            if (ofPerson == null)
            {
                ofPerson = new HashMap<>();
                byKey.put(key, ofPerson);
            }
            ofPerson.put(message.id, message);
        }
    }

    /**
     * KHANDAQ (14.12.2026, inbox #163, design/DESIGN.md "In transit"): how many messages {@code rows}, ours in transit
     * to one person, are as the conversation shows them: a photo or a video with the caption it draws under it is one,
     * an album is one with its items and its caption (the tags of its ids), any other row is one.
     */
    static int directTransitEntries(final Context context, final List<Message> rows)
    {
        return directTransitMessages(context, rows).size();
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): one message of ours in transit to a person as the
     * conversation shows it ({@link #directTransitMessages}), with every row it is kept in.
     */
    static final class TransitMessage
    {
        /** Its files, oldest first: the items of an album, a photo, a video, any other file. */
        final List<Message> files = new ArrayList<>();
        /** The rows it holds besides: the line "Forwarded from" of a forwarded file, a second caption. */
        final List<Message> others = new ArrayList<>();
        /** The tag of its album; null for any other message. */
        @Nullable
        final MediaAlbum.Tag album;
        /** Its words: a text of its own, or the caption of its picture or of its album; null for none. */
        @Nullable
        Message text;

        private TransitMessage(@Nullable final MediaAlbum.Tag album)
        {
            this.album = album;
        }

        /** The row the tray names it by: its first file, or its text. */
        @Nullable
        Message head()
        {
            return files.isEmpty() ? text : files.get(0);
        }

        /** Every row it is kept in: the log leaves them all out while it waits in the tray, Cancel takes them all. */
        List<Message> rows()
        {
            final List<Message> all = new ArrayList<>(files);
            if (text != null)
            {
                all.add(text);
            }
            all.addAll(others);
            return all;
        }

        private void take(final Message caption)
        {
            if (text == null)
            {
                text = caption;
            }
            else
            {
                others.add(caption);
            }
        }
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the messages {@code rows} are, by the rule of
     * {@link #directTransitEntries}, oldest first, each with every row it is kept in: the tray of the conversation
     * shows one entry for each.
     */
    static List<TransitMessage> directTransitMessages(final Context context, final List<Message> rows)
    {
        final List<Message> ordered = new ArrayList<>(rows);
        Collections.sort(ordered, (a, b) -> (a.sent_timestamp != b.sent_timestamp)
                                            ? Long.compare(a.sent_timestamp, b.sent_timestamp) : Long.compare(a.id, b.id));
        // KHANDAQ (15.12.2026, inbox #171): a forwarded file and its line are one message; a line belongs to the first
        // file that names it.
        final int[] lineOf = ForwardLineUi.lineIndexes(ordered, false);
        final Map<Integer, Integer> fileOfLine = new HashMap<>();
        for (int index = 0; index < lineOf.length; index++)
        {
            if ((lineOf[index] >= 0) && !fileOfLine.containsKey(lineOf[index]))
            {
                fileOfLine.put(lineOf[index], index);
            }
        }
        final List<TransitMessage> messages = new ArrayList<>();
        final Map<String, TransitMessage> ofAlbum = new HashMap<>();
        final Map<Integer, TransitMessage> ofFile = new HashMap<>();
        for (int index = 0; index < ordered.size(); index++)
        {
            final Message message = ordered.get(index);
            if (fileOfLine.containsKey(index))
            {
                continue;
            }
            if (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                final MediaAlbum.Tag item = MediaAlbum.readTag(message.ft_id_anchor_hex, MediaAlbum.Where.FILE);
                TransitMessage of = (item == null) ? null : ofAlbum.get(item.albumId);
                if (of == null)
                {
                    of = new TransitMessage(item);
                    messages.add(of);
                    if (item != null)
                    {
                        ofAlbum.put(item.albumId, of);
                    }
                }
                of.files.add(message);
                ofFile.put(index, of);
                continue;
            }
            final MediaAlbum.Tag caption = MediaAlbum.readTag(message.msg_idv3_hash, MediaAlbum.Where.TEXT);
            final TransitMessage album = (caption == null) ? null : ofAlbum.get(caption.albumId);
            if (album != null)
            {
                album.take(message);
                continue;
            }
            final TransitMessage picture = (index > 0) ? ofFile.get(index - 1) : null;
            if ((picture != null) && ChatCaptionHelper.draws_as_caption(context, ordered.get(index - 1), message))
            {
                picture.take(message);
                continue;
            }
            final TransitMessage words = new TransitMessage(null);
            words.text = message;
            messages.add(words);
        }
        final List<Integer> lines = new ArrayList<>(fileOfLine.keySet());
        Collections.sort(lines);
        for (final Integer line : lines)
        {
            final TransitMessage of = ofFile.get(fileOfLine.get(line));
            if (of != null)
            {
                of.others.add(ordered.get(line));
            }
        }
        return messages;
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): our rows to the person {@code key} in transit, as
     * {@link #directTransitCounts} reads them for every person: texts without a receipt, files they have not taken.
     */
    static List<Message> directTransitRows(final String key)
    {
        final Map<String, Map<Long, Message>> byKey = new HashMap<>();
        collectDirectTransit(byKey, transitTexts(key).orderBySent_timestampDesc().limit(TRANSIT_ROWS_MAX).toList());
        collectDirectTransit(byKey, transitFilesNotTaken(key).orderBySent_timestampDesc().limit(TRANSIT_ROWS_MAX)
                .toList());
        collectDirectTransit(byKey, transitFilesQueued(key).orderBySent_timestampDesc().limit(TRANSIT_ROWS_MAX)
                .toList());
        final Map<Long, Message> ofPerson = byKey.get(key.toUpperCase(Locale.ROOT));
        return (ofPerson == null) ? new ArrayList<>() : new ArrayList<>(ofPerson.values());
    }

    /**
     * Our group messages that toxcore has not taken yet (no message id), counted per group id. KHANDAQ (MSG-34): none
     * past its end ({@link #collectGroupTransit}).
     */
    static Map<String, Integer> groupTransitCounts(final Context context)
    {
        final Map<String, Map<Long, GroupMessage>> byGroup = new HashMap<>();
        collectGroupTransit(byGroup, TrifaToxService.orma.selectFromGroupMessage().directionWithIdEq(1)
                .private_messageWithIdEq(0).message_id_toxEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)
                .limit(TRANSIT_ROWS_MAX).toList());
        collectGroupTransit(byGroup, TrifaToxService.orma.selectFromGroupMessage().directionEq(1).private_messageEq(0)
                .message_id_toxEq("").limit(TRANSIT_ROWS_MAX).toList());
        collectGroupTransit(byGroup, TrifaToxService.orma.selectFromGroupMessage().directionEq(1).private_messageEq(0)
                .message_id_toxIsNull().limit(TRANSIT_ROWS_MAX).toList());
        final Map<String, Integer> counts = new HashMap<>();
        for (final Map.Entry<String, Map<Long, GroupMessage>> entry : byGroup.entrySet())
        {
            counts.put(entry.getKey(), groupTransitEntries(context, new ArrayList<>(entry.getValue().values())));
        }
        return counts;
    }

    private static void collectGroupTransit(final Map<String, Map<Long, GroupMessage>> byGroup,
                                            final List<GroupMessage> rows)
    {
        for (final GroupMessage message : rows)
        {
            // KHANDAQ (MSG-34): one past its end is in no count, as in a chat with a person (collectDirectTransit).
            if (TextUtils.isEmpty(message.group_identifier) || groupDelivery(message) != AirModel.Delivery.TRANSIT
                || AutoDeleteGroup.hidden(message))
            {
                continue;
            }
            final String key = message.group_identifier.toLowerCase(Locale.ROOT);
            Map<Long, GroupMessage> ofGroup = byGroup.get(key);
            if (ofGroup == null)
            {
                ofGroup = new HashMap<>();
                byGroup.put(key, ofGroup);
            }
            ofGroup.put(message.id, message);
        }
    }

    /**
     * KHANDAQ (14.12.2026, inbox #163): as {@link #directTransitEntries}, in a group: an album by the tags of its files,
     * its caption and the caption of a photo or a video by the text the group draws under it.
     */
    static int groupTransitEntries(final Context context, final List<GroupMessage> rows)
    {
        final List<GroupMessage> ordered = new ArrayList<>(rows);
        Collections.sort(ordered, (a, b) -> (a.sent_timestamp != b.sent_timestamp)
                                            ? Long.compare(a.sent_timestamp, b.sent_timestamp) : Long.compare(a.id, b.id));
        final Set<String> albums = new HashSet<>();
        // KHANDAQ (15.12.2026, inbox #171): a forwarded file and its line are one message.
        final Set<Object> lines = ForwardLineUi.linesAmong(ordered, true);
        int count = 0;
        GroupMessage previous = null;
        for (final GroupMessage message : ordered)
        {
            if (lines.contains(message))
            {
                previous = message;
                continue;
            }
            if (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                final MediaAlbum.Tag item = MediaAlbum.readTag(message.msg_id_hash, MediaAlbum.Where.FILE);
                if ((item == null) || albums.add(item.albumId))
                {
                    count++;
                }
            }
            else if (!((previous != null) && ChatCaptionHelper.draws_as_group_caption(context, previous, message)))
            {
                count++;
            }
            previous = message;
        }
        return count;
    }

    private static int count(final Map<String, Integer> counts, final String key)
    {
        final Integer value = counts.get(key.toUpperCase(Locale.ROOT));
        if (value != null)
        {
            return value;
        }
        final Integer lower = counts.get(key.toLowerCase(Locale.ROOT));
        return lower == null ? 0 : lower;
    }

    /** The row of a group in the list. KHANDAQ (inbox #81): the conversation's too, to name groups in its order. */
    static AirModel.Entry groupEntry(final Context context, final GroupDB group, final int transitCount)
    {
        return groupEntry(context, group, transitCount, null);
    }

    /**
     * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34; W QA 18.12.2026): the row of a group with its photo in place of its
     * initials, put into {@code photos} by the key that changes with the picture (GroupPhotos.photoKey), as a friend's
     * photo is; null {@code photos} for a row without it. Khandaq Community keeps its logo (AirAdapter.bindTile).
     */
    static AirModel.Entry groupEntry(final Context context, final GroupDB group, final int transitCount,
                                     @Nullable final Map<String, ChatBubbleUiHelper.AvatarMeta> photos)
    {
        final String groupId = group.group_identifier;
        final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        String title = HelperGroup.get_effective_group_title(groupNumber, groupId);
        if (TextUtils.isEmpty(title))
        {
            title = HelperGroup.group_list_title(null, group.name, groupId); // docs/NAMES.md §8: display-safe
        }

        int online = 0;
        final AirLiveOverride.Source standIn = AirLiveOverride.group(groupId);
        try
        {
            if (standIn != null)
            {
                if (standIn.groupConnected(groupId))
                {
                    online = (int) Math.max(0L, standIn.groupCounts(groupId)[0] - 1L);
                }
            }
            else if (group.group_active && groupNumber >= 0
                && MainActivity.tox_group_is_connected(groupNumber)
                   == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                // The count includes us.
                online = (int) Math.max(0L, HelperGroup.count_authoritative_group_members(groupId)[0] - 1L);
            }
        }
        catch (Throwable ignored)
        {
            // The native group may be gone while the row is still in the database.
        }

        final GroupMessage last = ChatListUiHelper.group_last_message(groupId);
        // KHANDAQ (inbox #61): the time and the place in the list are those of the message the preview shows. A second
        // read of the cache could meet a delete in between and give another message's time.
        final long activity = last == null ? 0L : ChatListUiHelper.normalize_message_timestamp_ms(
                GroupMessageLayoutHelper.effectiveSortTimestampMs(last));
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): a draft with no words is none, as an empty one.
        final String draft = ChatDraftHelper.shown_draft(ChatDraftHelper.load_group_draft(groupId));
        String preview = "";
        AirModel.PreviewStyle style = AirModel.PreviewStyle.MESSAGE;
        ChatListUiHelper.Preview parts = ChatListUiHelper.Preview.EMPTY;
        if (!TextUtils.isEmpty(draft))
        {
            preview = ChatDraftHelper.format_draft_preview(context, draft);
            style = AirModel.PreviewStyle.DRAFT;
        }
        else if (last != null)
        {
            // KHANDAQ (redesign v2, C02): the sender apart from the words, drawn strong before them.
            // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): a photo, a video or an album with the words
            // of its caption, found among the newest messages the group shows, read with its last
            // (ChatListMediaLine).
            parts = ChatListMediaLine.group(context, ChatListUiHelper.group_last_log(groupId), last).preview;
            preview = parts.text;
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): "Topic › Author" of a message of a topic; General's
            // without a word more (decision 4). A draft shows alone (decision 5).
            parts = parts.by(ForumTopicScreens.previewAuthor(context, groupId, last, parts.author));
        }
        else
        {
            // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 7): with no message to show the line says so, as a hint, as
            // the row of a person nobody has written to does: none came yet, the last went, or every one is past its
            // end. The row had no line under its name.
            preview = context.getString(R.string.air_hint_no_messages);
            style = AirModel.PreviewStyle.HINT;
        }

        return new AirModel.Entry(GROUP_PREFIX + groupId, AirModel.EntryKind.GROUP, title, AirModel.Reach.group(online),
                                  preview, style, groupDelivery(last),
                                  activity > 0L ? ChatListUiHelper.format_chat_list_time(context, shownMs(last)) : "",
                                  activity, transitCount, ChatListUiHelper.cached_group_unread_count(groupId),
                                  ChatFavoritesHelper.isFavorite(context, ChatFavoritesHelper.groupKey(groupId)),
                                  groupPhotoKey(groupId, photos), AirModel.Tone.index(groupId),
                                  KhandaqCommunity.pinned(groupId, group.group_we_left))
                .withPreview(parts.author, parts.media, parts.kind);
    }

    /** The key of the group's photo, the photo put into {@code photos}; null without a photo or without the map. */
    @Nullable
    private static String groupPhotoKey(final String groupId,
                                        @Nullable final Map<String, ChatBubbleUiHelper.AvatarMeta> photos)
    {
        if (photos == null)
        {
            return null;
        }
        final ChatBubbleUiHelper.AvatarMeta photo;
        try
        {
            photo = GroupPhotos.photo(groupId);
        }
        catch (Throwable e)
        {
            // The store may be gone with its profile while a build runs: the initials then.
            return null;
        }
        final String key = GroupPhotos.photoKey(groupId, photo);
        if (key != null)
        {
            photos.put(key, photo);
        }
        return key;
    }

    private static AirModel.Entry conferenceEntry(final Context context, final ConferenceDB conference)
    {
        final String conferenceId = conference.conference_identifier;
        String title = conference.name;
        if (TextUtils.isEmpty(title) || "-1".equals(title))
        {
            title = HelperConference.get_conference_title_from_confid(conferenceId);
        }
        if (TextUtils.isEmpty(title) || "-1".equals(title))
        {
            title = conferenceId.substring(0, Math.min(8, conferenceId.length()));
        }

        final ConferenceMessage last = lastConferenceMessage(conferenceId);
        final long activity = last == null ? 0L : ChatListUiHelper.normalize_message_timestamp_ms(
                Math.max(last.rcvd_timestamp, last.sent_timestamp));
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 7): with no message to show the line says so, as a hint.
        String preview = context.getString(R.string.air_hint_no_messages);
        AirModel.PreviewStyle style = AirModel.PreviewStyle.HINT;
        String author = "";
        if (last != null)
        {
            preview = ChatListUiHelper.air_message_body(context, last.text, null);
            style = AirModel.PreviewStyle.MESSAGE;
            // KHANDAQ (docs/NAMES.md §5, §6.2): the sender cleaned, isolated where the row draws it (AirRowPreview).
            final String sender = "-1".equals(last.tox_peername) ? "" : NameRules.sanitizeIncomingName(last.tox_peername);
            author = last.direction == 1 ? "" : sender;
        }

        final int online = conference.conference_active ? (int) Math.max(0L, conference.peer_count - 1L) : 0;
        return new AirModel.Entry(CONFERENCE_PREFIX + conferenceId, AirModel.EntryKind.GROUP, title,
                                  AirModel.Reach.group(online), preview, style, null,
                                  activity > 0L ? ChatListUiHelper.format_chat_list_time(context, activity) : "",
                                  activity, 0, ChatListUiHelper.cached_conference_unread_count(conferenceId),
                                  ChatFavoritesHelper.isFavorite(context, ChatFavoritesHelper.conferenceKey(conferenceId)),
                                  null, AirModel.Tone.index(conferenceId))
                .withPreview(author, AirModel.PreviewMedia.NONE);
    }

    private static ConferenceMessage lastConferenceMessage(final String conferenceId)
    {
        final List<ConferenceMessage> bySent = TrifaToxService.orma.selectFromConferenceMessage()
                .conference_identifierEq(conferenceId).orderBySent_timestampDesc().limit(1).toList();
        final List<ConferenceMessage> byReceived = TrifaToxService.orma.selectFromConferenceMessage()
                .conference_identifierEq(conferenceId).orderByRcvd_timestampDesc().limit(1).toList();
        final ConferenceMessage first = bySent.isEmpty() ? null : bySent.get(0);
        final ConferenceMessage second = byReceived.isEmpty() ? null : byReceived.get(0);
        if (first == null)
        {
            return second;
        }
        if (second == null)
        {
            return first;
        }
        return Math.max(second.rcvd_timestamp, second.sent_timestamp) > Math.max(first.rcvd_timestamp, first.sent_timestamp)
               ? second : first;
    }

    private static AirModel.Entry savedEntry(final Context context)
    {
        final List<Message> near = new ArrayList<>(ChatListMediaLine.NEAR);
        final DirectLast read = directLast(FavoritesChatHelper.CHAT_ID, near);
        final Message last = read.shown;
        final long activity = read.activityMs;
        final String preview;
        final AirModel.PreviewStyle style;
        AirModel.PreviewMedia media = AirModel.PreviewMedia.NONE;
        String spokenKind = "";
        if (last != null)
        {
            // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): our photo with its caption says its words after
            // the glyph, as a person's does (ChatListMediaLine).
            final ChatListUiHelper.Preview shown =
                    ChatListMediaLine.direct(context, lineLog(FavoritesChatHelper.CHAT_ID, last, near),
                                             last).preview;
            preview = shown.text;
            media = shown.media;
            spokenKind = shown.kind;
            style = AirModel.PreviewStyle.MESSAGE;
        }
        else
        {
            // KHANDAQ (redesign v2, C02; main, 17.12.2026): "only on this device" moved to the header of Saved Messages
            // (AirChatPanel); with nothing saved the row says so, as a chat with no messages does.
            preview = context.getString(R.string.air_hint_no_messages);
            style = AirModel.PreviewStyle.HINT;
        }
        return new AirModel.Entry(SAVED_ID, AirModel.EntryKind.SAVED, context.getString(R.string.favorites_chat_title),
                                  AirModel.Reach.LOCAL, preview, style, null,
                                  activity > 0L ? ChatListUiHelper.format_chat_list_time(context, shownMs(last)) : "",
                                  activity, 0, FavoritesChatHelper.unreadCount(), false, null, 0)
                .withPreview("", media, spokenKind);
    }

    // ---- message search (worker thread) ----

    private static final class Found
    {
        final String id;
        final String chatId;
        final String text;
        final long timeMs;
        /** KHANDAQ (redesign v2, C02): who wrote a group's message, "" for our own and a person's. */
        final String author;
        /** KHANDAQ (GRP-16): the topic a group's message stands in; null for General and a person's message. */
        @Nullable
        final String topic;

        Found(final String id, final String chatId, final String text, final long timeMs, final String author)
        {
            this(id, chatId, text, timeMs, author, null);
        }

        Found(final String id, final String chatId, final String text, final long timeMs, final String author,
              @Nullable final String topic)
        {
            this.id = id;
            this.chatId = chatId;
            this.text = text;
            this.timeMs = timeMs;
            this.author = author;
            this.topic = topic;
        }
    }

    private static List<AirModel.MessageHit> findMessages(final String needle)
    {
        final Context context = uiContext;
        if (context == null || TrifaToxService.orma == null)
        {
            return Collections.emptyList();
        }
        final Data data = latest;
        final List<Found> found = new ArrayList<>();
        try
        {
            final String pattern = HelperGeneric.get_sqlite_search_string(needle);
            for (final Message message : TrifaToxService.orma.selectFromMessage().textLike(pattern)
                    .orderBySent_timestampDesc().limit(MESSAGE_HITS_MAX).toList())
            {
                // KHANDAQ (task 31): a message past its end is found nowhere.
                if (TextUtils.isEmpty(message.tox_friendpubkey) || HelperMessageEdit.isLocalCallLogRow(message)
                    || AutoDeleteFriend.hidden(message) || AutoDeleteFriend.isLine(message))
                {
                    continue;
                }
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 5): nor by the block of a topic alone.
                if (!ForumTopicRules.findsOutsideBlock(message.text, needle))
                {
                    continue;
                }
                final String chatId = FavoritesChatHelper.isFavoritesChat(message.tox_friendpubkey)
                                      ? SAVED_ID : FRIEND_PREFIX + message.tox_friendpubkey;
                found.add(new Found("m:" + message.id, chatId, message.text, effectiveTimeMs(message), ""));
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a whole of a group is found once, at its first with its words,
            // by any of its parts or by its words across a cut.
            for (final GroupMessage message : GroupWholeShown.found(TrifaToxService.orma.selectFromGroupMessage()
                    .textLike(pattern).orderBySent_timestampDesc().limit(MESSAGE_HITS_MAX).toList(), pattern))
            {
                // KHANDAQ (parity GRP-09): a message of a member hidden here is not found either.
                // KHANDAQ (task 31): nor one past its auto-delete end.
                if (TextUtils.isEmpty(message.group_identifier) || AutoDeleteGroup.hidden(message)
                    || GroupHiddenMembers.hides(message))
                {
                    continue;
                }
                // KHANDAQ (GRP-16, rule 5): nor by the block of a topic alone.
                if (!ForumTopicRules.findsOutsideBlock(message.text, needle))
                {
                    continue;
                }
                // KHANDAQ (GRP-16, rule 10; docs/CHAT-SEARCH.md section 2, rule 2): an event of a topic taken is a
                // line of the service, found by nothing; one not taken by the sentence it shows, never by its head.
                if (message.forum_topic_taken || !ForumTopicRules.findsEventBySentence(message.text, needle))
                {
                    continue;
                }
                found.add(new Found("gm:" + message.id, GROUP_PREFIX + message.group_identifier, message.text,
                                    GroupMessageLayoutHelper.effectiveSortTimestampMs(message),
                                    ChatListUiHelper.group_message_author(context, message),
                                    ForumTopicRules.isTopicId(message.forum_topic) ? message.forum_topic : null));
            }
        }
        catch (Throwable e)
        {
            // A read-only search never takes the screen down.
            Log.i(TAG, "findMessages:EE:" + e.getMessage());
            return Collections.emptyList();
        }

        Collections.sort(found, new Comparator<Found>()
        {
            @Override
            public int compare(final Found first, final Found second)
            {
                return Long.compare(second.timeMs, first.timeMs);
            }
        });

        final List<AirModel.MessageHit> hits = new ArrayList<>();
        for (final Found item : found)
        {
            if (hits.size() >= MESSAGE_HITS_MAX)
            {
                break;
            }
            final AirModel.Entry chat = data.entry(chatIdOf(data, item.chatId));
            final String snippet = snippet(item.text);
            if (chat == null || snippet.isEmpty())
            {
                // A message of a removed chat cannot be opened; markup alone is nothing to show.
                continue;
            }
            hits.add(new AirModel.MessageHit(item.id, chat.id, chat.title, snippet,
                                             ChatListUiHelper.format_chat_list_time(context, item.timeMs))
                             .inTopic(item.topic).by(item.author));
        }
        return hits;
    }

    /** Entry ids carry the key as stored for the friend or group; a message may spell it in another case. */
    private static String chatIdOf(final Data data, final String chatId)
    {
        if (data.entry(chatId) != null)
        {
            return chatId;
        }
        for (final AirModel.Entry entry : data.entries)
        {
            if (entry.id.equalsIgnoreCase(chatId))
            {
                return entry.id;
            }
        }
        return chatId;
    }

    private static String snippet(final String text)
    {
        final String body = ChatListUiHelper.sanitize_preview_body(text);
        if (TextUtils.isEmpty(body))
        {
            return "";
        }
        final String single = body.replace('\n', ' ').replace('\r', ' ').trim();
        if (single.length() <= SNIPPET_MAX_CHARS)
        {
            return single;
        }
        int end = SNIPPET_MAX_CHARS;
        if (Character.isHighSurrogate(single.charAt(end - 1)))
        {
            end--;
        }
        return single.substring(0, end);
    }
}
