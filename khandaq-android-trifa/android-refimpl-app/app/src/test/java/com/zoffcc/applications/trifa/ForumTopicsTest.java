package com.zoffcc.applications.trifa;

import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.3, 12.5 to 12.7): ForumTopics as the app runs it, over a platform
 * that stands for toxcore and the thread, and the table of the topics held in a database of its own. A group without
 * topics pays nothing for a join, a member made member or a join of our own, and in one with topics a member that
 * manages nothing pays its role (task 48). A manager that holds a topic tells a member that joins its state and an
 * observer every topic, after the wait, and a member made member is one that joins, never ourselves (rule 29); a state
 * of a manager that differs is asked about, and the topics that answer are taken, which marks the group (rules 26,
 * 30); an event of a manager online is taken as its row is stored, one of a member not (rule 9); leaving forgets the
 * topics of the group, an import every topic (rule 21).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ForumTopicsTest
{
    private static final String GROUP = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20";
    private static final String OTHER_GROUP = "2102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String MANAGER = "3333333333333333333333333333333333333333333333333333333333333333";
    private static final String MEMBER = "4444444444444444444444444444444444444444444444444444444444444444";
    private static final String OBSERVER = "5555555555555555555555555555555555555555555555555555555555555555";
    private static final long NOW_S = 1798106400L;
    /** The vectors' new-en: Lessons opened at NOW_S. */
    private static final String NEW_LESSONS = "[KQ|tc|91afa260d5159acd|new|1798106400|\uD83D\uDCDA|TGVzc29ucw]\n"
                                              + "New topic: \u00ABLessons\u00BB";

    /** toxcore and the thread: every call is written down, a task runs at once, a wait is kept for the test. */
    private static final class Fake implements ForumTopics.Platform
    {
        final List<String> calls = new ArrayList<>();
        final List<Runnable> later = new ArrayList<>();
        final List<Long> delays = new ArrayList<>();
        final List<byte[]> sent = new ArrayList<>();
        final List<Long> sentTo = new ArrayList<>();
        final Map<Long, String> keys = new HashMap<>();
        final Map<Long, Integer> roles = new HashMap<>();
        int selfRole = GroupPhotoRules.ROLE_USER;
        long selfPeerId = 9L;

        void peer(final long peerId, final String key, final int role)
        {
            keys.put(peerId, key);
            roles.put(peerId, role);
        }

        @Override
        public long nowMs()
        {
            return NOW_S * 1000L;
        }

        @Override
        public long elapsedMs()
        {
            return 1_000_000L;
        }

        @Override
        public int random(final int bound)
        {
            return bound - 1;
        }

        @Override
        public void run(final Runnable task)
        {
            calls.add("run");
            task.run();
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            calls.add("schedule");
            later.add(task);
            delays.add(delayMs);
            return () -> later.remove(task);
        }

        @Override
        public long groupNumber(final String groupId)
        {
            calls.add("groupNumber");
            return GROUP.equals(groupId) ? 0L : -1L;
        }

        @Override
        public String groupId(final long groupNumber)
        {
            calls.add("groupId");
            return (groupNumber == 0L) ? GROUP : null;
        }

        @Override
        public int selfRole(final long groupNumber)
        {
            calls.add("selfRole");
            return selfRole;
        }

        @Override
        public long selfPeerId(final long groupNumber)
        {
            calls.add("selfPeerId");
            return selfPeerId;
        }

        @Override
        public String selfKey(final long groupNumber)
        {
            calls.add("selfKey");
            return "6666666666666666666666666666666666666666666666666666666666666666";
        }

        @Override
        public int peerRole(final long groupNumber, final long peerId)
        {
            calls.add("peerRole");
            final Integer role = roles.get(peerId);
            return (role == null) ? -1 : role;
        }

        @Override
        public String peerKey(final long groupNumber, final long peerId)
        {
            calls.add("peerKey");
            return keys.get(peerId);
        }

        @Override
        public long peerId(final String groupId, final String peerKey)
        {
            calls.add("peerId");
            for (final Map.Entry<Long, String> e : keys.entrySet())
            {
                if (e.getValue().equalsIgnoreCase(peerKey))
                {
                    return e.getKey();
                }
            }
            return -1L;
        }

        @Override
        public boolean sendPrivate(final long groupNumber, final long peerId, final byte[] packet)
        {
            calls.add("sendPrivate");
            sent.add(packet);
            sentTo.add(peerId);
            return true;
        }

        @Override
        public boolean community(final String groupId)
        {
            calls.add("community");
            return false;
        }

        @Override
        public boolean markTaken(final long rowId)
        {
            calls.add("markTaken");
            return true;
        }
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection sqldb;
    private final int[] statements = {0};
    private Fake fake;

    @Before
    public void setUp()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        sqldb = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> statements[0]++);
        ForumTopicPlaces.everythingGone();
        fake = new Fake();
        ForumTopics.use(new ForumTopics(fake));
    }

    @After
    public void tearDown()
    {
        ForumTopics.use(null);
        ForumTopicPlaces.everythingGone();
        OrmaDatabase.sqldb = sqldb;
        db.close();
    }

    private static ForumTopicListRules.Topic lessons()
    {
        final byte[] opener = new byte[32];
        Arrays.fill(opener, (byte) 0x22);
        return new ForumTopicListRules.Topic(NOW_S, opener, NOW_S, "\uD83D\uDCDA".getBytes(StandardCharsets.UTF_8),
                                             "Lessons".getBytes(StandardCharsets.UTF_8), NOW_S, false);
    }

    private static GroupMessage event(final String author)
    {
        final GroupMessage m = new GroupMessage();
        m.id = 7L;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.text = NEW_LESSONS;
        return m;
    }

    @Test
    public void a_group_without_topics_pays_nothing_for_a_join_a_member_made_member_or_a_join_of_our_own()
    {
        ForumTopics.onPeerJoined(0L, 5L, GROUP);
        ForumTopics.onMadeMember(0L, 6L, GROUP);
        ForumTopics.onSelfJoined(GROUP);
        assertEquals("[]", fake.calls.toString());
        assertEquals(0, statements[0]);

        // A group with topics: a member that manages nothing pays for its role, one call, and nothing waits.
        ForumTopicPlaces.groupHasTopics(GROUP);
        ForumTopics.onPeerJoined(0L, 5L, GROUP);
        ForumTopics.onMadeMember(0L, 6L, GROUP);
        assertEquals("[selfRole, selfRole]", fake.calls.toString());
        assertTrue(fake.later.isEmpty());
        assertEquals(0, statements[0]);
    }

    @Test
    public void a_manager_that_holds_a_topic_tells_a_member_that_joins_its_state_and_an_observer_every_topic()
    {
        assertEquals(ForumTopicListRules.TAKEN, ForumTopicBook.offer(GROUP, LESSONS, lessons()).outcome);
        // The group holds a topic: it pays for the topics from now on.
        assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
        fake.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        fake.peer(5L, MEMBER, GroupPhotoRules.ROLE_USER);
        fake.peer(7L, OBSERVER, GroupPhotoRules.ROLE_OBSERVER);
        fake.peer(8L, "7777777777777777777777777777777777777777777777777777777777777777", GroupPhotoRules.ROLE_USER);

        // Ourselves made member, should toxcore give our role late: told nothing (task 51).
        fake.peer(9L, "6666666666666666666666666666666666666666666666666666666666666666", GroupPhotoRules.ROLE_USER);
        ForumTopics.onMadeMember(0L, 9L, GROUP);
        assertTrue(fake.later.isEmpty());

        // An observer that joins: every topic, after 5 s and the jitter (the fake's random gives its greatest).
        ForumTopics.onPeerJoined(0L, 7L, GROUP);
        assertEquals(1, fake.later.size());
        assertEquals(Long.valueOf(11_000L), fake.delays.get(0));
        assertTrue(fake.sent.isEmpty());
        fake.later.remove(0).run();
        assertEquals(1, fake.sent.size());
        final ForumTopicListRules.PacketRead topic = ForumTopicListRules.readPacket(fake.sent.get(0));
        assertEquals(ForumTopicListRules.KIND_TOPIC, topic.kind);
        assertEquals(LESSONS, topic.id);
        assertTrue(topic.last);
        assertEquals(Long.valueOf(7L), fake.sentTo.get(0));

        // A member made member: the state.
        ForumTopics.onMadeMember(0L, 5L, GROUP);
        fake.later.remove(0).run();
        assertEquals(2, fake.sent.size());
        final ForumTopicListRules.PacketRead state = ForumTopicListRules.readPacket(fake.sent.get(1));
        assertEquals(ForumTopicListRules.KIND_STATE, state.kind);
        assertEquals(1, state.count);
        assertTrue(Arrays.equals(ForumTopicListRules.digest(ForumTopicBook.held(GROUP)), state.digest));
        assertEquals(Long.valueOf(5L), fake.sentTo.get(1));

        // A manager no longer when its turn comes sends nothing.
        ForumTopics.onPeerJoined(0L, 8L, GROUP);
        fake.selfRole = GroupPhotoRules.ROLE_USER;
        fake.later.remove(0).run();
        assertEquals(2, fake.sent.size());
    }

    @Test
    public void a_state_of_a_manager_that_differs_is_asked_about_and_the_topics_that_answer_are_taken()
    {
        fake.peer(3L, MANAGER, GroupPhotoRules.ROLE_MODERATOR);
        final Map<String, ForumTopicListRules.Topic> theirs = new HashMap<>();
        theirs.put(LESSONS, lessons());
        final byte[] state = ForumTopicListRules.statePacket(ForumTopicListRules.KIND_STATE, 1,
                                                             ForumTopicListRules.digest(theirs));
        ForumTopics.onPacket(0L, 3L, state, state.length);
        // A manager holds topics of the group: it has topics, and an ask went to that manager.
        assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
        assertEquals(1, fake.sent.size());
        final ForumTopicListRules.PacketRead ask = ForumTopicListRules.readPacket(fake.sent.get(0));
        assertEquals(ForumTopicListRules.KIND_ASK, ask.kind);
        assertEquals(0, ask.count);
        assertEquals(Long.valueOf(3L), fake.sentTo.get(0));

        final byte[] topic = ForumTopicListRules.topicPacket(true, LESSONS, lessons());
        ForumTopics.onPacket(0L, 3L, topic, topic.length);
        final ForumTopicListRules.Topic held = ForumTopicBook.held(GROUP).get(LESSONS);
        assertNotNull(held);
        assertEquals("Lessons", new String(held.title, StandardCharsets.UTF_8));
        assertEquals("Lessons", ForumTopics.titleHeld(GROUP, LESSONS));

        // The same state again: what is held is the same, nothing is asked.
        ForumTopics.onPacket(0L, 3L, state, state.length);
        assertEquals(1, fake.sent.size());

        // A member's state is no manager's: dropped (rule 26).
        fake.peer(5L, MEMBER, GroupPhotoRules.ROLE_USER);
        final byte[] other = ForumTopicListRules.statePacket(ForumTopicListRules.KIND_STATE, 2, new byte[32]);
        ForumTopics.onPacket(0L, 5L, other, other.length);
        assertEquals(1, fake.sent.size());
    }

    @Test
    public void an_event_of_a_manager_online_is_taken_as_its_row_is_stored_and_one_of_a_member_is_not()
    {
        fake.peer(3L, MANAGER, GroupPhotoRules.ROLE_MODERATOR);
        fake.peer(5L, MEMBER, GroupPhotoRules.ROLE_USER);
        final GroupMessage member = event(MEMBER);
        ForumTopics.beforeInsert(member);
        assertFalse(member.forum_topic_taken);
        assertTrue(ForumTopicBook.held(GROUP).isEmpty());

        final GroupMessage manager = event(MANAGER);
        ForumTopics.beforeInsert(manager);
        assertTrue(manager.forum_topic_taken);
        assertEquals("Lessons", ForumTopics.titleHeld(GROUP, LESSONS));
        assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));

        // A text that is no event costs a look at its start, nothing else.
        fake.calls.clear();
        final int before = statements[0];
        final GroupMessage text = event(MANAGER);
        text.text = "[KQ|t|91afa260d5159acd]\nSee you";
        ForumTopics.beforeInsert(text);
        assertFalse(text.forum_topic_taken);
        assertEquals("[]", fake.calls.toString());
        assertEquals(before, statements[0]);
    }

    /**
     * Rule 55: our own event is taken as toxcore takes its text, by the role toxcore gives us then: its row written as
     * it went, at once, is taken; one written to wait in the queue of the group is not, nor is anything held for it.
     */
    @Test
    public void our_event_that_waits_in_the_queue_is_not_taken_and_one_that_went_is()
    {
        fake.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        final GroupMessage waits = event(null);
        waits.direction = 1;
        waits.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        ForumTopics.beforeInsert(waits);
        assertFalse(waits.forum_topic_taken);
        assertTrue(ForumTopicBook.held(GROUP).isEmpty());

        final GroupMessage went = event(null);
        went.direction = 1;
        went.message_id_tox = "0000002A";
        ForumTopics.beforeInsert(went);
        assertTrue(went.forum_topic_taken);
        assertEquals("Lessons", ForumTopics.titleHeld(GROUP, LESSONS));
    }

    /**
     * Rule 55: our event that waited is taken as toxcore takes its text from the queue of the group, by the role it
     * gives us then: as a member nothing is taken; as a moderator it is, and its row is marked as one taken. A text
     * that is no event costs a look at its start.
     */
    @Test
    public void our_event_that_waited_is_taken_as_it_goes_by_the_role_toxcore_gives_us_then()
    {
        fake.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        final GroupMessage waits = event(null);
        waits.direction = 1;
        waits.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        ForumTopics.beforeInsert(waits);
        assertFalse(waits.forum_topic_taken);
        fake.selfRole = GroupPhotoRules.ROLE_USER;
        fake.calls.clear();
        ForumTopics.ownTextWent(waits);
        assertFalse(waits.forum_topic_taken);
        assertTrue(ForumTopicBook.held(GROUP).isEmpty());
        assertFalse(fake.calls.contains("markTaken"));
        fake.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        ForumTopics.ownTextWent(waits);
        assertTrue(waits.forum_topic_taken);
        assertEquals("Lessons", ForumTopics.titleHeld(GROUP, LESSONS));
        assertTrue(fake.calls.contains("markTaken"));
        fake.calls.clear();
        final GroupMessage text = event(null);
        text.direction = 1;
        text.text = "See you";
        ForumTopics.ownTextWent(text);
        ForumTopics.ownTextWent(null);
        assertEquals("[]", fake.calls.toString());
    }

    @Test
    public void leaving_a_group_forgets_its_topics_and_an_import_every_topic()
    {
        ForumTopicBook.offer(GROUP, LESSONS, lessons());
        ForumTopicBook.offer(OTHER_GROUP, LESSONS, lessons());
        ForumTopics.groupLeft(GROUP);
        assertTrue(ForumTopicBook.held(GROUP).isEmpty());
        assertEquals(1, ForumTopicBook.held(OTHER_GROUP).size());
        ForumTopics.everythingGone();
        assertTrue(ForumTopicBook.held(OTHER_GROUP).isEmpty());
        assertFalse(ForumTopicPlaces.knowsTopicsOf(OTHER_GROUP));
    }

    /** Rule 42 (12.15): a group left or deleted here is no group with topics any more, whatever case its id came in. */
    @Test
    public void a_group_left_or_deleted_here_is_no_group_with_topics_any_more()
    {
        ForumTopicBook.offer(GROUP, LESSONS, lessons());
        ForumTopicBook.offer(OTHER_GROUP, LESSONS, lessons());
        assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
        ForumTopics.groupLeft(GROUP);
        assertFalse(ForumTopicPlaces.knowsTopicsOf(GROUP));
        assertTrue(ForumTopicPlaces.knowsTopicsOf(OTHER_GROUP));
        ForumTopics.groupLeft(OTHER_GROUP.toUpperCase(java.util.Locale.ROOT));
        assertFalse(ForumTopicPlaces.knowsTopicsOf(OTHER_GROUP));
    }

    /**
     * Rule 42 (12.15): and so is a group marked left here, however it was left (HelperGroup.set_group_group_we_left:
     * the row's menu, the old public community, a group toxcore no longer holds), whatever case its id came in.
     */
    @Test
    public void a_group_marked_left_here_is_no_group_with_topics_any_more()
    {
        ForumTopicBook.offer(GROUP, LESSONS, lessons());
        ForumTopicBook.offer(OTHER_GROUP, LESSONS, lessons());
        assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
        HelperGroup.set_group_group_we_left(GROUP.toUpperCase(java.util.Locale.ROOT));
        assertFalse(ForumTopicPlaces.knowsTopicsOf(GROUP));
        assertTrue(ForumTopicPlaces.knowsTopicsOf(OTHER_GROUP));
    }
}
