package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md section 2 rule 2): what a message is found by (ChatSearchWords), the
 * words its bubble shows: a text without the quote of a reply, the markup of a mention or the line of a forward, as
 * the choice of Text formatting draws it (Hide the marks leaves them out; Keep the marks and Off keep them); a place by
 * its coordinates; a file by its name as its entry shows it, a voice note's too; a line of the service by none.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatSearchWordsTest
{
    private static final String PERSON = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    private static final String PEER = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";

    private SharedPreferences prefs;
    private int look;

    @Before
    public void keepTheMarks()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        look = ChatWordsLook.textFormatting();
        ChatWordsLook.setTextFormatting(prefs, TextFormat.KEEP);
    }

    @After
    public void theLookBack()
    {
        ChatWordsLook.setTextFormatting(prefs, look);
    }

    @Test
    public void a_text_by_its_words()
    {
        assertEquals("Sent you the route plan", ChatSearchWords.of(direct(0, "Sent you the route plan")));
    }

    @Test
    public void a_reply_without_its_quote()
    {
        final MessageReplyHelper.ReplyMeta quoted = new MessageReplyHelper.ReplyMeta();
        quoted.localMessageId = 903;
        quoted.senderPubkeyTail = "BBBB0002";
        quoted.sortTimestampMs = 1_795_870_000_000L;
        quoted.senderName = "Birch";
        quoted.previewText = "Bring the dates, please";
        final String wire = MessageReplyHelper.encode(quoted, "Yes, tea and the dates");
        assertEquals("Yes, tea and the dates", ChatSearchWords.of(direct(0, wire)));
    }

    /**
     * KHANDAQ (21.12.2026, as iOS's fix of its search steps): no markup of the wire is ever found. "KQ" finds no reply
     * by its header or its footer, a reply is found by its own words and never by those of its quote, in a person's
     * chat, in a reply whose footer is missing (#146) and in a group's reply that has a block of mentions, whose
     * mention is found by the name it shows and never by the member's key.
     */
    @Test
    public void the_markup_of_the_wire_finds_nothing()
    {
        final MessageReplyHelper.ReplyMeta quoted = new MessageReplyHelper.ReplyMeta();
        quoted.localMessageId = 903;
        quoted.senderPubkeyTail = "BBBB0002";
        quoted.sortTimestampMs = 1_795_870_000_000L;
        quoted.senderName = "Birch";
        quoted.previewText = "Bring the dates, please";

        final String reply = ChatSearchWords.of(direct(0, MessageReplyHelper.encode(quoted, "Yes, tea and the dates")));
        assertEquals("Yes, tea and the dates", reply);
        assertFound(0, "KQ", reply);
        assertFound(0, "end", reply);
        assertFound(0, "BBBB0002", reply);
        assertFound(0, "please", reply);
        assertFound(1, "tea", reply);

        final String footerless = ChatSearchWords.of(
                direct(0, MessageReplyHelper.encode(quoted, "Yes, tea and the dates").replace("[KQ/end]", "")));
        assertEquals("Yes, tea and the dates", footerless);
        assertFound(0, "KQ", footerless);
        assertFound(0, "please", footerless);

        final GroupMentionHelper.MentionEntry personC = new GroupMentionHelper.MentionEntry();
        personC.pubkey = PEER;
        personC.handle = "birch";
        final String groupReply = ChatSearchWords.ofGroup(group(MessageReplyHelper.encode(
                quoted, GroupMentionHelper.encodeMentionsBlock("@birch yes, tea",
                                                               Collections.singletonList(personC)))));
        assertEquals("@birch yes, tea", groupReply);
        assertFound(0, "KQ", groupReply);
        assertFound(0, "please", groupReply);
        assertFound(0, PEER.substring(0, 8), groupReply);
        assertFound(1, "birch", groupReply);
    }

    /** The places of {@code query} in {@code words}, as the steps and the list of a search find them. */
    private static void assertFound(final int places, final String query, final String words)
    {
        assertEquals(query + " in " + words, places, ChatSearch.places(query, words).size());
    }

    @Test
    public void a_forward_without_its_line()
    {
        final String forwarded = AirForward.write(AirForward.Where.PERSON, false, null, true, "Birch", "the route plan",
                                                  false, null, "Nobody");
        assertEquals("the route plan", ChatSearchWords.of(direct(1, forwarded)));
    }

    @Test
    public void formatted_words_as_the_choice_draws_them()
    {
        final Message bold = direct(0, "Take the *north* exit, see https://example.org/a_b_c");
        assertEquals("Keep the marks", "Take the *north* exit, see https://example.org/a_b_c", ChatSearchWords.of(bold));
        ChatWordsLook.setTextFormatting(prefs, TextFormat.HIDE);
        assertEquals("Hide the marks: no mark, a link whole", "Take the north exit, see https://example.org/a_b_c",
                     ChatSearchWords.of(bold));
        ChatWordsLook.setTextFormatting(prefs, TextFormat.OFF);
        assertEquals("Off", "Take the *north* exit, see https://example.org/a_b_c", ChatSearchWords.of(bold));
    }

    @Test
    public void a_place_by_the_coordinates_its_bubble_shows()
    {
        assertEquals("41.00824, 28.97836",
                     ChatSearchWords.of(direct(0, HelperLocationMessage.encode(41.008237, 28.978359))));
    }

    @Test
    public void a_file_by_its_name_a_voice_note_too()
    {
        final Message pdf = direct(0, "the-route.pdf");
        pdf.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        assertEquals("the-route.pdf", ChatSearchWords.of(pdf));
        final Message voice = direct(0, null);
        voice.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        voice.filename_fullpath = "/data/kq/voice_1A2B3C4D.file.m4a";
        assertEquals("voice_1A2B3C4D.file.m4a", ChatSearchWords.of(voice));
        final Message nameless = direct(0, ".pdf");
        nameless.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        assertNull("no name to show: the word File stands there", ChatSearchWords.of(nameless));
    }

    @Test
    public void a_line_of_the_service_by_none()
    {
        final Message timer = direct(1, "You set messages to auto-delete after 1 hour.");
        timer.message_id = -1;
        timer.resend_count = AutoDeleteFriend.LINE_RESEND_COUNT;
        assertNull("the line of a timer", ChatSearchWords.of(timer));
        final Message call = direct(1, "Outgoing call");
        call.message_id = -1;
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        assertNull("a call", ChatSearchWords.of(call));
        final Message paging = direct(0, "show older");
        paging.tox_friendpubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        assertNull("a row of the app", ChatSearchWords.of(paging));
        assertNull(ChatSearchWords.of((Message) null));
    }

    @Test
    public void a_groups_text_without_the_markup_of_its_mention_and_its_file_by_name()
    {
        final GroupMentionHelper.MentionEntry personC = new GroupMentionHelper.MentionEntry();
        personC.pubkey = PEER;
        personC.handle = "birch";
        final List<GroupMentionHelper.MentionEntry> mentions = Collections.singletonList(personC);
        final GroupMessage text = group(GroupMentionHelper.encodeMentionsBlock("@birch the route plan", mentions));
        assertEquals("@birch the route plan", ChatSearchWords.ofGroup(text));

        final GroupMessage file = group("the-route.pdf");
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.file_name = "the-route.pdf";
        assertEquals("the-route.pdf", ChatSearchWords.ofGroup(file));

        final GroupMessage line = group("Birch joined the group");
        line.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        assertNull("a line of the service", ChatSearchWords.ofGroup(line));
        assertNull(ChatSearchWords.ofGroup(null));
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 10; section 2, rule 2): an event of a topic taken is a line of
     * the service in this device's words, found by nothing, not by the sentence its writer's client wrote either; one
     * not taken is a text, found by the sentence it shows after its head, never by the head.
     */
    @Test
    public void an_event_of_a_topic_is_found_by_the_line_it_shows()
    {
        final String wire = "[KQ|tc|91afa260d5159acd|new|1798106400||TGVzc29ucw]\nNew topic: \u00ABLessons\u00BB";
        final GroupMessage taken = group(wire);
        taken.forum_topic_taken = true;
        assertNull("an event taken", ChatSearchWords.ofGroup(taken));
        assertEquals("New topic: \u00ABLessons\u00BB", ChatSearchWords.ofGroup(group(wire)));
    }

    /**
     * KHANDAQ (GRP-16, rule 10; section 2, rule 2, for both searches): the search of the list of chats, which finds a
     * text by SQLite's LIKE (ASCII letters of either case), finds an event of a topic not taken by the sentence that it
     * shows alone, and shows that sentence; never by its head. A text that is no event is found as before. An event
     * taken it leaves out by its row (AirRepository.findMessages, ForumTopicWiringTest).
     */
    @Test
    public void the_search_of_the_chats_finds_an_event_not_taken_by_its_sentence_alone()
    {
        final String wire = "[KQ|tc|91afa260d5159acd|new|1798106400||TGVzc29ucw]\nNew topic: \u00ABLessons\u00BB";
        for (final String word : new String[]{"Lessons", "lessons", "NEW TOPIC", "c: \u00ABL", "\u00BB"})
        {
            assertTrue(word, ForumTopicRules.findsEventBySentence(wire, word));
        }
        for (final String head : new String[]{"[KQ", "kq|tc", "91afa260", "|new|", "1798106400", "TGVzc29ucw", "]"})
        {
            assertFalse(head, ForumTopicRules.findsEventBySentence(wire, head));
        }
        assertEquals("New topic: \u00ABLessons\u00BB", ChatListUiHelper.sanitize_preview_body(wire));
        // An event with nothing after its head is found by nothing.
        assertFalse(ForumTopicRules.findsEventBySentence("[KQ|tc|91afa260d5159acd|close|1798106400||]", "close"));
        // A text that is no event is found as before, and so is any text by no needle.
        assertTrue(ForumTopicRules.findsEventBySentence("a new topic", "new"));
        assertTrue(ForumTopicRules.findsEventBySentence(null, "new"));
        assertTrue(ForumTopicRules.findsEventBySentence(wire, null));
    }

    private static Message direct(final int direction, final String text)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id = 7;
        m.text = text;
        return m;
    }

    private static GroupMessage group(final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = "a1b2c3";
        m.tox_group_peer_pubkey = PEER;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        return m;
    }
}
