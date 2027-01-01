package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 57, NOT-06, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): where rows from a push are wired into
 * the app, pinned on the sources: each is a line that a merge resolved the easy way would drop while every message still
 * arrives. The text that comes takes its row before it is stored, a copy of it is told by a row that is no row from a
 * push, and a text that took a row does not notify again; a row from a push is no anchor of a read receipt; the FCM
 * service keeps a text's preview before it looks at a call, a mute or the chat on the screen; the profile takes the
 * previews in as it opens; a contact deleted and a profile wiped take theirs along; a delete for everyone counts its
 * key before it looks for its row; a text of ours that waits goes, wakes and is deleted for everyone under one id. A
 * row from a push offers Copy only: no reaction, no reply, no Select, no swipe to reply; a backup holds none.
 */
public class PushRowsWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_text_that_comes_takes_its_row_before_it_is_stored_and_does_not_notify_again()
    {
        final String receive = method(read(TRIFA + "HelperGeneric.java"), "static void receive_incoming_message(", 4);
        final String text = receive.substring(receive.indexOf("if (msg_type == 0)"), receive.indexOf(
                "else if (msg_type == 1)"));
        // A copy is a row of theirs with its hash that is no row from a push.
        assertTrue(flat(text).contains(flat("directionEq(0).msg_idv3_hashEq( msgV3hash_hex_string).push_rowEq("
                                            + "PushRows.NONE).count();")));
        final int place = text.indexOf("DirectTextPlace.INCOMING.place(m, message_timestamp, link_ms,");
        final int take = text.indexOf("final Message taken = PushRows.take(m, PushPreviewSender.previewText(m.text), "
                                      + "System.currentTimeMillis());");
        final int kept = text.indexOf("m.is_new = m.is_new && taken.is_new;");
        final int quiet = text.indexOf("do_notification = false;", take);
        final int insert = text.indexOf("HelperMessage.insert_into_message_db(m,");
        final int notify = text.indexOf("if (do_notification)");
        final int refresh = text.indexOf("schedule_dm_chat_refresh_for_friend(m.tox_friendpubkey, db_result);");
        final int after = text.indexOf("PushRows.afterText(m.tox_friendpubkey);");
        assertTrue(place > 0);
        assertTrue("it takes its row after its place is known", take > place);
        assertTrue(kept > take && quiet > kept);
        assertTrue("and before it is stored", insert > quiet);
        assertTrue(notify > insert);
        assertTrue(after > refresh && refresh > notify);
        assertEquals("one take", text.indexOf("PushRows.take("), text.lastIndexOf("PushRows.take("));
    }

    @Test
    public void a_row_from_a_push_is_no_anchor_of_a_read_receipt()
    {
        final String of = method(read(TRIFA + "HelperMessageSeen.java"), "static Candidate of(final Message m)", 8);
        final int push = of.indexOf("|| PushRows.isPushRow(m))");
        assertTrue(push > 0);
        assertTrue(of.indexOf("return null;", push) > push);
        assertTrue(of.indexOf("return null;", push) < of.indexOf("TRIFA_MSG_TYPE_TEXT"));
    }

    @Test
    public void the_fcm_service_keeps_a_texts_preview_before_it_looks_at_a_call_a_mute_or_the_chat()
    {
        final String present = method(read(TRIFA + "PushPreviewReceiver.java"),
                                      "private static Outcome present(final Context context, final String senderHex,",
                                      4);
        final int open = present.indexOf("final byte[] plain = PushPreviewCrypto.open(key, preview);");
        final int unreadable = present.indexOf("return Outcome.UNREADABLE;", open);
        final int keep = present.indexOf("PushRows.keep(context, senderKey, pid, preview, plain.length, p);");
        assertTrue(open > 0 && unreadable > open && keep > unreadable);
        for (final String later : new String[]{"PushPreviewPayload.KIND_CALL.equals(p.kind)", "Outcome.MUTED",
                                               "Outcome.CHAT_OPEN"})
        {
            final int at = present.indexOf(later);
            assertTrue(later, at > keep);
        }
        final String wake = method(read(TRIFA + "PushPreviewReceiver.java"), "public static boolean onWake(", 4);
        assertTrue(wake.contains("present(context, data.get(DATA_SENDER), preview, data.get(DATA_PID))"));
        assertTrue(read(TRIFA + "PushPreviewReceiver.java").contains("static final String DATA_PID = \"khq_pid\";"));
    }

    @Test
    public void the_profile_takes_the_previews_in_as_it_opens()
    {
        final String open = method(read(TRIFA + "ProfileStore.java"), "private static Opened openOnce(", 4);
        final int imported = open.indexOf("markRestoredContacts(context);");
        final int in = open.indexOf("PushRows.importKept(context);");
        assertTrue(imported > 0 && in > imported);
    }

    @Test
    public void a_contact_deleted_and_a_profile_wiped_take_the_previews_that_wait()
    {
        final String store = read(TRIFA + "PushPreviewStore.java");
        assertTrue(flat(store).contains(flat("private static final String[] ALL_PREFS = {PREFS_MASTER, PREFS_PEERS, "
                                             + "PREFS_PRESENCE, PREFS_WAKE, PREFS_MUTED, PREFS_ALLOWED, "
                                             + "PushPreviewSeen.PREFS_SEEN, PushRows.PREFS};")));
        final String forget = method(store, "static void forgetFriend(final Context context, final String "
                                            + "friendPublicKey)", 4);
        assertTrue(forget.contains("PushRows.forgetSender(prefs(context, PushRows.PREFS), friend);"));
    }

    @Test
    public void a_delete_for_everyone_counts_its_key_before_it_looks_for_its_row()
    {
        final String delete = read(TRIFA + "HelperMessageDelete.java");
        final String incoming = method(delete, "static void handleIncomingFriendDelete(", 4);
        final int lock = incoming.indexOf("synchronized (PushRows.LOCK)");
        final int counted = incoming.indexOf("PushRows.deleted(senderPubkey, anchorHex, System.currentTimeMillis());");
        final int lookup = incoming.indexOf("orma.selectFromMessage().msg_idv3_hashEq(anchorHex)");
        final int tombstone = incoming.indexOf("pending_tombstones.put(");
        assertTrue(lock > 0 && counted > lock && lookup > counted && tombstone > lookup);
        final String own = method(delete, "static void sendOwnFriendDelete(final Message m)", 4);
        assertTrue(flat(own).contains(flat("final String anchorHex = isFile ? m.ft_id_anchor_hex : ((m.msg_idv3_hash "
                                           + "!= null) && (m.msg_idv3_hash.length() == 64)) ? m.msg_idv3_hash : "
                                           + "PushPreviewSender.waitingTextId(m);")));
    }

    @Test
    public void a_text_of_ours_that_waits_goes_wakes_and_is_deleted_under_one_id()
    {
        final String send = method(read(TRIFA + "TrifaToxService.java"),
                                   "static boolean send_waiting_row(final Message m_unsent, final long stamp_sec)", 4);
        assertTrue(flat(send).contains(flat("result = tox_friend_send_message_wrapper(m_unsent.tox_friendpubkey, 0, "
                                            + "m_unsent.text, stamp_sec, true, PushPreviewSender.waitingTextId("
                                            + "m_unsent), m_unsent.id);")));
        final String sender = read(TRIFA + "PushPreviewSender.java");
        final String wake = method(sender, "private static Preview forMessage(final byte[] key, final Message m)", 4);
        assertTrue(wake.contains("payload = PushPreviewPayload.text(previewText(m.text), waitingTextId(m), ownName(), "
                                 + "ts);"));
        // The tray takes back every text it cancels: one that never left by the id it waited under.
        final String tray = read(TRIFA + "AirChatPanel.java");
        final int cancel = tray.indexOf("for (final Message m : cancel.texts)");
        final int sent = tray.indexOf("HelperMessageDelete.sendOwnFriendDelete(m);", cancel);
        final int gone = tray.indexOf("TrifaToxService.orma.deleteFromMessage().idEq(m.id).execute();", cancel);
        assertTrue(cancel > 0 && sent > cancel && gone > sent);
        assertFalse("not only one that left", tray.substring(cancel, sent).contains("neverLeft"));
    }

    @Test
    public void a_row_from_a_push_offers_copy_only_and_no_reaction_reply_select_or_swipe()
    {
        final String popup = read(TRIFA + "AirMessagePopup.java");
        assertTrue(popup.contains("final boolean pushRow = PushRows.isPushRow(m);"));
        assertTrue(popup.contains("held.canReact = !pushRow && HelperMessageReaction.canReactToCurrentSelection();"));
        assertTrue(popup.contains("held.facts.pushRow = pushRow;"));
        assertTrue(popup.contains("held.facts.canReply = !pushRow && HelperReply.canReplyToCurrentSelection();"));
        final String chat = read(TRIFA + "MessageListActivity.java");
        assertTrue(chat.contains("if (!is_selected && (AutoDeleteFriend.isLine(message_) || "
                                 + "PushRows.isPushRow(message_)))"));
        assertTrue(chat.contains("if (AutoDeleteFriend.isLine(message_) || PushRows.isPushRow(message_))"));
        assertTrue(read(TRIFA + "MessageListFragment.java").contains("if (m == null || PushRows.isPushRow(m))"));
        final String reaction = method(read(TRIFA + "HelperMessageReaction.java"),
                                       "static boolean friendRowAddressable(final Message m)", 4);
        assertTrue(reaction.contains("if (m == null || PushRows.isPushRow(m))"));
        final String transcript = read(TRIFA + "AirTranscript.java");
        assertTrue(transcript.contains("bindRestComes(views, m, cut);"));
        final String status = method(transcript, "static AirConversationModel.EntryStatus statusOf(final Message m)", 4);
        assertTrue(status.indexOf("if (PushRows.isPushRow(m))") < status.indexOf("m.direction != 1"));
        assertTrue(status.contains("return AirConversationModel.EntryStatus.TRANSIT;"));
    }

    @Test
    public void a_row_from_a_push_has_no_end_of_its_own_and_no_backup_holds_it()
    {
        final String ends = read(TRIFA + "AutoDeleteFriend.java");
        assertTrue(ends.contains("final long[] end = endOf(m, held(m.tox_friendpubkey), pushRow ? null : "
                                 + "pendingFor(m, false));"));
        assertTrue(flat(ends).contains(flat("(m.direction == 0) && !PushRows.isPushRow(m) ? pendingFor(m, true) : "
                                            + "null);")));
        assertTrue(flat(read(TRIFA + "AndroidBackupSource.java")).contains(flat(
                "if (AutoDeleteFriend.isLine(m)) { continue; } // KHANDAQ (task 57): nor a row from a push, which "
                + "waits for its message (PUSH_PREVIEWS.md). if (PushRows.isPushRow(m)) { continue; }")));
    }

    // ---- helpers ----

    /** The text of the method that starts with signature, up to its closing brace at {@code indent} spaces. */
    private static String method(final String source, final String signature, final int indent)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final String close = "\n" + " ".repeat(indent) + "}\n";
        final int end = source.indexOf(close, start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    /** Whitespace made one space, and none after an opening or before a closing parenthesis. */
    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")").replace(". ", ".");
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(path + ": " + e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
