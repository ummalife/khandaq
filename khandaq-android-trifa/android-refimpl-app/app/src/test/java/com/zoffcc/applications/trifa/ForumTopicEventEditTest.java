package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 11): an event takes no edit, and no edit makes one. An edit (0x41)
 * whose new words read as an event (rule 7) is dropped, and its message stays as it was; the edit of a text of a topic
 * keeps its block, and a text that opens with a block is never an event. Our client offers no edit of a message that
 * reads as an event, taken or not, in the menu (groupEditWayHere), the Select bar or a Save, and sends no edit whose
 * new words read as one: a Save of such words changes nothing, by the edit packet or where a text of ours waits for
 * the group. Robolectric for the database's rows in memory; toxcore is GroupPrivateMessageEditTest's stand-in.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupPrivateMessageEditTest.Tox.class})
public class ForumTopicEventEditTest
{
    private static final long GROUP = 16L;
    private static final long PERSON_A = 3L;
    private static final String SELF_KEY = "0F2652A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F";
    private static final String PERSON_A_KEY = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";
    private static final String TOPIC = "91afa260d5159acd";
    /** A new topic as a manager writes it (tools/topics/topic_vectors.json, events, new-en). */
    private static final String EVENT = "[KQ|tc|" + TOPIC + "|new|1798106400|\uD83D\uDCDA|TGVzc29ucw]\n"
                                        + "New topic: \u00ABLessons\u00BB";
    /** When the texts were written, in seconds: a minute ago. */
    private static final long WRITTEN = System.currentTimeMillis() / 1000L - 60L;

    private OrmaDatabase ormaBefore;
    private final List<Long> selectedBefore = new ArrayList<>();
    private final List<Long> textOnlyBefore = new ArrayList<>();
    private InMemoryOrma db;
    private String group;

