package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (docs/NETWORK.md C6, rules 35 to 40): the long catch-up of a public group's history. A member back after
 * more than 130 minutes away asks for what it missed, up to 24 hours back, and is sent only rows their authors signed,
 * by a member that saw it in the group before them. Its cases are those of the shared vectors (ngc_histsync_vectors.py,
 * catchup-*), which NgcHistoryCatchUpTest runs. Pure static logic, as {@link NgcHistoryRequestPolicy}.
 *
 * <p>Taking a row (rule 38): a row of the history up to 200 minutes old is taken as before; an older one, up to 24
 * hours and 5 minutes, only when its author's signature proves it: a 01 02 whose 02 02 verified before it
 * (NgcSignedHistory.isVerdictPresent), a 02 53 whose signature verifies (GroupFileSignature.recordProof). None older
 * than 130 minutes notifies: a row of the history notifies only within 45 s of its time
 * (NgcHistoryDowngradePolicy.isRecentEnoughToNotify).
 *
 * <p>Serving it (rules 35 and 36): exactly 16 bytes of 01 01 are the long request ({@link #readRequest}); after the 130
 * minutes, its long part ({@link #longPart}) goes 30 minutes after the last one to that member
 * (NgcHistoryRequestPolicy.allowLongPart), alone when the 20 s since the last serve hold the 130 minutes back
 * (HelperGroup.sync_group_message_history).
 *
 * <p>Asking for it (rule 35): a client whose newest row in the group is more than 130 minutes old ({@link #since}) asks
 * two members online whose history-signing key it knows with the long request, the next two 60 s on while no row older
 * than 130 minutes its author's signature proves came from one it asked ({@link Asking}), three pairs at most; once in
 * 30 minutes for a group, and once a run for one since ({@link #mayStart}). NgcHistoryCatchUpClient asks.
 *
 * <p>In a private group (docs/NETWORK.md rule 74): a client asks when its newest row was more than 60 s old as it read
 * it ({@link #privateSince}), once in 30 minutes whatever its since ({@link #mayStartPrivate}); a member it saw there
 * serves the long form alone, its texts up to now and (GRP-28) the signed records of its files ({@link #privatePart});
 * the client takes them only from a member it asked, within 60 s of the request or of the last row taken from it
 * ({@link #privateTakes}), and the first row taken ends the catch-up.
 */
final class NgcHistoryCatchUp
{
    /** How old a row of the history is taken whatever proves it. */
    static final long TAKEN_SECONDS = 200L * 60L;
    /** How old a row its author's signature proves is taken: a day, and the 5 minutes since goes back before it. */
    static final long PROVED_TAKEN_SECONDS = 24L * 60L * 60L + 5L * 60L;
    /** How far ahead of our clock a row of the history is taken. */
    static final long AHEAD_SECONDS = 5L * 60L;

    /** A row of the history by its age: dropped. */
    static final int AGE_DROPPED = 0;
    /** Taken. */
    static final int AGE_TAKEN = 1;
    /** Taken only when its author's signature proves it. */
    static final int AGE_PROVED = 2;

    /** The request for the history, 01 01: 8 bytes, and since(8) after them in its long form. */
    static final int PLAIN_REQUEST_LENGTH = 8;
    static final int LONG_REQUEST_LENGTH = 16;
    /** {@link #readRequest}: no request for the history. */
    static final long NO_REQUEST = -2L;
    /** {@link #readRequest}: the plain form, the 130 minutes alone. */
    static final long PLAIN = -1L;
    /** How far back a long request asks. */
    static final long DAY_SECONDS = 24L * 60L * 60L;

    /** The texts of a long part, and the bytes of their 01 02 and 02 02 (rule 36). */
    static final int LONG_ROWS = 500;
    static final long LONG_BYTES = 512L * 1024L;
    /**
     * The rows a server reads for a long part, newest first: 4 times its texts, for them, the records of at most 64
     * files (GroupFileRecordServer.ofServe, with the 130 minutes) and the rows its checks leave out (unsigned, edited,
     * ending). Of a busier day the rows before them do not go (rule 36, known).
     */
    static final int LONG_PART_READ = 4 * LONG_ROWS;
    /** The bytes of a 01 02 before its text (HelperGroup.send_ngch_syncmsg). */
    static final int TEXT_RECORD_HEADER = 6 + 1 + 1 + 4 + 32 + 4 + 25;

    /** How long before its newest row a client asks from (rule 35). */
    static final long SINCE_BEFORE_NEWEST_SECONDS = 5L * 60L;
    /** A client starts a catch-up of a group at most once in this time. */
    static final long CATCH_UP_GAP_MS = 30L * 60L * 1000L;
    /** The members asked with the long request at a time, the wait for an answer from them, and the most pairs. */
    static final int ASKED_AT_ONCE = 2;
    static final long ASK_WAIT_MS = 60_000L;
    static final int ASKED_PAIRS = 3;

    /** How old a client's newest row in a private group was as it read it before it asks there (rule 74). */
    static final long PRIVATE_ABSENCE_MS = 60_000L;
    /** How long a member asked in a private group may serve after the request to it or the last row taken from it. */
    static final long PRIVATE_TAKE_WAIT_MS = 60_000L;

    /** What the long part reads of a row beyond its fields: the app's, or a test's own. */
    interface Rows
    {
        /** Whether a serve sends the row at all: NgcHistoryServePolicy, and its end (docs/AUTO-DELETE.md 8.1). */
        boolean serves(GroupMessage gm);

        /** Whether a text has its 02 02 to go before it: ours, or a member's whose signature this device kept. */
        boolean signed(GroupMessage gm);

        /** The bytes of a text's 01 02 and 02 02. */
        long bytes(GroupMessage gm);
    }

    static final Rows APP = new Rows()
    {
        @Override
        public boolean serves(final GroupMessage gm)
        {
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): never a row that an entry of the group's moderation
            // keeps out.
            if (!GroupModeration.serves(gm))
            {
                return false;
            }
            return NgcHistoryServePolicy.isServable(gm) && AutoDeleteGroup.serves(gm);
        }

        @Override
        public boolean signed(final GroupMessage gm)
        {
            return NgcSignedHistory.hasSignedCopy(gm);
        }

        @Override
        public long bytes(final GroupMessage gm)
        {
            final long text = (gm.text == null) ? 0L : gm.text.getBytes(StandardCharsets.UTF_8).length;
            return TEXT_RECORD_HEADER + NgcHistSigParser.SIGNED_TEXT_OVERHEAD + 2L * text;
        }
    };

    /** The long part of a serve (rule 36). */
    static final class LongPart
    {
        static final LongPart NONE = new LongPart(Collections.emptyList(), Collections.emptyList());

        /** Its texts and files, newest first: a text with its 02 02 right before its 01 02, a file as its record. */
        final List<GroupMessage> rows;
        /**
         * Its files, which GroupFileRecordServer.ofServe gives a record under the one cap of the serve, signed or none.
         */
        final List<GroupMessage> files;

        private LongPart(final List<GroupMessage> rows, final List<GroupMessage> files)
        {
            this.rows = rows;
            this.files = files;
        }
    }

    /**
     * One catch-up of a group (rule 35): the members it asked with the long request, two at a time, and its end. The
     * client asks the pair {@link #next} gives, looks 60 s on ({@link #look}) and asks the next one while it goes on; a
     * row from a member it asked ends it ({@link #answer}), on whatever thread it comes.
     */
    static final class Asking
    {
        /** Going on. */
        static final int ASKING = 0;
        /** Ended by a row older than 130 minutes, its author's signature proving it, from a member it asked. */
        static final int ANSWERED = 1;
        /** Ended after three pairs. */
        static final int THREE_PAIRS = 2;
        /** Ended with no member online whose key is known left to ask. */
        static final int NO_ONE_LEFT = 3;

        /** The since of its long request, in Unix seconds. */
        final long since;
        /**
         * Whether it asks a private group (docs/NETWORK.md rule 74): the first row taken from a member it asked answers
         * it, whatever its age.
         */
        final boolean privateGroup;
        private final Set<String> asked = new HashSet<>();
        private int pairs;
        private int end = ASKING;

        Asking(final long since)
        {
            this(since, false);
        }

        Asking(final long since, final boolean privateGroup)
        {
            this.since = since;
            this.privateGroup = privateGroup;
        }

        /**
         * The next pair: of the members {@code online} in the order listed, the first two whose history-signing key
         * this device {@code knows} and that it did not ask yet. None ends it.
         */
        synchronized List<String> next(final List<String> online, final Predicate<String> knows)
        {
            final List<String> pair = new ArrayList<>();
            if (end != ASKING)
            {
                return pair;
            }
            for (final String member : online)
            {
                final String m = member.toUpperCase(Locale.ROOT);
                if (!asked.contains(m) && !pair.contains(m) && knows.test(member))
                {
                    pair.add(m);
                    if (pair.size() == ASKED_AT_ONCE)
                    {
                        break;
                    }
                }
            }
            if (pair.isEmpty())
            {
                end = NO_ONE_LEFT;
                return pair;
            }
            asked.addAll(pair);
            pairs++;
            return pair;
        }

        /** 60 s after a pair was asked: its end, or {@link #ASKING} when the next pair is to be asked. */
        synchronized int look()
        {
            if (end == ASKING && pairs >= ASKED_PAIRS)
            {
                end = THREE_PAIRS;
            }
            return end;
        }

        /**
         * A row that answers came from {@code member}: in a public group one older than 130 minutes its author's
         * signature proves, in a private one the first row taken. Whether it ended it.
         */
        synchronized boolean answer(final String member)
        {
            if (end != ASKING || member == null || !asked.contains(member.toUpperCase(Locale.ROOT)))
            {
                return false;
            }
            end = ANSWERED;
            return true;
        }

        synchronized int end()
        {
            return end;
        }

        synchronized int pairs()
        {
            return pairs;
        }
    }

    private NgcHistoryCatchUp()
    {
    }

    /** What a row of the history {@code ageSeconds} old (our time less its own, below 0 ahead of us) is: rule 38. */
    static int byAge(final long ageSeconds)
    {
        if (ageSeconds < -AHEAD_SECONDS || ageSeconds > PROVED_TAKEN_SECONDS)
        {
            return AGE_DROPPED;
        }
        return (ageSeconds > TAKEN_SECONDS) ? AGE_PROVED : AGE_TAKEN;
    }

    /**
     * What a server makes of a request for the history (rule 35): {@link #NO_REQUEST}, {@link #PLAIN}, or the since of
     * its long form in Unix seconds. Exactly 16 bytes are the long form, any other length from 8 on the plain one, as
     * old servers read it. since is unsigned: one after {@code nowSeconds} asks for nothing older, the plain form; one
     * more than a day back counts as a day back.
     */
    static long readRequest(final byte[] data, final long length, final long nowSeconds)
    {
        if (data == null || length < PLAIN_REQUEST_LENGTH || length > data.length || data[6] != 0x01 || data[7] != 0x01)
        {
            return NO_REQUEST;
        }
        for (int i = 0; i < NgcHistSigParser.MAGIC.length; i++)
        {
            if (data[i] != NgcHistSigParser.MAGIC[i])
            {
                return NO_REQUEST;
            }
        }
        if (length != LONG_REQUEST_LENGTH)
        {
            return PLAIN;
        }
        long since = 0L;
        for (int i = PLAIN_REQUEST_LENGTH; i < LONG_REQUEST_LENGTH; i++)
        {
            since = (since << 8) | (data[i] & 0xFFL);
        }
        if (Long.compareUnsigned(since, nowSeconds) > 0)
        {
            return PLAIN;
        }
        return Math.max(since, nowSeconds - DAY_SECONDS);
    }

    /** The long request (rule 35): {@code magic(6) | 01 | 01 | since(8, big-endian Unix seconds)}. */
    static byte[] longRequest(final long since)
    {
        final byte[] out = Arrays.copyOf(NgcHistSigParser.MAGIC, LONG_REQUEST_LENGTH);
        out[6] = 0x01;
        out[7] = 0x01;
        for (int i = 0; i < LONG_REQUEST_LENGTH - PLAIN_REQUEST_LENGTH; i++)
        {
            out[LONG_REQUEST_LENGTH - 1 - i] = (byte) (since >>> (8 * i));
        }
        return out;
    }

    /**
     * The since of a client's long request in a group (rule 35), in Unix seconds, or {@link #PLAIN}: the time of its
     * newest row there ({@code newestMs}, 0 or less for none) when it is more than 130 minutes old by {@code nowMs},
     * less 5 minutes, at most a day back.
     */
    static long since(final long newestMs, final long nowMs)
    {
        if (newestMs <= 0L || nowMs - newestMs <= TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK * 1000L)
        {
            return PLAIN;
        }
        return Math.max(newestMs / 1000L - SINCE_BEFORE_NEWEST_SECONDS, nowMs / 1000L - DAY_SECONDS);
    }

    /**
     * Whether a client starts a catch-up of a group for {@code since} (rule 35): {@code sinceLastMs} after the last it
     * started there (null for none, below 0 for a clock set back), once in 30 minutes; and once a run for one since
     * ({@code sincesRun}): in a group nobody wrote in, the newest row stays, and since with it.
     */
    static boolean mayStart(@Nullable final Long sinceLastMs, final long since, final Collection<Long> sincesRun)
    {
        if (sincesRun.contains(since))
        {
            return false;
        }
        return sinceLastMs == null || sinceLastMs < 0L || sinceLastMs >= CATCH_UP_GAP_MS;
    }

    /**
     * The since of a client's long request in a private group (rule 74), in Unix seconds, or {@link #PLAIN}: the time
     * of its newest row there ({@code newestMs}, 0 or less for none) when it was more than 60 s old as the client read
     * it ({@code readMs}), less 5 minutes, at most a day back. The 130 minutes are no bound here.
     */
    static long privateSince(final long newestMs, final long readMs)
    {
        if (newestMs <= 0L || readMs - newestMs <= PRIVATE_ABSENCE_MS)
        {
            return PLAIN;
        }
        return Math.max(newestMs / 1000L - SINCE_BEFORE_NEWEST_SECONDS, readMs / 1000L - DAY_SECONDS);
    }

    /**
     * Whether a client starts a catch-up of a private group (rule 74): {@code sinceLastMs} after the last it started
     * there (null for none, below 0 for a clock set back), once in 30 minutes, whatever its since: once a run for one
     * since does not hold there, as a member away again from a group nobody wrote in has the same since.
     */
    static boolean mayStartPrivate(@Nullable final Long sinceLastMs)
    {
        return sinceLastMs == null || sinceLastMs < 0L || sinceLastMs >= CATCH_UP_GAP_MS;
    }

    /**
     * Whether a client takes a row of the history in a private group (rule 74), a 01 02 or its 02 02, from a member its
     * catch-up there asked from {@code sinceSeconds}: {@code waitedMs} after the request to that member or the last row
     * taken from it, at most 60 s, below 0 when the clock was set back since (not taken); its time {@code tsSeconds}
     * from since on and at most 5 minutes ahead of {@code nowSeconds}. A 01 02 is taken only with its 02 02 verified,
     * and (GRP-28) a record of a file, 02 53, only signed and verifying (GroupFileRecordClient.take); no 01 03 there.
     */
    static boolean privateTakes(final long sinceSeconds, final long waitedMs, final long tsSeconds,
                                final long nowSeconds)
    {
        return waitedMs >= 0L && waitedMs <= PRIVATE_TAKE_WAIT_MS && tsSeconds >= sinceSeconds
               && tsSeconds <= nowSeconds + AHEAD_SECONDS;
    }

    /** Whether a row its author's signature proves, this old by our clock, answers a catch-up: past 130 minutes. */
    static boolean answers(final long ageSeconds)
    {
        return ageSeconds > TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK;
    }

    /**
     * The long part of a serve to {@code asker} (rule 36), of the group's rows {@code stored}: those after
     * {@code sinceSeconds} and 130 minutes old or older by {@code nowMs}, written after this device first saw the asker
     * in the group ({@code firstSeenMs}, 0 or less for never: nothing), newest first. Never the asker's own, an edited
     * one, or one the serve does not send (private, second-hand, ending); a text only with its 02 02, at most 500 and
     * 512 KiB of their 01 02 and 02 02: the texts stop at the first that would pass either. The files go on, each as
     * its signed record under the one cap of the serve (GroupFileRecordServer.ofServe). The time of a row is its sent
     * time, that of the 130 minutes too; a row of the long part came here first-hand, so this device's clock.
     */
    static LongPart longPart(final List<GroupMessage> stored, final long sinceSeconds, final long nowMs,
                             final long firstSeenMs, final String asker, final Rows device)
    {
        return part(stored, sinceSeconds, nowMs - TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK * 1000L, firstSeenMs, asker,
                    device, true);
    }

    /**
     * What a member serves to the long request in a private group (rule 74), of the group's rows {@code stored}: the
     * texts a long part ({@link #longPart}) would hold, up to {@code nowMs} with no bound of 130 minutes, as no serve
     * of them comes before it; and (GRP-28) its files, as those of a long part: each to go as its signed record alone,
     * in its place and on after the texts stop, under the cap of a serve's records (GroupFileRecordServer.ofServe),
     * never as its 01 03.
     */
    static LongPart privatePart(final List<GroupMessage> stored, final long sinceSeconds, final long nowMs,
                                final long firstSeenMs, final String asker, final Rows device)
    {
        return part(stored, sinceSeconds, nowMs, firstSeenMs, asker, device, true);
    }

    /** The rows of a long part up to {@code untilMs}, its files with them or none. */
    private static LongPart part(final List<GroupMessage> stored, final long sinceSeconds, final long untilMs,
                                 final long firstSeenMs, final String asker, final Rows device,
                                 final boolean withFiles)
    {
        if (stored == null || stored.isEmpty() || firstSeenMs <= 0L || asker == null)
        {
            return LongPart.NONE;
        }
        final List<GroupMessage> newestFirst = new ArrayList<>(stored);
        // Those of the same time: the one stored last first.
        Collections.sort(newestFirst, (a, b) -> (a.sent_timestamp != b.sent_timestamp)
                                                ? Long.compare(b.sent_timestamp, a.sent_timestamp)
                                                : Long.compare(b.id, a.id));
        final List<GroupMessage> rows = new ArrayList<>();
        final List<GroupMessage> files = new ArrayList<>();
        int texts = 0;
        long bytes = 0L;
        boolean full = false;
        for (final GroupMessage gm : newestFirst)
        {
            if (gm.sent_timestamp <= sinceSeconds * 1000L || gm.sent_timestamp > untilMs
                || gm.sent_timestamp <= firstSeenMs)
            {
                continue;
            }
            if (gm.edited || asker.equalsIgnoreCase(gm.tox_group_peer_pubkey) || !device.serves(gm))
            {
                continue;
            }
            if (gm.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                if (withFiles)
                {
                    rows.add(gm);
                    files.add(gm);
                }
                continue;
            }
            if (gm.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value || !device.signed(gm))
            {
                continue;
            }
            final long b = device.bytes(gm);
            if (!full && texts < LONG_ROWS && bytes + b <= LONG_BYTES)
            {
                rows.add(gm);
                texts++;
                bytes += b;
            }
            else
            {
                full = true;
            }
        }
        return new LongPart(rows, files);
    }
}
