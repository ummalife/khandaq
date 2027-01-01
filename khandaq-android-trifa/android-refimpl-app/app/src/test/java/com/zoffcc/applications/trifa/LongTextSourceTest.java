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
 * KHANDAQ (0.2.56): a long text is never cut or refused for its length on its way out; it goes in parts.
 * The send paths need toxcore and the database, so these pin them in the source, as AirSheetKeyboardTest
 * does; the cutting itself is tested in GroupTextPartsTest and MessageSplitterTest.
 */
public class LongTextSourceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_long_group_text_goes_in_parts_on_one_sender_thread() throws Exception
    {
        final String activity = read("GroupMessageListActivity.java");
        final String send = method(activity, "synchronized public void send_message_onclick(View view)");
        assertFalse(send.contains("bytesOver"));
        assertFalse(send.contains("air_compose_bytes_over_group"));
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): as messages of 4096 characters, each in parts cut as 7.2 says,
        // and each in the group's lane as one message of the group or as its parts after their map. KHANDAQ (GRP-16):
        // in the room of the topic it goes into, its block opening every part.
        assertTrue(send.contains("AirGroupModel.textMessages(msg, topic)"));
        assertFalse(send.contains("AirGroupModel.textParts("));
        assertTrue(send.contains("GROUP_TEXT_SENDER.execute("));
        assertTrue(send.contains("GroupWholeSend.sendText("));
        assertFalse(send.contains("send_group_text_message_resilient("));
        assertTrue(activity.contains("GROUP_TEXT_SENDER = Executors.newSingleThreadExecutor("));
        // Waiting for the group, a message whose first part waits waits whole, and the rest of one whose first part
        // went waits part by part, so they still go in order: written in the group's lane as the part comes back
        // (GroupWholeSend.sendText and waiting). The main thread hears what came of the text: a refusal it says.
        final String finish = method(activity, "private void finish_group_text_send(");
        assertTrue(finish.contains("AirComposerNotice.say(group_send_failure_reason(message_id), true,"));
        assertFalse(finish.contains("insert_into_group_message_db("));
        final String waiting = method(read("GroupWholeSend.java"), "private static void writeWaiting(");
        assertTrue(waiting.contains("for (final int[] waits : waiting(messages, first + k))"));
        assertTrue(waiting.contains("rows.row(block + text.substring(waits[0], waits[1]),"));
        assertTrue(waiting.contains("t + MESSAGE_MS * message + part,"));
        assertFalse(read("AirGroupPanel.java").contains("air_compose_bytes_over_group"));
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.7): the counter of a group's field counts a new text as a chat with a
     * person does, in characters against 4096, the reply header not counted, and past them the messages of section 2;
     * a correction keeps its counter of bytes against the 1300 of its packet.
     */
    @Test
    public void the_counter_of_a_group_counts_the_characters_of_a_new_text_and_the_bytes_of_an_edit() throws Exception
    {
        final String counter = bare(method(read("AirGroupPanel.java"), "void updateCounter()"));
        assertTrue(counter.contains("AirConversationModel.textCounter(outgoing,outgoing.length()-body.length(),"
                                    + "false);"));
        assertTrue(counter.contains("R.plurals.air_compose_chars_left,said.n"));
        assertTrue(counter.contains("R.plurals.air_compose_parts,said.n"));
        assertFalse(counter.contains("AirGroupModel.composeRemaining("));
        assertFalse(counter.contains("AirGroupModel.textParts("));
        assertTrue(counter.contains("utf8Length(ChatReplyPreviewController.editedText(body)),"
                                    + "HelperMessageEdit.MAX_EDIT_TEXT_BYTES);"));
        assertTrue(counter.contains("R.plurals.air_compose_bytes_over_edit,-left"));
    }

    @Test
    public void a_group_caption_goes_in_parts_not_cut() throws Exception
    {
        final String caption = method(read("MediaSendPreviewHelper.java"), "static void sendGroupCaption(");
        // KHANDAQ (GRP-16): in the room a part has after the block of the topic it goes into; KHANDAQ (GRP-38): its
        // block of mentions with its first words (captionParts).
        assertTrue(caption.contains("captionParts(trimmed, topic)"));
        assertFalse(caption.contains("Math.min(MainActivity.tox_max_message_length()"));
        assertFalse(caption.contains("trimmed.substring(0,"));
    }

    @Test
    public void text_shared_into_a_group_fills_its_field() throws Exception
    {
        final String activity = read("GroupMessageListActivity.java");
        final int shared = activity.indexOf("intent.getStringExtra(\"fillouttext\")");
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the draft of the place on screen.
        final int draft = activity.indexOf("final ChatDraftHelper.Draft kept = ChatDraftHelper.open_group(");
        assertTrue(shared > 0 && draft > shared);
        assertTrue(activity.indexOf("if (!restored_shared_text && (group_id != null)") > shared);
    }

    @Test
    public void nothing_cuts_a_direct_text_to_one_message() throws Exception
    {
        final String wrapper = method(read("HelperGeneric.java"),
                                      "public static MainActivity.send_message_result tox_friend_send_message_wrapper(");
        assertFalse(wrapper.contains("trim_to_utf8_length_bytes"));
        assertTrue(wrapper.contains("if (MessageChunker.needsChunks(message))"));
        // Saved Messages stay on the device: no Tox limit.
        assertFalse(method(read("FavoritesChatHelper.java"), "static long sendTextMessage(")
                            .contains("trim_to_utf8_length_bytes"));
        // A waiting text that cannot go whole is split before the queue is sent.
        final String resend = method(read("TrifaToxService.java"), "static void resend_unsent_text_messages()");
        final int split = resend.indexOf("split_waiting_texts_that_cannot_go_whole(unsent)");
        assertTrue(split > 0 && resend.indexOf("send_waiting_row(") > split);
        // A text over what chunks carry goes in parts when it is new too.
        // KHANDAQ (task 50): each message of up to 4096 characters (MessageSplitter.rowRanges) is asked on its own, by
        // the rule of docs/LONG-TEXTS.md 4.1 (DirectTextRoute), which asks MessageChunker.canCarry.
        final String activity = flat(read("MessageListActivity.java"));
        assertTrue(activity.contains("TOX_MSGV3_MAX_MESSAGE_LENGTH, route::goesWhole);"));
        assertTrue(activity.contains("TOX_MSGV3_MAX_MESSAGE_LENGTH, DirectTextRoute.friend(friend_pubkey, -1L, false,"
                                     + " 0L)::goesWhole);"));
        assertTrue(flat(read("DirectTextRoute.java")).contains("&& MessageChunker.canCarry(message));"));
        assertEquals(2, count(activity, "MessageSplitter.rowRanges(fullText, headChars, TOX_MSGV3_MAX_MESSAGE_LENGTH,"));
        assertFalse(activity.contains("MessageSplitter.ranges(fullText"));
        // KHANDAQ (task 50, docs/LONG-TEXTS.md section 5): a note of more than 4096 characters is kept as several.
        assertTrue(flat(method(read("FavoritesChatHelper.java"),
                               "static long sendTextMessage(final String rawText, final boolean updateMessageView,"
                               + " final String captionId)"))
                           .contains("MessageSplitter.textRanges(msg, MessageSplitter.headChars(msg),"
                                     + " MessageSplitter.TEXT_LIMIT_CHARS);"));
    }

    @Test
    public void a_long_direct_text_wakes_a_friend_who_is_offline_once() throws Exception
    {
        // Each part asked the relay twice and again at every resend step; past ~60 parts the relay said 429
        // and the phone held back its wakes to that friend, a call's too (MessageSplitter.partWakes).
        // The whole activity, not one method: the send loop may move (the media caption sends through it too).
        final String send = flat(read("MessageListActivity.java"));
        // KHANDAQ (inbox #45): the parts are written on DirectTextParts.SENDER, which says which part wakes.
        assertTrue(flat(read("DirectTextParts.java")).contains("MessageSplitter.partWakes(i, parts.size())"));
        // KHANDAQ (owner task 4): an album's caption, one message with its tag, wakes nobody: item 0 woke them.
        assertTrue(send.contains("send_text_part(app, friend_pubkey, text, sent_timestamp, wakes && (partCaptionId"
                                 + " == null), showInList, refusal_said, partCaptionId)"));
        assertTrue(send.contains("m.sent_push = wakes ? 0 : TrifaToxService.PUSH_WAKE_MAX_ATTEMPTS;"));
        assertTrue(send.contains("(m.sent_timestamp / 1000), wakes, captionId);"));
        assertTrue(send.contains("if (wakes && !HelperFriend.is_dm_message_send_success(res))"));
        // The wrapper wakes only when it is asked to; a message of its own still asks.
        final String helper = read("HelperGeneric.java");
        assertTrue(method(helper, "public static MainActivity.send_message_result tox_friend_send_message_wrapper(")
                           .contains("need_call_push_url = may_wake;"));
        assertTrue(flat(helper).contains("return tox_friend_send_message_wrapper(friend_pubkey, a_TOX_MESSAGE_TYPE, message,"
                                         + " timestamp_unixtime_seconds, true);"));
        // KHANDAQ (NOT-03, docs/WAKE.md W4): rows that wait in the queue (parts written before Tox ran, a text split
        // there) wake nobody from the unsent pass any more: WakeService wakes the friend by one schedule for all of
        // their texts (WakeServiceTest).
        final String resend = flat(method(read("TrifaToxService.java"), "static void resend_unsent_text_messages()"));
        assertFalse(resend.contains("friend_call_push_url("));
        assertFalse(resend.contains("woken_this_round"));
    }

    @Test
    public void a_long_direct_text_and_the_text_after_it_keep_their_order_on_the_iphone() throws Exception
    {
        // The iPhone sorts a text by the whole seconds of its msgV3 stamp, which each send and resend takes from
        // the row's sent time; parts a tenth of a second apart shared one (DirectTextStamps, PART_GAP_MS).
        // The whole activity, not one method: the send loop may move (the media caption sends through it too),
        // and a merge that took the clock back for either of the two texts that start here would show.
        final String activity = bare(read("MessageListActivity.java"));
        assertEquals(2, count(activity, bare("final long first_sent_timestamp = DirectTextStamps.OUTGOING"
                                             + ".firstSentTimestamp(friend_pubkey, parts.size(), System.currentTimeMillis());")));
        assertEquals(0, count(activity, bare("first_sent_timestamp = System.currentTimeMillis()")));
        // KHANDAQ (inbox #45): DirectTextParts.writeAll gives each part its time, a second after the one before, and
        // both ways of sending hand it the first time; a part's row takes the time it is given.
        assertTrue(bare(read("DirectTextParts.java")).contains(
                bare("MessageSplitter.partSentTimestamp(firstSentTimestamp, i)")));
        assertEquals(2, count(activity, bare("DirectTextParts.writeAll(fullText, parts, first_sent_timestamp,")));
        assertEquals(1, count(activity, bare("m.sent_timestamp = sent_timestamp;")));
        // The parts that wait before Tox runs (a caption's say whether its chat is on screen).
        assertEquals(1, count(activity, bare("AirChatPanel.queueUnsentText(friend_pubkey, text, sent_timestamp,"
                                             + " showInList, waitingCaptionId) > 0")));
        // Every part goes stamped with its own row's time.
        assertEquals(1, count(activity, "tox_friend_send_message_wrapper("));
        assertEquals(1, count(activity, bare("(m.sent_timestamp / 1000), wakes, captionId);")));

        // The parts of a waiting text split before it goes: the text after it goes after its last part.
        final String split = bare(method(read("TrifaToxService.java"),
                                         "static boolean split_waiting_texts_that_cannot_go_whole("));
        assertTrue(split.contains(bare("MessageSplitter.partSentTimestamp(m.sent_timestamp, i)")));
        assertTrue(split.contains(bare("DirectTextStamps.OUTGOING.sentAt(m.tox_friendpubkey,"
                                       + " MessageSplitter.partSentTimestamp(m.sent_timestamp, parts.size() - 1));")));

        // A text that waits or goes again carries the stamp of its row, as when it was new, never the clock (but the
        // caption that waited for the offer of its file, DirectCaptionHoldTest). KHANDAQ (task 57): and the id it waits
        // under (PushRowsWaitingIdTest).
        final String service = read("TrifaToxService.java");
        assertTrue(bare(method(service, "static void resend_unsent_text_messages()")).contains(
                bare("send_waiting_row(m_unsent, m_unsent.sent_timestamp / 1000)")));
        assertTrue(bare(method(service, "static boolean send_waiting_row(final Message m_unsent, final long stamp_sec)"))
                           .contains(bare("tox_friend_send_message_wrapper(m_unsent.tox_friendpubkey, 0, m_unsent.text,"
                                          + " stamp_sec, true, PushPreviewSender.waitingTextId(m_unsent),"
                                          + " m_unsent.id);")));
        assertTrue(bare(method(service, "static void resend_v2_messages(boolean at_relay)")).contains(
                bare("tox_friend_send_message_wrapper( m_resend_v2.tox_friendpubkey, 0, m_resend_v2.text,"
                     + " (m_resend_v2.sent_timestamp / 1000), true, null, m_resend_v2.id);")));
        final String resend = bare(method(read("HelperGeneric.java"),
                                          "public static boolean tox_friend_resend_msgv3_wrapper(Message m)"));
        assertTrue(resend.contains(bare("MessageChunker.sendChunked(friendnum, m.text, hex_to_bytes(m.msg_idv3_hash),"
                                        + " (m.sent_timestamp / 1000))")));
        assertTrue(resend.contains(bare("hash_bytes, (m.sent_timestamp / 1000));")));
        // KHANDAQ (fix/android-refused-resend): the watchdog's retries and its passes for a return send by one method.
        assertTrue(bare(method(read("MessageDeliveryWatchdog.java"),
                               "private static boolean resend_direct(final Message m)"))
                           .contains(bare("tox_friend_send_message_wrapper( m.tox_friendpubkey, 0, m.text,"
                                          + " (m.sent_timestamp / 1000), true, null, m.id);")));
        assertTrue(bare(method(read("MessageDeliveryRetryHelper.java"), "static void retryDirectMessage("))
                           .contains(bare("tox_friend_send_message_wrapper( message.tox_friendpubkey, 0, message.text,"
                                          + " (message.sent_timestamp / 1000), true, null, message.id);")));

        // A wake finds its row as DirectTextStampsTest models it: the earliest of the person's sent rows in a
        // window around the sent time.
        assertTrue(bare(method(read("HelperMessage.java"), "static Message outgoing_message_for_wake(")).contains(
                bare("sent_timestampBetween(sent_timestamp - PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev,"
                     + " sent_timestamp + PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_after). directionEq(1)."
                     + " orderBySent_timestampAsc(). limit(1)")));
    }

    @Test
    public void a_direct_edit_past_its_limit_says_by_how_many_characters() throws Exception
    {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): Save past the 4096 characters of an edit to a person says what the
        // counter under the field says, not the 1300 bytes of an edit in a group.
        final String signature = "public void send_text_message(final String friend_pubkey, final String message, "
                                 + "final boolean rawStandalone)";
        final String send = bare(method(read("MessageListActivity.java"), signature));
        final int tooLong = send.indexOf("if(outcome==HelperMessageEdit.SaveOutcome.TOO_LONG){");
        assertTrue(tooLong > 0);
        final String said = send.substring(tooLong, send.indexOf("return;", tooLong));
        assertTrue(said.contains("AirConversationModel.textCounter(newBody,0,true);"));
        assertTrue(said.contains("R.plurals.air_compose_chars_over_edit"));
    }

    /** The source with each run of white space as one space, so a check does not hang on line breaks. */
    private static String flat(final String source)
    {
        return source.replaceAll("\\s+", " ");
    }

    /** The source without white space, so a check does not hang on how a call is wrapped. */
    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    /** How many times part is in source. */
    private static int count(final String source, final String part)
    {
        return source.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    /** The text of the method that starts with signature, up to its closing brace at class level. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
