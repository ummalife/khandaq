package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, version 6): a text of a group that waited on its
 * author's device, while the group took no text, says when it was written. Its words never change: its author sends
 * the packet {@code 02 69} right after it, to the group, lossless, when toxcore took it more than 10 s after it was
 * written; a member dates the text by that time, never later than it came, and keeps it where it came. Every client
 * before this drops the packet and dates the text by when it came, as before.
 *
 * <pre>magic(6) 66 77 88 11 34 35 | 02 | 69 | anchor(32): message id(4) + 28 zero bytes | written u64 (Unix ms)</pre>
 */
final class GroupWrittenTime
{
    private static final String TAG = "trifa.GroupWrittenTime";
    static final byte NGC_PKT_WRITTEN = 0x69;
    static final int LENGTH = 48;
    /** A text that went more than this after it was written says when (rule 2). */
    static final long WAIT_MS = 10_000L;
    /** A packet that came before its text waits for it this long, at most {@link #HELD_MOST} a group (rule 3). */
    static final long HOLD_MS = 60_000L;
    static final int HELD_MOST = 64;
    /** A time more than this before the text came is not believed (rule 5). */
    static final long OLDEST_MS = 30L * 24L * 60L * 60L * 1000L;

    private static final byte VERSION = 0x02;
    private static final byte[] MAGIC = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35};
    private static final int ANCHOR = 32;
    private static final int MESSAGE_ID_HEX = 8;

    /** What a reader takes of a packet: the text's message id, as rows keep it, and when it was written. */
    static final class Written
    {
        final String messageIdHex;
        final long writtenMs;

        Written(final String messageIdHex, final long writtenMs)
        {
            this.messageIdHex = messageIdHex;
            this.writtenMs = writtenMs;
        }
    }

    /** The rows of groups as the packet reads them: the database, or a test's own. */
    interface Rows
    {
        /** A member's text of the group by its author and message id, or null when it has not come. */
        @Nullable
        GroupMessage theirText(String groupId, String author, String messageIdHex);

        /** The text is dated by its author's packet from now on. */
        void written(GroupMessage row, long writtenMs);
    }

    /** How the packet goes to the group: toxcore, or a test's own. */
    interface Sender
    {
        boolean toGroup(String groupId, byte[] packet);
    }

    private static final Rows DATABASE = new Rows()
    {
        @Nullable
        @Override
        public GroupMessage theirText(final String groupId, final String author, final String messageIdHex)
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().
                    group_identifierWithIdEq(groupId.toLowerCase(Locale.ROOT)).
                    tox_group_peer_pubkeyWithIdEq(author.toUpperCase(Locale.ROOT)).
                    message_id_toxEq(messageIdHex.toLowerCase(Locale.ROOT)).
                    directionWithIdEq(0).
                    private_messageWithIdEq(0).
                    orderByIdDesc().
                    toList();
            for (final GroupMessage row : rows)
            {
                if (row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
                {
                    return row;
                }
            }
            return null;
        }

        @Override
        public void written(final GroupMessage row, final long writtenMs)
        {
            orma.updateGroupMessage().idEq(row.id).written_timestamp(writtenMs).execute();
            row.written_timestamp = writtenMs;
            redraw(row);
        }
    };

    private static final Sender TOXCORE = (groupId, packet) ->
    {
        final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        return groupNumber >= 0 && HelperGroup.is_ngc_custom_packet_send_ok(
                MainActivity.tox_group_send_custom_packet(groupNumber, 1, packet, packet.length));
    };

    private static final Object LOCK = new Object();
    private static Rows rows = DATABASE;
    private static Sender sender = TOXCORE;

    /** A packet that came before its text: whose, for which text, and when it came here. */
    private static final class Held
    {
        final String author;
        final Written written;
        final long heldAtMs;

        Held(final String author, final Written written, final long heldAtMs)
        {
            this.author = author;
            this.written = written;
            this.heldAtMs = heldAtMs;
        }
    }

    /** Packets that wait for their text, by group (lower case), the oldest first. */
    private static final Map<String, ArrayDeque<Held>> HELD = new HashMap<>();

    private GroupWrittenTime()
    {
    }

    static void useForTest(@Nullable final Rows testRows, @Nullable final Sender testSender)
    {
        synchronized (LOCK)
        {
            rows = (testRows != null) ? testRows : DATABASE;
            sender = (testSender != null) ? testSender : TOXCORE;
            HELD.clear();
        }
    }

    // =============================================================================================
    // The packet (rules 1 and 5)
    // =============================================================================================

    static byte[] packet(final long messageId, final long writtenMs)
    {
        final ByteBuffer b = ByteBuffer.allocate(LENGTH);
        b.put(MAGIC).put(VERSION).put(NGC_PKT_WRITTEN).putInt((int) messageId).put(new byte[ANCHOR - 4]);
        b.putLong(writtenMs);
        return b.array();
    }

    /** Whether a packet of a group is a written time (02 69), of the right length or not: it goes nowhere else. */
    static boolean isWritten(@Nullable final byte[] data, final long length)
    {
        return data != null && length >= 8 && data.length >= 8 && data[0] == 0x66 && data[1] == 0x77
               && data[2] == (byte) 0x88 && data[3] == 0x11 && data[4] == 0x34 && data[5] == 0x35 && data[6] == VERSION
               && data[7] == NGC_PKT_WRITTEN;
    }

    /** The packet as a reader takes it, or null to drop it without a word. */
    @Nullable
    static Written read(@Nullable final byte[] data, final int length)
    {
        if (data == null || length != LENGTH || data.length < LENGTH
            || !Arrays.equals(Arrays.copyOfRange(data, 0, 6), MAGIC) || data[6] != VERSION
            || data[7] != NGC_PKT_WRITTEN)
        {
            return null;
        }
        boolean zero = true;
        for (int i = 8; i < 8 + ANCHOR; i++)
        {
            if (data[i] != 0)
            {
                zero = false;
                if (i >= 12)
                {
                    // The last 28 bytes of the anchor of a text are zero.
                    return null;
                }
            }
        }
        final long written = ByteBuffer.wrap(data, 8 + ANCHOR, 8).getLong();
        if (zero || written == 0L)
        {
            return null;
        }
        final long id = ByteBuffer.wrap(data, 8, 4).getInt() & 0xFFFFFFFFL;
        return new Written(String.format(Locale.ROOT, "%08x", id), written);
    }

    // =============================================================================================
    // Ours (rule 2)
    // =============================================================================================

    /** Whether a text of ours says when it was written: toxcore took it more than 10 s after. */
    static boolean goes(final long writtenMs, final long wentMs)
    {
        return writtenMs > 0L && wentMs - writtenMs > WAIT_MS;
    }

    /**
     * A text of ours that toxcore took now, with its message id, written at writtenMs (its row's time): its packet
     * right after it, when it waited. Each part of a text that goes in parts calls this with its own id and time.
     */
    static void afterText(@Nullable final String groupId, final long messageId, final long writtenMs, final long nowMs)
    {
        try
        {
            if (groupId == null || messageId <= 0L || !goes(writtenMs, nowMs))
            {
                return;
            }
            final Sender s;
            synchronized (LOCK)
            {
                s = sender;
            }
            s.toGroup(groupId, packet(messageId, writtenMs));
        }
        catch (Exception e)
        {
            Log.i(TAG, "afterText:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // Theirs (rules 3 to 5)
    // =============================================================================================

    /**
     * Whether a member's text takes the time of a packet that came from fromKey: only from the text's own author, for
     * its message id, by a text that says no time of its own (a record of the history keeps its record's; a second
     * packet changes nothing), and never a time more than 30 days before it came.
     */
    static boolean takes(@Nullable final GroupMessage row, @Nullable final String fromKey,
                         @Nullable final Written written)
    {
        return row != null && fromKey != null && written != null && row.direction == 0 && row.private_message == 0
               && row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value
               && fromKey.equalsIgnoreCase(row.tox_group_peer_pubkey)
               && written.messageIdHex.equalsIgnoreCase(row.message_id_tox) && !MessageClock.saysItsTime(row)
               && (row.rcvd_timestamp - written.writtenMs <= OLDEST_MS);
    }

    /** The packet callback of a group: a written time from a member. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        try
        {
            final Written written = read(data, (int) length);
            if (written == null)
            {
                return;
            }
            take(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),
                 HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId), written,
                 System.currentTimeMillis());
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /** A packet from fromKey: its text is dated by it, or it waits for its text (60 s, at most 64 a group). */
    static void take(@Nullable final String groupId, @Nullable final String fromKey, @Nullable final Written written,
                     final long nowMs)
    {
        if (groupId == null || groupId.isEmpty() || fromKey == null || fromKey.isEmpty() || written == null)
        {
            return;
        }
        final Rows r;
        synchronized (LOCK)
        {
            forget(nowMs);
            r = rows;
        }
        final GroupMessage row = r.theirText(groupId, fromKey, written.messageIdHex);
        if (row != null)
        {
            if (takes(row, fromKey, written))
            {
                r.written(row, written.writtenMs);
            }
            return;
        }
        synchronized (LOCK)
        {
            final String group = groupId.toLowerCase(Locale.ROOT);
            ArrayDeque<Held> waiting = HELD.get(group);
            if (waiting == null)
            {
                waiting = new ArrayDeque<>();
                HELD.put(group, waiting);
            }
            while (waiting.size() >= HELD_MOST)
            {
                waiting.pollFirst();
            }
            waiting.addLast(new Held(fromKey.toUpperCase(Locale.ROOT), written, nowMs));
        }
    }

    /**
     * A member's text about to be stored: the packet that came before it, if one waits for it, dates it (the row goes
     * into the database with its time). Called for every row stored; the others pass.
     */
    static void beforeInsert(@Nullable final GroupMessage m, final long nowMs)
    {
        if (m == null || m.direction != 0 || m.group_identifier == null || m.tox_group_peer_pubkey == null
            || m.message_id_tox == null || m.message_id_tox.length() != MESSAGE_ID_HEX)
        {
            return;
        }
        Held found = null;
        synchronized (LOCK)
        {
            forget(nowMs);
            final ArrayDeque<Held> waiting = HELD.get(m.group_identifier.toLowerCase(Locale.ROOT));
            if (waiting == null)
            {
                return;
            }
            final Iterator<Held> it = waiting.iterator();
            while (it.hasNext())
            {
                final Held h = it.next();
                if (h.author.equalsIgnoreCase(m.tox_group_peer_pubkey)
                    && h.written.messageIdHex.equalsIgnoreCase(m.message_id_tox))
                {
                    it.remove();
                    found = h;
                    break;
                }
            }
            if (waiting.isEmpty())
            {
                HELD.remove(m.group_identifier.toLowerCase(Locale.ROOT));
            }
        }
        if (found != null && takes(m, found.author, found.written))
        {
            m.written_timestamp = found.written.writtenMs;
        }
    }

    /** How many packets wait for their texts, in every group. */
    static int held()
    {
        synchronized (LOCK)
        {
            int n = 0;
            for (final ArrayDeque<Held> waiting : HELD.values())
            {
                n += waiting.size();
            }
            return n;
        }
    }

    /** Packets whose text did not come within 60 s are gone, and so is a group with none left. Under LOCK. */
    private static void forget(final long nowMs)
    {
        final Iterator<Map.Entry<String, ArrayDeque<Held>>> groups = HELD.entrySet().iterator();
        while (groups.hasNext())
        {
            final ArrayDeque<Held> waiting = groups.next().getValue();
            while (!waiting.isEmpty() && nowMs - waiting.peekFirst().heldAtMs > HOLD_MS)
            {
                waiting.pollFirst();
            }
            if (waiting.isEmpty())
            {
                groups.remove();
            }
        }
    }

    /** The open chat and the list of chats redraw the text with its time. */
    private static void redraw(final GroupMessage row)
    {
        try
        {
            HelperFriend.refresh_chat_list_group_row_wrapper(row.group_identifier);
            if ((MainActivity.group_message_list_fragment == null) || (MainActivity.main_handler_s == null)
                || (!row.group_identifier.equals(MainActivity.group_message_list_fragment.current_group_id)))
            {
                return;
            }
            final GroupMessage shown = row;
            MainActivity.main_handler_s.post(() ->
                                             {
                                                 try
                                                 {
                                                     MainActivity.group_message_list_fragment.modify_message(shown);
                                                 }
                                                 catch (Exception e)
                                                 {
                                                     Log.i(TAG, "redraw:EE:" + e.getMessage());
                                                 }
                                             });
        }
        catch (Exception e)
        {
            Log.i(TAG, "redraw:EE:" + e.getMessage());
        }
    }
}
