package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (#9): app-level message editing on top of Tox. Tox has no native edit, so edits travel
 * as custom lossless packets that OLD clients silently drop (verified: unknown pkt ids fall through
 * both dispatchers with no UI side effects):
 *
 *   1:1 friend lossless packet (pkt id 186, "KQ" magic):
 *     [0]=0xBA  [1..2]='K','Q'  [3]=version(1)  [4..35]=msgv3 hash of the original (32 bytes)
 *     [36..39]=edit unix-seconds u32 BE  [40..]=new text UTF-8 (1..MAX_EDIT_TEXT_BYTES)
 *   KHANDAQ (task 50): a longer edit goes as version 2, in up to 16 packets (EditSlices, docs/LONG-TEXTS.md 6.2).
 *
 *   NGC custom broadcast packet (standard NGC header, pkt id 0x41):
 *     [0..5]=0x667788113435  [6]=version(1)  [7]=0x41
 *     [8..11]=message_id of the original (4 bytes, as in message_id_tox hex)  [12..15]=edit ts u32 BE
 *     [16..]=new text UTF-8
 *
 * Rules: only own text messages are editable; last-write-wins by edit_ts (idempotent against dup
 * delivery); the receiver authenticates by the packet source (friend_number / peer pubkey), payload
 * carries no author field. An edit that arrives before its original is stashed and applied when the
 * original row is inserted (same pattern as the msgv3 read-ACK stash).
 */
public class HelperMessageEdit
{
    private static final String TAG = "trifa.HelperMsgEdit";

    // 1:1 friend lossless packet id (160..254 range; 175-179/181-186 are taken by other features,
    // 186 was free — see TRIFAGlobals/MessageChunker/ConnectionHealthMonitor/HelperGroup ids)
    static final int PKT_MSG_EDIT = 186;
    private static final byte MAGIC_1 = 'K';
    private static final byte MAGIC_2 = 'Q';
    private static final byte VERSION = 1;
    private static final int FRIEND_HEADER_LEN = 1 + 2 + 1 + 32 + 4; // 40

    // NGC custom packet id inside the standard NGC header (0x01-0x04/0x11-0x14/0x21/0x31 taken)
    static final byte NGC_PKT_MSG_EDIT = 0x41;
    private static final int NGC_HEADER_LEN = 6 + 1 + 1 + 4 + 4; // 16

    /** Единый безопасный лимит нового текста (ниже обоих транспортных потолков). */
    static final int MAX_EDIT_TEXT_BYTES = 1300;

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1, rule 1): the words of an edit of a text to a person hold at most 4096
     * characters (UTF-16 code units) without the markup before them, as one message of a new text does.
     */
    static final int MAX_EDIT_TEXT_CHARS = MessageSplitter.TEXT_LIMIT_CHARS;

    /** KHANDAQ (task 50): the edits of version 2 of 186 being put together, from every friend (EditSlices). */
    static final EditSlices.Assembler FRIEND_EDIT_SLICES = new EditSlices.Assembler();

    /** Окно редактирования на СТОРОНЕ ОТПРАВИТЕЛЯ (приёмник окно не проверяет). */
    static final long EDIT_WINDOW_MS = 48L * 60 * 60 * 1000;

    // ---- stash: edits that arrived before their original message ------------------------------
    private static class PendingEdit
    {
        final long ts;
        final String text;

        PendingEdit(long ts, String text)
        {
            this.ts = ts;
            this.text = text;
        }
    }

    private static final ConcurrentHashMap<String, PendingEdit> pending_friend_edits =
            new ConcurrentHashMap<>(); // key: sender_pubkey + ":" + msgv3 hash (uppercase)

    // =============================================================================================
    // 1:1
    // =============================================================================================

    static byte[] buildFriendEditPacket(final String msgV3HashHex, final long editTsSec, final String newText)
    {
        try
        {
            final byte[] hash = hexToBytes(msgV3HashHex);
            final byte[] text = newText.getBytes(StandardCharsets.UTF_8);
            if (hash == null || hash.length != 32 || text.length < 1 || text.length > MAX_EDIT_TEXT_BYTES)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(FRIEND_HEADER_LEN + text.length);
            out.write(PKT_MSG_EDIT);
            out.write(MAGIC_1);
            out.write(MAGIC_2);
            out.write(VERSION);
            out.write(hash, 0, 32);
            writeU32BE(out, editTsSec);
            out.write(text, 0, text.length);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1, rule 2): the packets 186 of an edit, in the order they go: one of
     * version 1 up to MAX_EDIT_TEXT_BYTES, as before, else up to 16 of version 2 (EditSlices); null for none.
     */
    @Nullable
    static List<byte[]> buildFriendEditPackets(final String msgV3HashHex, final long editTsSec, final String newText)
    {
        if (newText == null)
        {
            return null;
        }
        final byte[] text = newText.getBytes(StandardCharsets.UTF_8);
        if (text.length <= MAX_EDIT_TEXT_BYTES)
        {
            final byte[] one = buildFriendEditPacket(msgV3HashHex, editTsSec, newText);
            return (one == null) ? null : Collections.singletonList(one);
        }
        return EditSlices.packets(hexToBytes(msgV3HashHex), editTsSec, text);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.2): the edit a packet 186 of a friend completes: one of version 1 whole,
     * one of version 2 once its last slice came ({@code slices}); null while it is not complete, and for a packet
     * dropped. Any other version is not read.
     */
    @Nullable
    static EditSlices.Edit readFriendEdit(final long friendNumber, @Nullable final byte[] data, final int length,
                                          final EditSlices.Assembler slices, final long now)
    {
        if ((data == null) || (length < 4) || (length > data.length) || (data[1] != MAGIC_1) || (data[2] != MAGIC_2))
        {
            return null;
        }
        if (data[3] == EditSlices.VERSION)
        {
            return slices.feed(friendNumber, data, length, now);
        }
        if ((data[3] != VERSION) || (length < (FRIEND_HEADER_LEN + 1)))
        {
            return null;
        }
        final int textLen = length - FRIEND_HEADER_LEN;
        if (textLen > MAX_EDIT_TEXT_BYTES)
        {
            return null;
        }
        final String newText = new String(data, FRIEND_HEADER_LEN, textLen, StandardCharsets.UTF_8);
        if (newText.isEmpty())
        {
            return null;
        }
        return new EditSlices.Edit(VERSION, EditSlices.hex(data, 4, 32), readU32BE(data, 36), newText);
    }

    /** Incoming 1:1 edit — called from the friend lossless packet dispatcher. */
    static void handleIncomingFriendEdit(final long friend_number, final byte[] data, final int length)
    {
        try
        {
            final EditSlices.Edit edit = readFriendEdit(friend_number, data, length, FRIEND_EDIT_SLICES,
                                                        System.currentTimeMillis());
            if (edit == null)
            {
                return;
            }
            final String hashHex = edit.hashHex;
            final long editTs = edit.editTs;
            final String newText = edit.text;
            final String senderPubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
            if (senderPubkey == null)
            {
                return;
            }

            // register first (race with the original's insert), then look up — like the ACK stash
            final String stashKey = senderPubkey + ":" + hashHex;
            if (pending_friend_edits.size() > 200)
            {
                pending_friend_edits.clear();
            }
            pending_friend_edits.put(stashKey, new PendingEdit(editTs, newText));

            Message m = null;
            try
            {
                // direction==0: on the receiver the original is an INCOMING message from this friend —
                // that constraint is the anti-spoofing check (you can only edit what YOU sent me).
                final List<Message> list = orma.selectFromMessage().
                        msg_idv3_hashEq(hashHex).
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

            if (m == null)
            {
                // original not here yet — stays stashed, applied on insert
                return;
            }

            pending_friend_edits.remove(stashKey);
            applyFriendEdit(m, editTs, newText);
        }
        catch (Exception e)
        {
            Log.i(TAG, "handleIncomingFriendEdit:EE:" + e.getMessage());
        }
    }

    /** Called from insert_into_message_db for a fresh INCOMING message: apply a stashed edit. */
    static boolean consume_pending_edit(final Message m)
    {
        if (m == null || m.direction != 0 || m.msg_idv3_hash == null || m.msg_idv3_hash.isEmpty()
            || m.tox_friendpubkey == null)
        {
            return false;
        }
        final PendingEdit pe = pending_friend_edits.remove(m.tox_friendpubkey + ":" + m.msg_idv3_hash);
        if (pe == null)
        {
            return false;
        }
        m.text = pe.text;
        m.edited = true;
        m.edited_timestamp = pe.ts;
        return true;
    }

    private static void applyFriendEdit(final Message m, final long editTs, final String newText)
    {
        // last-write-wins + idempotency against duplicate delivery
        if (m.edited && editTs < m.edited_timestamp)
        {
            return;
        }
        if (m.edited && editTs == m.edited_timestamp && newText.equals(m.text))
        {
            return;
        }
        try
        {
            // KHANDAQ (inbox #185): the words it replaces are kept on this device once it took (EditHistoryBook).
            final EditHistoryBook.Was was = EditHistoryBook.was(m);
            orma.updateMessage().idEq(m.id).
                    text(newText).
                    edited(true).
                    edited_timestamp(editTs).
                    execute();
            EditHistoryBook.keep(was, newText);
            m.text = newText;
            m.edited = true;
            m.edited_timestamp = editTs;
            HelperMessage.update_single_message(m, true);
        }
        catch (Exception e)
        {
            Log.i(TAG, "applyFriendEdit:EE:" + e.getMessage());
        }
    }

    /**
     * Send an edit of OWN 1:1 message: update the row locally, then deliver (or mark edit_pending
     * for the reconnect flush). The DB row is the source of truth — the flush rebuilds the packet
     * from the CURRENT text, so repeated edits collapse into one delivery (last-write-wins).
     */
    static boolean sendOwnFriendEdit(final long friend_number, final Message m, final String newText)
    {
        try
        {
            final long editTs = System.currentTimeMillis() / 1000;
            // KHANDAQ (inbox #185): the words it replaces are kept on this device once it took (EditHistoryBook).
            final EditHistoryBook.Was was = EditHistoryBook.was(m);
            orma.updateMessage().idEq(m.id).
                    text(newText).
                    edited(true).
                    edited_timestamp(editTs).
                    edit_pending(true).
                    execute();
            EditHistoryBook.keep(was, newText);
            m.text = newText;
            m.edited = true;
            m.edited_timestamp = editTs;
            m.edit_pending = true;
            HelperMessage.update_single_message(m, true);

            deliverFriendEdit(friend_number, m);
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendOwnFriendEdit:EE:" + e.getMessage());
            return false;
        }
    }

    private static void deliverFriendEdit(final long friend_number, final Message m)
    {
        try
        {
            final List<byte[]> packets = buildFriendEditPackets(m.msg_idv3_hash, m.edited_timestamp, m.text);
            if (packets == null)
            {
                return;
            }
            // KHANDAQ (task 50): every packet of the edit, in order; one toxcore does not take leaves it pending, and
            // the flush sends them all again (the receiver drops a slice it holds already).
            for (final byte[] pkt : packets)
            {
                final int res = MainActivity.tox_friend_send_lossless_packet(friend_number, pkt, pkt.length);
                if (!HelperFriend.is_friend_lossless_packet_send_ok(res))
                {
                    // not sent (offline / temporary failure): edit_pending stays set for the reconnect flush
                    return;
                }
            }
            orma.updateMessage().idEq(m.id).edit_pending(false).execute();
            m.edit_pending = false;
        }
        catch (Exception e)
        {
            Log.i(TAG, "deliverFriendEdit:EE:" + e.getMessage());
        }
    }

    /** Deliver every pending edit for this friend — call when the friend comes online. */
    static void flushPendingEditsForFriend(final long friend_number)
    {
        try
        {
            final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
            if (pubkey == null)
            {
                return;
            }
            final List<Message> pending = orma.selectFromMessage().
                    tox_friendpubkeyEq(pubkey).
                    directionEq(1).
                    edit_pendingEq(true).
                    toList();
            if (pending == null)
            {
                return;
            }
            for (final Message m : pending)
            {
                deliverFriendEdit(friend_number, m);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "flushPendingEditsForFriend:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // NGC groups
    // =============================================================================================

    static byte[] buildGroupEditPacket(final String messageIdToxHex, final long editTsSec, final String newText)
    {
        try
        {
            final byte[] msgId = hexToBytes(messageIdToxHex);
            final byte[] text = newText.getBytes(StandardCharsets.UTF_8);
            if (msgId == null || msgId.length != 4 || text.length < 1 || text.length > MAX_EDIT_TEXT_BYTES)
            {
                return null;
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream(NGC_HEADER_LEN + text.length);
            out.write(0x66);
            out.write(0x77);
            out.write(0x88);
            out.write(0x11);
            out.write(0x34);
            out.write(0x35);
            out.write(VERSION);
            out.write(NGC_PKT_MSG_EDIT);
            out.write(msgId, 0, 4);
            writeU32BE(out, editTsSec);
            out.write(text, 0, text.length);
            return out.toByteArray();
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * Incoming NGC edit — called from the group custom packet dispatcher AFTER the magic check.
     * The target row is addressed by (group, sender pubkey, message_id): only the author's own
     * messages can be touched, peer_id volatility is avoided by resolving the pubkey immediately.
     */
    static void handleIncomingGroupEdit(final long group_number, final long peer_id, final byte[] data,
                                        final int length)
    {
        try
        {
            if (length < (NGC_HEADER_LEN + 1))
            {
                return;
            }
            final int textLen = length - NGC_HEADER_LEN;
            if (textLen > MAX_EDIT_TEXT_BYTES)
            {
                return;
            }
            final String messageIdHex =
                    HelperGeneric.bytesToHex(data, 8, 4).toLowerCase(Locale.ENGLISH);
            final long editTs = readU32BE(data, 12);
            final String newText = new String(data, NGC_HEADER_LEN, textLen, StandardCharsets.UTF_8);
            final String senderPubkey =
                    HelperGroup.tox_group_peer_get_public_key__wrapper(group_number, peer_id);
            final String groupIdentifier = HelperGroup.tox_group_by_groupnum__wrapper(group_number);
            if (senderPubkey == null || groupIdentifier == null || newText.isEmpty()
                || HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageIdHex))
            {
                return;
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 32): nor an edit while its author is banned here.
            if (!GroupModeration.admitsLive(groupIdentifier, senderPubkey, GroupModerationRules.WHAT_EDIT, null))
            {
                return;
            }

            GroupMessage gm = null;
            try
            {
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
            catch (Exception ignored)
            {
            }
            // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1): nor a private message of the group, which has
            // no edit: an edit that names one (from another client, or a build before the rule) changes nothing, as a
            // delete for everyone that names one (HelperMessageDelete.takesGroupDelete).
            if (gm == null || gm.direction != 0 || gm.private_message != 0)
            {
                // unknown original (or our own echo) — silent drop, never create rows from edits
                return;
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 11): an event takes no edit, taken or not.
            if (ForumTopicRules.readEvent(gm.text).event != null)
            {
                return;
            }
            // Nor does an edit make one: new words that read as an event are dropped, and the row stays as it was.
            if (ForumTopicRules.readEvent(newText).event != null)
            {
                return;
            }

            if (gm.edited && editTs < gm.edited_timestamp)
            {
                return;
            }
            if (gm.edited && editTs == gm.edited_timestamp && newText.equals(gm.text))
            {
                return;
            }

            // KHANDAQ (inbox #185): the words it replaces are kept on this device, a hidden member's too.
            final EditHistoryBook.Was was = EditHistoryBook.was(gm);
            // KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11 rule 2): new words drop the signature the
            // row kept of the old ones; the author's 02 51 of the new words, right after the edit, is kept again.
            final boolean newWords = !newText.equals(gm.text);
            final GroupMessage update = orma.updateGroupMessage().idEq(gm.id).
                    text(newText).
                    edited(true).
                    edited_timestamp(editTs);
            if (newWords)
            {
                update.author_sig_ts(0).author_sig(null);
            }
            update.execute();
            EditHistoryBook.keep(was, newText);
            gm.text = newText;
            gm.edited = true;
            gm.edited_timestamp = editTs;
            if (newWords)
            {
                gm.author_sig_ts = 0;
                gm.author_sig = null;
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 5): an edit of a part of a whole makes its parts messages
            // of their own again, each with its words and this one with the new; unbound once the row holds them, so
            // that the log read again for the whole reads them, and the row drawn as a message of its own.
            if (gm.whole_first > 0L)
            {
                GroupWholeBook.unbind(groupIdentifier, gm.whole_first);
                gm.whole_first = 0L;
                gm.whole_index = 0;
            }
            updateGroupMessageInUi(gm);
            // KHANDAQ (task 19 B): an edit may put our key into the message or take it out.
            ChatBadgeBook.groupMessageEdited(gm);
        }
        catch (Exception e)
        {
            Log.i(TAG, "handleIncomingGroupEdit:EE:" + e.getMessage());
        }
    }

    /** Edit OWN group message: update the row, broadcast the edit to the group (best effort). */
    static boolean sendOwnGroupEdit(final long group_number, final GroupMessage gm, final String newText)
    {
        // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1): a private message of the group has no edit, whoever
        // asks for one, since the edit goes to every member of the group: the row stays as it is and nothing goes. Save
        // asks the rule before it comes here (saveGroupEditByPacket); this is the packet's own answer.
        if (gm == null || gm.private_message != 0)
        {
            return false;
        }
        try
        {
            final long editTs = System.currentTimeMillis() / 1000;
            // KHANDAQ (inbox #185): the words it replaces are kept on this device once it took (EditHistoryBook).
            final EditHistoryBook.Was was = EditHistoryBook.was(gm);
            orma.updateGroupMessage().idEq(gm.id).
                    text(newText).
                    edited(true).
                    edited_timestamp(editTs).
                    edit_pending(true).
                    execute();
            EditHistoryBook.keep(was, newText);
            gm.text = newText;
            gm.edited = true;
            gm.edited_timestamp = editTs;
            gm.edit_pending = true;
            updateGroupMessageInUi(gm);

            final byte[] pkt = buildGroupEditPacket(gm.message_id_tox, editTs, newText);
            if (pkt != null)
            {
                final int res = MainActivity.tox_group_send_custom_packet(group_number, 1, pkt, pkt.length);
                if (HelperGroup.is_ngc_custom_packet_send_ok(res))
                {
                    orma.updateGroupMessage().idEq(gm.id).edit_pending(false).execute();
                    gm.edit_pending = false;
                    // KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11 rule 1): the signature of the new
                    // words right after the edit, under the same id and time.
                    GroupLiveSignature.afterEdit(gm);
                }
            }
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendOwnGroupEdit:EE:" + e.getMessage());
            return false;
        }
    }

    private static void updateGroupMessageInUi(final GroupMessage gm)
    {
        try
        {
            if ((MainActivity.group_message_list_fragment == null)
                || (!gm.group_identifier.equals(MainActivity.group_message_list_fragment.current_group_id)))
            {
                return;
            }
            final GroupMessage gm2 = gm;
            final Runnable myRunnable = () -> {
                try
                {
                    MainActivity.group_message_list_fragment.modify_message(gm2);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            };
            if (MainActivity.main_handler_s != null)
            {
                MainActivity.main_handler_s.post(myRunnable);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    // =============================================================================================
    // selection-toolbar entry points (mirror HelperReply)
    // =============================================================================================

    /**
     * Gate for actually starting an edit: exactly one text of ours the rule gives a way (X-9 3.1). KHANDAQ (X-9): the
     * Select bar offers Edit by it too, never to be refused on the tap.
     */
    static boolean canEditCurrentSelection()
    {
        return isOwnSingleTextSelection() && (editBlockReasonForCurrentSelection() == 0);
    }

    /**
     * Whether the Edit action is offered at all: exactly one OWN text message is selected.
     *
     * KHANDAQ (QA 02.10, "not everyone can edit", Galaxy A55): the item used to be hidden whenever the
     * edit could not be sent — a message queued while the contact was offline, one sent to a client
     * without msgV3, a long message that went out in chunks, a reply, or one older than 48 h. To the
     * user that looked like the feature missing on their phone. It is now shown for every own text,
     * and tapping it explains why this particular message cannot be changed
     * ({@link #editBlockReasonForCurrentSelection}).
     */
    static boolean isOwnSingleTextSelection()
    {
        return (selectedOwnDirectText() != null) || (selectedOwnGroupText() != null);
    }

    /**
     * 0 when the selected own text can be edited now, otherwise the string resource saying why not. KHANDAQ (X-9): by
     * the rule (editWay): a text that never left is changed in place, one that left without a receipt is not.
     */
    static int editBlockReasonForCurrentSelection()
    {
        final long now = System.currentTimeMillis();
        final Message m = selectedOwnDirectText();
        if (m != null)
        {
            final EditFacts f = directEditFacts(m, now);
            return (editWay(f) != EditWay.NONE) ? 0 : noWayReason(f);
        }
        final GroupMessage gm = selectedOwnGroupText();
        if (gm != null)
        {
            // KHANDAQ (GRP-19): nothing goes from a group we left.
            if (!HelperGroup.group_takes_our_messages(gm.group_identifier))
            {
                return R.string.group_send_left_group;
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): nor of a text of a topic closed to us.
            if (ForumTopicScreens.closedToUs(gm.group_identifier, gm.forum_topic))
            {
                return R.string.forum_topic_closed;
            }
            // KHANDAQ (GRP-16, rule 11): nor of a message that reads as an event, taken or not.
            if (ForumTopicRules.readEvent(gm.text).event != null)
            {
                return R.string.chat_edit_failed;
            }
            final EditFacts f = groupEditFacts(gm, now);
            return (editWay(f) != EditWay.NONE) ? 0 : noWayReason(f);
        }
        return R.string.chat_edit_failed;
    }

    // =============================================================================================
    // KHANDAQ (X-9, docs/MESSAGE-TIME-AND-EDITS.md section 3.1): one rule of when a text of ours may be edited
    // =============================================================================================

    /** How an edit of a text of ours goes now, or that there is none (the vectors' "how"). */
    enum EditWay
    {
        /** No Edit in the menu. */
        NONE,
        /** A note of Saved Messages: it changes on this device only. */
        LOCAL,
        /** It never left: its words change where it waits, and it goes with them later. */
        IN_PLACE,
        /** It reached them, within 48 hours: the edit packet (186 to a person, 0x41 in a group). */
        PACKET
    }

    /** What the rule asks of a text (tools/message-time-edit "edit" facts). */
    static final class EditFacts
    {
        boolean saved;
        boolean ours;
        /** A text or a caption: not a location and not a call line. */
        boolean text;
        boolean groupPrivate;
        /** Its words can be told from the markup before them (a reply's header, a mention block). */
        boolean wordsApart = true;
        /**
         * KHANDAQ (14.12.2026, inbox #154): its words open with the header lines of a forward ({@link AirForward#of}):
         * they came from someone, and are never edited, a note of Saved Messages neither.
         */
        boolean forwarded;
        /** It waits in the queue and was never handed to the network. */
        boolean queued;
        /**
         * A long text that went whole in chunks (MessageChunker). KHANDAQ (task 50, MESSAGE-TIME-AND-EDITS.md version
         * 9): it is one message with one hash, and the rule reads this no more (e11).
         */
        boolean chunked;
        /** To a person its receipt came (delivered or read); in a group it has its message id. */
        boolean reached;
        /** It has the id an edit packet names (a msgV3 hash; a group's message id). */
        boolean addressed = true;
        /** The network refused it: it has Retry. */
        boolean failed;
        /**
         * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 1): a row of a whole of a group whose map went (GroupWholeBook,
         * GroupMessage.whole_first): its first part, a part after it or a part that waits as its rest.
         */
        boolean whole;
        long ageMs;
    }

    /**
     * The rule: ours and a text; Saved Messages always; never left, in place at any age; reached them, by the packet
     * within 48 hours of its sending; anything else (left without a receipt, refused, someone else's) no Edit.
     */
    static EditWay editWay(final EditFacts f)
    {
        if (!(f.ours || f.saved) || !f.text || f.groupPrivate)
        {
            return EditWay.NONE;
        }
        // A text whose words cannot be told from the markup before them is not edited, a note neither (the
        // reference of the vectors; before, a note took the words as its whole text).
        if (!f.wordsApart)
        {
            return EditWay.NONE;
        }
        // Nor a forwarded one: its words are those of whom its line names, ours and a note's too (inbox #154).
        if (f.forwarded)
        {
            return EditWay.NONE;
        }
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 1): nor any row of a whole of a group whose map went, its
        // first part, a part after it, or one that waits as its rest: 0x41 names one message, and the map that went
        // names the bytes and the hash of the parts.
        if (f.whole)
        {
            return EditWay.NONE;
        }
        if (f.saved)
        {
            return EditWay.LOCAL;
        }
        if (f.failed)
        {
            return EditWay.NONE;
        }
        if (f.queued)
        {
            return EditWay.IN_PLACE;
        }
        if (!f.reached || !f.addressed || (f.ageMs >= EDIT_WINDOW_MS))
        {
            return EditWay.NONE;
        }
        return EditWay.PACKET;
    }

    /** What the rule knows of {@code m}, a row of a chat with a person or of Saved Messages, at {@code nowMs}. */
    static EditFacts directEditFacts(final Message m, final long nowMs)
    {
        final EditFacts f = new EditFacts();
        f.saved = FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
        f.ours = m.direction == 1;
        f.text = (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value) && !isLocalCallLogRow(m)
                 && !isLocation(directEditBody(m.text));
        f.wordsApart = editedDirectText(m, "") != null;
        f.forwarded = isForwarded(directEditBody(m.text));
        f.failed = MessageDeliveryRetryHelper.isDirectFailed(m);
        final boolean hashed = (m.msg_idv3_hash != null) && (m.msg_idv3_hash.length() >= 64);
        // As the tray tells a text that never left (AirChatPanel.neverLeft): no message id and no hash yet.
        f.queued = !m.read && !f.failed && (m.message_id < 0L) && !hashed;
        f.chunked = MessageChunker.needsChunks(m.text) || (!hashed && MessageChunker.shouldChunk(m.text));
        f.reached = m.read;
        f.addressed = hashed;
        f.ageMs = nowMs - m.sent_timestamp;
        return f;
    }

    /** What the rule knows of {@code gm}, a row of a group, at {@code nowMs}. */
    static EditFacts groupEditFacts(final GroupMessage gm, final long nowMs)
    {
        final EditFacts f = new EditFacts();
        f.ours = gm.direction == 1;
        f.text = (gm.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value)
                 && !isLocation(groupEditBody(gm.text));
        f.groupPrivate = gm.private_message != 0;
        f.wordsApart = editedGroupText(gm, "") != null;
        f.forwarded = isForwarded(groupEditBody(gm.text));
        // Waiting for the group, never handed to it (HelperGroup.send_group_text_message_resilient).
        f.queued = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(gm.message_id_tox);
        final boolean identified = !f.queued && (gm.message_id_tox != null) && (gm.message_id_tox.length() == 8);
        f.failed = !f.queued && MessageDeliveryRetryHelper.isGroupFailed(gm);
        f.reached = identified;
        f.addressed = identified;
        f.whole = gm.whole_first > 0L;
        f.ageMs = nowMs - gm.sent_timestamp;
        return f;
    }

    static EditWay directEditWay(final Message m, final long nowMs)
    {
        return (m == null) ? EditWay.NONE : editWay(directEditFacts(m, nowMs));
    }

    static EditWay groupEditWay(final GroupMessage gm, final long nowMs)
    {
        return (gm == null) ? EditWay.NONE : editWay(groupEditFacts(gm, nowMs));
    }

    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): the way of an edit in the chat of its group: none in a
     * group we left, where nothing goes; else the rule's ({@link #groupEditWay}, the vectors' rule, which knows no group).
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): none of a text of a topic closed to us
     * (ForumTopicScreens.closedToUs). The edit of a text of a topic carries its block, which it keeps as the markup
     * before its words (editedGroupText), and the block counts in the 1300 bytes of the packet (12.2 rule 3).
     * KHANDAQ (GRP-16, rule 11): none of a message that reads as an event, taken or not: an event takes no edit.
     */
    static EditWay groupEditWayHere(final GroupMessage gm, final long nowMs)
    {
        return (gm == null || !HelperGroup.group_takes_our_messages(gm.group_identifier)
                || ForumTopicScreens.closedToUs(gm.group_identifier, gm.forum_topic)
                || (ForumTopicRules.readEvent(gm.text).event != null)) ? EditWay.NONE : groupEditWay(gm, nowMs);
    }

    /**
     * Whether the menu of a message, and the Select bar, offer Edit for {@code way} (docs/MESSAGE-MENU.md 2.2: never
     * offered to be refused on the tap): whenever the rule gives a way.
     */
    static boolean menuOffersEdit(final EditWay way)
    {
        return way != EditWay.NONE;
    }

    /** What a Save of an edit came to (docs/MESSAGE-TIME-AND-EDITS.md 3.2). */
    enum SaveOutcome
    {
        /** The words changed: on this device, where the text waits, or by the edit packet. */
        SAVED,
        /** Over the limit of its way: the edit stays open to be shortened. */
        TOO_LONG,
        /** The rule gives no way any more: nothing goes, the field keeps the words to send as a new message. */
        NO_WAY,
        /** The way was there and the change could not be made. */
        FAILED
    }

    /** How many times, and how far apart, a change in place waits for a pass of a group's queue to end. */
    static final int IN_PLACE_TRIES = 20;
    static final long IN_PLACE_PAUSE_MS = 25L;

    /**
     * Save of an edit of {@code edited}, a text of ours to a person or a note, with {@code newText} (the words with the
     * markup before them kept): the rule is asked again on the row as it is now, and its way taken (3.2): a note
     * changes here; a text that never left changes where it waits, under the lock its queue sends under
     * (AirChatPanel.UNSENT_LOCK), so it never leaves in between with its old words; one that reached them goes as the
     * edit packet.
     */
    static SaveOutcome saveDirectEdit(final long friendNumber, @Nullable final Message edited,
                                      @Nullable final String newText)
    {
        if ((edited == null) || (newText == null))
        {
            return SaveOutcome.FAILED;
        }
        final Message now = reread(edited);
        switch (directEditWay(now, System.currentTimeMillis()))
        {
            case LOCAL:
                return editLocalDirectMessage(now, newText) ? SaveOutcome.SAVED : SaveOutcome.FAILED;
            case IN_PLACE:
            {
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1, rule 1): the limit of an edit, as by the packet.
                if (isDirectEditTooLong(now.tox_friendpubkey, newText))
                {
                    return SaveOutcome.TOO_LONG;
                }
                synchronized (AirChatPanel.UNSENT_LOCK)
                {
                    final Message waiting = reread(now);
                    if (directEditWay(waiting, System.currentTimeMillis()) == EditWay.IN_PLACE)
                    {
                        orma.updateMessage().idEq(waiting.id).text(newText).execute();
                        // The tray and the list of chats, and its row in the log when it stands there.
                        AirRepository.requestRefresh();
                        HelperMessage.update_single_message_from_messge_id(waiting.id, true);
                        return SaveOutcome.SAVED;
                    }
                }
                // It left meanwhile: the way it has now.
                return saveDirectEditByPacket(friendNumber, reread(now), newText);
            }
            case PACKET:
                return saveDirectEditByPacket(friendNumber, now, newText);
            case NONE:
            default:
                return SaveOutcome.NO_WAY;
        }
    }

    private static SaveOutcome saveDirectEditByPacket(final long friendNumber, final Message m, final String newText)
    {
        if (directEditWay(m, System.currentTimeMillis()) != EditWay.PACKET)
        {
            return SaveOutcome.NO_WAY;
        }
        if (isDirectEditTooLong(m.tox_friendpubkey, newText))
        {
            return SaveOutcome.TOO_LONG;
        }
        return sendOwnFriendEdit(friendNumber, m, newText) ? SaveOutcome.SAVED : SaveOutcome.FAILED;
    }

    /** {@link #saveGroupEdit(long, GroupMessage, String, boolean)} of an edit not opened on a picture. */
    static SaveOutcome saveGroupEdit(final long groupNumber, @Nullable final GroupMessage edited,
                                     @Nullable final String newText)
    {
        return saveGroupEdit(groupNumber, edited, newText, false);
    }

    /**
     * As {@link #saveDirectEdit}, in a group: a text that never left changes between two passes of the group's queue
     * (HelperGroup.run_with_pending_flush), asked again for a moment while a pass runs; one that went, by the packet.
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): a caption that waits, each row of it, within one message of
     * the group; {@code caption}, the edit was opened on its picture (ChatReplyPreviewController.isCaptionEditActive),
     * else its row is read as the database dates it (GroupCaptionRows).
     */
    static SaveOutcome saveGroupEdit(final long groupNumber, @Nullable final GroupMessage edited,
                                     @Nullable final String newText, final boolean caption)
    {
        if ((edited == null) || (newText == null))
        {
            return SaveOutcome.FAILED;
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 11): no edit makes an event. New words that read as one
        // change nothing and send nothing, by the packet or where the text waits, from where it would go as an event.
        if (ForumTopicRules.readEvent(newText).event != null)
        {
            return SaveOutcome.FAILED;
        }
        final GroupMessage now = reread(edited);
        switch (groupEditWayHere(now, System.currentTimeMillis()))
        {
            case IN_PLACE:
            {
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): a caption goes with its file in messages of its
                // own and is never a whole (7.1): each row of it within one message of the group. Its rows are read
                // only for words past one message.
                if (isGroupCaptionInPlaceEditTooLong(newText) && (caption || GroupCaptionRows.isCaptionRow(now)))
                {
                    return SaveOutcome.TOO_LONG;
                }
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): its words held to the 4096 units of a new message,
                // the markup it keeps not counted; it goes whole or as its parts, as a new one does (GroupWholeSend).
                if (isGroupInPlaceEditTooLong(newText))
                {
                    return SaveOutcome.TOO_LONG;
                }
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): under rule 7 a caption that waits for
                // its file's first BEGIN changes only within the room of that BEGIN's fields, with its other rows.
                if (GroupCaptionFields.editHasNoRoom(groupNumber, now, newText))
                {
                    return SaveOutcome.TOO_LONG;
                }
                final boolean[] changed = {false};
                for (int i = 0; i < IN_PLACE_TRIES; i++)
                {
                    if (HelperGroup.run_with_pending_flush(now.group_identifier, () -> {
                        final GroupMessage waiting = reread(now);
                        if (groupEditWay(waiting, System.currentTimeMillis()) == EditWay.IN_PLACE)
                        {
                            orma.updateGroupMessage().idEq(waiting.id).text(newText).execute();
                            changed[0] = true;
                        }
                    }))
                    {
                        if (changed[0])
                        {
                            // Its row in the log of the group, and the list of chats.
                            AirRepository.requestRefresh();
                            updateGroupMessageInUi(reread(now));
                            return SaveOutcome.SAVED;
                        }
                        // It went to the group meanwhile: the way it has now.
                        return saveGroupEditByPacket(groupNumber, reread(now), newText);
                    }
                    sleepQuietly(IN_PLACE_PAUSE_MS);
                }
                return SaveOutcome.FAILED;
            }
            case PACKET:
                return saveGroupEditByPacket(groupNumber, now, newText);
            case LOCAL:
            case NONE:
            default:
                return SaveOutcome.NO_WAY;
        }
    }

    private static SaveOutcome saveGroupEditByPacket(final long groupNumber, final GroupMessage gm,
                                                     final String newText)
    {
        if (groupEditWayHere(gm, System.currentTimeMillis()) != EditWay.PACKET)
        {
            return SaveOutcome.NO_WAY;
        }
        if (utf8(newText) > MAX_EDIT_TEXT_BYTES)
        {
            return SaveOutcome.TOO_LONG;
        }
        return sendOwnGroupEdit(groupNumber, gm, newText) ? SaveOutcome.SAVED : SaveOutcome.FAILED;
    }

    // ---- KHANDAQ (ANR, 16.12.2026): a Save of an edit, off the main thread ----

    /**
     * The thread every Save of an edit runs on, one after another in the order they were asked. A Save reads its row
     * again, may wait for AirChatPanel.UNSENT_LOCK, which the queue of waiting texts holds while it sends
     * (TrifaToxService), or for the passes of a group's queue (IN_PLACE_TRIES x IN_PLACE_PAUSE_MS), writes the row and
     * may send the edit packet: all of it on the main thread before, where a long write of another thread held it.
     */
    static final ExecutorService SAVE_THREAD = Executors.newSingleThreadExecutor(r -> {
        final Thread thread = new Thread(r, "kq-edit-save");
        thread.setDaemon(true);
        return thread;
    });

    /** What a screen does with the outcome of a Save, on the main thread. */
    interface SaveDone
    {
        void saved(SaveOutcome outcome);
    }

    /** A Save asked of an edit: its number, in the order asked, and the words it saves. */
    private static final class SaveAsked
    {
        final long number;
        @Nullable
        final String text;

        SaveAsked(final long number, @Nullable final String text)
        {
            this.number = number;
            this.text = text;
        }
    }

    /** The newest Save asked of each edit ("d" or "g" and its row) that has not ended yet. Main thread only. */
    private static final Map<String, SaveAsked> SAVES_ASKED = new HashMap<>();
    private static long saves_asked = 0L;

    /**
     * {@link #saveDirectEdit} on {@link #SAVE_THREAD}. {@code done} has the outcome on the main thread, while
     * {@code screen} is there, this edit is still the one open (ChatReplyPreviewController) and no newer Save of it
     * was asked meanwhile, whose outcome is the one that counts. Main thread. False: these words of this edit are being
     * saved already, and nothing more is asked; other words are saved after them, in turn.
     */
    static boolean saveDirectEditLater(final Activity screen, @Nullable final String friendPubkey,
                                       @Nullable final Message edited, @Nullable final String newText,
                                       final SaveDone done)
    {
        final long row = (edited == null) ? -1L : edited.id;
        return saveLater(screen, "d" + row, newText,
                         () -> saveDirectEdit(friendNumberOf(friendPubkey), edited, newText), () -> {
                    final Message open = ChatReplyPreviewController.peekEditDirect();
                    return (open != null) && (open.id == row);
                }, done);
    }

    /** As {@link #saveDirectEditLater}, for {@link #saveGroupEdit}. */
    static boolean saveGroupEditLater(final Activity screen, @Nullable final GroupMessage edited,
                                      @Nullable final String newText, final SaveDone done)
    {
        final long row = (edited == null) ? -1L : edited.id;
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): whether it was opened on the caption of a picture, taken
        // here, on the main thread, where the edit is.
        final boolean caption = ChatReplyPreviewController.isCaptionEditActive();
        return saveLater(screen, "g" + row, newText,
                         () -> saveGroupEdit(groupNumberOf(edited), edited, newText, caption), () -> {
                    final GroupMessage open = ChatReplyPreviewController.peekEditGroup();
                    return (open != null) && (open.id == row);
                }, done);
    }

    private static boolean saveLater(final Activity screen, final String edit, @Nullable final String newText,
                                     final Callable<SaveOutcome> save, final BooleanSupplier stillOpen,
                                     final SaveDone done)
    {
        final SaveAsked newest = SAVES_ASKED.get(edit);
        if ((newest != null) && Objects.equals(newest.text, newText))
        {
            return false;
        }
        final SaveAsked asked = new SaveAsked(++saves_asked, newText);
        SAVES_ASKED.put(edit, asked);
        SAVE_THREAD.execute(() -> {
            SaveOutcome outcome;
            try
            {
                outcome = save.call();
            }
            catch (Throwable t)
            {
                Log.i(TAG, "saveLater:EE:" + t.getMessage());
                outcome = SaveOutcome.FAILED;
            }
            final SaveOutcome ended = outcome;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (SAVES_ASKED.get(edit) != asked)
                {
                    return; // a newer Save of this edit has the last word
                }
                SAVES_ASKED.remove(edit);
                if (!screen.isFinishing() && !screen.isDestroyed() && stillOpen.getAsBoolean())
                {
                    done.saved(ended);
                }
            });
        });
        return true;
    }

    /** toxcore's number of the friend, asked on the Save's thread; -1 with none (or no toxcore). */
    private static long friendNumberOf(@Nullable final String friendPubkey)
    {
        try
        {
            return (friendPubkey == null) ? -1L : HelperFriend.tox_friend_by_public_key__wrapper(friendPubkey);
        }
        catch (Throwable t)
        {
            return -1L;
        }
    }

    /** toxcore's number of the group of the text, asked on the Save's thread; -1 with none (or no toxcore). */
    private static long groupNumberOf(@Nullable final GroupMessage edited)
    {
        try
        {
            return (edited == null) ? -1L : HelperGroup.tox_group_by_groupid__wrapper(edited.group_identifier);
        }
        catch (Throwable t)
        {
            return -1L;
        }
    }

    /** Why a text has no way of an edit now, in the words Android said for it before (3.2). */
    static int noWayReason(final EditFacts f)
    {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 1): a row of a whole that went is never edited, whatever comes.
        if (!f.ours || !f.text || f.groupPrivate || !f.wordsApart || f.forwarded || f.whole)
        {
            return R.string.chat_edit_failed;
        }
        if (f.ageMs >= EDIT_WINDOW_MS)
        {
            return R.string.chat_edit_blocked_too_old;
        }
        return f.reached ? R.string.chat_edit_blocked_unsupported : R.string.chat_edit_blocked_not_delivered;
    }

    private static Message reread(final Message m)
    {
        try
        {
            final List<Message> rows = orma.selectFromMessage().idEq(m.id).toList();
            return ((rows != null) && !rows.isEmpty()) ? rows.get(0) : m;
        }
        catch (Exception e)
        {
            return m;
        }
    }

    private static GroupMessage reread(final GroupMessage gm)
    {
        try
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(gm.id).toList();
            return ((rows != null) && !rows.isEmpty()) ? rows.get(0) : gm;
        }
        catch (Exception e)
        {
            return gm;
        }
    }

    private static int utf8(final String text)
    {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void sleepQuietly(final long ms)
    {
        try
        {
            Thread.sleep(ms);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): whether a text of ours that waits for its group is too long to
     * change in place: its words hold more than the MAX_EDIT_TEXT_CHARS of a new message, the reply header and the
     * mention block it keeps not counted. It held the bytes of one message of the group, the markup counted.
     */
    static boolean isGroupInPlaceEditTooLong(@Nullable final String newText)
    {
        return (newText != null) && (groupEditBody(newText).length() > MAX_EDIT_TEXT_CHARS);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): whether {@code newText}, the words of a caption that waits for
     * its group with the markup it keeps, holds more than one message of the group: its bytes as the native layer
     * hands them to toxcore (AirUtf8Limit.nativeLength), as the queue cuts it (GroupWholeSend.partsOf), against 1372.
     */
    static boolean isGroupCaptionInPlaceEditTooLong(@Nullable final String newText)
    {
        return (newText != null) && (AirUtf8Limit.nativeLength(newText) > AirGroupModel.COMPOSE_LIMIT_BYTES);
    }

    /**
     * KHANDAQ (Khandaq Testers 8253): whether a correction of a 1:1 text is too long to save. A note in Saved
     * Messages stays on this device, so its correction keeps no limit (docs/LONG-TEXTS.md section 5). The limit used
     * to be checked before the chat was, so a long note could be written but not corrected.
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): a correction to a contact holds at most MAX_EDIT_TEXT_CHARS of words,
     * the markup before them not counted, and goes in the packets 186 it fits (buildFriendEditPackets); it held
     * MAX_EDIT_TEXT_BYTES, the markup counted, as one packet of version 1 carries.
     */
    static boolean isDirectEditTooLong(final String friendPubkey, final String newText)
    {
        if ((newText == null) || FavoritesChatHelper.isFavoritesChat(friendPubkey))
        {
            return false;
        }
        return (directEditBody(newText).length() > MAX_EDIT_TEXT_CHARS)
               || (newText.getBytes(StandardCharsets.UTF_8).length > EditSlices.TEXT_BYTES_MAX);
    }

    static int directEditBlockReason(final Message m, final long nowMs)
    {
        // Saved Messages: purely local edit, always allowed. A note whose markup cannot be told apart from its words
        // is edited as notes always were: the words become the whole note (savedDirectText).
        if (FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
        {
            return 0;
        }
        // KHANDAQ (owner, 28.11): a reply is edited like any text, its header stays; only markup that cannot be told
        // apart from the words would be lost, so such a text to a contact is not edited
        if (editedDirectText(m, "") == null)
        {
            return R.string.chat_edit_failed;
        }
        // the 48h window first: past it nothing else matters, and "after delivery" would be a promise
        // that never comes true for an old message still waiting in the queue
        if ((nowMs - m.sent_timestamp) >= EDIT_WINDOW_MS)
        {
            return R.string.chat_edit_blocked_too_old;
        }
        // KHANDAQ (task 50, MESSAGE-TIME-AND-EDITS.md version 9): a text that went whole in chunks has its hash as any
        // other, and its edit goes as the packets 186 of version 2 past 1300 bytes: no more "too long" for it.
        // network edit needs the msgv3 hash to address the original
        if (m.msg_idv3_hash == null || m.msg_idv3_hash.length() < 64)
        {
            // still queued (the hash is assigned when it is actually sent), or delivered to a client
            // that only speaks plain Tox messages
            return m.read ? R.string.chat_edit_blocked_unsupported : R.string.chat_edit_blocked_not_delivered;
        }
        return 0;
    }

    /** The "Missed call" style lines HelperCall.logCallEvent writes as our own text rows — not messages. */
    static boolean isLocalCallLogRow(final Message m)
    {
        return (m.resend_count == HelperCall.LOCAL_CALL_LOG_RESEND_COUNT) && (m.message_id == -1);
    }

    static int groupEditBlockReason(final GroupMessage gm, final long nowMs)
    {
        // KHANDAQ (owner, 28.11): replies and mentions are edited too, their markup stays (editedGroupText)
        if (editedGroupText(gm, "") == null)
        {
            return R.string.chat_edit_failed;
        }
        if ((nowMs - gm.sent_timestamp) >= EDIT_WINDOW_MS)
        {
            return R.string.chat_edit_blocked_too_old;
        }
        if (gm.message_id_tox == null || gm.message_id_tox.length() != 8
            || HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(gm.message_id_tox))
        {
            return R.string.chat_edit_blocked_not_delivered;
        }
        return 0;
    }

    private static Message selectedOwnDirectText()
    {
        try
        {
            if (MainActivity.selected_messages.size() == 1
                && MainActivity.selected_messages_text_only.size() == 1)
            {
                final long id = MainActivity.selected_messages.iterator().next();
                final List<Message> rows = orma.selectFromMessage().idEq(id).toList();
                if (rows != null && !rows.isEmpty() && rows.get(0).direction == 1
                    && !isLocalCallLogRow(rows.get(0)) && !isLocation(directEditBody(rows.get(0).text)))
                {
                    return rows.get(0);
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return null;
    }

    private static GroupMessage selectedOwnGroupText()
    {
        try
        {
            if (MainActivity.selected_group_messages.size() == 1
                && MainActivity.selected_group_messages_text_only.size() == 1)
            {
                final long id = MainActivity.selected_group_messages.iterator().next();
                final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
                if (rows != null && !rows.isEmpty() && rows.get(0).direction == 1
                    && rows.get(0).private_message == 0 && !isLocation(groupEditBody(rows.get(0).text)))
                {
                    return rows.get(0);
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return null;
    }

    static void editSelectedDirectMessage(final android.content.Context context)
    {
        try
        {
            if (MainActivity.selected_messages.size() != 1)
            {
                return;
            }
            final long id = MainActivity.selected_messages.iterator().next();
            final List<Message> rows = orma.selectFromMessage().idEq(id).toList();
            if (rows != null && !rows.isEmpty())
            {
                ChatReplyPreviewController.startEditDirectMessage(context, rows.get(0));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    static void editSelectedGroupMessage(final android.content.Context context)
    {
        try
        {
            if (MainActivity.selected_group_messages.size() != 1)
            {
                return;
            }
            final long id = MainActivity.selected_group_messages.iterator().next();
            final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
            if (rows != null && !rows.isEmpty())
            {
                ChatReplyPreviewController.startEditGroupMessage(context, rows.get(0));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    /** Local-only edit for Saved Messages (no network). */
    static boolean editLocalDirectMessage(final Message m, final String newText)
    {
        try
        {
            final long editTs = System.currentTimeMillis() / 1000;
            // KHANDAQ (inbox #185): a note of Saved Messages keeps its words before too (EditHistoryBook).
            final EditHistoryBook.Was was = EditHistoryBook.was(m);
            orma.updateMessage().idEq(m.id).
                    text(newText).
                    edited(true).
                    edited_timestamp(editTs).
                    execute();
            EditHistoryBook.keep(was, newText);
            m.text = newText;
            m.edited = true;
            m.edited_timestamp = editTs;
            HelperMessage.update_single_message(m, true);
            return true;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    // =============================================================================================
    // KHANDAQ (owner, 28.11): an edit changes the words; the markup before them stays byte for byte
    // =============================================================================================

    /** The words of an own 1:1 text, as the editor holds them: without the reply header. */
    static String directEditBody(@Nullable final String rawText)
    {
        return MessageReplyHelper.parse(rawText).bodyText;
    }

    /** The words of an own group text, as the editor holds them: without the reply header and the mention block. */
    static String groupEditBody(@Nullable final String rawText)
    {
        return GroupMentionHelper.parse(rawText).bodyText;
    }

    /**
     * Everything the text holds before its words, byte for byte: the reply header, a mention block, whatever else
     * the parser keeps out of the words; empty for a plain text. Null when the words are not the end of the text
     * (markup this build cannot read, cleaned before it is shown), so an edit could not keep the markup.
     */
    @Nullable
    static String keptMarkup(@Nullable final String rawText, @Nullable final String body)
    {
        final String raw = (rawText == null) ? "" : rawText;
        if ((body == null) || !raw.endsWith(body))
        {
            return null;
        }
        return raw.substring(0, raw.length() - body.length());
    }

    /** What an edit of this 1:1 text saves and sends: its markup and the new words; null when it cannot keep it. */
    @Nullable
    static String editedDirectText(@Nullable final Message m, final String newBody)
    {
        if (m == null)
        {
            return null;
        }
        final String markup = keptMarkup(m.text, directEditBody(m.text));
        return (markup == null) ? null : markup + newBody;
    }

    /**
     * What saving an edit of this 1:1 text writes: editedDirectText; for a note in Saved Messages whose markup cannot
     * be kept, the new words as the whole note, as notes were edited before replies could be (a note stays on this
     * device, and nothing reads its markup but this screen).
     */
    @Nullable
    static String savedDirectText(@Nullable final String friendPubkey, @Nullable final Message m,
                                  final String newBody)
    {
        final String edited = editedDirectText(m, newBody);
        if ((edited == null) && (m != null) && FavoritesChatHelper.isFavoritesChat(friendPubkey))
        {
            return newBody;
        }
        return edited;
    }

    /** What an edit of this group text saves and sends: its markup and the new words; null when it cannot keep it. */
    @Nullable
    static String editedGroupText(@Nullable final GroupMessage gm, final String newBody)
    {
        if (gm == null)
        {
            return null;
        }
        final String markup = keptMarkup(gm.text, groupEditBody(gm.text));
        return (markup == null) ? null : markup + newBody;
    }

    /**
     * New words that equal the old ones as the field sends them: the edit saves nothing. KHANDAQ (task 27): the field
     * drops the emoji the rules remove (KhandaqEmojiShown.FieldFilter), so old words left as they were are the old ones
     * without them, as on iOS (ChatMessageEditor); an edit that only lost them is no edit.
     */
    static boolean isUnchangedBody(@Nullable final String oldBody, final String newBody)
    {
        return HelperGeneric.normalize_chat_input_text(oldBody).equals(newBody)
               || HelperGeneric.normalize_chat_input_text(KhandaqEmojiRules.typed(oldBody)).equals(newBody);
    }

    /**
     * KHANDAQ (14.12.2026, inbox #154, docs/MESSAGE-TIME-AND-EDITS.md 3.1, 1): whether the words of a text, after the
     * markup of a reply and a mention block, open with the header lines of a forward, as the chat reads them for the
     * line "Forwarded from" over the words (AirForward.of).
     */
    static boolean isForwarded(@Nullable final String body)
    {
        return AirForward.of(body) != null;
    }

    /** A place sent as a message is drawn as a map, not as words to correct. */
    private static boolean isLocation(@Nullable final String body)
    {
        return HelperLocationMessage.parse(body) != null;
    }

    // =============================================================================================
    // KHANDAQ (task 24): the caption of a photo, a video, a file or an album, edited from its menu
    // =============================================================================================

    /**
     * The caption the menu of a picture of ours edits: {@code row}, the text the chat draws under it (its album's under
     * an album), when it is ours and a text the edit takes (not a call line, not a place); null otherwise. Whether it
     * may be edited now is asked when Edit is tapped, as for a text (directEditBlockReason).
     */
    @Nullable
    static Message ownDirectCaption(@Nullable final Object row)
    {
        if (!(row instanceof Message))
        {
            return null;
        }
        final Message m = (Message) row;
        final boolean text = m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        return (text && m.direction == 1 && !isLocalCallLogRow(m) && !isLocation(directEditBody(m.text))) ? m : null;
    }

    /** As {@link #ownDirectCaption}, in a group: not a private message either. */
    @Nullable
    static GroupMessage ownGroupCaption(@Nullable final Object row)
    {
        if (!(row instanceof GroupMessage))
        {
            return null;
        }
        final GroupMessage m = (GroupMessage) row;
        final boolean text = m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        return (text && m.direction == 1 && m.private_message == 0 && !isLocation(groupEditBody(m.text))) ? m : null;
    }

    /** Edit in the menu of a picture whose caption is ours: the field takes the caption, or says why it cannot. */
    static void editDirectCaption(final android.content.Context context, final Message caption)
    {
        // KHANDAQ (X-9): by the rule, as a text: the menu offered Edit only with a way.
        final EditFacts f = directEditFacts(caption, System.currentTimeMillis());
        final int reason = (editWay(f) != EditWay.NONE) ? 0 : noWayReason(f);
        if (reason != 0)
        {
            AirComposerNotice.say(context.getString(reason), false);
            return;
        }
        ChatReplyPreviewController.startEditDirectMessage(context, caption, true);
    }

    /** As {@link #editDirectCaption}, in a group. */
    static void editGroupCaption(final android.content.Context context, final GroupMessage caption)
    {
        // KHANDAQ (GRP-19): nothing goes from a group we left.
        if (!HelperGroup.group_takes_our_messages(caption.group_identifier))
        {
            AirComposerNotice.say(context.getString(R.string.group_send_left_group), false);
            return;
        }
        final EditFacts f = groupEditFacts(caption, System.currentTimeMillis());
        final int reason = (editWay(f) != EditWay.NONE) ? 0 : noWayReason(f);
        if (reason != 0)
        {
            AirComposerNotice.say(context.getString(reason), false);
            return;
        }
        ChatReplyPreviewController.startEditGroupMessage(context, caption, true);
    }

    /**
     * A caption saved empty goes as Delete takes a text of ours: for both (packet 187), from Saved Messages on this
     * device alone. An edit carries words, and the other clients drop an empty one (the owner's decision D3,
     * 06.12.2026).
     */
    static void removeDirectCaption(final android.content.Context context, final Message caption)
    {
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages_text_only.clear();
        MainActivity.selected_messages_incoming_file.clear();
        MainActivity.selected_messages.add(caption.id);
        HelperMessage.delete_selected_messages(context, true, false, "deleting Messages ...",
                                               !FavoritesChatHelper.isFavoritesChat(caption.tox_friendpubkey));
        MainActivity.selected_messages.clear();
    }

    /**
     * KHANDAQ (task 27, docs/DESIGN-emoji.md): whether a caption saved empty goes (removeDirectCaption,
     * removeGroupCaption): only when its words, without the emoji the rules remove, had something. The field never
     * holds a removed emoji (KhandaqEmojiShown.FieldFilter), so a caption of removed emoji alone opens empty; saved so,
     * it is unchanged, as on iOS (ChatMessageEditor), and never deleted for everyone.
     *
     * @param body the caption's words, as directEditBody or groupEditBody reads them
     */
    static boolean emptySaveRemoves(@Nullable final String body)
    {
        return body != null && !KhandaqEmojiRules.isBlank(KhandaqEmojiRules.typed(body));
    }

    /** As {@link #removeDirectCaption}, in a group: a text of ours goes for everyone (0x42). */
    static void removeGroupCaption(final android.content.Context context, final GroupMessage caption)
    {
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages_text_only.clear();
        MainActivity.selected_group_messages_incoming_file.clear();
        MainActivity.selected_group_messages.add(caption.id);
        HelperConference.delete_selected_group_messages(context, true, "deleting Messages ...");
        MainActivity.selected_group_messages.clear();
    }

    // =============================================================================================
    // helpers
    // =============================================================================================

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

    private static byte[] hexToBytes(final String hex)
    {
        if (hex == null || (hex.length() % 2) != 0)
        {
            return null;
        }
        try
        {
            final int len = hex.length() / 2;
            final byte[] out = new byte[len];
            for (int i = 0; i < len; i++)
            {
                out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        }
        catch (Exception e)
        {
            return null;
        }
    }
}
