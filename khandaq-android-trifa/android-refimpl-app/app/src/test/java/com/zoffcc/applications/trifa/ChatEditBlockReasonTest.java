package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.khandaq.messenger.R;

import static com.zoffcc.applications.trifa.HelperMessageEdit.EDIT_WINDOW_MS;
import static com.zoffcc.applications.trifa.HelperMessageEdit.directEditBlockReason;
import static com.zoffcc.applications.trifa.HelperMessageEdit.groupEditBlockReason;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA 02.10, "not everyone can edit messages", Galaxy A55) — why a given own text cannot be
 * edited. The Edit action used to vanish silently in each of these cases, which read as the feature being
 * absent on that phone; it is now always offered for an own text and the tap names the reason.
 */
public class ChatEditBlockReasonTest
{
    private static final long NOW = 1_790_000_000_000L;
    private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private static Message own(final String text, final String hash, final boolean read, final long sentAgoMs)
    {
        final Message m = new Message();
        m.direction = 1;
        m.tox_friendpubkey = "A1B2";
        m.text = text;
        m.msg_idv3_hash = hash;
        m.read = read;
        m.sent_timestamp = NOW - sentAgoMs;
        return m;
    }

    private static GroupMessage ownGroup(final String messageIdTox, final long sentAgoMs)
    {
        final GroupMessage gm = new GroupMessage();
        gm.direction = 1;
        gm.text = "hello group";
        gm.message_id_tox = messageIdTox;
        gm.sent_timestamp = NOW - sentAgoMs;
        return gm;
    }

    @Test
    public void a_delivered_msgv3_text_inside_the_window_is_editable()
    {
        assertEquals(0, directEditBlockReason(own("hello", HASH, true, 60_000), NOW));
    }

    @Test
    public void a_text_still_queued_for_an_offline_contact_waits_for_delivery()
    {
        // tox_friend_send_message_wrapper hands out the msgV3 hash only when it actually sends
        assertEquals(R.string.chat_edit_blocked_not_delivered, directEditBlockReason(own("hello", "", false, 60_000), NOW));
    }

    @Test
    public void a_text_delivered_as_a_plain_tox_message_cannot_be_addressed()
    {
        assertEquals(R.string.chat_edit_blocked_unsupported, directEditBlockReason(own("hello", "", true, 60_000), NOW));
    }

    @Test
    public void the_48_hour_window_is_enforced()
    {
        assertEquals(R.string.chat_edit_blocked_too_old,
                     directEditBlockReason(own("hello", HASH, true, EDIT_WINDOW_MS), NOW));
        assertEquals(0, directEditBlockReason(own("hello", HASH, true, EDIT_WINDOW_MS - 1), NOW));
    }

    @Test
    public void an_old_message_still_in_the_queue_is_too_old_not_waiting()
    {
        // "after delivery" would be a promise that never comes true once the window has passed
        assertEquals(R.string.chat_edit_blocked_too_old, directEditBlockReason(own("hello", "", false, EDIT_WINDOW_MS), NOW));
        assertEquals(R.string.chat_edit_blocked_too_old, groupEditBlockReason(ownGroup("00000000", EDIT_WINDOW_MS), NOW));
    }

    @Test
    public void call_log_lines_are_not_messages()
    {
        // HelperCall.logCallEvent writes "Missed call" and friends as our own text rows; Edit is not
        // offered on them at all (isOwnSingleTextSelection), instead of blaming the contact's app.
        final Message log = own("Missed call", "", true, 60_000);
        log.message_id = -1;
        log.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        assertEquals(true, HelperMessageEdit.isLocalCallLogRow(log));

        final Message queued = own("hello", "", false, 60_000);
        queued.message_id = -1;
        queued.resend_count = 0;
        assertEquals(false, HelperMessageEdit.isLocalCallLogRow(queued));
    }

    @Test
    public void a_text_that_went_whole_in_chunks_is_edited_by_its_hash()
    {
        // KHANDAQ (task 50, MESSAGE-TIME-AND-EDITS.md version 9, e11): a text that only chunks carry has its msgV3 hash
        // as any other, and its edit goes as the packets 186 of version 2; before, it had no edit.
        final StringBuilder longText = new StringBuilder();
        while (longText.length() <= ToxVars.TOX_MSGV3_MAX_MESSAGE_LENGTH)
        {
            longText.append("long text ");
        }
        final Message chunked = own(longText.toString(), HASH, true, 60_000);
        assertEquals(0, directEditBlockReason(chunked, NOW));
        assertEquals(HelperMessageEdit.EditWay.PACKET,
                     HelperMessageEdit.editWay(HelperMessageEdit.directEditFacts(chunked, NOW)));
    }

