package com.zoffcc.applications.trifa;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongUnaryOperator;

/**
 * KHANDAQ (0.2.56): the sent times of the texts to one person, and with them their msgV3 stamps. Every send and
 * resend of a text stamps it with the whole seconds of its row's sent time (sent_timestamp / 1000: the send loop
 * of MessageListActivity, resend_unsent_text_messages, tox_friend_resend_msgv3_wrapper, the delivery watchdog), and
 * a receiver sorts by them: iOS by the smaller of the stamp and the arrival, an Android phone by the stamp. The
 * parts of a long text were a tenth of a second apart, so up to ten of them had one stamp and showed in any order
 * on the iPhone; a text sent right after them, at the clock, could sort among them, here too.
 *
 * <p>Now the parts are a second apart (MessageSplitter.PART_GAP_MS), and a text goes after the last text sent to
 * that person: at the clock once the clock is in a later second, else at the start of the second after it. That
 * is the rule iOS stamps its texts by (OCTSubmanagerChatsImpl +textStampAfterStamp:now:), kept here in the sent
 * time of the row, so a text that waits, or goes again, carries the stamp it got when it was written. Two texts
 * are also at least MIN_GAP_MS apart, so a wake push still finds its own row by sent time. A last text more than
 * MAX_LEAD_SEC ahead of the clock (a clock set back) is let go, as on iOS. In memory, as on iOS: after a restart
 * the first text goes at the clock. Pure Java.
 *
 * <p>KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): one text goes otherwise. A caption that waited for the
 * offer of its file (DirectCaptionHold) goes with the second it goes in, after the last text sent to the person, as a
 * text written then; its row keeps its own sent time, which the chat stands it by. A resend of it after that carries
 * its row's second again; the person's device keeps one copy, by its msgV3 hash.
 *
 * <p>KHANDAQ (task 50, docs/LONG-TEXTS.md 4.5): the files of ours to the person go by these times too. The row of a
 * file was dated by the clock, so a file sent or forwarded right after a text of several messages stood among them in
 * its author's log, and a caption written right after it under the last of them, where DirectCaptionHold took it for
 * no caption. A file now goes no earlier than MIN_GAP_MS after the last text to the person, so the wake of the file
 * still finds its own row, and a millisecond after the file before it; a file dated past the clock holds the next
 * text to the person after it, as a text does. A file with nothing ahead of the clock is dated by the clock and
 * moves no text. In memory too: after a restart the first file goes at the clock.
 */
final class DirectTextStamps
{
    /** How far ahead of the clock the texts to one person may run: kOCTTextStampMaxLeadSec on iOS. */
    static final long MAX_LEAD_SEC = 3600L;

    /**
     * The least time between two texts to one person. A wake push finds its message by sent time, in a window that
     * reaches PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev back, and takes the earliest row in it
     * (HelperMessage.outgoing_message_for_wake).
     */
    static final long MIN_GAP_MS = TRIFAGlobals.PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev + 1L;

    /** The texts this phone sends to the people it talks to. */
    static final DirectTextStamps OUTGOING = new DirectTextStamps();

    /** Friend public key, upper case, to the sent time of the last text written to them. */
    private final Map<String, Long> lastSentMs = new HashMap<>();

    /** Friend public key, upper case, to the sent time of the last file of ours to them dated past the clock. */
    private final Map<String, Long> lastFileMs = new HashMap<>();

    /**
     * The sent time of a text written at nowMs after a text to the same person sent at lastSentMs (0 for none).
     * Its whole seconds are what +textStampAfterStamp:now: gives on iOS for the whole seconds of the two.
     */
    static long sentTimestampAfter(final long lastSentMs, final long nowMs)
    {
        if (lastSentMs <= 0L)
        {
            return nowMs;
        }
        final long lastSec = lastSentMs / 1000L;
        final long nowSec = nowMs / 1000L;
        if (lastSec - nowSec >= MAX_LEAD_SEC)
        {
            return nowMs;
        }
        if (lastSec < nowSec)
        {
            return Math.max(nowMs, lastSentMs + MIN_GAP_MS);
        }
        return Math.max((lastSec + 1L) * 1000L, lastSentMs + MIN_GAP_MS);
    }

    /**
     * The sent time of the first of the parts of a text to friendPubkey written at nowMs; part i goes at
     * MessageSplitter.partSentTimestamp(first, i). The next text to that person goes after the last part.
     */
    synchronized long firstSentTimestamp(final String friendPubkey, final int parts, final long nowMs)
    {
        final String key = key(friendPubkey);
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.5): and after the last file to them dated past the clock.
        final long last = Math.max(kept(lastSentMs.get(key), nowMs), kept(lastFileMs.get(key), nowMs));
        final long first = sentTimestampAfter(last, nowMs);
        lastSentMs.put(key, MessageSplitter.partSentTimestamp(first, Math.max(parts, 1) - 1));
        return first;
    }

    /**
     * A text to friendPubkey was written at sentMs another way (the parts of a waiting text that one message cannot
     * carry): the next text to that person goes after it.
     */
    synchronized void sentAt(final String friendPubkey, final long sentMs)
    {
        final String key = key(friendPubkey);
        final Long last = lastSentMs.get(key);
        if ((last == null) || (sentMs > last))
        {
            lastSentMs.put(key, sentMs);
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.5): the sent time of a file of ours to friendPubkey written at nowMs,
     * which its row is dated by: no earlier than MIN_GAP_MS after the last text to that person, which may say a
     * second to come, nor than a millisecond after the last file to them dated past the clock. {@code copies} dates
     * it from the clock (OutgoingFilePreparation.ACTIVE for an entry whose copy is still to be made, which keeps the
     * entries of one Send apart); it is given the clock, not that floor, so the floor of one person moves no file of
     * another. A file dated past the clock, by either, holds the next text to the person after it.
     */
    synchronized long fileSentTimestamp(final String friendPubkey, final long nowMs, final LongUnaryOperator copies)
    {
        final String key = key(friendPubkey);
        final long floor = Math.max(after(lastSentMs.get(key), MIN_GAP_MS, nowMs),
                                    after(lastFileMs.get(key), 1L, nowMs));
        final long sent = Math.max(floor, copies.applyAsLong(nowMs));
        if (sent > nowMs)
        {
            final Long file = lastFileMs.get(key);
            if ((file == null) || (sent > file))
            {
                lastFileMs.put(key, sent);
            }
        }
        return sent;
    }

    /**
     * As above, for a file the clock alone dates otherwise: one whose copy was made before its row, a file kept in
     * Saved Messages.
     */
    synchronized long fileSentTimestamp(final String friendPubkey, final long nowMs)
    {
        return fileSentTimestamp(friendPubkey, nowMs, LongUnaryOperator.identity());
    }

    private static String key(final String friendPubkey)
    {
        return friendPubkey == null ? "" : friendPubkey.toUpperCase(Locale.ROOT);
    }

    /** lastMs, or 0 when there is none or it is MAX_LEAD_SEC or more ahead of nowMs: a clock set back lets it go. */
    private static long kept(final Long lastMs, final long nowMs)
    {
        return ((lastMs == null) || (lastMs <= 0L) || (lastMs / 1000L - nowMs / 1000L >= MAX_LEAD_SEC)) ? 0L : lastMs;
    }

    /** nowMs, or gapMs after lastMs when that is later and lastMs is kept. */
    private static long after(final Long lastMs, final long gapMs, final long nowMs)
    {
        final long last = kept(lastMs, nowMs);
        return (last == 0L) ? nowMs : Math.max(nowMs, last + gapMs);
    }
}
