package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (0.2.56): how often an incoming group file asks its sender for the chunks it misses (FILE_REQUEST, packet
 * 0x14); the rule iOS has (kOCTNgcNackMaxRounds in OCTNgcGroupFileTransfer.m). The packet itself is unchanged.
 *
 * <p>Android asked every 3.5 to 7 s for as long as the sender was online, with no end: QA saw one file asked for
 * during thirty minutes of a sender that never answered (the desktop does not answer such requests at all). Now one
 * file asks at most {@link #MAX_REQUESTS} times in a window of 10 minutes, {@link #MIN_GAP_MS} apart at the least,
 * and a file that has been silent for {@link #SILENCE_LIMIT_MS} in a row while its sender was online (no new chunk,
 * no BEGIN) is given up: its row says it did not come and offers to download it again. A chunk or a BEGIN ends the
 * silence, so a sender that paces its chunks for a big group (the desktop waits up to 40 s between two) keeps its
 * file going.
 *
 * <p>KHANDAQ (task 14, docs/LARGE-FILES.md section 5): the window starts again at every chunk the file missed that
 * came ({@link #progress}), so a file that makes progress never runs out of requests; a file of 2 GB that waits for
 * its sender's last chunks asked 24 times in all and stopped. A BEGIN, or a chunk it has, gives no request back: a
 * sender that answers every request with a BEGIN alone is asked 24 times in 10 minutes. The start of the file (a new
 * assembly) and a tap on "Download again" give the window back at once (LargeFileRules.NackWindow, vectors
 * {@code nack}).
 *
 * <p>Silence is counted in rounds of the receive watchdog (HelperGroup.arm_ngc_incoming_file_timeout), which runs
 * once the file got nothing for a few seconds. A round while the sender is away counts nothing, and the silence starts
 * again at the first round the sender is back: the file was not silent, its sender was gone.
 *
 * <p>KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file with part of it here whose sender is away waits for them
 * ({@link #waitForSender}), for {@link #SENDER_AWAY_MAX_MS} at most, as on iOS: it is not given up meanwhile, and its
 * entry waits for the connection. A chunk it missed ends the wait, and so does their return ({@link #senderBack}),
 * with a new window of requests, the first of them at once. A chunk it has, or a BEGIN again, ends none: a sender that
 * sends the file again from its start keeps the file waiting until a chunk it misses comes, or the watchdog finds them
 * there once the chunks stop.
 *
 * <p>Keys are the caller's (one per file); thread-safe.
 */
final class NgcFileNackBudget
{
    /** The most requests one file sends in a window of 10 minutes without progress; as many as iOS sends. */
    static final int MAX_REQUESTS = LargeFileRules.NACK_REQUESTS;
    /** The least time between two requests of one file. */
    static final long MIN_GAP_MS = 4_000L;
    /** A file silent this long in a row is given up: 24 rounds of 2.5 s on iOS, its kOCTNgcAssemblyStaleTimeout. */
    static final long SILENCE_LIMIT_MS = 60_000L;
    /**
     * KHANDAQ (MED-16): the longest a file with part of it here waits for its sender, as on iOS (kOCTNgcSenderAwayMaxMs);
     * then it is given up as before.
     */
    static final long SENDER_AWAY_MAX_MS = 24L * 60L * 60L * 1000L;

    static final class Entry
    {
        int requests;
        LargeFileRules.NackWindow window = new LargeFileRules.NackWindow();
        boolean asked;
        long lastRequestMs;
        /** The first silent round of the file's silence now, or -1 while it is heard. */
        long silentSinceMs = -1L;
        boolean gaveUp;
        /** KHANDAQ (MED-16): when the file began to wait for its sender, on the clock of the wait; -1 while it does not. */
        long awaySinceMs = -1L;
    }

    private final Map<String, Entry> entries = new HashMap<>();

    private Entry entry(final String key)
    {
        Entry e = entries.get(key);
        if (e == null)
        {
            e = new Entry();
            entries.put(key, e);
        }
        return e;
    }

    /**
     * A new chunk, or a BEGIN, of the file came: it is not silent, and a file given up goes on. KHANDAQ (MED-16): one
     * that waits for its sender still does (a chunk it has, or a BEGIN again, of a sender that sends it again).
     */
    synchronized void heard(final String key)
    {
        final Entry e = entry(key);
        e.silentSinceMs = -1L;
        e.gaveUp = false;
    }

    /**
     * A chunk the file missed came at {@code nowMs}: it is not silent, a file given up goes on, and the window of its
     * requests starts again. KHANDAQ (MED-16): one that waited for its sender waits no more.
     */
    synchronized void progress(final String key, final long nowMs)
    {
        final Entry e = entry(key);
        e.silentSinceMs = -1L;
        e.gaveUp = false;
        e.awaySinceMs = -1L;
        e.window.progress(nowMs);
    }

    /** The file starts over, with all its requests: its first BEGIN came, or the user asked for it again. */
    synchronized void restart(final String key)
    {
        final Entry e = entry(key);
        e.requests = 0;
        e.window = new LargeFileRules.NackWindow();
        e.asked = false;
        e.silentSinceMs = -1L;
        e.gaveUp = false;
        e.awaySinceMs = -1L;
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a round of the watchdog found the file stalled at {@code nowMs},
     * with part of it here and its sender away: it waits for them, its silence not counted. True while it may wait,
     * {@link #SENDER_AWAY_MAX_MS} from the round that began the wait; false after that, and it waits no more.
     * {@code nowMs} is the clock of the wait, one that goes on while the device sleeps.
     */
    synchronized boolean waitForSender(final String key, final long nowMs)
    {
        final Entry e = entry(key);
        e.silentSinceMs = -1L;
        if (e.awaySinceMs < 0L)
        {
            e.awaySinceMs = nowMs;
            return true;
        }
        if ((nowMs - e.awaySinceMs) < SENDER_AWAY_MAX_MS)
        {
            return true;
        }
        e.awaySinceMs = -1L;
        return false;
    }

    /** KHANDAQ (MED-16): whether the file waits for its sender now. */
    synchronized boolean waitsForSender(final String key)
    {
        final Entry e = entries.get(key);
        return (e != null) && (e.awaySinceMs >= 0L);
    }

    /**
     * KHANDAQ (MED-16): the sender of a file that waited for them is back, or the file is asked for again: it waits no
     * more, with a new window of requests whose first may go at once, its silence counted from its next round. True
     * when it waited.
     */
    synchronized boolean senderBack(final String key)
    {
        final Entry e = entries.get(key);
        if ((e == null) || (e.awaySinceMs < 0L))
        {
            return false;
        }
        e.awaySinceMs = -1L;
        e.window = new LargeFileRules.NackWindow();
        e.asked = false;
        e.silentSinceMs = -1L;
        return true;
    }

    /** KHANDAQ (MED-16): the file failed, or was stopped or declined: it waits for its sender no more. */
    synchronized void endWait(final String key)
    {
        final Entry e = entries.get(key);
        if (e != null)
        {
            e.awaySinceMs = -1L;
        }
    }

    /**
     * Takes one request when the file may ask at {@code nowMs}: false once it asked {@link #MAX_REQUESTS} times in
     * its window, asked less than {@link #MIN_GAP_MS} ago, or was given up.
     */
    synchronized boolean takeRequest(final String key, final long nowMs)
    {
        final Entry e = entry(key);
        if (e.gaveUp || (e.asked && (nowMs - e.lastRequestMs) < MIN_GAP_MS) || !e.window.request(nowMs))
        {
            return false;
        }
        e.requests++;
        e.asked = true;
        e.lastRequestMs = nowMs;
        return true;
    }

    /**
     * A round of the watchdog found the file silent at {@code nowMs}, its sender online. True, and the file is given
     * up from now on ({@link #gaveUp}), once its silence has lasted {@link #SILENCE_LIMIT_MS}.
     */
    synchronized boolean silentRound(final String key, final long nowMs)
    {
        final Entry e = entry(key);
        if (e.gaveUp)
        {
            return true;
        }
        if (e.silentSinceMs < 0L)
        {
            e.silentSinceMs = nowMs;
        }
        else if ((nowMs - e.silentSinceMs) >= SILENCE_LIMIT_MS)
        {
            e.gaveUp = true;
        }
        return e.gaveUp;
    }

    /** A round of the watchdog found the file's sender away: that is not the file's silence. */
    synchronized void senderAway(final String key)
    {
        final Entry e = entries.get(key);
        if (e != null)
        {
            e.silentSinceMs = -1L;
        }
    }

    /** Whether the file was given up and nothing brought it back since. */
    synchronized boolean gaveUp(final String key)
    {
        final Entry e = entries.get(key);
        return (e != null) && e.gaveUp;
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): the keys that start with {@code prefix} of the files
     * given up that nothing brought back since: Delete of a group finds its files given up by them.
     */
    synchronized List<String> gaveUpWith(final String prefix)
    {
        final List<String> keys = new ArrayList<>();
        for (final Map.Entry<String, Entry> e : entries.entrySet())
        {
            if (e.getValue().gaveUp && e.getKey().startsWith(prefix))
            {
                keys.add(e.getKey());
            }
        }
        return keys;
    }

    /** The requests the file has taken since it started, in every window. */
    synchronized int requestsTaken(final String key)
    {
        final Entry e = entries.get(key);
        return (e != null) ? e.requests : 0;
    }

    /** The file came whole: nothing is kept of it. */
    synchronized void forget(final String key)
    {
        entries.remove(key);
    }
}