    @Before
    public void setUp()
    {
        ormaBefore = TrifaToxService.orma;
        selectedBefore.addAll(MainActivity.selected_group_messages);
        textOnlyBefore.addAll(MainActivity.selected_group_messages_text_only);
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x16);
        GroupPrivateMessageEditTest.Tox.reset(GROUP, chatId);
        GroupPrivateMessageEditTest.Tox.member(PERSON_A, PERSON_A_KEY);
        group = HelperGroup.tox_group_by_groupnum__wrapper(GROUP);
        assertNotNull(group);
        // A group we are in: it takes our edits.
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.group_active = true;
        g.group_we_left = false;
        db.insertIntoGroupDB(g);
        assertNotNull("the words of an event", ForumTopicRules.readEvent(EVENT).event);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = ormaBefore;
        GroupPrivateMessageEditTest.Tox.reset(-1L, new byte[32]);
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(selectedBefore);
        MainActivity.selected_group_messages_text_only.clear();
        MainActivity.selected_group_messages_text_only.addAll(textOnlyBefore);
    }

    /**
     * An edit whose new words read as an event is dropped: a member's text in General keeps its words. The edit of a
     * text of a topic keeps its block, and a text that opens with a block is never an event: that edit is taken.
     */
    @Test
    public void an_edit_whose_new_words_read_as_an_event_is_dropped()
    {
        final GroupMessage said = stored(personAs("0a1b1616", "Salam", null));
        editsFromPersonA("0a1b1616", EVENT);
        final GroupMessage kept = reread(said);
        assertEquals("Salam", kept.text);
        assertFalse(kept.edited);

        final String block = ForumTopicRules.blockFor(TOPIC);
        assertNull(ForumTopicRules.readEvent(block + EVENT).event);
        final GroupMessage inTopic = stored(personAs("0a1b1717", block + "Salam", TOPIC));
        editsFromPersonA("0a1b1717", block + EVENT);
        final GroupMessage changed = reread(inTopic);
        assertEquals(block + EVENT, changed.text);
        assertTrue(changed.edited);
    }

    /**
     * A message of ours that reads as an event, taken (a service line) or not (its words), offers no edit: the rule of
     * edits alone gives the edit packet, but neither the menu nor the Select bar offers Edit, and a Save of an edit
     * begun before changes nothing and sends nothing.
     */
    @Test
    public void no_edit_is_offered_for_an_event_taken_or_not()
    {
        final long now = System.currentTimeMillis();
        final GroupMessage notTaken = stored(ours("0a1b1818", EVENT, TOPIC, false));
        final GroupMessage taken = stored(ours("0a1b1919", EVENT, TOPIC, true));
        assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.groupEditWay(notTaken, now));
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWayHere(notTaken, now));
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWayHere(taken, now));

        chosen(notTaken);
        assertTrue(HelperMessageEdit.isOwnSingleTextSelection());
        assertFalse("Edit in the Select bar", HelperMessageEdit.canEditCurrentSelection());
        assertEquals(R.string.chat_edit_failed, HelperMessageEdit.editBlockReasonForCurrentSelection());

        assertEquals(HelperMessageEdit.SaveOutcome.NO_WAY, HelperMessageEdit.saveGroupEdit(GROUP, notTaken, "Salam"));
        assertEquals(HelperMessageEdit.SaveOutcome.NO_WAY, HelperMessageEdit.saveGroupEdit(GROUP, taken, "Salam"));
        assertEquals(EVENT, reread(notTaken).text);
        assertEquals(EVENT, reread(taken).text);
        assertTrue("no edit went", GroupPrivateMessageEditTest.Tox.edits().isEmpty());
    }

    /**
     * A Save of an edit of ours whose new words read as an event changes nothing and sends nothing: no edit packet for
     * a text that went, and no new words for one that waits for the group, which would go as an event. Words that open
     * as an event does and read as none are words, and go.
     */
    @Test
    public void an_edit_of_ours_to_words_that_read_as_an_event_goes_nowhere()
    {
        final GroupMessage went = stored(ours("0a1b2020", "Salam", null, false));
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, HelperMessageEdit.saveGroupEdit(GROUP, went, EVENT));
        assertEquals("Salam", reread(went).text);
        assertFalse(reread(went).edited);
        assertTrue("no edit went", GroupPrivateMessageEditTest.Tox.edits().isEmpty());

        final GroupMessage waiting = stored(ours(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, "Salam again", null, false));
        assertEquals(HelperMessageEdit.EditWay.IN_PLACE,
                     HelperMessageEdit.groupEditWayHere(waiting, System.currentTimeMillis()));
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, HelperMessageEdit.saveGroupEdit(GROUP, waiting, EVENT));
        assertEquals("Salam again", reread(waiting).text);

        final String words = "[KQ|tc|of the lesson]";
        assertNull(ForumTopicRules.readEvent(words).event);
        assertEquals(HelperMessageEdit.SaveOutcome.SAVED, HelperMessageEdit.saveGroupEdit(GROUP, went, words));
        assertEquals(words, reread(went).text);
        assertEquals(1, GroupPrivateMessageEditTest.Tox.edits().size());
    }

    // ---- rows and packets ----

    /** A text of ours with the id the group gave it (delivered), or one that waits for the group. */
    private GroupMessage ours(final String messageId, final String words, final String topic, final boolean taken)
    {
        final GroupMessage m = text(SELF_KEY, messageId, words, topic);
        m.direction = 1;
        m.read = true;
        m.forum_topic_taken = taken;
        m.sync_confirmations = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageId) ? 0 : 1;
        return m;
    }

    private GroupMessage personAs(final String messageId, final String words, final String topic)
    {
        final GroupMessage m = text(PERSON_A_KEY, messageId, words, topic);
        m.direction = 0;
        return m;
    }

    private GroupMessage text(final String author, final String messageId, final String words, final String topic)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.message_id_tox = messageId;
        m.private_message = 0;
        m.forum_topic = topic;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = WRITTEN * 1000L;
        m.rcvd_timestamp = m.sent_timestamp;
        return m;
    }

    private GroupMessage stored(final GroupMessage m)
    {
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    private GroupMessage reread(final GroupMessage m)
    {
        final List<GroupMessage> rows = db.selectFromGroupMessage().idEq(m.id).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    /** The one message chosen in the Select bar. */
    private static void chosen(final GroupMessage m)
    {
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.add(m.id);
        MainActivity.selected_group_messages_text_only.clear();
        MainActivity.selected_group_messages_text_only.add(m.id);
    }

    /** An edit (0x41) from PersonA, as a client builds it, through the packet callback of the group. */
    private static void editsFromPersonA(final String messageId, final String words)
    {
        final byte[] packet = HelperMessageEdit.buildGroupEditPacket(messageId, WRITTEN + 30L, words);
        assertNotNull(packet);
        HelperMessageEdit.handleIncomingGroupEdit(GROUP, PERSON_A, packet, packet.length);
    }
}
