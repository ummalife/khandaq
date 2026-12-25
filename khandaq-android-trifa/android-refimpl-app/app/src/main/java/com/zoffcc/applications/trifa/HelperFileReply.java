package com.zoffcc.applications.trifa;

import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (owner, 28.11): a file sent as a reply keeps the reply. The reply of a text is in its text (the [KQ|...]
 * header, MessageReplyHelper); a file has no text that travels, so its reply goes in a packet of its own right after
 * the file, and stays on the file's row (Message.reply_header, GroupMessage.reply_header):
 *
 *   1:1 friend lossless packet 191:
 *     [0]=0xBF  [1..2]='K','Q'  [3]=version(1)  [4]=anchor(2, a file)  [5..36]=the Tox file id (32 bytes)
 *     [37..40]=the file's time, unix seconds u32 BE (informs only)  [41..]=the reply header, UTF-8 (1..1300 bytes)
 *
 *   NGC custom packet 0x45, lossless, to the group or privately to one member:
 *     [0..5]=0x667788113435  [6]=version(1)  [7]=0x45  [8]=anchor(2)  [9..40]=the file id, the msg_id of its
 *     0x11 or 0x12  [41..44]=time u32 BE  [45..]=the reply header, UTF-8 (1..1300 bytes)
 *
 * The header is exactly what a text reply carries, with an empty body: MessageReplyHelper.encode(meta, ""). Ours is
 * sent after each offer of the file (1:1), and after its first packet and every BEGIN of it, to the member the BEGIN
 * went to (group). A receiver takes it only for a file of that sender that has no reply yet; one that comes before
 * the file's row waits for it up to WAIT_MS, at most WAIT_MAX of them. Clients without this drop both ids unread.
 */
final class HelperFileReply
{
    private static final String TAG = "trifa.FileReply";

