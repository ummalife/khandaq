package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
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
 * KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11): the author's signature of a text, sent with it. An
 * author signs only the rows it serves itself, so every copy another member relays is unsigned, and a phone that knows
 * the author's key showed it as "Author not confirmed" until the author came. Now the author sends its signature right
 * after each text it sends to the group, and again after an edit; a member keeps it with the row when it verifies over
 * the row's words, and a member that serves the row sends it as the author's signed copy, {@code 02 02}
 * (NgcSignedHistory.sendSignedTextTo), which a phone checks as it checks the author's own. Every client before this
 * drops the packet by its version and id.
 *
 * <pre>magic(6) 66 77 88 11 34 35 | 02 | 51 | msg_id(4) | ts(8, big-endian) | sig(64)</pre>
 *
 * {@code sig} is the author's history-signing key's signature over the pre-image of section 4.3 (NgcHistSig) of its
 * key, that msg_id, that ts and the words: ts is the time the author's own row holds, the one its own {@code 02 02}
 * of the row carries (sent_timestamp / 1000).
 */
final class GroupLiveSignature
{
    private static final String TAG = "trifa.GroupLiveSig";
    static final byte NGC_PKT_LIVE_SIGNATURE = 0x51;
    /** 84 bytes: the header, the message id, the time and the signature. */
    static final int LENGTH =
            NgcHistSigParser.HEADER_SIZE + NgcHistSig.MSG_ID_SIZE + 8 + NgcHistSigParser.SIGNATURE_SIZE;
    /** A signature that came before its text waits for it this long, at most {@link #HELD_MOST} a group (rule 2). */
    static final long HOLD_MS = 60_000L;
    static final int HELD_MOST = 64;
    /** The texts of one author and message id a signature is tried on, the newest first. */
    static final int ROWS_MOST = 8;

    /** What a reader takes of a packet. */
    static final class Signed
    {
        final String messageIdHex;
        final byte[] msgId;
        final long ts;
        final byte[] sig;

        Signed(final String messageIdHex, final byte[] msgId, final long ts, final byte[] sig)
        {
            this.messageIdHex = messageIdHex;
            this.msgId = msgId;
            this.ts = ts;
            this.sig = sig;
        }
    }

    /** The rows of groups as the packet reads and writes them: the database, or a test's own. */
    interface Rows
    {
        /** The texts of a member of the group by their author and message id, the newest first, at most ROWS_MOST. */
        List<GroupMessage> theirTexts(String groupId, String author, String messageIdHex);

        /** The row keeps the author's signature of its words, in place of one it kept before. */
        void keep(GroupMessage row, long ts, String sigHex);
    }

    /** The keys the packet is signed and checked with: the profile's and toxcore's, or a test's own. */
    interface Keys
    {
        /** Our key in the group, or null when the group is not there. */
        @Nullable
        String ours(String groupId);

        /** Our history-signing key's signature of a pre-image, or null. */
        @Nullable
        byte[] sign(String groupId, byte[] preimage);

        /** The history-signing key a member announced in the group, as this device learned it live, or null. */
        @Nullable
        byte[] theirs(String groupId, String memberKey);

        /** Whether sig is that key's signature of the pre-image. */
        boolean verifies(byte[] preimage, byte[] sig, byte[] hskPub);
    }

    /** How the packet goes to the group: toxcore, or a test's own. */
    interface Sender
    {
        boolean toGroup(String groupId, byte[] packet);
    }

    private static final Rows DATABASE = new Rows()
    {
        @Override
        public List<GroupMessage> theirTexts(final String groupId, final String author, final String messageIdHex)
        {
            final List<GroupMessage> out = new ArrayList<>();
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
                if (row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value && row.text != null)
                {
                    out.add(row);
                    if (out.size() >= ROWS_MOST)
                    {
                        break;
                    }
                }
            }
            return out;
        }

