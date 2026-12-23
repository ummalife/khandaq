package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
    /** The bytes of a 01 02 before its text (HelperGroup.send_ngch_syncmsg). */
    static final int TEXT_RECORD_HEADER = 6 + 1 + 1 + 4 + 32 + 4 + 25;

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
        if (stored == null || stored.isEmpty() || firstSeenMs <= 0L || asker == null)
        {
            return LongPart.NONE;
        }
        final List<GroupMessage> newestFirst = new ArrayList<>(stored);
        // Those of the same time: the one stored last first.
        Collections.sort(newestFirst, (a, b) -> (a.sent_timestamp != b.sent_timestamp)
                                                ? Long.compare(b.sent_timestamp, a.sent_timestamp)
                                                : Long.compare(b.id, a.id));
        final long newestMs = nowMs - TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK * 1000L;
        final List<GroupMessage> rows = new ArrayList<>();
        final List<GroupMessage> files = new ArrayList<>();
        int texts = 0;
        long bytes = 0L;
        boolean full = false;
        for (final GroupMessage gm : newestFirst)
        {
            if (gm.sent_timestamp <= sinceSeconds * 1000L || gm.sent_timestamp > newestMs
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
                rows.add(gm);
                files.add(gm);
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