    /** 1:1 friend lossless packet id; 184-190 are taken (HelperGroup, ConnectionHealthMonitor, edits, ...). */
    static final int PKT_FILE_REPLY = 191;
    /** NGC custom packet id inside the standard NGC header; 0x41-0x44 are edits, deletes, reactions, leaves. */
    static final byte NGC_PKT_FILE_REPLY = 0x45;
    private static final byte MAGIC_1 = 'K';
    private static final byte MAGIC_2 = 'Q';
    private static final byte VERSION = 1;
    /** What the reply is anchored on: a file. */
    static final byte ANCHOR_FILE = 2;
    private static final int FILE_ID_BYTES = 32;
    /** The longest header: the limit of a correction, under both transports' ceilings. */
    static final int MAX_HEADER_BYTES = 1300;
    static final int FRIEND_HEADER_LEN = 1 + 2 + 1 + 1 + FILE_ID_BYTES + 4; // 41
    static final int NGC_HEADER_LEN = 6 + 1 + 1 + 1 + FILE_ID_BYTES + 4; // 45
    private static final byte[] NGC_MAGIC = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35};
    /** How every header ends: MessageReplyHelper.encode(meta, "") writes its footer and a line break. */
    private static final String HEADER_END = MessageReplyHelper.FOOTER + "\n";

    /** How long a reply waits for its file's row, and how many wait at most. */
    static final long WAIT_MS = 2L * 60L * 1000L;
    static final int WAIT_MAX = 64;
    static final WaitingReplies WAITING = new WaitingReplies(WAIT_MAX, WAIT_MS);

    private HelperFileReply()
    {
    }

    // =============================================================================================
    // the header and the packets
    // =============================================================================================

    /**
     * The reply a header holds: a reply header with nothing after it; null for anything else. It ends with its footer
     * and the line break after it, exactly: MessageReplyHelper.parse also reads a reply whose footer is missing, and the
     * desktop does not, so a header without it would be a reply here and not there.
     */
    @Nullable
    static MessageReplyHelper.ReplyMeta replyOf(@Nullable final String header)
    {
        if ((header == null) || header.isEmpty()
            || (header.getBytes(StandardCharsets.UTF_8).length > MAX_HEADER_BYTES)
            || !header.endsWith(HEADER_END))
        {
            return null;
        }
        final MessageReplyHelper.ParsedMessage parsed = MessageReplyHelper.parse(header);
        if ((parsed.reply == null) || parsed.reply.legacyQuote
            || ((parsed.bodyText != null) && !parsed.bodyText.isEmpty()))
        {
            return null;
        }
        return parsed.reply;
    }

    @Nullable
    static byte[] buildFriendPacket(@Nullable final byte[] fileId, final long timeSec, @Nullable final String header)
    {
        final byte[] text = headerBytes(fileId, header);
        if (text == null)
        {
            return null;
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream(FRIEND_HEADER_LEN + text.length);
        out.write(PKT_FILE_REPLY);
        out.write(MAGIC_1);
        out.write(MAGIC_2);
        out.write(VERSION);
        out.write(ANCHOR_FILE);
        out.write(fileId, 0, FILE_ID_BYTES);
        writeU32BE(out, timeSec);
        out.write(text, 0, text.length);
        return out.toByteArray();
    }

    @Nullable
    static byte[] buildGroupPacket(@Nullable final byte[] fileId, final long timeSec, @Nullable final String header)
    {
        final byte[] text = headerBytes(fileId, header);
        if (text == null)
        {
            return null;
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream(NGC_HEADER_LEN + text.length);
        out.write(NGC_MAGIC, 0, NGC_MAGIC.length);
        out.write(VERSION);
        out.write(NGC_PKT_FILE_REPLY);
        out.write(ANCHOR_FILE);
        out.write(fileId, 0, FILE_ID_BYTES);
        writeU32BE(out, timeSec);
        out.write(text, 0, text.length);
        return out.toByteArray();
    }

    /** What a packet says once it reads as one. */
    static final class Packet
    {
        final byte[] fileId;
        final long timeSec;
        final String header;

        Packet(final byte[] fileId, final long timeSec, final String header)
        {
            this.fileId = fileId;
            this.timeSec = timeSec;
            this.header = header;
        }
    }

    /** Packet 191, read; null for any other version, anchor or length, or a header that is no reply. */
    @Nullable
    static Packet readFriendPacket(@Nullable final byte[] data, final int length)
    {
        if ((data == null) || (length > data.length) || (length < (FRIEND_HEADER_LEN + 1))
            || (length > (FRIEND_HEADER_LEN + MAX_HEADER_BYTES)))
        {
            return null;
        }
        if (((data[0] & 0xff) != PKT_FILE_REPLY) || (data[1] != MAGIC_1) || (data[2] != MAGIC_2)
            || (data[3] != VERSION) || (data[4] != ANCHOR_FILE))
        {
            return null;
        }
        return read(data, 5, FRIEND_HEADER_LEN, length);
    }

    /** Packet 0x45, read; null for any other version, anchor or length, or a header that is no reply. */
    @Nullable
    static Packet readGroupPacket(@Nullable final byte[] data, final int length)
    {
        if ((data == null) || (length > data.length) || (length < (NGC_HEADER_LEN + 1))
            || (length > (NGC_HEADER_LEN + MAX_HEADER_BYTES)))
        {
            return null;
        }
        for (int i = 0; i < NGC_MAGIC.length; i++)
        {
            if (data[i] != NGC_MAGIC[i])
            {
                return null;
            }
        }
        if ((data[6] != VERSION) || (data[7] != NGC_PKT_FILE_REPLY) || (data[8] != ANCHOR_FILE))
        {
            return null;
        }
        return read(data, 9, NGC_HEADER_LEN, length);
    }

    @Nullable
    private static Packet read(final byte[] data, final int idAt, final int headerAt, final int length)
    {
        final String header = new String(data, headerAt, length - headerAt, StandardCharsets.UTF_8);
        if (replyOf(header) == null)
        {
            return null;
        }
        final byte[] fileId = new byte[FILE_ID_BYTES];
        System.arraycopy(data, idAt, fileId, 0, FILE_ID_BYTES);
        return new Packet(fileId, readU32BE(data, idAt + FILE_ID_BYTES), header);
    }

    @Nullable
    private static byte[] headerBytes(@Nullable final byte[] fileId, @Nullable final String header)
    {
        if ((fileId == null) || (fileId.length != FILE_ID_BYTES) || (replyOf(header) == null))
        {
            return null;
        }
        return header.getBytes(StandardCharsets.UTF_8);
    }

    // =============================================================================================
    // replies that came before their file
    // =============================================================================================

    /** Replies that came before the row of their file: each waits ttlMs at most, the oldest goes past max. */
    static final class WaitingReplies
    {
        private final int max;
        private final long ttlMs;
        private final LinkedHashMap<String, Waiting> waiting = new LinkedHashMap<>();

        private static final class Waiting
        {
            final String header;
            final long sinceMs;

            Waiting(final String header, final long sinceMs)
            {
                this.header = header;
                this.sinceMs = sinceMs;
            }
        }

        WaitingReplies(final int max, final long ttlMs)
        {
            this.max = max;
            this.ttlMs = ttlMs;
        }

        synchronized void put(final String key, final String header, final long nowMs)
        {
            dropExpired(nowMs);
            // The same file's reply again (it was offered again) waits anew, as the newest.
            waiting.remove(key);
            final Iterator<String> oldest = waiting.keySet().iterator();
            while ((waiting.size() >= max) && oldest.hasNext())
            {
                oldest.next();
                oldest.remove();
            }
            waiting.put(key, new Waiting(header, nowMs));
        }

        /** The reply waiting under the key, taken; null when none waits or it waited too long. */
        @Nullable
        synchronized String take(final String key, final long nowMs)
        {
            final Waiting w = waiting.remove(key);
            return ((w == null) || expired(w, nowMs)) ? null : w.header;
        }

        synchronized int size(final long nowMs)
        {
            dropExpired(nowMs);
            return waiting.size();
        }

        private void dropExpired(final long nowMs)
        {
            final Iterator<Map.Entry<String, Waiting>> it = waiting.entrySet().iterator();
            while (it.hasNext())
            {
                if (expired(it.next().getValue(), nowMs))
                {
                    it.remove();
                }
            }
        }

        private boolean expired(final Waiting w, final long nowMs)
        {
            return (nowMs - w.sinceMs) > ttlMs;
        }
    }

    static String directKey(final String friendPubkey, final String fileIdHex)
    {
        return "d|" + friendPubkey.toUpperCase(Locale.ROOT) + "|" + fileIdHex.toUpperCase(Locale.ROOT);
    }

    static String groupKey(final String groupId, final String senderPubkey, final String fileIdHex)
    {
        return "g|" + groupId.toLowerCase(Locale.ROOT) + "|" + senderPubkey.toUpperCase(Locale.ROOT) + "|"
               + fileIdHex.toUpperCase(Locale.ROOT);
    }

    /** A clock that only goes forward, for the waits. */
    static long nowMs()
    {
        return System.nanoTime() / 1_000_000L;
    }

    // =============================================================================================
    // our file: the reply the bar holds goes with it
    // =============================================================================================

    /**
     * The reply a send took from the bar as it started, for the first of its files that writes its row; the files
     * after it go plain. A file's row can be written long after Send (a group file, once its copy is made) or after
     * the caption was composed: a reply taken from the bar only then went to whatever was sent in between, or to
     * nothing once the chat was left (review of PR #279).
     */
    static final class SendReply
    {
        private final AtomicReference<String> header;
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4 and rule 53): the topic that every file of the send goes
         * into, its id carrying it (ForumTopicRules.fileIdIn); null for General and for a send to a person.
         */
        @Nullable
        final String topic;

        SendReply(@Nullable final String header)
        {
            this(header, null);
        }

        SendReply(@Nullable final String header, @Nullable final String topic)
        {
            this.header = new AtomicReference<>(header);
            this.topic = topic;
        }

        /** The header for the row being written: the first time only, null after and for a send with no reply. */
        @Nullable
        String take()
        {
            return header.getAndSet(null);
        }
    }

    /** The sends of files to a person that took the bar's reply as they started, by key (startDirectSend). */
    private static final Map<String, SendReply> DIRECT_SENDS = new ConcurrentHashMap<>();

    /**
     * A send of files to this person starts (MediaSendPreviewHelper.sendConfirmedMedia), with its caption: the bar's
     * reply is taken now, for the first of its files that writes its row, whenever that is (takeForDirectFile), and
     * the caption composed after it goes plain. Null when the bar holds no reply for this person; endDirectSend once
     * the rows of the send are written.
     */
    @Nullable
    static SendReply startDirectSend(@Nullable final String friendPubkey)
    {
        return (friendPubkey == null) ? null : startDirectSend(friendPubkey, takeBarForDirectFile(friendPubkey));
    }

    /** As above, with the header the bar gave up. */
    @Nullable
    static SendReply startDirectSend(@Nullable final String friendPubkey, @Nullable final String header)
    {
        if ((friendPubkey == null) || (header == null))
        {
            return null;
        }
        final SendReply reply = new SendReply(header);
        DIRECT_SENDS.put(friendPubkey.toUpperCase(Locale.ROOT), reply);
        return reply;
    }

    /** The send is over: a reply none of its files took goes, so no later file takes it. */
    static void endDirectSend(@Nullable final String friendPubkey, @Nullable final SendReply reply)
    {
        if ((friendPubkey != null) && (reply != null))
        {
            DIRECT_SENDS.remove(friendPubkey.toUpperCase(Locale.ROOT), reply);
        }
    }

    /**
     * The reply for the row of a file of ours to this person: the one a send took as it started (startDirectSend),
     * else the reply bar's, when their conversation is the one on screen, whose bar it is. The bar gives it up: the
     * first file of a send takes it, the files after it and a caption do not.
     */
    @Nullable
    static String takeForDirectFile(@Nullable final String friendPubkey)
    {
        final String started = takeStartedDirectSend(friendPubkey);
        return (started != null) ? started : takeBarForDirectFile(friendPubkey);
    }

    /** The reply a send to this person took as it started, when none of its files took it yet: taken now. */
    @Nullable
    static String takeStartedDirectSend(@Nullable final String friendPubkey)
    {
        if (friendPubkey == null)
        {
            return null;
        }
        final String key = friendPubkey.toUpperCase(Locale.ROOT);
        final SendReply started = DIRECT_SENDS.get(key);
        if (started == null)
        {
            return null;
        }
        DIRECT_SENDS.remove(key, started);
        return started.take();
    }

    @Nullable
    private static String takeBarForDirectFile(@Nullable final String friendPubkey)
    {
        final MessageListActivity chat = MainActivity.message_list_activity;
        if ((friendPubkey == null) || (chat == null) || !friendPubkey.equalsIgnoreCase(chat.get_friend_pubkey()))
        {
            return null;
        }
        return ChatReplyPreviewController.takeReplyForFile();
    }

    /**
     * The reply bar's reply for a send of files to the group on screen, whose bar it is, taken as the send is
     * confirmed: the send hands it to the first of its files that writes its row (SendReply).
     */
    @Nullable
    static String takeForGroupFile(@Nullable final String groupId)
    {
        return (chatShowing(groupId) == null) ? null : ChatReplyPreviewController.takeReplyForFile();
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4 and rule 53): the topic that a send to the group on screen
     * goes into, as it is confirmed: that of the message the bar's reply answers, else that of the place on screen
     * (ForumTopicPlace.sendsInto); null for General, and for a group that is not on screen.
     */
    @Nullable
    static String topicForGroupSend(@Nullable final String groupId)
    {
        final GroupMessageListActivity chat = chatShowing(groupId);
        if (chat == null)
        {
            return null;
        }
        return chat.get_current_place().sendsInto(ChatReplyPreviewController.peekPending());
    }

    /**
     * A send of files to the group on screen, as it is confirmed: the topic it goes into (topicForGroupSend), read
     * before the bar gives its reply up, and that reply for the first of its files that writes its row.
     */
    static SendReply forGroupFile(@Nullable final String groupId)
    {
        final String topic = topicForGroupSend(groupId);
        return new SendReply(takeForGroupFile(groupId), topic);
    }

    /** The screen of the group when it shows {@code groupId} now; null for none. */
    @Nullable
    private static GroupMessageListActivity chatShowing(@Nullable final String groupId)
    {
        final GroupMessageListActivity chat = MainActivity.group_message_list_activity;
        if (!GroupMessageListActivity.is_valid_group_id(groupId) || (chat == null)
            || !groupId.equalsIgnoreCase(chat.get_current_group_id()))
        {
            return null;
        }
        return chat;
    }

    /** Right after tox_file_send offered our file to the friend: its reply goes after it, each time it is offered. */
    static void sendForOfferedFile(final long friendNumber, @Nullable final Message m, @Nullable final String fileIdHex)
    {
        try
        {
            if ((m == null) || (m.direction != 1) || (replyOf(m.reply_header) == null))
            {
                return;
            }
            final byte[] pkt = buildFriendPacket(FileResume.fileIdBytes(fileIdHex), m.sent_timestamp / 1000L,
                                                 m.reply_header);
            if (pkt == null)
            {
                return;
            }
            final int res = MainActivity.tox_friend_send_lossless_packet(friendNumber, pkt, pkt.length);
            if (!HelperFriend.is_friend_lossless_packet_send_ok(res))
            {
                Log.i(TAG, "friend:not sent res=" + res + " mid=" + m.id);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "friend:send:EE:" + e.getMessage());
        }
    }

    /** Right after our file's live packet (0x11) went to the group: its reply goes to the group too. */
    static void sendToGroup(final long groupNumber, @Nullable final GroupMessage g)
    {
        try
        {
            final byte[] pkt = groupPacketOf(g);
            if (pkt == null)
            {
                return;
            }
            final int res = MainActivity.tox_group_send_custom_packet(groupNumber, 1, pkt, pkt.length);
            if (!HelperGroup.is_ngc_custom_packet_send_ok(res))
            {
                Log.i(TAG, "group:not sent res=" + res);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "group:send:EE:" + e.getMessage());
        }
    }

    /** Right after a BEGIN of our file went privately to a member: its reply goes to that member. */
    static void sendToMember(final long groupNumber, final long peerId, @Nullable final GroupMessage g)
    {
        try
        {
            final byte[] pkt = groupPacketOf(g);
            if (pkt == null)
            {
                return;
            }
            final int res = MainActivity.tox_group_send_custom_private_packet(groupNumber, peerId, 1, pkt,
                                                                              pkt.length);
            if (!HelperGroup.is_ngc_custom_packet_send_ok(res))
            {
                Log.i(TAG, "group:not sent to peer=" + peerId + " res=" + res);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "group:send:EE:" + e.getMessage());
        }
    }

    /** The packet of our group file's reply; null for a file of another member or one that replies to nothing. */
    @Nullable
    private static byte[] groupPacketOf(@Nullable final GroupMessage g)
    {
        if ((g == null) || (g.direction != 1) || (replyOf(g.reply_header) == null))
        {
            return null;
        }
        return buildGroupPacket(FileResume.fileIdBytes(g.msg_id_hash), g.sent_timestamp / 1000L, g.reply_header);
    }

    // =============================================================================================
    // their file: the reply that came with it
    // =============================================================================================

    /** Packet 191 from a friend: the reply of a file of theirs. */
    static void handleIncomingFriendPacket(final long friendNumber, final byte[] data, final int length)
    {
        try
        {
            final Packet p = readFriendPacket(data, length);
            final String friend = (p == null) ? null : HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
            final String fileId = (p == null) ? null
                                              : FileResume.reusableFileId(HelperGeneric.bytesToHex(p.fileId, 0,
                                                                                                    FILE_ID_BYTES));
            if ((friend == null) || (fileId == null))
            {
                return;
            }
            final String key = directKey(friend, fileId);
            // Kept first, then looked for: a row written meanwhile takes it on its way in (consumeWaitingDirect).
            WAITING.put(key, p.header, nowMs());
            Message theirs = null;
            for (final String variant : new String[]{fileId, fileId.toLowerCase(Locale.ROOT)})
            {
                final List<Message> rows = orma.selectFromMessage().tox_friendpubkeyEq(friend)
                        .ft_id_anchor_hexEq(variant).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).orderByIdDesc()
                        .toList();
                if (rows == null)
                {
                    continue;
                }
                for (final Message row : rows)
                {
                    if (row.direction == 1)
                    {
                        // The id of a file of ours: not theirs to answer with.
                        WAITING.take(key, nowMs());
                        return;
                    }
                    if (theirs == null)
                    {
                        theirs = row;
                    }
                }
            }
            if (theirs == null)
            {
                return; // waits for the row
            }
            WAITING.take(key, nowMs());
            if (isEmpty(theirs.reply_header))
            {
                orma.updateMessage().idEq(theirs.id).reply_header(p.header).execute();
                Log.i(TAG, "friend:reply of file mid=" + theirs.id);
                HelperMessage.update_single_message_from_messge_id(theirs.id, true);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "friend:EE:" + e.getMessage());
        }
    }

    /** Before a row of a file of theirs is written: the reply that came before it. */
    static void consumeWaitingDirect(@Nullable final Message m)
    {
        try
        {
            if ((m == null) || (m.direction != 0) || (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
                || (m.tox_friendpubkey == null) || !isEmpty(m.reply_header))
            {
                return;
            }
            final String fileId = FileResume.reusableFileId(m.ft_id_anchor_hex);
            if (fileId == null)
            {
                return;
            }
            final String header = WAITING.take(directKey(m.tox_friendpubkey, fileId), nowMs());
            if (header != null)
            {
                m.reply_header = header;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "friend:consume:EE:" + e.getMessage());
        }
    }

    /** Packet 0x45 from a member, to the group or to us alone: the reply of a file of theirs. */
    static void handleIncomingGroupPacket(final long groupNumber, final long peerId, final byte[] data,
                                          final int length)
    {
        try
        {
            final Packet p = readGroupPacket(data, length);
            if (p == null)
            {
                return;
            }
            final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
            final String sender = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
            final String fileId = FileResume.reusableFileId(HelperGeneric.bytesToHex(p.fileId, 0, FILE_ID_BYTES));
            if ((groupId == null) || (sender == null) || (fileId == null))
            {
                return;
            }
            final String key = groupKey(groupId, sender, fileId);
            WAITING.put(key, p.header, nowMs());
            GroupMessage theirs = null;
            for (final String variant : new String[]{fileId, fileId.toLowerCase(Locale.ROOT)})
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage()
                        .group_identifierEq(groupId.toLowerCase(Locale.ROOT)).msg_id_hashEq(variant).toList();
                if (rows == null)
                {
                    continue;
                }
                for (final GroupMessage row : rows)
                {
                    if (row.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
                    {
                        continue;
                    }
                    if (row.direction == 1)
                    {
                        WAITING.take(key, nowMs());
                        return;
                    }
                    // The member whose key its BEGIN or its live packet came with, and nobody else.
                    if ((theirs == null) && sender.equalsIgnoreCase(row.tox_group_peer_pubkey))
                    {
                        theirs = row;
                    }
                }
            }
            if (theirs == null)
            {
                return; // waits for the row
            }
            WAITING.take(key, nowMs());
            if (isEmpty(theirs.reply_header))
            {
                orma.updateGroupMessage().idEq(theirs.id).reply_header(p.header).execute();
                theirs.reply_header = p.header;
                Log.i(TAG, "group:reply of file id=" + theirs.id);
                redrawGroupRow(theirs);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "group:EE:" + e.getMessage());
        }
    }

    /** Before a row of a member's file is written: the reply that came before it. */
    static void consumeWaitingGroup(@Nullable final GroupMessage m)
    {
        try
        {
            if ((m == null) || (m.direction != 0) || (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
                || (m.group_identifier == null) || (m.tox_group_peer_pubkey == null) || !isEmpty(m.reply_header))
            {
                return;
            }
            final String fileId = FileResume.reusableFileId(m.msg_id_hash);
            if (fileId == null)
            {
                return;
            }
            final String header = WAITING.take(groupKey(m.group_identifier, m.tox_group_peer_pubkey, fileId),
                                                nowMs());
            if (header != null)
            {
                m.reply_header = header;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "group:consume:EE:" + e.getMessage());
        }
    }

    /** The row drawn again from its fresh copy, so that the list binds it whole and draws the quote. */
    private static void redrawGroupRow(final GroupMessage fresh)
    {
        final GroupMessageListFragment list = MainActivity.group_message_list_fragment;
        if ((list != null) && (fresh.group_identifier != null)
            && fresh.group_identifier.equalsIgnoreCase(list.current_group_id))
        {
            list.modify_message(fresh);
        }
    }

    // =============================================================================================
    // helpers
    // =============================================================================================

    private static boolean isEmpty(@Nullable final String s)
    {
        return (s == null) || s.isEmpty();
    }

    private static void writeU32BE(final ByteArrayOutputStream out, final long v)
    {
        out.write((int) ((v >> 24) & 0xff));
        out.write((int) ((v >> 16) & 0xff));
        out.write((int) ((v >> 8) & 0xff));
        out.write((int) (v & 0xff));
    }

    private static long readU32BE(final byte[] data, final int off)
    {
        return ((long) (data[off] & 0xff) << 24)
               | ((long) (data[off + 1] & 0xff) << 16)
               | ((long) (data[off + 2] & 0xff) << 8)
               | ((long) (data[off + 3] & 0xff));
    }
}
