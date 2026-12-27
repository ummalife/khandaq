package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): where a person's text stands in the log of a chat with
 * them. Its row says the whole second its msgV3 trailer says it was sent in (sent_timestamp, the time its bubble shows
 * through MessageClock.shownMs), and the log stood it at the start of that second (MessageListFragment reads the log
 * by sent_timestamp), while a file of theirs stands at the moment it came (MainActivity
 * android_tox_callback_file_recv_cb_method). So a caption that came a moment after its photo, in the same second or
 * early in the next one, stood over the photo, a text of its own, once the chat read its log again.
 *
 * <p>A text that came no later than {@link #LIVE_WINDOW_MS} after the start of the second it says came live: it stands
 * where it came, after everything that came before it, as on the desktop (sessionchatlog.cpp) and on iOS
 * (OCTRealmManager sortTimestampOfTextWrittenInSecond:arrivedAt:afterALiveRow:). So does one whose author's clock runs
 * ahead of ours, and a part of a long text that came past its window after a part of the same second that stands where
 * it came. One that came later came late and stands at its second, as before (#H5). The row keeps the second it says,
 * so its bubble, its quote, its edits and its deletion stay as they were; the mark that it stands where it came is its
 * rcvd_timestamp_ms, the moment it came (its rcvd_timestamp). A row stored before has no mark and stays where it
 * stood.
 *
 * <p>The parts of a long text come within moments of each other, so which second of a person last had a part that
 * stands where it came, and when that part came, is kept in memory ({@link #INCOMING}), never read from the log: a
 * text that came late reads nothing on the thread that stores it. A part counts as after it while it comes no later
 * than {@link #PART_WINDOW_MS} after it; after a restart of the app between the parts, it stands at its second. Pure
 * Java.
 *
 * <p>KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3, a tester's report): a person's clock that runs behind
 * ours made every live text of theirs late, so it stood over the texts written before it, dated back. A text that
 * comes while the link to its person has stood for {@link #LINK_STOOD_MS} came live whatever second it says, and so
 * does one that quotes a message standing after its second (rule 5); a text that stands where it came is dated by its
 * second, never more than {@link #LIVE_WINDOW_MS} before it came ({@link #shownMs}). For a text that would come late
 * and opens with a head, and for it alone, the caller reads where the quoted message stands (HelperReply.quotedPlaceMs,
 * the last rows of the chat), outside the lock of this class.
 */
final class DirectTextPlace
{
    /** The second the author's client cut the text to, and one more for the way: kOCTLiveTextWindow on iOS. */
    static final long LIVE_WINDOW_MS = 2000L;

    /** How long after a part that stands where it came the next part of its second still stands after it. */
    static final long PART_WINDOW_MS = 10_000L;

    /** The order of the log: by {@link #placeMs(Message)}, then by sent_timestamp_ms, as the log is read. */
    static final Comparator<Message> LOG_ORDER = (one, other) ->
    {
        final int byPlace = Long.compare(placeMs(one), placeMs(other));
        return (byPlace != 0) ? byPlace : Long.compare(one.sent_timestamp_ms, other.sent_timestamp_ms);
    };

    /**
     * KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3, 1): how long the link to the person had stood when a
     * text came that came live whatever second it says.
     */
    static final long LINK_STOOD_MS = 60_000L;

    /** A text that quotes no message (place). */
    static final LongSupplier QUOTES_NOTHING = () -> 0L;

    /** The texts of the people this phone talks to, as they come (HelperGeneric.receive_incoming_message). */
    static final DirectTextPlace INCOMING = new DirectTextPlace();

    /** Friend public key, upper case, to {the second of its last text that stands where it came, when that came}. */
    private final Map<String, long[]> lastPart = new HashMap<>();

    DirectTextPlace()
    {
    }

    /**
     * Whether a person's text that says it was sent in the whole second sentSec, and came at arrivedMs, came within its
     * window: live. A clock of its author's that runs ahead of ours makes it live too.
     */
    static boolean cameLive(final long sentSec, final long arrivedMs)
    {
        return arrivedMs - (sentSec * 1000L) <= LIVE_WINDOW_MS;
    }

    /** As place(m, sentSec, linkMs, quotedPlaceMs) with the link not known and nothing quoted. */
    void place(final Message m, final long sentSec)
    {
        place(m, sentSec, -1L, QUOTES_NOTHING);
    }

    /**
     * m, a text of its person as receive_incoming_message stores it (rcvd_timestamp, the moment it came), that says it
     * was sent in the whole second sentSec, 0 for none: marked to stand where it came when it came live, or when it is
     * a part of a long text that came after a part of the same second that stands where it came. One that says no
     * second is stored at the moment it came, where it stands already. KHANDAQ (version 11): it came live in its
     * window, on a link to its person that had stood for {@link #LINK_STOOD_MS} ({@code linkMs}, -1 when not known),
     * or quoting a message that stands after its second ({@code quotedPlaceMs}: where that message stands in the log,
     * 0 for none; asked only of a text that would come late otherwise, outside the lock, as it may read the log).
     */
    void place(final Message m, final long sentSec, final long linkMs, final LongSupplier quotedPlaceMs)
    {
        if ((sentSec <= 0L) || placedLive(m, sentSec, linkMs))
        {
            return;
        }
        if (quotedPlaceMs.getAsLong() > sentSec * 1000L)
        {
            mark(m, sentSec);
        }
    }

    /**
     * KHANDAQ (version 11): whether a link to the person that had stood for linkMs (-1: not known) carries a text as it
     * is written.
     */
    static boolean cameOnAStandingLink(final long linkMs)
    {
        return linkMs >= LINK_STOOD_MS;
    }

    /**
     * m marked to stand where it came when it came live in its window, on a link that had stood, or no later than
     * PART_WINDOW_MS after a part of its person and second that stands where it came; whether it was.
     */
    private synchronized boolean placedLive(final Message m, final long sentSec, final long linkMs)
    {
        final long[] part = lastPart.get(personKey(m));
        final boolean afterAPart = (part != null) && (part[0] == sentSec)
                                   && (m.rcvd_timestamp - part[1] <= PART_WINDOW_MS);
        if (cameLive(sentSec, m.rcvd_timestamp) || cameOnAStandingLink(linkMs) || afterAPart)
        {
            mark(m, sentSec);
            return true;
        }
        return false;
    }

    /** m stands where it came, the last part of its person that does. */
    private synchronized void mark(final Message m, final long sentSec)
    {
        m.rcvd_timestamp_ms = m.rcvd_timestamp;
        lastPart.put(personKey(m), new long[]{sentSec, m.rcvd_timestamp});
    }

    private static String personKey(final Message m)
    {
        return (m.tox_friendpubkey == null) ? "" : m.tox_friendpubkey.toUpperCase(Locale.ROOT);
    }

    /**
     * KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4, 2): the moment a person's text that stands where it came
     * is dated by: the second it says ({@code sentMs}), never more than {@link #LIVE_WINDOW_MS} before it came
     * ({@code arrivedMs}), nor after it (MessageClock.shownMs).
     */
    static long shownMs(final long sentMs, final long arrivedMs)
    {
        return Math.min(arrivedMs, Math.max(sentMs, arrivedMs - LIVE_WINDOW_MS));
    }

    /**
     * KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3, 5): where the message that m, a text of a person,
     * quotes stands in the log ({@link #placeMs}), found among rows of the chat as the chat finds the message a quote
     * names (ReplyTargetMatcher); 0 for a text that opens with no head, or a message not among them. ownTail: the tail
     * of our own key, "" while it is not known.
     */
    static long quotedPlaceMs(final Message m, final List<Message> rows, final String ownTail)
    {
        if ((m == null) || (m.text == null) || (rows == null) || rows.isEmpty())
        {
            return 0L;
        }
        final MessageReplyHelper.ReplyMeta quote = MessageReplyHelper.parse(m.text).reply;
        if (quote == null)
        {
            return 0L;
        }
        final List<Message> candidates = new ArrayList<>(rows.size());
        final List<ReplyTargetMatcher.Row> named = new ArrayList<>(rows.size());
        for (final Message row : rows)
        {
            if ((row != null) && (row != m) && ((m.id <= 0L) || (row.id != m.id)))
            {
                candidates.add(row);
                named.add(ReplyTargetMatcher.directRow(row, ownTail, () -> null));
            }
        }
        final int at = ReplyTargetMatcher.find(named, quote);
        return (at < 0) ? 0L : placeMs(candidates.get(at));
    }

    /** Whether rows hold a person's text marked to stand where it came (place). */
    static boolean holdsATextWhereItCame(final List<Message> rows)
    {
        if (rows != null)
        {
            for (final Message m : rows)
            {
                if (standsWhereItCame(m))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether m is a person's text marked to stand where it came (place). */
    static boolean standsWhereItCame(final Message m)
    {
        return (m != null) && (m.direction == 0) && (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
               && (m.rcvd_timestamp_ms > 0L) && (m.rcvd_timestamp_ms == m.rcvd_timestamp);
    }

    /** The moment m stands at in the log: when it came for a text marked so, else its sent time, as before. */
    static long placeMs(final Message m)
    {
        return standsWhereItCame(m) ? m.rcvd_timestamp : m.sent_timestamp;
    }

    /**
     * rows, read in the order of their sent time (sent_timestamp, then sent_timestamp_ms), each at its place: rows
     * itself when none is marked, else a sorted copy. The sort is stable, so rows of one place keep the read's order.
     */
    static List<Message> inLogOrder(final List<Message> rows)
    {
        if ((rows == null) || !holdsATextWhereItCame(rows))
        {
            return rows;
        }
        final List<Message> ordered = new ArrayList<>(rows);
        Collections.sort(ordered, LOG_ORDER);
        return ordered;
    }
}