        @Override
        public void keep(final GroupMessage row, final long ts, final String sigHex)
        {
            orma.updateGroupMessage().idEq(row.id).author_sig_ts(ts).author_sig(sigHex).execute();
            row.author_sig_ts = ts;
            row.author_sig = sigHex;
        }
    };

    /** The profile's keys and toxcore's; the map of a whole is signed with them too (GroupWholeMap). */
    static final Keys NATIVE = new Keys()
    {
        @Nullable
        @Override
        public String ours(final String groupId)
        {
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            if (groupNumber < 0)
            {
                return null;
            }
            final String key = MainActivity.tox_group_self_get_public_key(groupNumber);
            return (key == null) ? null : key.toUpperCase(Locale.ROOT);
        }

        @Nullable
        @Override
        public byte[] sign(final String groupId, final byte[] preimage)
        {
            final String selfToxPub = NgcHskStore.toxPubFromToxId(MainActivity.get_my_toxid());
            if (selfToxPub == null)
            {
                return null;
            }
            final NgcHskStore.Hsk hsk = NgcHskStore.ensureKeypair(selfToxPub, groupId);
            if (hsk == null)
            {
                return null;
            }
            final byte[] sig = new byte[NgcHistSigParser.SIGNATURE_SIZE];
            return MainActivity.khandaq_ed25519_sign(preimage, preimage.length, hsk.sec, sig) == 0 ? sig : null;
        }

        @Nullable
        @Override
        public byte[] theirs(final String groupId, final String memberKey)
        {
            final String row = NgcHskDirectory.rowKey(groupId, memberKey);
            if (row == null)
            {
                return null;
            }
            final NgcHskDirectory.Record known = NgcHskDirectory.decode(HelperGeneric.get_g_opts(row));
            return (known == null) ? null : known.hskPub;
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return MainActivity.khandaq_ed25519_verify(preimage, preimage.length, sig, hskPub) == 0;
        }
    };

    /** To the group, lossless; the map of a whole goes so too (GroupWholeMap). */
    static final Sender TOXCORE = (groupId, packet) ->
    {
        final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        return groupNumber >= 0 && HelperGroup.is_ngc_custom_packet_send_ok(
                MainActivity.tox_group_send_custom_packet(groupNumber, 1, packet, packet.length));
    };

    private static final Object LOCK = new Object();
    private static Rows rows = DATABASE;
    private static Keys keys = NATIVE;
    private static Sender sender = TOXCORE;

    /** A signature that came before its text: whose, which, and when it came here. */
    private static final class Held
    {
        final String author;
        final Signed signed;
        final long heldAtMs;

        Held(final String author, final Signed signed, final long heldAtMs)
        {
            this.author = author;
            this.signed = signed;
            this.heldAtMs = heldAtMs;
        }
    }

    /** Signatures that wait for their texts, by group (lower case), the oldest first. */
    private static final Map<String, ArrayDeque<Held>> HELD = new HashMap<>();

    private GroupLiveSignature()
    {
    }

    static void useForTest(@Nullable final Rows testRows, @Nullable final Keys testKeys,
                           @Nullable final Sender testSender)
    {
        synchronized (LOCK)
        {
            rows = (testRows != null) ? testRows : DATABASE;
            keys = (testKeys != null) ? testKeys : NATIVE;
            sender = (testSender != null) ? testSender : TOXCORE;
            HELD.clear();
        }
    }

    // =============================================================================================
    // The packet (rule 1)
    // =============================================================================================

    /** The packet, or null when a field has the wrong size: never a short one. */
    @Nullable
    static byte[] packet(@Nullable final byte[] msgId, final long ts, @Nullable final byte[] sig)
    {
        if (msgId == null || msgId.length != NgcHistSig.MSG_ID_SIZE || sig == null
            || sig.length != NgcHistSigParser.SIGNATURE_SIZE)
        {
            return null;
        }
        final ByteBuffer b = ByteBuffer.allocate(LENGTH);
        b.put(NgcHistSigParser.MAGIC).put(NgcHistSigParser.VERSION_SIGNED).put(NGC_PKT_LIVE_SIGNATURE);
        b.put(msgId).putLong(ts).put(sig);
        return b.array();
    }

    /** Whether a packet of a group is a live signature (02 51), of the right length or not: it goes nowhere else. */
    static boolean isLiveSignature(@Nullable final byte[] data, final long length)
    {
        return length <= Integer.MAX_VALUE
               && NgcHistSigParser.isSignedPacket(data, (int) length, NGC_PKT_LIVE_SIGNATURE);
    }

    /** The packet as a reader takes it, or null to drop it without a word: it has no variable part. */
    @Nullable
    static Signed read(@Nullable final byte[] data, final int length)
    {
        if (length != LENGTH || !NgcHistSigParser.isSignedPacket(data, length, NGC_PKT_LIVE_SIGNATURE))
        {
            return null;
        }
        final int idAt = NgcHistSigParser.HEADER_SIZE;
        final int tsAt = idAt + NgcHistSig.MSG_ID_SIZE;
        final int sigAt = tsAt + 8;
        final long id = ByteBuffer.wrap(data, idAt, 4).getInt() & 0xFFFFFFFFL;
        return new Signed(String.format(Locale.ROOT, "%08x", id), Arrays.copyOfRange(data, idAt, tsAt),
                          ByteBuffer.wrap(data, tsAt, 8).getLong(), Arrays.copyOfRange(data, sigAt, LENGTH));
    }

    // =============================================================================================
    // Ours (rule 1)
    // =============================================================================================

    /**
     * A text of ours to the group that toxcore took now with its message id, its row dated rowMs: its signature right
     * after it. Each part of a text that goes in parts calls this with its own id, time and words; a part toxcore did
     * not take (an id of 0 or less) sends none.
     */
    static void afterText(@Nullable final String groupId, final long messageId, final long rowMs,
                          @Nullable final String words)
    {
        if (messageId <= 0L || messageId > 0xFFFFFFFFL)
        {
            return;
        }
        send(groupId, ByteBuffer.allocate(4).putInt((int) messageId).array(), rowMs / 1000L, words);
    }

    /** A text of ours to the group whose edit went now: the signature of its new words, its id and time unchanged. */
    static void afterEdit(@Nullable final GroupMessage ours)
    {
        if (ours == null || ours.direction != 1 || ours.private_message != 0 || ours.message_id_tox == null
            || HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(ours.message_id_tox))
        {
            return;
        }
        final byte[] msgId = NgcHskStore.fromHex(ours.message_id_tox);
        if (msgId == null || msgId.length != NgcHistSig.MSG_ID_SIZE)
        {
            return;
        }
        send(ours.group_identifier, msgId, ours.sent_timestamp / 1000L, ours.text);
    }

    private static void send(@Nullable final String groupId, final byte[] msgId, final long ts,
                             @Nullable final String words)
    {
        try
        {
            if (groupId == null || words == null)
            {
                return;
            }
            final Keys k;
            final Sender s;
            synchronized (LOCK)
            {
                k = keys;
                s = sender;
            }
            final byte[] preimage = NgcHistSig.histSyncPreimage(NgcHskStore.fromHex(groupId),
                                                                NgcHskStore.fromHex(k.ours(groupId)), msgId, ts,
                                                                words.getBytes(StandardCharsets.UTF_8));
            if (preimage == null)
            {
                return;
            }
            final byte[] p = packet(msgId, ts, k.sign(groupId, preimage));
            if (p != null)
            {
                s.toGroup(groupId, p);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "send:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // Theirs (rule 2)
    // =============================================================================================

    /** The packet callback of a group: a live signature from a member. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        try
        {
            if (length != LENGTH)
            {
                return;
            }
            final Signed signed = read(data, LENGTH);
            if (signed == null)
            {
                return;
            }
            take(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),
                 HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId), signed,
                 System.currentTimeMillis());
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /**
     * A signature from fromKey, the member toxcore names: kept with each of its texts of that id whose words it
     * verifies over, when this device knows the member's history-signing key; it waits for its text when none is
     * stored yet (60 s, at most 64 a group). Otherwise nothing is kept, and nothing is said.
     */
    static void take(@Nullable final String groupId, @Nullable final String fromKey, @Nullable final Signed signed,
                     final long nowMs)
    {
        if (groupId == null || groupId.isEmpty() || fromKey == null || fromKey.isEmpty() || signed == null)
        {
            return;
        }
        final Rows r;
        final Keys k;
        synchronized (LOCK)
        {
            forget(nowMs);
            r = rows;
            k = keys;
        }
        final byte[] hsk = k.theirs(groupId, fromKey);
        if (hsk == null)
        {
            return;
        }
        final List<GroupMessage> found = r.theirTexts(groupId, fromKey, signed.messageIdHex);
        if (found == null || found.isEmpty())
        {
            hold(groupId, fromKey, signed, nowMs);
            return;
        }
        for (final GroupMessage row : found)
        {
            if (verifies(k, hsk, groupId, fromKey, signed, row.text))
            {
                r.keep(row, signed.ts, NgcHskStore.toHex(signed.sig));
            }
        }
    }

    /**
     * A member's text about to be stored: a signature that came before it and verifies over its words goes into the
     * database with it. Called for every row stored; the others pass, and a signature over other words waits on.
     */
    static void beforeInsert(@Nullable final GroupMessage m, final long nowMs)
    {
        if (m == null || m.direction != 0 || m.private_message != 0 || m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value
            || m.text == null || m.group_identifier == null || m.tox_group_peer_pubkey == null
            || m.message_id_tox == null || m.message_id_tox.length() != 2 * NgcHistSig.MSG_ID_SIZE)
        {
            return;
        }
        final String group = m.group_identifier.toLowerCase(Locale.ROOT);
        final List<Held> candidates = new ArrayList<>();
        final Keys k;
        synchronized (LOCK)
        {
            forget(nowMs);
            k = keys;
            final ArrayDeque<Held> waiting = HELD.get(group);
            if (waiting == null)
            {
                return;
            }
            for (final Held h : waiting)
            {
                if (h.author.equalsIgnoreCase(m.tox_group_peer_pubkey)
                    && h.signed.messageIdHex.equalsIgnoreCase(m.message_id_tox))
                {
                    candidates.add(h);
                }
            }
        }
        if (candidates.isEmpty())
        {
            return;
        }
        final byte[] hsk = k.theirs(m.group_identifier, m.tox_group_peer_pubkey);
        if (hsk == null)
        {
            return;
        }
        for (final Held h : candidates)
        {
            if (verifies(k, hsk, m.group_identifier, h.author, h.signed, m.text))
            {
                m.author_sig_ts = h.signed.ts;
                m.author_sig = NgcHskStore.toHex(h.signed.sig);
                synchronized (LOCK)
                {
                    final ArrayDeque<Held> waiting = HELD.get(group);
                    if (waiting != null)
                    {
                        waiting.remove(h);
                        if (waiting.isEmpty())
                        {
                            HELD.remove(group);
                        }
                    }
                }
                return;
            }
        }
    }

    /** How many signatures wait for their texts, in every group. */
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

    private static boolean verifies(final Keys k, final byte[] hsk, final String groupId, final String author,
                                    final Signed signed, @Nullable final String words)
    {
        if (words == null)
        {
            return false;
        }
        final byte[] preimage = NgcHistSig.histSyncPreimage(NgcHskStore.fromHex(groupId), NgcHskStore.fromHex(author),
                                                            signed.msgId, signed.ts,
                                                            words.getBytes(StandardCharsets.UTF_8));
        return preimage != null && k.verifies(preimage, signed.sig, hsk);
    }

    private static void hold(final String groupId, final String fromKey, final Signed signed, final long nowMs)
    {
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
            waiting.addLast(new Held(fromKey.toUpperCase(Locale.ROOT), signed, nowMs));
        }
    }

    /** Signatures whose text did not come within 60 s are gone, and so is a group with none left. Under LOCK. */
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
}
