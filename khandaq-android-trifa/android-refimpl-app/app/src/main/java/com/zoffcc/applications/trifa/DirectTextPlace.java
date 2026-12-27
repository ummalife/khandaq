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

    /**
     * m, a text of its person as receive_incoming_message stores it (rcvd_timestamp, the moment it came), that says it
     * was sent in the whole second sentSec, 0 for none: marked to stand where it came when it came live, or when it is
     * a part of a long text that came after a part of the same second that stands where it came. One that says no
     * second is stored at the moment it came, where it stands already.
     */
    synchronized void place(final Message m, final long sentSec)
    {
        if (sentSec <= 0L)
        {
            return;
        }
        final String key = (m.tox_friendpubkey == null) ? "" : m.tox_friendpubkey.toUpperCase(Locale.ROOT);
        final long[] part = lastPart.get(key);
        final boolean afterAPart = (part != null) && (part[0] == sentSec)
                                   && (m.rcvd_timestamp - part[1] <= PART_WINDOW_MS);
        if (cameLive(sentSec, m.rcvd_timestamp) || afterAPart)
        {
            m.rcvd_timestamp_ms = m.rcvd_timestamp;
            lastPart.put(key, new long[]{sentSec, m.rcvd_timestamp});
        }
    }

    /** As before: how long the link had stood and the message the text quotes count for nothing. */
    void place(final Message m, final long sentSec, final long linkMs, final LongSupplier quotedPlaceMs)
    {
        place(m, sentSec);
    }

    /** As before: no quoted message is looked for. */
    static long quotedPlaceMs(final Message m, final List<Message> rows, final String ownTail)
    {
        return 0L;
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