    @Test
    public void a_reply_is_edited_like_any_text_and_keeps_its_header()
    {
        // KHANDAQ (owner, 28.11): the words change, the reply header before them stays byte for byte.
        final String header = "[KQ|17|C397E117|1790954870517|Khandaq Demo]\nquoted text\n[KQ/end]\n";
        final Message reply = own(header + "my answer", HASH, true, 60_000);
        assertEquals(0, directEditBlockReason(reply, NOW));
        assertEquals("my answer", HelperMessageEdit.directEditBody(reply.text));
        assertEquals(header + "new words", HelperMessageEdit.editedDirectText(reply, "new words"));
        // The form without line breaks keeps its header the same way.
        final String oldForm = "[KQ|17|C397E117|1790954870517|Khandaq Demo]quoted text[KQ/end]";
        final Message oldReply = own(oldForm + "my answer", HASH, true, 60_000);
        assertEquals(0, directEditBlockReason(oldReply, NOW));
        assertEquals(oldForm + "new words", HelperMessageEdit.editedDirectText(oldReply, "new words"));
        // A text without markup: the new words are all of it.
        assertEquals("new words", HelperMessageEdit.editedDirectText(own("hello", HASH, true, 60_000), "new words"));
    }

    @Test
    public void a_group_text_keeps_its_reply_header_and_its_mention_block()
    {
        final String header = "[KQ|5|ABCDEF12|1790954870517|Amina]\nquoted\n[KQ/end]\n";
        final String mentions = "[KQ|m|ABCD1234:bilal][KQ/m]\n";
        final GroupMessage gm = ownGroup("1a2b3c4d", 60_000);
        gm.text = header + mentions + "@bilal see you";
        assertEquals(0, groupEditBlockReason(gm, NOW));
        assertEquals("@bilal see you", HelperMessageEdit.groupEditBody(gm.text));
        assertEquals(header + mentions + "@bilal at five", HelperMessageEdit.editedGroupText(gm, "@bilal at five"));
        gm.text = mentions + "@bilal hi";
        assertEquals(0, groupEditBlockReason(gm, NOW));
        assertEquals(mentions + "@bilal hello", HelperMessageEdit.editedGroupText(gm, "@bilal hello"));
    }

    @Test
    public void markup_that_is_not_kept_whole_before_the_words_is_not_edited()
    {
        // The control characters are taken out of the words shown, so these are no longer the end of the text and
        // what stands before them cannot be kept: a text to a contact is not edited.
        final Message m = own("[KQ|x]\u0000a\nb\u0007", HASH, true, 60_000);
        assertEquals(R.string.chat_edit_failed, directEditBlockReason(m, NOW));
        assertNull(HelperMessageEdit.editedDirectText(m, "new words"));
        assertNull(HelperMessageEdit.savedDirectText("A1B2", m, "new words"));
        assertNull(HelperMessageEdit.editedDirectText(null, "new words"));
        assertNull(HelperMessageEdit.savedDirectText(FavoritesChatHelper.CHAT_ID, null, "new words"));
    }

