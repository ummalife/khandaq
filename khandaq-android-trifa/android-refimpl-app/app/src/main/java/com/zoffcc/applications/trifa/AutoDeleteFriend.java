package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_toxid;
import static com.zoffcc.applications.trifa.ToxVars.TOX_PUBLIC_KEY_SIZE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in a chat with a person, on this device.
 *
 * <ul>
 *   <li>The timer of the chat (section 5.1): a packet 165 that comes is taken by {@link AutoDelete#take} and
 *   answered; ours goes to the person each time they come online.</li>
 *   <li>The end of each message (section 6): ours, while the timer is on, goes as a packet 166 right before the text
 *   and before each resend, and before each offer of a file; theirs comes so, and waits here for its message until
 *   the person goes offline. A message without an end takes the kept changes (rule 6), judged again when a change is
 *   taken. A message of theirs that comes after its end is acknowledged and never stored.</li>
 *   <li>The deletion (sections 6.8 and 7): at its end, at each start and whenever an end comes due, a message goes
 *   from this device with its files, its notification, its marks and its place in the chat list
 *   ({@link HelperMessageDelete#deleteFriendMessageHere}); no packet goes.</li>
 * </ul>
 * Saved Messages has no timer. The rules are {@link AutoDelete}'s; what is kept is {@link AutoDeleteBook}'s.
 */
final class AutoDeleteFriend
{
    private static final String TAG = "trifa.AutoDelete";
    /** Ends of theirs that wait for their message: at most this many a contact. */
    static final int PENDING_MOST = 64;
    /** At most this many messages go in one sweep; the next sweep follows at once. */
    private static final int SWEEP_MOST = 200;

    /** The book and its lock, shared with the groups' side (AutoDeleteGroup): one table, one sweep. */
    static final Object LOCK = new Object();
    static AutoDeleteBook.Store store = new AutoDeleteBook.DatabaseStore();
    /** person key -> (anchor -> end), oldest first. */
    private static final Map<String, LinkedHashMap<String, AutoDelete.EndPacket>> pending = new LinkedHashMap<>();

    private static final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
        final Thread t = new Thread(r, "kq-autodelete");
        t.setDaemon(true);
        return t;
    });
    private static ScheduledFuture<?> next = null;
    private static long nextAt = 0L;

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): what waits for a timer that did not read, by chat (a person's or our own
     * in a group) and by what it is (a judge again, the default, the end of a row, ours at a connection): one of each,
     * oldest first. It runs on the sweeper once the timer reads, only in the profile it came in. Under LOCK, as all
     * below.
     */
    private static final Map<String, LinkedHashMap<String, Waiting>> waiting = new LinkedHashMap<>();
    /** KHANDAQ (SYS-08): at most this many wait, in every chat; past it what comes is not kept (logged). */
    static final int WAITING_MOST = 512;
    private static int waitingCount = 0;
    /** KHANDAQ (SYS-08): the sweeper's next try of what waits, its pause, and whether a try runs now. */
    private static ScheduledFuture<?> retry = null;
    private static long retryDelayMs = 0L;
    private static boolean retrying = false;
    /** KHANDAQ (SYS-08): counts the times what waits was let go (forgetWaitingLocked): a try under way stops then. */
    private static int waitingEpoch = 0;
    private static final long RETRY_LONGEST_MS = 60_000L;

    /** KHANDAQ (SYS-08): one thing that waits for a timer, and the database it came in. */
    private static final class Waiting
    {
        final Object source;
        final Runnable run;

        Waiting(final Object source, final Runnable run)
        {
            this.source = source;
            this.run = run;
        }
    }

    private AutoDeleteFriend()
    {
    }

    static void useStoreForTest(final AutoDeleteBook.Store s)
    {
        synchronized (LOCK)
        {
            store = s;
            pending.clear();
            forgetWaitingLocked();
        }
    }

    /** For a unit test: returns once what the sweeper was given to run now has run (not what it plans later). */
    static void awaitSweeperForTest() throws Exception
    {
        sweeper.submit(() -> {
        }).get(20, java.util.concurrent.TimeUnit.SECONDS);
    }

    // =============================================================================================
    // The timer of the chat
    // =============================================================================================

    /**
     * What this device holds for a chat with a person. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): Held.UNREAD while its
     * timer does not read: no timer applies and none is kept over it; what came meanwhile is judged again by the
     * changes kept once it reads.
     */
    static AutoDeleteBook.Held held(final String pubkey)
    {
        synchronized (LOCK)
        {
            try
            {
                return heldRead(pubkey, false);
            }
            catch (AutoDeleteBook.NotRead e)
            {
                waitForTimer(AutoDeleteBook.personChat(pubkey), "rejudge", () -> rejudge(pubkey));
                return AutoDeleteBook.Held.UNREAD;
            }
        }
    }

    /** KHANDAQ (SYS-08): held, read now ({@code now}) or past the pause; a timer that does not read throws NotRead. */
    private static AutoDeleteBook.Held heldRead(final String pubkey, final boolean now)
    {
        synchronized (LOCK)
        {
            final String chat = AutoDeleteBook.personChat(pubkey);
            return AutoDeleteBook.decode(now ? store.timerNow(chat) : store.timer(chat));
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): held for the person's chooser and for a backup, read now; a timer that
     * does not read throws AutoDeleteBook.NotRead.
     */
    static AutoDeleteBook.Held heldOrFail(final String pubkey)
    {
        return heldRead(pubkey, true);
    }

    /**
     * KHANDAQ (SYS-08): {@code run} runs on the sweeper once the timer of {@code chat} reads, in the profile open now;
     * a second {@code what} of the chat takes the place of the first. The sweeper tries again after the pause of
     * HelperGeneric.g_opts_unread_pause_ms (1 ms at least), doubled at each try that leaves something waiting, a minute
     * at most; what runs and finds the timer unread still waits again.
     */
    static void waitForTimer(final String chat, final String what, final Runnable run)
    {
        synchronized (LOCK)
        {
            final Object source = orma;
            if (source == null)
            {
                return;
            }
            LinkedHashMap<String, Waiting> of = waiting.get(chat);
            if (of == null || !of.containsKey(what))
            {
                if (waitingCount >= WAITING_MOST)
                {
                    Log.i(TAG, "waitForTimer: too many wait, not kept: " + what);
                    return;
                }
                waitingCount++;
            }
            if (of == null)
            {
                of = new LinkedHashMap<>();
                waiting.put(chat, of);
            }
            of.put(what, new Waiting(source, run));
            if (!retrying && (retry == null || retry.isDone()))
            {
                retryDelayMs = Math.max(1L, HelperGeneric.g_opts_unread_pause_ms);
                planRetryLocked();
            }
        }
    }

    private static void planRetryLocked()
    {
        final long delay = retryDelayMs;
        retryDelayMs = Math.min(RETRY_LONGEST_MS, delay * 2L);
        retry = sweeper.schedule(AutoDeleteFriend::retryWaiting, delay, TimeUnit.MILLISECONDS);
    }

    /**
     * KHANDAQ (SYS-08): everything that waits runs once, in the order it came; what still finds its timer unread
     * waits again.
     */
    private static void retryWaiting()
    {
        final List<Waiting> runs = new ArrayList<>();
        final int epoch;
        synchronized (LOCK)
        {
            for (final LinkedHashMap<String, Waiting> of : waiting.values())
            {
                runs.addAll(of.values());
            }
            waiting.clear();
            waitingCount = 0;
            retry = null;
            retrying = true;
            epoch = waitingEpoch;
        }
        try
        {
            for (final Waiting w : runs)
            {
                synchronized (LOCK)
                {
                    if (epoch != waitingEpoch)
                    {
                        return;
                    }
                }
                if (w.source != orma)
                {
                    continue;
                }
                try
                {
                    w.run.run();
                }
                catch (Exception e)
                {
                    Log.i(TAG, "retryWaiting:EE:" + e.getMessage());
                }
            }
        }
        finally
        {
            synchronized (LOCK)
            {
                retrying = false;
                if (!waiting.isEmpty())
                {
                    planRetryLocked();
                }
            }
        }
    }

    /** KHANDAQ (SYS-08): what waits goes, as the profile it came in may be gone. Under LOCK. */
    private static void forgetWaitingLocked()
    {
        waitingEpoch++;
        waiting.clear();
        waitingCount = 0;
        if (retry != null)
        {
            retry.cancel(false);
            retry = null;
        }
    }

    private static void save(final String pubkey, final AutoDeleteBook.Held held)
    {
        store.putTimer(AutoDeleteBook.personChat(pubkey), AutoDeleteBook.encode(held));
        for (final Watcher w : watchers)
        {
            w.heldChanged(pubkey);
        }
    }

    /**
     * KHANDAQ (task 31, section 11 rule 3): hears that what this device holds for a chat with a person changed (a
     * change made or taken, ours sent back, its send taken or waiting again), as the desktop's heldChanged: the row
     * of an open chat says it at once. Called under the book's lock: it only posts.
     */
    interface Watcher
    {
        void heldChanged(String pubkey);
    }

    private static final java.util.concurrent.CopyOnWriteArrayList<Watcher> watchers =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    static void watch(final Watcher w)
    {
        watchers.addIfAbsent(w);
    }

    static void unwatch(final Watcher w)
    {
        watchers.remove(w);
    }

    /** Whether our key is the lower of the two, byte by byte (section 5.1, rule 3). */
    static boolean meKeyLower(final String ourKey, final String theirKey)
    {
        return ourKey.toUpperCase(Locale.ROOT).compareTo(theirKey.toUpperCase(Locale.ROOT)) < 0;
    }

    @Nullable
    private static String ourKey()
    {
        final String id = global_my_toxid;
        return id == null || id.length() < TOX_PUBLIC_KEY_SIZE * 2 ? null : id.substring(0, TOX_PUBLIC_KEY_SIZE * 2);
    }

    /**
     * A chat without a timer: one that is not a person's key (Saved Messages is FavoritesChatHelper.CHAT_ID, the
     * system rows "-1"), or our own key (notes to ourselves of older versions, kept as Saved Messages keeps notes).
     */
    private static boolean noTimer(@Nullable final String pubkey)
    {
        return pubkey == null || pubkey.length() != TOX_PUBLIC_KEY_SIZE * 2 || HelperFriend.is_own_public_key(pubkey);
    }

    /**
     * A packet 165 from a contact, taken against what this device holds for the chat. Returns what came of it, or
     * null when the packet was not for a chat that has a timer.
     */
    @Nullable
    static AutoDelete.Outcome take(final String pubkey, final String ourKey, final byte[] data, final int length)
    {
        if (noTimer(pubkey) || ourKey == null)
        {
            return null;
        }
        final AutoDelete.Outcome o;
        synchronized (LOCK)
        {
            final AutoDeleteBook.Held held = held(pubkey);
            if (held == AutoDeleteBook.Held.UNREAD)
            {
                // KHANDAQ (SYS-08): not taken over a timer that did not read; the person's app sends it again at each
                // connection.
                return null;
            }
            o = AutoDelete.take(held.timer, data, length, meKeyLower(ourKey, pubkey));
            if (!o.held.equals(held.timer))
            {
                save(pubkey, held.taking(o.held, o.confirmed));
            }
            else if (o.confirmed != null && !o.confirmed.equals(held.confirmed))
            {
                save(pubkey, held.confirming(o.confirmed));
            }
        }
        if (!o.held.equals(AutoDelete.Timer.NONE) && o.line != null)
        {
            rejudge(pubkey);
        }
        return o;
    }

    /** The mark of a service line of the timer: a local row of ours that never goes and never ends. */
    static final int LINE_RESEND_COUNT = 97;

    /** Whether a row is a service line of the timer (section 5.1 rule 8), drawn on the service plate. */
    static boolean isLine(@Nullable final Message m)
    {
        return m != null && m.direction == 1 && m.message_id == -1 && m.resend_count == LINE_RESEND_COUNT
               && m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
    }

    /** The words of a service line, in the app's language now: our or their change, on, off or by a default. */
    static String lineWords(final android.content.Context context, final String key, final String name,
                            final long period)
    {
        final String p = AutoDeleteWords.name(context, period);
        final String n = NameRules.isolate(name == null ? "" : name);
        switch (key)
        {
            case AutoDelete.OUR_OFF:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_our_off);
            case AutoDelete.OUR_DEFAULT:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_our_default, p);
            case AutoDelete.THEIR_SET:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_their_set, n, p);
            case AutoDelete.THEIR_OFF:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_their_off, n);
            case AutoDelete.THEIR_DEFAULT:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_their_default, n, p);
            case AutoDelete.OUR_SET:
            default:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_our_set, p);
        }
    }

    /** Puts the service line of a change taken into the chat, at the time this device took it. */
    private static void line(final String pubkey, final AutoDelete.Outcome o)
    {
        try
        {
            final android.content.Context context = MainActivity.context_s;
            if (context == null || o.line == null)
            {
                return;
            }
            final long now = System.currentTimeMillis();
            final Message m = new Message();
            m.tox_friendpubkey = pubkey;
            m.direction = 1;
            m.TOX_MESSAGE_TYPE = 0;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.message_id = -1;
            m.resend_count = LINE_RESEND_COUNT;
            m.sent_timestamp = now;
            m.sent_timestamp_ms = now;
            m.rcvd_timestamp = now;
            m.read = true;
            m.is_new = false;
            m.sent_push = 0;
            m.text = lineWords(context, o.line, HelperFriend.friend_shown_name(HelperFriend.main_get_friend(pubkey)),
                               o.held.period);
            HelperMessage.insert_into_message_db(m, true);
        }
        catch (Exception e)
        {
            Log.i(TAG, "line:EE:" + e.getMessage());
        }
    }

    /** The g_opts key of the default timer of this profile (section 10), in seconds. */
    static final String DEFAULT_KEY = "kqad_default";

    static long defaultPeriod()
    {
        try
        {
            final String v = HelperGeneric.get_g_opts(DEFAULT_KEY);
            final long p = v == null || v.isEmpty() ? 0L : Long.parseLong(v);
            return AutoDelete.validPeriod(p) ? p : 0L;
        }
        catch (Exception e)
        {
            return 0L;
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): defaultPeriod for what the default begins or applies, and for a backup;
     * a default that does not read throws AutoDeleteBook.NotRead, never a default of none.
     */
    static long defaultPeriodOrFail()
    {
        final String v;
        try
        {
            v = HelperGeneric.read_g_opts(DEFAULT_KEY);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new AutoDeleteBook.NotRead(String.valueOf(e.getMessage()));
        }
        try
        {
            final long p = v == null || v.isEmpty() ? 0L : Long.parseLong(v);
            return AutoDelete.validPeriod(p) ? p : 0L;
        }
        catch (NumberFormatException e)
        {
            return 0L;
        }
    }

    /**
     * The default timer of new chats, as the person picks it in Settings. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the
     * default is read again first; one that does not read throws AutoDeleteBook.NotRead and nothing is written, and one
     * this version cannot read goes under a key of its own before the pick is written over it.
     */
    static void setDefaultPeriod(final long seconds)
    {
        final String before;
        try
        {
            before = HelperGeneric.read_g_opts(DEFAULT_KEY);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new AutoDeleteBook.NotRead(String.valueOf(e.getMessage()));
        }
        if (!readableDefault(before))
        {
            HelperGeneric.set_g_opts_aside(DEFAULT_KEY, before);
        }
        HelperGeneric.set_g_opts(DEFAULT_KEY, Long.toString(seconds == 0 || AutoDelete.validPeriod(seconds) ? seconds
                                                                                                         : 0L));
    }

    /** KHANDAQ (SYS-08): whether this version reads a stored default: none, Off, or a period it has. */
    static boolean readableDefault(@Nullable final String stored)
    {
        if (stored == null || stored.isEmpty())
        {
            return true;
        }
        try
        {
            final long p = Long.parseLong(stored);
            return p == 0L || AutoDelete.validPeriod(p);
        }
        catch (NumberFormatException e)
        {
            return false;
        }
    }

    /**
     * A contact added here begins with the default timer: a change of ours, made by the default (section 10). KHANDAQ
     * (SYS-08): while the default or the chat's timer does not read, it waits, and begins once they read.
     */
    static void beginsWithDefault(final String pubkey)
    {
        try
        {
            if (noTimer(pubkey))
            {
                return;
            }
            final long period = defaultPeriodOrFail();
            final AutoDeleteBook.Held held = heldRead(pubkey, false);
            if (AutoDelete.defaultTimer(AutoDelete.BEGINS_CONTACT, period, System.currentTimeMillis()) == null
                || held.timer.version > 0)
            {
                return;
            }
            change(pubkey, period, true);
        }
        catch (AutoDeleteBook.NotRead e)
        {
            waitForTimer(AutoDeleteBook.personChat(pubkey), "default", () -> beginsWithDefault(pubkey));
        }
        catch (Exception e)
        {
            Log.i(TAG, "beginsWithDefault:EE:" + e.getMessage());
        }
    }

    static final int CONFIRMED = 0;
    static final int WAITING = 1;
    static final int UNSUPPORTED = 2;

    /**
     * What the row and the choices say of our change (section 11, rule 3), as the desktop's noticeOf: confirmed (or
     * not ours, or none); waiting while toxcore has not taken it for the person (held.sentAtMs 0), or took it less
     * than a minute ago; unsupported once a minute went by after toxcore took it and nothing came back, offline too:
     * a change taken less than a minute before the person went offline waits for their next connection
     * (onFriendOffline).
     */
    static int unconfirmed(final AutoDeleteBook.Held held, final long nowMs)
    {
        if (held.timer.changer != AutoDelete.Timer.ME || !Boolean.FALSE.equals(held.confirmed))
        {
            return CONFIRMED;
        }
        return held.sentAtMs > 0 && nowMs - held.sentAtMs >= AutoDelete.UNCONFIRMED_AFTER_MS ? UNSUPPORTED : WAITING;
    }

    /**
     * A change of the timer made on this device (the row of the chat; the debug hook). Sends it when it goes. KHANDAQ
     * (SYS-08): a timer that does not read, read again now, throws AutoDeleteBook.NotRead: nothing is kept or sent.
     */
    static AutoDelete.Outcome change(final String pubkey, final long period, final boolean byDefault)
    {
        final AutoDelete.Outcome o;
        synchronized (LOCK)
        {
            final AutoDeleteBook.Held held = heldRead(pubkey, true);
            o = AutoDelete.set(held.timer, period, System.currentTimeMillis(), byDefault);
            if (o.line != null)
            {
                // A new change of ours: the minute of `unsupported` runs from when toxcore takes it.
                save(pubkey, held.taking(o.held, o.confirmed).sent(0L));
            }
        }
        if (o.sends)
        {
            if (send(pubkey, AutoDelete.timerPacket(o.held)))
            {
                taken(pubkey, System.currentTimeMillis());
            }
            line(pubkey, o);
            rejudge(pubkey);
        }
        return o;
    }

    /** The packet callback: 165 from a friend. */
    static void onTimerPacket(final long friendNumber, final byte[] data, final int length)
    {
        try
        {
            final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
            final AutoDelete.Outcome o = take(pubkey, ourKey(), data, length);
            if (o == null)
            {
                return;
            }
            if (o.line != null)
            {
                line(pubkey, o);
            }
            if (o.sends)
            {
                send(pubkey, AutoDelete.timerPacket(o.held));
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "onTimerPacket:EE:" + e.getMessage());
        }
    }

    /** A friend came online: the timer this device holds goes to them, and the ends waiting for them are forgotten. */
    static void onFriendOnline(final long friendNumber, final String pubkey)
    {
        try
        {
            if (noTimer(pubkey))
            {
                return;
            }
            synchronized (LOCK)
            {
                pending.remove(pubkey.toUpperCase(Locale.ROOT));
            }
            sendHeld(pubkey);
        }
        catch (Exception e)
        {
            Log.i(TAG, "onFriendOnline:EE:" + e.getMessage());
        }
    }

    /** The timer this device holds goes to the person. KHANDAQ (SYS-08): one that did not read goes once it reads. */
    private static void sendHeld(final String pubkey)
    {
        final AutoDeleteBook.Held held = held(pubkey);
        if (held == AutoDeleteBook.Held.UNREAD)
        {
            // A send then that toxcore refuses (the person went offline meanwhile) waits for the next connection.
            waitForTimer(AutoDeleteBook.personChat(pubkey), "online", () -> sendHeld(pubkey));
            return;
        }
        // Sent again on each connection (section 5.1, rule 6); the minute of `unsupported` starts at the first
        // one toxcore takes.
        if (held.timer.version > 0 && send(pubkey, AutoDelete.timerPacket(held.timer)))
        {
            taken(pubkey, System.currentTimeMillis());
        }
    }

    /**
     * KHANDAQ (task 31, section 11, rule 3): a friend went offline. Our change that toxcore took for them less than a
     * minute before waits for their next connection; one they had a minute online to answer stays unsupported.
     */
    static void onFriendOffline(final String pubkey)
    {
        offline(pubkey, System.currentTimeMillis());
    }

    static void offline(final String pubkey, final long nowMs)
    {
        if (noTimer(pubkey))
        {
            return;
        }
        synchronized (LOCK)
        {
            final AutoDeleteBook.Held held = held(pubkey);
            if (unconfirmed(held, nowMs) != CONFIRMED && held.sentAtMs > 0
                && nowMs - held.sentAtMs < AutoDelete.UNCONFIRMED_AFTER_MS)
            {
                save(pubkey, held.sent(0L));
            }
        }
    }

    /** Toxcore took our timer for the person: the minute of `unsupported` runs from now, unless it runs already. */
    private static void taken(final String pubkey, final long nowMs)
    {
        synchronized (LOCK)
        {
            final AutoDeleteBook.Held held = held(pubkey);
            if (unconfirmed(held, nowMs) != CONFIRMED && held.sentAtMs == 0L)
            {
                save(pubkey, held.sent(nowMs));
            }
        }
    }

    /** Sends a packet to a person: toxcore's friend lossless packet, or a test's own. True when it was taken. */
    interface Sender
    {
        boolean send(String pubkey, byte[] packet);
    }

    private static final Sender TOXCORE = (pubkey, packet) -> {
        final long friendNumber = HelperFriend.tox_friend_by_public_key__wrapper(pubkey);
        return friendNumber >= 0 && HelperFriend.is_friend_lossless_packet_send_ok(
                MainActivity.tox_friend_send_lossless_packet(friendNumber, packet, packet.length));
    };
    private static Sender sender = TOXCORE;

    static void useSenderForTest(@Nullable final Sender s)
    {
        sender = s == null ? TOXCORE : s;
    }

    /**
     * Sends a timer to a person; true when toxcore took it. The minute of `unsupported` counts from a send toxcore
     * took, never from one it refused (the audit of MSG-34, 2e).
     */
    private static boolean send(final String pubkey, final byte[] packet)
    {
        try
        {
            return sender.send(pubkey, packet);
        }
        catch (Exception e)
        {
            Log.i(TAG, "send:EE:" + e.getMessage());
            return false;
        }
    }

    // =============================================================================================
    // The ends of messages
    // =============================================================================================

    @Nullable
    private static String anchorOf(final Message m)
    {
        final String a = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value ? m.ft_id_anchor_hex : m.msg_idv3_hash;
        return a == null || a.length() != 64 ? null : a.toUpperCase(Locale.ROOT);
    }

    /**
     * The end of a message as this device judges it (Unix ms, 0 for none), and whether it is final (an end its packet
     * carried, or ours sent under the timer). A message of theirs takes the end that waits for it.
     */
    static long[] endOf(final Message m, final AutoDeleteBook.Held held, @Nullable final AutoDelete.EndPacket end)
    {
        final long time = m.sent_timestamp;
        if (m.direction == 0)
        {
            final long arrived = m.rcvd_timestamp > 0 ? m.rcvd_timestamp : time;
            return new long[]{AutoDelete.personEnd(false, time, arrived, end, held.changes), end != null ? 1 : 0};
        }
        // Ours: the end of the period in force when it was written, counted from its msgV3 stamp, as the person
        // counts it from the end that goes before it (sent seconds).
        final long period = AutoDelete.periodAt(held.changes, time);
        if (period == 0)
        {
            return new long[]{0L, 0};
        }
        // A call line goes with no end of ours to the person: as a message without one, it is judged again at each
        // change taken (section 6, rule 6; the audit of MSG-34, 2g), so its end is never final.
        return new long[]{(time / 1000L) * 1000L + period * 1000L, HelperMessageEdit.isLocalCallLogRow(m) ? 0 : 1};
    }

    @Nullable
    private static AutoDelete.EndPacket pendingFor(final Message m, final boolean remove)
    {
        final String anchor = anchorOf(m);
        if (anchor == null || m.tox_friendpubkey == null)
        {
            return null;
        }
        synchronized (LOCK)
        {
            final LinkedHashMap<String, AutoDelete.EndPacket> map = pending.get(
                    m.tox_friendpubkey.toUpperCase(Locale.ROOT));
            if (map == null)
            {
                return null;
            }
            return remove ? map.remove(anchor) : map.get(anchor);
        }
    }

    /**
     * Called before a message is stored: true when it is a text of theirs that came after its end (section 6, rule 4).
     * A file of theirs is stored with its transfer, as the paths of an offer expect a row, and goes at once by the
     * sweep with its transfer and its notification.
     */
    static boolean refuses(final Message m)
    {
        try
        {
            if (m == null || m.direction != 0 || m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value
                || noTimer(m.tox_friendpubkey))
            {
                return false;
            }
            // KHANDAQ (task 57, section 6 rule 6): a row from a push has no end of its own; the end that waits for its
            // message stays for that message (PushRows).
            final boolean pushRow = PushRows.isPushRow(m);
            final long[] end = endOf(m, held(m.tox_friendpubkey), pushRow ? null : pendingFor(m, false));
            if (!AutoDelete.keeps(end[0], System.currentTimeMillis()))
            {
                if (!pushRow)
                {
                    pendingFor(m, true);
                }
                return true;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "refuses:EE:" + e.getMessage());
        }
        return false;
    }

    /** Called once a message is stored with its row id: its end, if it has one, is kept and its deletion planned. */
    static void inserted(final Message m, final long rowId)
    {
        try
        {
            if (m == null || rowId < 0 || noTimer(m.tox_friendpubkey) || isLine(m))
            {
                return;
            }
            final long[] end = endOrWait(m, rowId, held(m.tox_friendpubkey),
                                         (m.direction == 0) && !PushRows.isPushRow(m) ? pendingFor(m, true) : null);
            if (end == null)
            {
                return;
            }
            if (end[0] != 0)
            {
                synchronized (LOCK)
                {
                    store.putEnd(AutoDeleteBook.personChat(m.tox_friendpubkey), rowId, end[0], end[1] == 1);
                }
                kick(end[0]);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "inserted:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (SYS-08): the end of a row just stored, or null while it waits: an end its packet carried needs no timer,
     * and one by the changes kept waits for a timer that does not read, and is kept once it reads.
     */
    @Nullable
    private static long[] endOrWait(final Message m, final long rowId, final AutoDeleteBook.Held held,
                                    @Nullable final AutoDelete.EndPacket carried)
    {
        if (held == AutoDeleteBook.Held.UNREAD && carried == null)
        {
            waitForTimer(AutoDeleteBook.personChat(m.tox_friendpubkey), "row:" + rowId, () -> inserted(m, rowId));
            return null;
        }
        return endOf(m, held, carried);
    }

    /** The packet callback: 166 from a friend, for a message of theirs here, or one still to come. */
    static void onEndPacket(final long friendNumber, final byte[] data, final int length)
    {
        try
        {
            final AutoDelete.EndPacket end = AutoDelete.readEnd(data, length);
            final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
            if (end == null || noTimer(pubkey))
            {
                return;
            }
            final String anchor = end.anchorHex();
            final List<Message> found = (end.kind == AutoDelete.KIND_FILE
                                         ? orma.selectFromMessage().ft_id_anchor_hexEq(anchor)
                                         : orma.selectFromMessage().msg_idv3_hashEq(anchor))
                    .tox_friendpubkeyEq(pubkey).directionEq(0).orderByIdDesc().toList();
            if (found == null || found.isEmpty())
            {
                hold(pubkey, anchor, end);
                return;
            }
            take(found.get(0), end);
        }
        catch (Exception e)
        {
            Log.i(TAG, "onEndPacket:EE:" + e.getMessage());
        }
    }

    static void hold(final String pubkey, final String anchor, final AutoDelete.EndPacket end)
    {
        synchronized (LOCK)
        {
            final String key = pubkey.toUpperCase(Locale.ROOT);
            LinkedHashMap<String, AutoDelete.EndPacket> map = pending.get(key);
            if (map == null)
            {
                map = new LinkedHashMap<>();
                pending.put(key, map);
            }
            map.remove(anchor);
            map.put(anchor, end);
            final Iterator<String> oldest = map.keySet().iterator();
            while (map.size() > PENDING_MOST && oldest.hasNext())
            {
                oldest.next();
                oldest.remove();
            }
        }
    }

    /** An end that came for a message of theirs that is here: the first one is final (section 6, rule 1). */
    static void take(final Message m, final AutoDelete.EndPacket end)
    {
        final String chat = AutoDeleteBook.personChat(m.tox_friendpubkey);
        final long expires;
        synchronized (LOCK)
        {
            final long[] held = store.end(chat, m.id);
            if (held != null && held[1] == 1)
            {
                return;
            }
            final long arrived = m.rcvd_timestamp > 0 ? m.rcvd_timestamp : m.sent_timestamp;
            expires = AutoDelete.personEnd(false, m.sent_timestamp, arrived, end, null);
            store.putEnd(chat, m.id, expires, true);
        }
        kick(expires);
    }

    /** The end of a text of ours that goes now (first send or resend), before it: 166 on the same connection. */
    static void beforeText(final long friendNumber, final String pubkey, final String msgIdHex, final long sentSeconds,
                           final long rowId)
    {
        sendEnd(friendNumber, pubkey, AutoDelete.KIND_TEXT, msgIdHex, sentSeconds, rowId);
    }

    /** The end of a file of ours before each offer of it. */
    static void beforeOffer(final long friendNumber, final Message m, final String fileIdHex)
    {
        sendEnd(friendNumber, m.tox_friendpubkey, AutoDelete.KIND_FILE, fileIdHex, m.sent_timestamp / 1000L, m.id);
    }

    /**
     * The period of the end that goes before a text or an offer of ours (section 6, rule 2): its row's end as kept, the
     * same at every resend and whatever the timer is when it goes (the audit of MSG-34, 2f); none for a row written
     * under none or before the timer; the timer held now for a text written now (rowId -1).
     */
    static long periodBefore(final String pubkey, final long sentSeconds, final long rowId)
    {
        synchronized (LOCK)
        {
            if (rowId < 0)
            {
                return held(pubkey).timer.period;
            }
            final long[] held = store.end(AutoDeleteBook.personChat(pubkey), rowId);
            return held == null ? 0L : (held[0] - sentSeconds * 1000L) / 1000L;
        }
    }

    private static void sendEnd(final long friendNumber, final String pubkey, final int kind, final String anchorHex,
                                final long sentSeconds, final long rowId)
    {
        try
        {
            if (noTimer(pubkey) || anchorHex == null || anchorHex.length() != 64 || friendNumber < 0)
            {
                return;
            }
            final long period = periodBefore(pubkey, sentSeconds, rowId);
            if (!AutoDelete.validPeriod(period))
            {
                return;
            }
            final byte[] packet = AutoDelete.endPacket(kind, AutoDelete.unhex(anchorHex), sentSeconds, period);
            MainActivity.tox_friend_send_lossless_packet(friendNumber, packet, packet.length);
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendEnd:EE:" + e.getMessage());
        }
    }

    /**
     * After a change taken: every message of the chat still here without an end of its own is judged again by the
     * kept changes (section 6, rule 6).
     */
    static void rejudge(final String pubkey)
    {
        try
        {
            final AutoDeleteBook.Held held = held(pubkey);
            long oldest = Long.MAX_VALUE;
            for (final AutoDelete.Change c : held.changes)
            {
                oldest = Math.min(oldest, c.atMs);
            }
            if (oldest == Long.MAX_VALUE)
            {
                return;
            }
            final String chat = AutoDeleteBook.personChat(pubkey);
            final List<Message> rows = orma.selectFromMessage().tox_friendpubkeyEq(pubkey)
                                           .sent_timestampGe(oldest - AutoDelete.MAX_PERIOD * 1000L).toList();
            long earliest = 0L;
            for (final Message m : rows)
            {
                if (isLine(m))
                {
                    continue;
                }
                synchronized (LOCK)
                {
                    final long[] kept = store.end(chat, m.id);
                    if (kept != null && kept[1] == 1)
                    {
                        continue;
                    }
                    final long[] end = endOf(m, held, null);
                    if (end[0] == 0)
                    {
                        if (kept != null)
                        {
                            store.dropEnd(chat, m.id);
                        }
                        continue;
                    }
                    store.putEnd(chat, m.id, end[0], false);
                    earliest = earliest == 0 ? end[0] : Math.min(earliest, end[0]);
                }
            }
            if (earliest != 0)
            {
                kick(earliest);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "rejudge:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // What is shown (section 6 rule 8): a message past its end, here still until the sweep, is shown nowhere
    // =============================================================================================

    /** Whether a message of a chat with a person is past its end: no screen, list, search, notification or count
     *  shows it, whether the sweep took it yet or not. */
    static boolean hidden(@Nullable final Message m)
    {
        if (m == null || m.tox_friendpubkey == null || noTimer(m.tox_friendpubkey))
        {
            return false;
        }
        try
        {
            synchronized (LOCK)
            {
                return store.ended(AutoDeleteBook.personChat(m.tox_friendpubkey), m.id, System.currentTimeMillis());
            }
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** The end of a message of a chat with a person (Unix ms), or 0 when it has none. */
    static long expiresOf(@Nullable final Message m)
    {
        if (m == null || m.tox_friendpubkey == null || noTimer(m.tox_friendpubkey))
        {
            return 0L;
        }
        try
        {
            synchronized (LOCK)
            {
                final long[] end = store.end(AutoDeleteBook.personChat(m.tox_friendpubkey), m.id);
                return end == null ? 0L : end[0];
            }
        }
        catch (Exception e)
        {
            return 0L;
        }
    }

    /** The rows of a read without those past their end. */
    static List<Message> shown(@Nullable final List<Message> rows)
    {
        if (rows == null)
        {
            return null;
        }
        final List<Message> out = new ArrayList<>(rows.size());
        for (final Message m : rows)
        {
            if (!hidden(m))
            {
                out.add(m);
            }
        }
        return out;
    }

    /** An unread count of a chat with a person without the unread messages past their end. */
    static int unread(final String pubkey, final int counted)
    {
        if (counted <= 0 || noTimer(pubkey))
        {
            return counted;
        }
        try
        {
            synchronized (LOCK)
            {
                return Math.max(0, counted - store.endedUnread(AutoDeleteBook.personChat(pubkey), pubkey,
                                                              System.currentTimeMillis()));
            }
        }
        catch (Exception e)
        {
            return counted;
        }
    }

    // =============================================================================================
    // The deletion
    // =============================================================================================

    /**
     * At a start: the ends whose message went by another way go; what is due goes; the next end is planned. KHANDAQ
     * (SYS-08): what waited for a timer of the profile before goes.
     */
    static void start()
    {
        synchronized (LOCK)
        {
            forgetWaitingLocked();
        }
        sweeper.execute(() -> {
            try
            {
                // KHANDAQ (ANR, 17.12.2026): the timers of the chats with people read here, before a chat asks for
                // its own on the main thread (AutoDeleteBook.DatabaseStore.warmPersonTimers).
                if (store instanceof AutoDeleteBook.DatabaseStore)
                {
                    ((AutoDeleteBook.DatabaseStore) store).warmPersonTimers();
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "start:warm:EE:" + e.getMessage());
            }
            try
            {
                synchronized (LOCK)
                {
                    store.prune();
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "start:EE:" + e.getMessage());
            }
            sweep();
        });
    }

    /** Plans a sweep at an end, when it is earlier than the one planned. */
    static void kick(final long atMs)
    {
        synchronized (LOCK)
        {
            if (next != null && !next.isDone() && nextAt <= atMs)
            {
                return;
            }
            if (next != null)
            {
                next.cancel(false);
            }
            nextAt = atMs;
            next = sweeper.schedule(AutoDeleteFriend::sweep, Math.max(0L, atMs - System.currentTimeMillis()),
                                    TimeUnit.MILLISECONDS);
        }
    }

    /** Every message whose end came goes from this device; then the next end is planned. */
    static void sweep()
    {
        try
        {
            List<AutoDeleteBook.Due> due;
            do
            {
                final long now = System.currentTimeMillis();
                synchronized (LOCK)
                {
                    due = new ArrayList<>(store.due(now, SWEEP_MOST));
                }
                for (final AutoDeleteBook.Due d : due)
                {
                    goes(d);
                }
            }
            while (due.size() == SWEEP_MOST);
            final long nearest;
            synchronized (LOCK)
            {
                nearest = store.nearest();
                next = null;
                nextAt = 0L;
            }
            if (nearest != 0)
            {
                kick(nearest);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "sweep:EE:" + e.getMessage());
        }
    }

    private static void goes(final AutoDeleteBook.Due d)
    {
        try
        {
            if (d.chat.startsWith(AutoDeleteBook.PERSON))
            {
                final List<Message> rows = orma.selectFromMessage().idEq(d.messageId).toList();
                if (rows != null && !rows.isEmpty())
                {
                    HelperMessageDelete.deleteFriendMessageHere(rows.get(0));
                }
            }
            else if (d.chat.startsWith(AutoDeleteBook.GROUP))
            {
                AutoDeleteGroup.goes(d.messageId);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "goes:EE:" + e.getMessage());
        }
        finally
        {
            synchronized (LOCK)
            {
                store.dropEnd(d.chat, d.messageId);
            }
        }
    }
}
