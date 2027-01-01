package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (#179): delete-for-both on top of Tox (which has no native delete). Rides the same
 * KQ custom-packet family as message edits (HelperMessageEdit); OLD clients silently drop
 * unknown packet ids, so this degrades to local-only deletion against them.
 *
 *   1:1 friend lossless packet (pkt id 187, "KQ" magic):
 *     [0]=0xBB  [1..2]='K','Q'  [3]=version(1)  [4..35]=msgv3 hash of the message (32 bytes)
 *     [36..39]=delete unix-seconds u32 BE          — fixed 40 bytes, no payload
 *
 *   NGC custom broadcast packet (standard NGC header, pkt id 0x42):
 *     [0..5]=0x667788113435  [6]=version(1)  [7]=0x42
 *     [8..11]=message_id of the message (as in message_id_tox hex)  [12..15]=delete ts u32 BE
 *
 * Rules mirror edits: only OWN TEXT messages propagate (files carry no shared msgv3 anchor);
 * the receiver authenticates by packet source and deletes only a message RECEIVED from that
 * sender (direction==0) — you can only retract what you sent me. A delete that arrives before
 * its original is stashed as a tombstone and applied on insert. Offline friends get the delete
 * on reconnect via a per-friend pending list in g_opts.
 *
 * In groups, what was deleted here is remembered for a week (GroupMessageTombstones), so that no receive
 * path stores it again, and our own deletes go again to members that join without them (tester 21.11).
 */
public class HelperMessageDelete
{
    private static final String TAG = "trifa.HelperMsgDel";

    // 1:1 friend lossless packet id (160..254; 186 = edits, 187 was free)
    static final int PKT_MSG_DELETE = 187;
    private static final byte MAGIC_1 = 'K';
    private static final byte MAGIC_2 = 'Q';
    private static final byte VERSION = 1;
    private static final int FRIEND_PKT_LEN = 1 + 2 + 1 + 32 + 4; // 40

    // NGC custom packet id inside the standard NGC header (0x41 = edits)
    static final byte NGC_PKT_MSG_DELETE = 0x42;
    private static final int NGC_PKT_LEN = 6 + 1 + 1 + 4 + 4; // 16

    /** g_opts key prefix: pending delete hashes for an offline friend (CSV of msgv3 hashes). */
    private static final String PENDING_KEY_PREFIX = "kqdel_f_";

    // tombstones: deletes that arrived before their original (sender_pubkey + ":" + hash)
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> pending_tombstones =
            new java.util.concurrent.ConcurrentHashMap<>();

    // =============================================================================================
    // 1:1
    // =============================================================================================

    static byte[] buildFriendDeletePacket(final String msgV3HashHex, final long delTsSec)
    {
        try
        {
            final byte[] hash = hexToBytes(msgV3HashHex);
            if (hash == null || hash.length != 32)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(FRIEND_PKT_LEN);
            out.write(PKT_MSG_DELETE);
            out.write(MAGIC_1);
            out.write(MAGIC_2);
            out.write(VERSION);
            out.write(hash, 0, 32);
            writeU32BE(out, delTsSec);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    // KHANDAQ (#193): file/media/voice 1:1 delete — 41 bytes: anchor_type 2 at [4], tox file_id at
    // [5..36], ts at [37..40]. (Text stays 40 bytes for back-compat.)
    static byte[] buildFriendDeleteFilePacket(final String fileIdHex, final long delTsSec)
    {
        try
        {
            final byte[] fid = hexToBytes(fileIdHex);
            if (fid == null || fid.length != 32)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(FRIEND_PKT_LEN + 1);
            out.write(PKT_MSG_DELETE);
            out.write(MAGIC_1);
            out.write(MAGIC_2);
            out.write(VERSION);
            out.write(2); // anchor_type 2 = tox file_id
            out.write(fid, 0, 32);
            writeU32BE(out, delTsSec);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * Propagate deletion of an OWN 1:1 message to the peer. Call BEFORE the local row is removed.
     * Text anchors on msg_idv3_hash; files/media/voice on the symmetric tox file_id (ft_id_anchor_hex).
     * Local deletion itself stays with the existing delete flow.
     */
    static void sendOwnFriendDelete(final Message m)
    {
        try
        {
            if (m == null || m.direction != 1 || m.tox_friendpubkey == null
                || FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
            {
                return;
            }

            final boolean isFile =
                    (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
            // KHANDAQ (task 57, LONG-TEXTS.md 4.3): a text that has not left goes by the id it waits under, which its
            // wakes carried, so that a row its preview put in the person's chat goes with it.
            final String anchorHex = isFile ? m.ft_id_anchor_hex
                                            : ((m.msg_idv3_hash != null) && (m.msg_idv3_hash.length() == 64))
                                              ? m.msg_idv3_hash : PushPreviewSender.waitingTextId(m);
            if (anchorHex == null || anchorHex.length() != 64)
            {
                return;
            }

            final long friend_number = HelperFriend.tox_friend_by_public_key__wrapper(m.tox_friendpubkey);
            final byte[] pkt = isFile
                    ? buildFriendDeleteFilePacket(anchorHex, System.currentTimeMillis() / 1000)
                    : buildFriendDeletePacket(anchorHex, System.currentTimeMillis() / 1000);
            if (pkt == null)
            {
                return;
            }

            int res = -1;
            if (friend_number >= 0)
            {
                res = MainActivity.tox_friend_send_lossless_packet(friend_number, pkt, pkt.length);
            }
            // KHANDAQ (#193): the JNI send returns 1 on success and a negative value on error
            // (friend offline / temporary failure). Only stash for the reconnect flush on failure —
            // the old `res != 0` check fired on EVERY successful send and double-queued the packet.
            if (!HelperFriend.is_friend_lossless_packet_send_ok(res))
            {
                // offline / temporary failure — queue for the reconnect flush (file entries tagged "F:")
                stashPendingDelete(m.tox_friendpubkey, isFile ? ("F:" + anchorHex) : anchorHex);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendOwnFriendDelete:EE:" + e.getMessage());
        }
    }

    /** Incoming 1:1 delete — called from the friend lossless packet dispatcher. */
    static void handleIncomingFriendDelete(final long friend_number, final byte[] data, final int length)
    {
        try
        {
            if (length < FRIEND_PKT_LEN || data[1] != MAGIC_1 || data[2] != MAGIC_2 || data[3] != VERSION)
            {
                return;
            }
            // TEXT = 40 bytes (hash at [4..35]); FILE = 41 bytes (data[4]=2, tox file_id at [5..36]).
            final boolean isFile = (length >= (FRIEND_PKT_LEN + 1) && data[4] == 2);
            final String anchorHex =
                    HelperGeneric.bytesToHex(data, isFile ? 5 : 4, 32).toUpperCase(Locale.ENGLISH);
            final String senderPubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
            // KHANDAQ (audit): the JNI hands back the literal "-1" when the lookup fails, and that is
            // also the pubkey system-message rows carry — it means "no identity", never an author.
            if (!isRealPeerPubkey(senderPubkey))
            {
                return;
            }

            Message m = null;
            synchronized (PushRows.LOCK)
            {
                // KHANDAQ (task 57, NOT-06): the text counts as taken, so that a preview of it that comes after this
                // delete, also one that comes before its message, puts nothing in the chat (PushRows).
                if (!isFile)
                {
                    PushRows.deleted(senderPubkey, anchorHex, System.currentTimeMillis());
                }
                try
                {
                    // direction==0 = anti-spoofing: only a message this friend SENT me can be retracted
                    final List<Message> list = (isFile
                            ? orma.selectFromMessage().ft_id_anchor_hexEq(anchorHex)
                            : orma.selectFromMessage().msg_idv3_hashEq(anchorHex)).
                            tox_friendpubkeyEq(senderPubkey).
                            directionEq(0).
                            orderByIdDesc().
                            toList();
                    if (list != null && !list.isEmpty())
                    {
                        m = list.get(0);
                    }
                }
                catch (Exception ignored)
                {
                }
            }

            if (m == null)
            {
                // original not here yet (offline flood race) — tombstone it
                if (pending_tombstones.size() > 200)
                {
                    pending_tombstones.clear();
                }
                pending_tombstones.put(senderPubkey + ":" + anchorHex, System.currentTimeMillis());
                return;
            }

            deleteLocalFriendMessage(m);
        }
        catch (Exception e)
        {
            Log.i(TAG, "handleIncomingFriendDelete:EE:" + e.getMessage());
        }
    }

    /** Called from insert_into_message_db for a fresh INCOMING message: drop it if tombstoned. */
    static boolean consume_pending_delete(final Message m)
    {
        if (m == null || m.direction != 0 || m.tox_friendpubkey == null)
        {
            return false;
        }
        // KHANDAQ (audit #27): a delete tombstone that arrived before its original keys on the anchor it
        // received — msg_idv3_hash for TEXT, ft_id_anchor_hex for a FILE/media/voice. The old code only
        // matched the text hash (and early-returned when it was empty), so an offline-flushed FILE delete
        // that arrived before the file message was never consumed on insert -> the retracted media
        // resurfaced on the receiver. Match either anchor.
        if (m.msg_idv3_hash != null && !m.msg_idv3_hash.isEmpty()
            && pending_tombstones.remove(m.tox_friendpubkey + ":" + m.msg_idv3_hash) != null)
        {
            return true;
        }
        if (m.ft_id_anchor_hex != null && !m.ft_id_anchor_hex.isEmpty()
            && pending_tombstones.remove(m.tox_friendpubkey + ":" + m.ft_id_anchor_hex) != null)
        {
            return true;
        }
        return false;
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7): a message of a chat with a person at its auto-delete end goes
     * from this device as a delete for everyone goes here, with what it takes besides: a transfer of its file still
     * going is cancelled, its files go (MainActivity.delete_files_of_message, as Delete for me takes them), and the
     * chat's notification is withdrawn while the message was still unread, so that its words are shown nowhere. Its
     * pin goes with its row (MessagePins resolves pins against the rows there are). No packet goes: every device
     * deletes its own copy.
     */
    static void deleteFriendMessageHere(final Message m)
    {
        if (m == null || m.tox_friendpubkey == null)
        {
            return;
        }
        // KHANDAQ (task 31, section 7 rule 6): the choice, the player and the circle of it let it go first.
        AutoDeleteOpen.friendMessageGone(m);
        try
        {
            if (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value && m.filetransfer_id > 0)
            {
                if (m.direction == 0)
                {
                    HelperFiletransfer.cancel_incoming_filetransfer(m);
                }
                else
                {
                    HelperFiletransfer.cancel_outgoing_filetransfer(m);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteFriendMessageHere:cancel:EE:" + e.getMessage());
        }
        try
        {
            MainActivity.delete_files_of_message(m);
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteFriendMessageHere:files:EE:" + e.getMessage());
        }
        try
        {
            if (m.direction == 0 && m.is_new)
            {
                HelperMsgNotification.change_msg_notification(
                        TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_REMOVE.value, m.tox_friendpubkey,
                        null, null);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteFriendMessageHere:notification:EE:" + e.getMessage());
        }
        deleteLocalFriendMessage(m);
        try
        {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(AirPinnedMessageBar::refreshShown);
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): Delete for me on a member's file that still comes. It stops
     * coming here, as Cancel stops it: the members that send it are told so alone
     * (NgcGroupFileTransfer.tellSendersStopped), and its assembly, the chunks kept for it and its part go
     * (NgcGroupFileTransfer.dropIncoming). Its transfer went on until then, and its bytes were thrown away at its
     * end. A file here whole, and any other row, is left to the rest of the delete.
     */
    static void stopTheirFileHere(final GroupMessage gm)
    {
        if ((gm == null) || (gm.direction != 0)
            || (gm.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
            || (gm.group_identifier == null) || (gm.msg_id_hash == null))
        {
            return;
        }
        try
        {
            if (!HelperFiletransfer.isGroupMessageMediaReady(gm, null))
            {
                NgcGroupFileTransfer.tellSendersStopped(gm);
                NgcGroupFileTransfer.dropIncoming(gm.group_identifier, gm.msg_id_hash, gm.filename_fullpath);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "stopTheirFileHere:EE:" + e.getMessage());
        }
    }

    /**
     * What goes with a message of a group besides its row (task 31; GRP-33, docs/GROUP-MODERATION.md rule 30, Q16): a
     * file of ours still going stops for good, a member's file that still comes stops coming, its files go from this
     * device (a copy that the person saved out of the app stays), and the group's notification is withdrawn while it
     * was unread.
     */
    private static void dropFilesAndNotification(final GroupMessage gm)
    {
        try
        {
            // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the members that send a member's file that still comes
            // are told it stopped here, before it goes below.
            NgcGroupFileTransfer.tellSendersStopped(gm);
            if (gm.direction == 1 && gm.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
                && gm.msg_id_hash != null)
            {
                HelperGroup.cancel_ngc_file_send_by_user(gm.group_identifier, gm.msg_id_hash);
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7; the audit of MSG-34, 2h): a member's file that still
            // comes stops coming here, as Cancel stops it: its assembly, the chunks kept for it and its part go
            // (NgcGroupFileTransfer.dropIncoming). Nothing goes to the group: its senders alone were told above. A file
            // here whole is left to the deletion of the files below.
            else if (gm.direction == 0 && gm.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
                     && gm.msg_id_hash != null && !HelperFiletransfer.isGroupMessageMediaReady(gm, null))
            {
                NgcGroupFileTransfer.dropIncoming(gm.group_identifier, gm.msg_id_hash, gm.filename_fullpath);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "dropFilesAndNotification:cancel:EE:" + e.getMessage());
        }
        try
        {
            MainActivity.delete_files_of_group_message(gm);
        }
        catch (Exception e)
        {
            Log.i(TAG, "dropFilesAndNotification:files:EE:" + e.getMessage());
        }
        try
        {
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 61): the notification of the place it stood in.
            if (gm.direction == 0 && gm.is_new)
            {
                HelperMsgNotification.change_msg_notification(
                        TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_REMOVE.value,
                        ForumTopicPlace.chatIdOfRow(gm), null, null);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "dropFilesAndNotification:notification:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7): a message of a group whose auto-delete end came goes from this
     * device as a delete for everyone goes here: a file of ours still going stops for good, its files go
     * (MainActivity.delete_files_of_group_message, as Delete for me takes them), the group's notification is withdrawn
     * while it was unread, and it is kept deleted (GroupMessageTombstones, as Delete for me keeps it) so that a member
     * that serves the history without its end does not bring it back. A reply to it says it was deleted; its marks and
     * its pin go with its row. Nothing goes to the group: every device deletes its own copy. The members that send a
     * member's file that still comes are told alone that it stopped here (MED-16, dropFilesAndNotification).
     */
    static void deleteGroupMessageHere(final GroupMessage gm)
    {
        if (gm == null || gm.group_identifier == null)
        {
            return;
        }
        // KHANDAQ (task 31, section 7 rule 6): the choice, the player and the circle of it let it go first.
        AutoDeleteOpen.groupMessageGone(gm);
        dropFilesAndNotification(gm);
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 3): a part that went with its whole goes no second time, as
        // where the moderation read the messages of a member before the first of them went. The two lines above run
        // for it all the same: for a text not read yet, the notification of its chat is withdrawn once more.
        if (GroupWholeBook.wentWithItsWhole(gm))
        {
            return;
        }
        try
        {
            GROUP_TOMBSTONES.record(gm, GroupMessageTombstones.Origin.LOCAL, System.currentTimeMillis());
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteGroupMessageHere:tombstone:EE:" + e.getMessage());
        }
        HelperReply.rememberDeletedReplyTarget(gm);
        try
        {
            orma.deleteFromGroupMessage().idEq(gm.id).execute();
            ChatBadgeBook.groupMessageGone(gm.group_identifier, gm.id);
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteGroupMessageHere:EE:" + e.getMessage());
            return;
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): and the rows of the caption that came in the fields of
        // its BEGIN or record, before the list of chats is drawn again.
        GroupBeginCaption.deleteWith(gm);
        AirRepository.onGroupMessageDeleted(gm.group_identifier);
        try
        {
            if (MainActivity.group_message_list_activity != null
                && MainActivity.group_message_list_activity.get_current_group_id() != null
                && MainActivity.group_message_list_activity.get_current_group_id().equalsIgnoreCase(
                    gm.group_identifier)
                && MainActivity.group_message_list_fragment != null)
            {
                MainActivity.group_message_list_fragment.update_all_messages_async();
            }
        }
        catch (Exception ignored)
        {
        }
        try
        {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(AirPinnedMessageBar::refreshShown);
        }
        catch (Exception ignored)
        {
        }
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 3): a delete of any part of a whole, a moderator's or the end
        // of its timer, is the delete of the whole: each other part, a message of its own from now on, goes so too.
        for (final GroupMessage part : GroupWholeBook.takeApart(gm))
        {
            deleteGroupMessageHere(part);
        }
    }

    private static void deleteLocalFriendMessage(final Message m)
    {
        // KHANDAQ (inbox #10, 27.11): a reply to it says it was deleted, here as on the device it was deleted on.
        HelperReply.rememberDeletedReplyTarget(m);
        try
        {
            orma.deleteFromMessage().idEq(m.id).execute();
            ChatBadgeBook.friendMessageGone(m.tox_friendpubkey, m.id); // task 19 B: its marks go with it
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteLocalFriendMessage:EE:" + e.getMessage());
            return;
        }
        // KHANDAQ (inbox #61): the chat list row is drawn again from the messages left, its unread count with it.
        AirRepository.onFriendMessageDeleted(m.tox_friendpubkey);
        try
        {
            // tox callback thread — refresh the open chat via the async path only
            if (MainActivity.message_list_activity != null
                && MainActivity.message_list_activity.get_friend_pubkey() != null
                && MainActivity.message_list_activity.get_friend_pubkey().
                    equalsIgnoreCase(m.tox_friendpubkey)
                && MainActivity.message_list_fragment != null)
            {
                MainActivity.message_list_fragment.update_all_messages_async(false);
            }
        }
        catch (Exception ignored)
        {
        }
        try
        {
            HelperFriend.update_single_friend_in_friendlist_view(
                    HelperFriend.main_get_friend(m.tox_friendpubkey));
        }
        catch (Exception ignored)
        {
        }
    }

    // ---------------------------------- offline pending queue ----------------------------------

    private static void stashPendingDelete(final String friendPubkey, final String hashHex)
    {
        try
        {
            final String key = PENDING_KEY_PREFIX + friendPubkey.toUpperCase(Locale.ENGLISH);
            final String cur = HelperGeneric.get_g_opts(key);
            if (cur == null || cur.isEmpty())
            {
                HelperGeneric.set_g_opts(key, hashHex);
            }
            else if (!cur.contains(hashHex))
            {
                // cap the list — a delete flood should not grow g_opts unbounded
                final String joined = cur + "," + hashHex;
                HelperGeneric.set_g_opts(key, joined.length() > 65 * 100 ? hashHex : joined);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "stashPendingDelete:EE:" + e.getMessage());
        }
    }

    /** Deliver every pending delete for this friend — call when the friend comes online. */
    static void flushPendingDeletesForFriend(final long friend_number)
    {
        try
        {
            final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
            if (pubkey == null)
            {
                return;
            }
            final String key = PENDING_KEY_PREFIX + pubkey.toUpperCase(Locale.ENGLISH);
            final String cur = HelperGeneric.get_g_opts(key);
            if (cur == null || cur.isEmpty())
            {
                return;
            }
            final List<String> remaining = new ArrayList<>();
            for (final String hash : cur.split(","))
            {
                // plain 64-char = text; "F:"+64 = file/media/voice (tox file_id).
                final boolean isFile = hash.startsWith("F:");
                final String anchor = isFile ? hash.substring(2) : hash;
                if (anchor.length() != 64)
                {
                    continue;
                }
                final byte[] pkt = isFile
                        ? buildFriendDeleteFilePacket(anchor, System.currentTimeMillis() / 1000)
                        : buildFriendDeletePacket(anchor, System.currentTimeMillis() / 1000);
                if (pkt == null)
                {
                    continue;
                }
                // KHANDAQ: same rule as sendOwnFriendDelete (#193) — `!= 0` kept every sent delete queued
                if (!HelperFriend.is_friend_lossless_packet_send_ok(
                        MainActivity.tox_friend_send_lossless_packet(friend_number, pkt, pkt.length)))
                {
                    remaining.add(hash);
                }
            }
            if (remaining.isEmpty())
            {
                HelperGeneric.del_g_opts(key);
            }
            else
            {
                HelperGeneric.set_g_opts(key, String.join(",", remaining));
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "flushPendingDeletesForFriend:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // NGC groups
    // =============================================================================================

    static byte[] buildGroupDeletePacket(final String messageIdToxHex, final long delTsSec)
    {
        try
        {
            final byte[] msgId = hexToBytes(messageIdToxHex);
            if (msgId == null || msgId.length != 4)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(NGC_PKT_LEN);
            out.write(0x66);
            out.write(0x77);
            out.write(0x88);
            out.write(0x11);
            out.write(0x34);
            out.write(0x35);
            out.write(VERSION);
            out.write(NGC_PKT_MSG_DELETE);
            out.write(msgId, 0, 4);
            writeU32BE(out, delTsSec);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    // KHANDAQ (#193): file/media/voice group delete — 45 bytes: magic(6), v1, 0x42, anchor_type 0x02,
    // full 32-byte msg_id_hash at [9..40], ts at [41..44]. (Text stays 16 bytes.)
    static byte[] buildGroupDeleteFilePacket(final String msgIdHashHex, final long delTsSec)
    {
        try
        {
            final byte[] hash = hexToBytes(msgIdHashHex);
            if (hash == null || hash.length != 32)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(NGC_PKT_LEN + 1 + 28);
            out.write(0x66);
            out.write(0x77);
            out.write(0x88);
            out.write(0x11);
            out.write(0x34);
            out.write(0x35);
            out.write(VERSION);
            out.write(NGC_PKT_MSG_DELETE);
            out.write(2); // anchor_type 2 = msg_id_hash
            out.write(hash, 0, 32);
            writeU32BE(out, delTsSec);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * The delete for everyone (0x42) of an OWN group message, or null for one that has none: a member's, a text without
     * its id yet, a file without its transfer id, and a private message of the group. A private one went to one member
     * alone, and the id it may carry is ours for its auto-delete end (docs/AUTO-DELETE.md section 6, rule 2): a 0x42
     * goes to every member of the group, so a private message is deleted on this device alone, as on the desktop
     * (GroupChatForm::deleteFacts). Text anchors on message_id_tox; files/media/voice on the 32-byte msg_id_hash.
     */
    static byte[] ownGroupDeletePacket(final GroupMessage gm, final long delTsSec)
    {
        if (gm == null || gm.direction != 1 || gm.private_message != 0)
        {
            return null;
        }
        if (gm.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
        {
            if (gm.msg_id_hash == null || gm.msg_id_hash.length() != 64)
            {
                return null;
            }
            return buildGroupDeleteFilePacket(gm.msg_id_hash, delTsSec);
        }
        if (gm.message_id_tox == null || gm.message_id_tox.length() != 8
            || HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(gm.message_id_tox))
        {
            return null;
        }
        return buildGroupDeletePacket(gm.message_id_tox, delTsSec);
    }

    /** Broadcast deletion of an OWN group message (best effort, like group edits), by ownGroupDeletePacket: one
     * that has none (a private message among them) leaves no tombstone and nothing to send again at a join. */
    static void sendOwnGroupDelete(final GroupMessage gm)
    {
        try
        {
            final byte[] pkt = ownGroupDeletePacket(gm, System.currentTimeMillis() / 1000);
            if (pkt == null)
            {
                return;
            }
            // KHANDAQ (tester 21.11, 8256/8261): kept for a week, so that it stays deleted here and goes again to
            // the members that join without it (onGroupPeerJoined); the members connected now get it at once.
            GROUP_TOMBSTONES.record(gm, GroupMessageTombstones.Origin.OWN, System.currentTimeMillis());
            final long group_number =
                    HelperGroup.tox_group_by_groupid__wrapper(gm.group_identifier);
            if (group_number < 0)
            {
                return;
            }
            // Who is connected before it goes: a member that connects meanwhile is not taken to hold it.
            final List<String> online = onlineGroupPeerKeys(group_number);
            if (HelperGroup.is_ngc_custom_packet_send_ok(
                    MainActivity.tox_group_send_custom_packet(group_number, 1, pkt, pkt.length)))
            {
                GROUP_TOMBSTONES.noteOwnDeleteSent(gm, online, System.currentTimeMillis());
            }
            // A member that had just joined, or a send that failed, gets it again a moment later.
            scheduleGroupDeleteResend(gm.group_identifier, online);
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendOwnGroupDelete:EE:" + e.getMessage());
        }
    }

    /**
     * Whether a delete for everyone from {@code senderPubkey} takes {@code gm}, the row its anchor found: a member's
     * message of the group by that member, never a private message. A private message has no delete for everyone
     * (docs/AUTO-DELETE.md section 6, rule 2): a 0x42 that names one, from an Android build of 14.12.2026 before this
     * rule or from another client, is dropped and leaves no tombstone.
     */
    static boolean takesGroupDelete(final GroupMessage gm, final String senderPubkey)
    {
        return gm != null && gm.direction == 0 && gm.private_message == 0
               && isSamePeerPubkey(gm.tox_group_peer_pubkey, senderPubkey);
    }

    /** Incoming NGC delete — called from the group custom packet dispatcher AFTER the magic check. */
    static void handleIncomingGroupDelete(final long group_number, final long peer_id, final byte[] data,
                                          final int length)
    {
        try
        {
            if (length < NGC_PKT_LEN)
            {
                return;
            }
            // TEXT = 16 bytes (message_id_tox at [8..11]); FILE = 45 bytes (data[8]=2, 32-byte
            // msg_id_hash at [9..40]).
            final boolean isFile = (length >= (NGC_PKT_LEN + 1 + 28) && data[8] == 2);
            final String senderPubkey =
                    HelperGroup.tox_group_peer_get_public_key__wrapper(group_number, peer_id);
            final String groupIdentifier = HelperGroup.tox_group_by_groupnum__wrapper(group_number);
            // KHANDAQ (audit): "-1" is what the JNI returns when the peer lookup fails AND what
            // system-message rows store — an unresolvable requester may never match an author.
            if (!isRealPeerPubkey(senderPubkey) || groupIdentifier == null)
            {
                return;
            }

            GroupMessage gm = null;
            String anchor = null;
            try
            {
                if (isFile)
                {
                    // KHANDAQ (audit): msg_id_hash is globally unique but it rides in the CLEAR in every
                    // group file packet — it identifies the transfer, not its author. Matching on the hash
                    // alone let ANY member retract anybody's media. Bind to the sender pubkey the row froze
                    // at insert (live BEGIN, single-packet and history-sync all stamp it), exactly like the
                    // text branch binds via tox_group_peer_pubkeyEq.
                    final String hashHex = HelperGeneric.bytesToHex(data, 9, 32).toUpperCase(Locale.ENGLISH);
                    anchor = hashHex;
                    final List<GroupMessage> list = orma.selectFromGroupMessage().
                            group_identifierEq(groupIdentifier).
                            msg_id_hashEq(hashHex).
                            orderByIdDesc().
                            toList();
                    if (list != null)
                    {
                        // scan instead of take-first: a file refused because its sender did not match is
                        // filed as its OWN row under the same hash, so the newest row may be a stranger's
                        for (final GroupMessage candidate : list)
                        {
                            if (candidate != null && candidate.direction == 0
                                && isSamePeerPubkey(candidate.tox_group_peer_pubkey, senderPubkey))
                            {
                                gm = candidate;
                                break;
                            }
                        }
                    }
                }
                else
                {
                    final String messageIdHex =
                            HelperGeneric.bytesToHex(data, 8, 4).toLowerCase(Locale.ENGLISH);
                    if (HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageIdHex))
                    {
                        return;
                    }
                    anchor = messageIdHex;
                    final List<GroupMessage> list = orma.selectFromGroupMessage().
                            group_identifierWithIdEq(groupIdentifier).
                            tox_group_peer_pubkeyWithIdEq(senderPubkey.toUpperCase(Locale.ENGLISH)).
                            message_id_toxEq(messageIdHex).
                            orderByIdDesc().
                            toList();
                    if (list != null && !list.isEmpty())
                    {
                        gm = list.get(0);
                    }
                }
            }
            catch (Exception ignored)
            {
            }
            if (gm == null || gm.direction != 0)
            {
                // KHANDAQ (tester 21.11, 8256/8261): a delete of a message not here yet is kept, so that the message is
                // not stored when the history sync or its sender brings it later; bounded per author and group, and
                // it stops only the sender's own messages (the sender is the peer toxcore authenticated). Our own
                // echo is dropped as before.
                if (gm == null)
                {
                    GROUP_TOMBSTONES.recordUnseen(groupIdentifier,
                                                  isFile ? GroupMessageTombstones.Kind.FILE
                                                         : GroupMessageTombstones.Kind.TEXT,
                                                  senderPubkey, anchor, System.currentTimeMillis());
                }
                return;
            }
            // KHANDAQ (audit): single authorship gate for BOTH anchors — you can only retract what you
            // wrote. The text branch already filters in SQL; re-asserting here is free and keeps the two
            // branches from drifting apart again. And never a private message (takesGroupDelete): no tombstone either.
            if (!takesGroupDelete(gm, senderPubkey))
            {
                return;
            }

            // KHANDAQ (tester 21.11, 8256/8261): and it stays deleted when a member that missed the delete serves it.
            GROUP_TOMBSTONES.record(gm, GroupMessageTombstones.Origin.REMOTE, System.currentTimeMillis());
            // KHANDAQ (inbox #10, 27.11): and a reply to it says it was deleted.
            HelperReply.rememberDeletedReplyTarget(gm);
            // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 11): and the poster of a file goes.
            if (isFile)
            {
                GroupFileTails.forget(gm.group_identifier, gm.msg_id_hash);
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 30, Q16): and, as a deletion of the group's moderation
            // takes it, the copy of its file goes from the disk, a file that still comes stops coming, and its
            // notification is withdrawn.
            dropFilesAndNotification(gm);
            try
            {
                orma.deleteFromGroupMessage().idEq(gm.id).execute();
                ChatBadgeBook.groupMessageGone(gm.group_identifier, gm.id); // task 19 B: its marks go with it
            }
            catch (Exception e)
            {
                return;
            }
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): and the rows of the caption that came in the fields
            // of its BEGIN or record.
            GroupBeginCaption.deleteWith(gm);
            // KHANDAQ (inbox #61): and the chat list row is drawn again from the messages left. Nothing told the list
            // before: the row kept the deleted message's words and time until something else changed.
            AirRepository.onGroupMessageDeleted(groupIdentifier);
            try
            {
                // tox callback thread — refresh the open group chat via the async path only
                if (MainActivity.group_message_list_activity != null
                    && MainActivity.group_message_list_activity.get_current_group_id() != null
                    && MainActivity.group_message_list_activity.get_current_group_id().
                        equalsIgnoreCase(groupIdentifier)
                    && MainActivity.group_message_list_fragment != null)
                {
                    MainActivity.group_message_list_fragment.update_all_messages_async();
                }
            }
            catch (Exception ignored)
            {
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 3): a delete of any part of a whole is the delete of the
            // whole. Each other part, a message of its own from now on, goes as a delete of its author naming it goes.
            for (final GroupMessage part : GroupWholeBook.takeApart(gm))
            {
                final byte[] naming = buildGroupDeletePacket(part.message_id_tox, System.currentTimeMillis() / 1000L);
                if (naming != null)
                {
                    handleIncomingGroupDelete(group_number, peer_id, naming, naming.length);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "handleIncomingGroupDelete:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // NGC groups: what was deleted here (tester 21.11, 8256/8261, GroupMessageTombstones)
    // =============================================================================================

    /** The open profile's g_opts rows, where the tombstones of its chats are kept. */
    static final GroupMessageTombstones.Rows G_OPTS_ROWS = new GroupMessageTombstones.Rows()
    {
        @Override
        public boolean ready()
        {
            return orma != null;
        }

        @Override
        public String get(final String key)
        {
            return HelperGeneric.get_g_opts(key);
        }

        @Override
        public void put(final String key, final String value)
        {
            HelperGeneric.set_g_opts(key, value);
        }

        @Override
        public void remove(final String key)
        {
            HelperGeneric.del_g_opts(key);
        }
    };

    /**
     * The tombstones of the open profile's groups, in its g_opts rows. Not final only so that a unit test, which has
     * no database, can put a store of its own here.
     */
    static volatile GroupMessageTombstones.Store GROUP_TOMBSTONES = new GroupMessageTombstones.Store(G_OPTS_ROWS);

    /** Groups whose deletes of ours are due to go again: one pass per group at a time. */
    private static final java.util.Set<String> group_delete_resend_due =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ScheduledExecutorService group_delete_resend_exec =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                final Thread t = new Thread(r, "grp-delete-resend");
                t.setDaemon(true);
                return t;
            });

    /**
     * A member's message deleted here (the delete of a selection), while its row is still there. Ours is kept by
     * sendOwnGroupDelete, which deletes it for everyone, or by rememberOwnGroupMessageDeletedHere (Delete for me).
     */
    static void rememberDeletedGroupMessage(final GroupMessage gm)
    {
        if ((gm == null) || (gm.direction != 0))
        {
            return;
        }
        try
        {
            if (GROUP_TOMBSTONES.record(gm, GroupMessageTombstones.Origin.LOCAL, System.currentTimeMillis()))
            {
                Log.i(TAG, "group message deleted here, remembered");
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "rememberDeletedGroupMessage:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (docs/MESSAGE-MENU.md 2.2, 14.12.2026): a message of ours deleted for me, while its row is still there.
     * It is kept as a member's message deleted here is (Origin.LOCAL), so that a member's serve of it does not bring it
     * back, and never sent again as our deletes for everyone are. A private message, a text not sent yet and a file
     * without its transfer id leave nothing (GroupMessageTombstones.ofRow).
     */
    static void rememberOwnGroupMessageDeletedHere(final GroupMessage gm)
    {
        if ((gm == null) || (gm.direction != 1))
        {
            return;
        }
        try
        {
            if (GROUP_TOMBSTONES.record(gm, GroupMessageTombstones.Origin.LOCAL, System.currentTimeMillis()))
            {
                Log.i(TAG, "group message of ours deleted here alone, remembered");
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "rememberOwnGroupMessageDeletedHere:EE:" + e.getMessage());
        }
    }

    /** What the Delete of a group asks (docs/MESSAGE-MENU.md 2.2), by the messages chosen. */
    enum GroupDeleteReach
    {
        /** None of them ours: deleted here with no question, as a member's message always was. */
        HERE,
        /** Ours among them, but not every one ours with its delete for everyone: Delete for me. */
        FOR_ME,
        /** Every one ours with its delete for everyone: Delete for everyone, or Delete for me. */
        FOR_EVERYONE
    }

    /**
     * What the Delete of a group asks for {@code chosen}, the rows of the selection (an album whole), as the desktop's
     * Air::deleteReach and the contract (Delete for Everyone where every message is ours and has its id): FOR_EVERYONE
     * when each has a delete for everyone (ownGroupDeletePacket: ours, not private, with its id); FOR_ME when one of
     * ours is among them otherwise (a private message, a text not sent yet, a member's message with ours); HERE when
     * none is ours.
     */
    static GroupDeleteReach groupDeleteReach(final List<GroupMessage> chosen)
    {
        boolean ours = false;
        boolean everyone = (chosen != null) && !chosen.isEmpty();
        if (chosen != null)
        {
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Delete): a row of our caption in the fields of its
            // file, or one that did not go with it, has no delete of its own; chosen with its file, the delete of the
            // file takes it at every member.
            final java.util.Set<String> files = new java.util.HashSet<>();
            for (final GroupMessage gm : chosen)
            {
                if ((gm != null) && (gm.direction == 1)
                    && (gm.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value))
                {
                    files.add(Long.toString(gm.id));
                }
            }
            for (final GroupMessage gm : chosen)
            {
                ours = ours || ((gm != null) && (gm.direction == 1));
                final boolean withItsFile = (gm != null) && (gm.direction == 1) && GroupBeginCaption.isCaptionRow(gm)
                                            && files.contains(gm.begin_caption);
                // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): nothing goes from a group we left, so
                // its messages of ours are deleted for us alone.
                everyone = everyone && (withItsFile || (ownGroupDeletePacket(gm, 0L) != null))
                           && HelperGroup.group_takes_our_messages(gm.group_identifier);
            }
        }
        if (everyone)
        {
            return GroupDeleteReach.FOR_EVERYONE;
        }
        return ours ? GroupDeleteReach.FOR_ME : GroupDeleteReach.HERE;
    }

    /**
     * The answers of the question of a group's Delete, in their order, in the words of the chat with a person's
     * question; none for HERE, which asks nothing.
     */
    static int[] groupDeleteChoices(final GroupDeleteReach reach)
    {
        if (reach == GroupDeleteReach.FOR_EVERYONE)
        {
            return new int[]{R.string.delete_for_everyone, R.string.delete_for_me};
        }
        if (reach == GroupDeleteReach.FOR_ME)
        {
            return new int[]{R.string.delete_for_me};
        }
        return new int[0];
    }

    /** The history of a group is cleared here: what a history sync could still bring back stays deleted. */
    static void rememberClearedGroupHistory(final String groupId)
    {
        try
        {
            final long now = System.currentTimeMillis();
            final List<GroupMessage> recent = orma.selectFromGroupMessage().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).
                    sent_timestampGt(now - GroupMessageTombstones.CLEARED_WINDOW_MS).
                    toList();
            final int kept = GROUP_TOMBSTONES.recordCleared(groupId, recent, now);
            Log.i(TAG, "group history cleared here, " + kept + " messages remembered");
        }
        catch (Exception e)
        {
            Log.i(TAG, "rememberClearedGroupHistory:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): how long Clear history waits at most for a serve of a member's
     * file here whole that it stopped, and Delete of a group for the sends of its files: a send stopped ends at its
     * next packet.
     */
    static final long CLEARED_SERVES_WAIT_MS = 3_000L;

    /**
     * KHANDAQ (MED-16, MED-18, docs/LARGE-FILES.md section 5): Clear history of the group {@code groupId}, before the
     * copies of its files go ({@code files}: its rows of files). A member's file not here whole stops as Cancel stops
     * it (HelperGroup.stop_ngc_incoming_file), and the members that send it are told so alone: one whose bytes come
     * here, whatever its age (bytesComeHere), and one sent within the window a cleared history remembers
     * (GroupMessageTombstones.CLEARED_WINDOW_MS). An older one that waits for a tap tells nobody now: a group may have
     * thousands of them (Khandaq Community). Every member's file not here whole is kept as deleted here, those stopped
     * now first and then the newest, in the room the group's tombstones have left: the next BEGIN of each is answered
     * and makes no row. A serve of a member's file here whole to another member stops, and the clear waits for it to
     * end, CLEARED_SERVES_WAIT_MS at most: nothing reads the file once its copy goes, and that member asks its next
     * source. Our files are left as they are: their sends go on.
     */
    static void stopFilesOfClearedHistory(final String groupId, final List<GroupMessage> files)
    {
        if ((groupId == null) || (files == null))
        {
            return;
        }
        final long now = System.currentTimeMillis();
        final java.util.Set<String> askedHere = HelperGroup.ngc_asked_here_in_group(groupId);
        final List<GroupMessage> stopped = new ArrayList<>();
        final List<GroupMessage> rest = new ArrayList<>();
        final List<GroupMessage> served = new ArrayList<>();
        for (final GroupMessage m : files)
        {
            try
            {
                if ((m == null) || (m.direction != 0) || (m.msg_id_hash == null) || m.msg_id_hash.isEmpty()
                    || (m.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value))
                {
                    continue;
                }
                if (HelperFiletransfer.isGroupMessageMediaReady(m, null))
                {
                    if (NgcGroupFileTransfer.servesAny(m))
                    {
                        HelperGroup.cancel_ngc_file_send(m.group_identifier, m.msg_id_hash);
                        served.add(m);
                    }
                    continue;
                }
                if (stopsAsItsHistoryGoes(m, now, askedHere))
                {
                    stopped.add(m);
                }
                else
                {
                    rest.add(m);
                }
            }
            catch (Throwable e)
            {
                Log.i(TAG, "stopFilesOfClearedHistory:EE:" + e.getMessage());
            }
        }
        // Those stopped now first, then the newest: the room the group's tombstones have left goes to them first.
        rest.sort((a, b) -> Long.compare(b.sent_timestamp, a.sent_timestamp));
        final List<GroupMessage> notWhole = new ArrayList<>(stopped);
        notWhole.addAll(rest);
        try
        {
            final int remembered = GROUP_TOMBSTONES.recordClearedFiles(groupId, notWhole, now);
            Log.i(TAG, "group history cleared here, " + remembered + " files of members remembered");
        }
        catch (Throwable e)
        {
            Log.i(TAG, "stopFilesOfClearedHistory:tombstones:EE:" + e.getMessage());
        }
        awaitServesEnd(served);
    }

    /**
     * KHANDAQ (MED-16, MED-18, docs/LARGE-FILES.md section 5, docs/GROUP-SETTINGS.md section 8 rule 5): Delete of the
     * group {@code groupId}, before the group is left (GroupListHolder.delete_group_now): its files stop while its
     * members can still hear it. A member's file not here whole stops by the rule of Clear history
     * (stopsAsItsHistoryGoes): one whose bytes come here, whatever its age, and one sent within the window a cleared
     * history remembers; nothing is kept as deleted, as the group goes. Only the rows of those are read, on the
     * calling thread: the group's rows of that window, and those of the files whose bytes come here, each found by its
     * id, never every row of the group. A send of ours stops and waits for no member after it, and a serve of a file
     * here whole to a member stops; the thread that deletes the group's messages waits for them to end
     * (awaitSendsOfDeletedGroup).
     */
    static void stopFilesOfDeletedGroup(final String groupId)
    {
        if (groupId == null)
        {
            return;
        }
        final String id = groupId.toLowerCase(Locale.ROOT);
        stopMembersFilesOfGroup(id);
        for (final String msgIdHash : NgcGroupFileTransfer.sendsOf(id))
        {
            HelperGroup.cancel_ngc_file_send(id, msgIdHash);
            NgcGroupFileTransfer.forgetOutgoing(id, msgIdHash);
        }
    }

    /**
     * KHANDAQ (MED-16, MED-18, docs/GROUP-SETTINGS.md section 8 rules 2 to 4): Leave the group {@code groupId}, before
     * the group is left (GroupListHolder.take_leave_step), its history kept or deleted: a member's file not here whole
     * stops as at Delete of the group (stopFilesOfDeletedGroup), its row kept. A serve of a file here whole to a member
     * stops, and goes again once the group lets us in again in this run (HelperGroup.stop_ngc_serves_at_leave). A send
     * of ours stops now, and is cancelled as its Cancel cancels it: said not sent, with Send again, its mark gone, one
     * an earlier run left too (NgcGroupFileTransfer.cancelOwnSendsOfGroup). Nothing waits for them to end.
     */
    static void stopFilesOfLeftGroup(final String groupId)
    {
        if (groupId == null)
        {
            return;
        }
        final String id = groupId.toLowerCase(Locale.ROOT);
        stopMembersFilesOfGroup(id);
        HelperGroup.stop_ngc_serves_at_leave(id, NgcGroupFileTransfer.servesOf(id));
        for (final String msgIdHash : NgcGroupFileTransfer.ownSendsOf(id))
        {
            HelperGroup.cancel_ngc_file_send(id, msgIdHash);
        }
        NgcGroupFileTransfer.cancelOwnSendsOfGroup(id);
    }

    /**
     * The members' files of the group {@code id} (in lower case) not here whole stop by the rule of Clear history
     * (stopsAsItsHistoryGoes), their rows read as stopFilesOfDeletedGroup says, on the calling thread.
     */
    private static void stopMembersFilesOfGroup(final String id)
    {
        final long now = System.currentTimeMillis();
        final java.util.Set<String> askedHere = HelperGroup.ngc_asked_here_in_group(id);
        // By their ids: in the order of the history.
        final java.util.Map<Long, GroupMessage> rows = new java.util.TreeMap<>();
        try
        {
            for (final GroupMessage m : orma.selectFromGroupMessage().group_identifierDatedEq(id)
                                            .sent_timestampDatedBetween(
                                                    now - GroupMessageTombstones.CLEARED_WINDOW_MS - 1L,
                                                    Long.MAX_VALUE).toList())
            {
                rows.put(m.id, m);
            }
            final java.util.Set<String> coming = new java.util.LinkedHashSet<>(askedHere);
            coming.addAll(NgcGroupFileTransfer.incomingFilesOf(id));
            coming.addAll(HelperGroup.ngc_manual_downloads_requested_in_group(id));
            for (final String msgIdHash : coming)
            {
                final GroupMessage m = HelperGroup.find_group_message_by_msg_id_hash(id, msgIdHash);
                if (m != null)
                {
                    rows.put(m.id, m);
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "stopMembersFilesOfGroup:rows:EE:" + e.getMessage());
        }
        for (final GroupMessage m : rows.values())
        {
            try
            {
                if ((m.direction == 0) && (m.msg_id_hash != null) && !m.msg_id_hash.isEmpty()
                    && (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
                    && !HelperFiletransfer.isGroupMessageMediaReady(m, null))
                {
                    stopsAsItsHistoryGoes(m, now, askedHere);
                }
            }
            catch (Throwable e)
            {
                Log.i(TAG, "stopMembersFilesOfGroup:EE:" + e.getMessage());
            }
        }
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): on the thread that deletes the messages of a deleted
     * group, before its files go: waits until no send of ours and no serve of a file of the group goes,
     * CLEARED_SERVES_WAIT_MS at most (stopFilesOfDeletedGroup stopped them), so nothing reads a file once its copy
     * goes; then no file of ours waits for its members any more (NgcGroupFileTransfer.forgetOutgoingOfGroup).
     */
    static void awaitSendsOfDeletedGroup(final String groupId)
    {
        if (groupId == null)
        {
            return;
        }
        final long until = NgcGroupFileTransfer.nowMs() + CLEARED_SERVES_WAIT_MS;
        while (NgcGroupFileTransfer.sendsGoIn(groupId))
        {
            if ((NgcGroupFileTransfer.nowMs() >= until) || !NgcGroupFileTransfer.sleepQuietly(20L))
            {
                Log.i(TAG, "awaitSendsOfDeletedGroup: a send still goes");
                break;
            }
        }
        NgcGroupFileTransfer.forgetOutgoingOfGroup(groupId);
    }

    /**
     * KHANDAQ (MED-16, MED-18, docs/LARGE-FILES.md section 5): a member's file not here whole whose row goes with the
     * history of its group (Clear history, Delete of the group) stops as Cancel stops it, and the members that send it
     * are told so alone: one whose bytes come here, whatever its age (bytesComeHere), and one sent within the window a
     * cleared history remembers (GroupMessageTombstones.CLEARED_WINDOW_MS); not one stopped here before, whose senders
     * were told then. True when it stopped now.
     */
    private static boolean stopsAsItsHistoryGoes(final GroupMessage m, final long now,
                                                 final java.util.Set<String> askedHere)
    {
        if ((((now - m.sent_timestamp) <= GroupMessageTombstones.CLEARED_WINDOW_MS) || bytesComeHere(m, askedHere))
            && !HelperGroup.is_ngc_incoming_stopped(m.group_identifier, m.msg_id_hash))
        {
            HelperGroup.stop_ngc_incoming_file(m);
            return true;
        }
        return false;
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether the bytes of a member's file come here: its assembly is
     * open, a tap asked for it, its row of the history asked for it ({@code askedHere}: transfer ids in lower case), or
     * it was given up after a silence of its sender.
     */
    private static boolean bytesComeHere(final GroupMessage m, final java.util.Set<String> askedHere)
    {
        return NgcGroupFileTransfer.hasIncomingAssembly(m.group_identifier, m.msg_id_hash)
               || HelperGroup.is_ngc_manual_download_requested(m.group_identifier, m.msg_id_hash)
               || askedHere.contains(m.msg_id_hash.toLowerCase(Locale.ROOT))
               || NgcGroupFileTransfer.hasGivenUpReceive(m.group_identifier, m.msg_id_hash);
    }

    /** KHANDAQ (MED-16): waits until no serve of {@code files} is queued or goes, CLEARED_SERVES_WAIT_MS at most. */
    private static void awaitServesEnd(final List<GroupMessage> files)
    {
        final long until = NgcGroupFileTransfer.nowMs() + CLEARED_SERVES_WAIT_MS;
        for (final GroupMessage m : files)
        {
            while (NgcGroupFileTransfer.servesAny(m))
            {
                if ((NgcGroupFileTransfer.nowMs() >= until) || !NgcGroupFileTransfer.sleepQuietly(20L))
                {
                    Log.i(TAG, "stopFilesOfClearedHistory: a serve still goes");
                    return;
                }
            }
        }
    }

    /** Whether a member's text is a copy of a message deleted here. */
    static boolean isDeletedGroupText(final String groupId, final String authorKey, final String messageIdHex,
                                      final String text)
    {
        try
        {
            return GROUP_TOMBSTONES.isDeletedText(groupId, authorKey, messageIdHex, text, System.currentTimeMillis());
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** Whether a member's file is a copy of a file deleted here. */
    static boolean isDeletedGroupFile(final String groupId, final String authorKey, final String msgIdHashHex)
    {
        try
        {
            return GROUP_TOMBSTONES.isDeletedFile(groupId, authorKey, msgIdHashHex, System.currentTimeMillis());
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** Whether a row about to be stored is a copy of a message deleted here, whichever way it came. */
    static boolean isDeletedGroupRow(final GroupMessage m)
    {
        try
        {
            return GROUP_TOMBSTONES.isDeletedRow(m, System.currentTimeMillis());
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * A member joined the group: our deletes for everyone it may lack go again, as the packets they went as, once it
     * can take a broadcast of ours.
     */
    static void onGroupPeerJoined(final String groupId, final String peerPubkey)
    {
        try
        {
            if (groupId == null)
            {
                return;
            }
            GROUP_TOMBSTONES.notePeerJoined(groupId, peerPubkey, System.currentTimeMillis());
            scheduleGroupDeleteResend(groupId, java.util.Collections.singletonList(peerPubkey));
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onGroupPeerJoined:EE:" + e.getMessage());
        }
    }

    /** A group deleted here: its tombstones go with it. */
    static void forgetGroupDeletes(final String groupId)
    {
        try
        {
            GROUP_TOMBSTONES.forget(groupId);
        }
        catch (Exception e)
        {
            Log.i(TAG, "forgetGroupDeletes:EE:" + e.getMessage());
        }
    }

    /** At the start of a tox session: read again, from the database of the profile now open. */
    static void forgetGroupDeletesRead()
    {
        GROUP_TOMBSTONES.forgetRead();
    }

    /** Our deletes go again in the group when a member connected now may lack one: once, after the wait it needs. */
    private static void scheduleGroupDeleteResend(final String groupId, final List<String> lacking)
    {
        final long wait = GROUP_TOMBSTONES.resendWaitMs(groupId, lacking, System.currentTimeMillis());
        if (wait < 0)
        {
            return;
        }
        final String key = groupId.toLowerCase(Locale.ROOT);
        if (!group_delete_resend_due.add(key))
        {
            // The pass already due looks at every member connected then.
            return;
        }
        try
        {
            group_delete_resend_exec.schedule(() -> {
                group_delete_resend_due.remove(key);
                resendOwnGroupDeletes(groupId);
            }, wait, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        catch (Throwable e)
        {
            group_delete_resend_due.remove(key);
            Log.i(TAG, "scheduleGroupDeleteResend:EE:" + e.getMessage());
        }
    }

    private static void resendOwnGroupDeletes(final String groupId)
    {
        try
        {
            if (!TrifaToxService.is_tox_started)
            {
                return;
            }
            final long group_number = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            if (group_number < 0)
            {
                return;
            }
            final List<String> online = onlineGroupPeerKeys(group_number);
            final long now = System.currentTimeMillis();
            final long wait = GROUP_TOMBSTONES.resendWaitMs(groupId, online, now);
            if (wait != 0)
            {
                // Nobody lacks one any more (-1), or a member that joined meanwhile is not ready yet.
                if (wait > 0)
                {
                    scheduleGroupDeleteResend(groupId, online);
                }
                return;
            }
            final List<GroupMessageTombstones.Entry> own = GROUP_TOMBSTONES.ownToResend(groupId, now);
            int sent = 0;
            for (final GroupMessageTombstones.Entry entry : own)
            {
                final byte[] pkt = (entry.kind == GroupMessageTombstones.Kind.FILE)
                                   ? buildGroupDeleteFilePacket(entry.anchor, entry.recordedMs / 1000)
                                   : buildGroupDeletePacket(entry.anchor, entry.recordedMs / 1000);
                if ((pkt != null) && HelperGroup.is_ngc_custom_packet_send_ok(
                        MainActivity.tox_group_send_custom_packet(group_number, 1, pkt, pkt.length)))
                {
                    sent++;
                }
            }
            Log.i(TAG, "group deletes sent again: " + sent + "/" + own.size());
            if (sent < own.size())
            {
                // Not all went: the next member that joins brings another pass.
                return;
            }
            GROUP_TOMBSTONES.noteOwnDeletesResent(groupId, online, own, now);
            // The members that had only just joined get them in a pass of their own.
            scheduleGroupDeleteResend(groupId, online);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "resendOwnGroupDeletes:EE:" + e.getMessage());
        }
    }

    /** The keys of the members of the group connected now, ourselves left out. */
    private static List<String> onlineGroupPeerKeys(final long group_number)
    {
        final List<String> keys = new ArrayList<>();
        try
        {
            final long self_peer_id = MainActivity.tox_group_self_get_peer_id(group_number);
            final long[] peers = MainActivity.tox_group_get_peerlist(group_number);
            if (peers == null)
            {
                return keys;
            }
            for (final long peer : peers)
            {
                if ((peer < 0) || (peer == self_peer_id) || !HelperGroup.is_group_peer_online(
                        MainActivity.tox_group_peer_get_connection_status(group_number, peer)))
                {
                    continue;
                }
                final String key = HelperGroup.tox_group_peer_get_public_key__wrapper(group_number, peer);
                if (isRealPeerPubkey(key))
                {
                    keys.add(key);
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onlineGroupPeerKeys:EE:" + e.getMessage());
        }
        return keys;
    }

    // ---------------------------------- utils ----------------------------------

    /**
     * KHANDAQ (audit): a pubkey we may bind a retraction to. Both JNI peer-pubkey lookups return the
     * literal string "-1" (== TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY) on failure, and system-message rows
     * store that same "-1" — it means "no identity", so it must never compare equal to anything.
     */
    private static boolean isRealPeerPubkey(final String pubkey)
    {
        return (pubkey != null) && !pubkey.isEmpty()
               && !TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(pubkey);
    }

    /** Row author == requesting peer? Case-insensitive: rows are stamped uppercase, sync may not be. */
    private static boolean isSamePeerPubkey(final String rowPubkey, final String senderPubkey)
    {
        return isRealPeerPubkey(rowPubkey) && isRealPeerPubkey(senderPubkey)
               && rowPubkey.equalsIgnoreCase(senderPubkey);
    }

    private static byte[] hexToBytes(final String s)
    {
        if (s == null)
        {
            return null;
        }
        final int len = s.length();
        if (len % 2 != 0)
        {
            return null;
        }
        final byte[] out = new byte[len / 2];
        try
        {
            for (int i = 0; i < len; i += 2)
            {
                final int high = Character.digit(s.charAt(i), 16);
                final int low = Character.digit(s.charAt(i + 1), 16);
                if (high < 0 || low < 0)
                {
                    // Not an anchor at all: no packet rather than one that names another message.
                    return null;
                }
                out[i / 2] = (byte) ((high << 4) + low);
            }
        }
        catch (Exception e)
        {
            return null;
        }
        return out;
    }

    private static void writeU32BE(final ByteArrayOutputStream out, final long v)
    {
        out.write((int) ((v >> 24) & 0xFF));
        out.write((int) ((v >> 16) & 0xFF));
        out.write((int) ((v >> 8) & 0xFF));
        out.write((int) (v & 0xFF));
    }
}