    @Test
    public void a_note_is_edited_as_before_whatever_its_markup()
    {
        // Review of PR #279: a note in Saved Messages stays on this device and was always editable. One whose markup
        // cannot be told apart from its words takes the new words as its whole text, as notes did before replies
        // could be edited; one with a reply header keeps it, as a text to a contact does.
        final Message m = own("[KQ|x]\u0000a\nb\u0007", "", false, EDIT_WINDOW_MS * 10);
        m.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(0, directEditBlockReason(m, NOW));
        // KHANDAQ (X-9, main 10.12.2026): the one rule offers no Edit for it any more, as on the other clients
        // (HelperMessageEdit.editWay), and Save asks it again (MessageEditInPlaceTest).
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(m, NOW));
        assertEquals("new words", HelperMessageEdit.savedDirectText(FavoritesChatHelper.CHAT_ID, m, "new words"));
        final String header = "[KQ|17|C397E117|1790954870517|Khandaq Demo]\nquoted text\n[KQ/end]\n";
        final Message reply = own(header + "my note", "", false, 60_000);
        reply.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(0, directEditBlockReason(reply, NOW));
        assertEquals(header + "new words",
                     HelperMessageEdit.savedDirectText(FavoritesChatHelper.CHAT_ID, reply, "new words"));
    }

    @Test
    public void the_same_words_save_nothing()
    {
        assertTrue(HelperMessageEdit.isUnchangedBody("my answer", "my answer"));
        // As the field gives them: the words without the spaces around them.
        assertTrue(HelperMessageEdit.isUnchangedBody("my answer \n", "my answer"));
        assertFalse(HelperMessageEdit.isUnchangedBody("my answer", "my answer!"));
    }

    @Test
    public void the_limit_of_a_correction_counts_its_words_and_not_the_header_it_keeps()
    {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): 4096 characters of words, as the counter counts them; the header
        // travels with them and counted before.
        final String header = "[KQ|17|C397E117|1790954870517|Khandaq Demo]\nquoted text\n[KQ/end]\n";
        final Message reply = own(header + "my answer", HASH, true, 60_000);
        assertFalse(HelperMessageEdit.isDirectEditTooLong("A1B2", HelperMessageEdit.editedDirectText(
                reply, repeat("a", HelperMessageEdit.MAX_EDIT_TEXT_CHARS))));
        assertTrue(HelperMessageEdit.isDirectEditTooLong("A1B2", HelperMessageEdit.editedDirectText(
                reply, repeat("a", HelperMessageEdit.MAX_EDIT_TEXT_CHARS + 1))));
    }

    @Test
    public void favorites_is_a_local_edit_and_always_allowed()
    {
        final Message m = own("note", "", false, EDIT_WINDOW_MS * 10);
        m.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(0, directEditBlockReason(m, NOW));
    }

    @Test
    public void a_long_correction_of_a_note_is_saved_a_long_correction_to_a_contact_is_refused()
    {
        // KHANDAQ (Khandaq Testers 8253): a note stays on this device and its correction keeps no limit; a correction
        // to a contact holds 4096 characters (task 50, docs/LONG-TEXTS.md 6.1), in as many packets 186 as it takes.
        final String limit = repeat("a", HelperMessageEdit.MAX_EDIT_TEXT_CHARS);
        final String over = limit + "a";
        final String longNote = repeat("a long note \u2713 ", 2_000); // 16 bytes each in UTF-8: 32,000 bytes
        assertFalse(HelperMessageEdit.isDirectEditTooLong(FavoritesChatHelper.CHAT_ID, over));
        assertFalse(HelperMessageEdit.isDirectEditTooLong(FavoritesChatHelper.CHAT_ID, longNote));
        assertFalse(HelperMessageEdit.isDirectEditTooLong("A1B2", limit));
        assertTrue(HelperMessageEdit.isDirectEditTooLong("A1B2", over));
        assertTrue(HelperMessageEdit.isDirectEditTooLong("A1B2", longNote));
        // The limit counts characters, not bytes: 4096 letters of three bytes each fit, one more does not.
        assertFalse(HelperMessageEdit.isDirectEditTooLong("A1B2", repeat("\u4e00", HelperMessageEdit.MAX_EDIT_TEXT_CHARS)));
        assertTrue(HelperMessageEdit.isDirectEditTooLong("A1B2",
                                                         repeat("\u4e00", HelperMessageEdit.MAX_EDIT_TEXT_CHARS + 1)));
        assertFalse(HelperMessageEdit.isDirectEditTooLong("A1B2", null));
    }

    @Test
    public void the_chat_screen_asks_the_chat_before_it_refuses_a_long_correction() throws Exception
    {
        // The send path of a 1:1 chat and Saved Messages holds the edit to the limit only through the rule above.
        final String activity = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/MessageListActivity.java")),
                                           java.nio.charset.StandardCharsets.UTF_8);
        final int from = activity.indexOf("public void send_text_message(final String friend_pubkey, "
                                          + "final String message, final boolean rawStandalone)");
        final int to = activity.indexOf("final com.zoffcc.applications.sorm.Message em = "
                                        + "ChatReplyPreviewController.consumeEditDirect();", from);
        assertTrue((from > 0) && (to > from));
        final String editPath = activity.substring(from, to);
        // The whole text that travels, its reply header with the words (KHANDAQ, owner, 28.11).
        assertTrue(editPath.contains("HelperMessageEdit.savedDirectText(friend_pubkey, edited, newBody)"));
        // KHANDAQ (X-9): Save takes the way the rule gives now; the packet's way holds a correction to the limit,
        // with the chat it goes to (MessageEditInPlaceTest).
        assertTrue(editPath.contains("HelperMessageEdit.saveDirectEditLater("));
        assertFalse(editPath.contains("MAX_EDIT_TEXT_BYTES"));
        final String edit = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/HelperMessageEdit.java")), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(edit.contains("if (isDirectEditTooLong(m.tox_friendpubkey, newText))"));
    }

    private static String repeat(final String s, final int times)
    {
        final StringBuilder b = new StringBuilder(s.length() * times);
        for (int i = 0; i < times; i++)
        {
            b.append(s);
        }
        return b.toString();
    }

    @Test
    public void group_texts_wait_for_their_tox_message_id()
    {
        assertEquals(R.string.chat_edit_blocked_not_delivered, groupEditBlockReason(ownGroup("00000000", 60_000), NOW));
        assertEquals(R.string.chat_edit_blocked_not_delivered, groupEditBlockReason(ownGroup(null, 60_000), NOW));
        assertEquals(0, groupEditBlockReason(ownGroup("1a2b3c4d", 60_000), NOW));
        assertEquals(R.string.chat_edit_blocked_too_old, groupEditBlockReason(ownGroup("1a2b3c4d", EDIT_WINDOW_MS), NOW));
    }
}
