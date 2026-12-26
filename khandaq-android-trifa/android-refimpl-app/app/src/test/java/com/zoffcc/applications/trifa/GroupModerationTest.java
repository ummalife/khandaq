package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): a group's moderation on a device (GroupModeration), with toxcore, the
 * clock and the moderation's thread played here and the entries in the app's preferences: a manager's entries taken
 * one by one and what they take from the rows, an ordinary member's dropped, the entries kept with the profile, the
 * state that goes to a peer that joins, the asks of a joiner and the answers of a manager with their pace, a banned
 * peer that joins, a manager's action here, our own device banned or removed, and the entries gone with their group.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupModerationTest
{
    static final String GROUP = "5a6b7c8d9e0f5a6b7c8d9e0f5a6b7c8d9e0f5a6b7c8d9e0f5a6b7c8d9e0f5a6b";
    static final long NUMBER = 7L;
    static final long NOW_MS = 1_765_843_200_000L;
    static final String FOUNDER = "1111111111111111111111111111111111111111111111111111111111111111";
    static final String MODERATOR = "3333333333333333333333333333333333333333333333333333333333333333";
    static final String MODERATOR2 = "4444444444444444444444444444444444444444444444444444444444444444";
    static final String USER = "6666666666666666666666666666666666666666666666666666666666666666";
    static final String USER2 = "7777777777777777777777777777777777777777777777777777777777777777";
    static final String NEWCOMER = "8888888888888888888888888888888888888888888888888888888888888888";
    /** Our own key in the group, with letters. */
    static final String SELF = "ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789";

    private World tox;
    private GroupModeration moderation;

    @Before
    public void setUp()
    {
        tox = new World();
        tox.prefs.edit().clear().commit();
        moderation = new GroupModeration(tox);
        GroupModeration.use(moderation);
    }

    @After
    public void tearDown()
    {
        GroupModeration.use(null);
    }

    // ---- what comes ----

    @Test
    public void a_managers_change_is_held_applied_at_its_moment_and_passed_on_by_nobody()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        final Entry deletion = Entry.deletionOfText(key(USER), nowS(), 5L);
        final Entry purge = Entry.purge(key(USER), nowS());
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE, Arrays.asList(deletion, purge)));

        assertEquals(sorted(deletion, purge), moderation.held(GROUP));
        assertEquals(Arrays.asList("deletion 6666 moment", "purge 6666 moment"), tox.applied);
        assertEquals(Collections.singletonList(GROUP), tox.changed);
        assertTrue("a member passes nothing on (rule 15)", tox.sent.isEmpty());

        // The same again changes nothing and takes nothing twice.
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE, Arrays.asList(deletion, purge)));
        assertEquals(2, tox.applied.size());
        assertEquals(1, tox.changed.size());

        // Taken another way (an answer, no bit 0), a purge takes what is up to its time (rule 31).
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_LAST,
                                                      Collections.singletonList(Entry.purge(key(USER2), nowS()))));
        assertEquals("purge 7777 late", tox.applied.get(2));
        // A ban takes nothing from the rows (rule 32).
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(USER2), nowS()))));
        assertEquals(3, tox.applied.size());
        assertTrue(GroupModeration.banned(GROUP, USER2));
        assertTrue(tox.left.isEmpty());
    }

    @Test
    public void an_ordinary_members_entries_are_dropped_and_each_entry_is_checked_by_itself()
    {
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        receive(2, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(USER2), nowS()))));
        assertTrue("an ordinary member's are dropped (rule 14)", moderation.held(GROUP).isEmpty());

        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(3, MODERATOR2, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(9, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        // Not listed now, kept as a moderator (rule 1).
        tox.kept.put(USER2, GroupPhotoRules.ROLE_MODERATOR);
        final Entry good = Entry.ban(key(USER), nowS());
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE, Arrays.asList(
                Entry.ban(key(MODERATOR), nowS()),
                Entry.ban(key(FOUNDER), nowS()),
                Entry.ban(key(MODERATOR2), nowS()),
                Entry.ban(key(USER2), nowS()),
                Entry.ban(key(NEWCOMER), nowS() + GroupModerationRules.CLOCK_SLACK_SECONDS + 1L),
                Entry.of(5, key(NEWCOMER), nowS(), GroupModerationRules.ANCHOR_NONE, new byte[32]),
                good)));
        assertEquals("the sender's own key, the founder, a moderator by a moderator, one too far ahead and one of a"
                     + " later version are passed over", Collections.singletonList(good), moderation.held(GROUP));
        assertTrue(GroupModeration.banned(GROUP, USER));
        assertTrue(GroupModeration.banned(GROUP, USER.toLowerCase(Locale.ROOT)));
        assertFalse(GroupModeration.banned(GROUP, MODERATOR2));
        assertFalse(GroupModeration.banned(GROUP, "not a key"));
        assertFalse(GroupModeration.banned(null, USER));

        // The founder bans a moderator.
        receive(9, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(MODERATOR2), nowS()))));
        assertTrue(GroupModeration.banned(GROUP, MODERATOR2));

        // A packet of another length is dropped by its bytes, whole.
        final byte[] longer = Arrays.copyOf(GroupModerationRules.entriesPacket(
                GroupModerationRules.FLAG_CHANGE, Collections.singletonList(Entry.ban(key(NEWCOMER), nowS()))),
                                            GroupModerationRules.ENTRIES_HEAD + GroupModerationRules.ENTRY_SIZE + 1);
        receive(1, longer);
        assertFalse(GroupModeration.banned(GROUP, NEWCOMER));
    }

    @Test
    public void entries_stay_with_the_profile_and_a_damaged_store_reads_as_what_of_it_is_whole()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        final Entry ban = Entry.ban(key(USER), nowS());
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(ban)));
        assertEquals("after a restart", Collections.singletonList(ban), new GroupModeration(tox).held(GROUP));

        final String kept = tox.prefs.getString("entries:" + GROUP, null);
        assertNotNull(kept);
        final byte[] bytes = Base64.getDecoder().decode(kept);
        tox.prefs.edit().putString("entries:" + GROUP, Base64.getEncoder().encodeToString(
                Arrays.copyOf(bytes, bytes.length + 10))).commit();
        assertEquals("a tail shorter than an entry is passed over", Collections.singletonList(ban),
                     new GroupModeration(tox).held(GROUP));
        tox.prefs.edit().putString("entries:" + GROUP, "not what was written").commit();
        assertTrue(new GroupModeration(tox).held(GROUP).isEmpty());

        // A group whose id is no chat id keeps nothing and says nothing.
        tox.prefs.edit().clear().commit();
        tox.changed.clear();
        tox.groupId = "../x";
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(ban)));
        assertTrue("nothing kept", tox.prefs.getAll().isEmpty());
        assertTrue("nothing said", tox.changed.isEmpty());
        assertTrue("nothing held", moderation.held("../x").isEmpty());
    }

    // ---- a peer that joins (rules 24, 26 and 28) ----

    @Test
    public void a_peer_that_joins_gets_the_state_5_to_11_s_later_from_a_manager_that_holds_an_entry()
    {
        holdHere(Entry.ban(key(USER2), nowS() - 100L));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.randomValue = 3250;
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_USER);

        GroupModeration.onPeerJoined(NUMBER, 5);
        tox.advance(8_249L);
        assertTrue(tox.sent.isEmpty());
        tox.advance(1L);
        assertEquals(Collections.singletonList("to 5 state 1"), tox.sentNames());
        final GroupModerationRules.StateRead state = GroupModerationRules.readState(tox.sent.get(0).packet);
        assertArrayEquals(GroupModerationRules.digest(moderation.held(GROUP)), state.digest);
        tox.advance(60_000L);
        assertEquals("once", 1, tox.sent.size());
    }

    @Test
    public void no_state_from_a_member_nor_to_an_observer_nor_to_a_peer_gone_nor_without_an_entry()
    {
        holdHere(Entry.ban(key(USER2), nowS() - 100L));
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_USER);
        GroupModeration.onPeerJoined(NUMBER, 5);
        tox.advance(20_000L);
        assertTrue("an ordinary member sends none", tox.sent.isEmpty());

        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        tox.peer(6, USER, GroupPhotoRules.ROLE_OBSERVER);
        GroupModeration.onPeerJoined(NUMBER, 6);
        tox.advance(20_000L);
        assertTrue("an observer gets none (rule 26)", tox.sent.isEmpty());

        GroupModeration.onPeerJoined(NUMBER, 5);
        tox.gone(5);
        tox.advance(20_000L);
        assertTrue("gone before it went", tox.sent.isEmpty());

        holdHere();
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_USER);
        GroupModeration.onPeerJoined(NUMBER, 5);
        tox.advance(20_000L);
        assertTrue("no entry held: nothing", tox.sent.isEmpty());
    }

    @Test
    public void a_peer_made_member_gets_the_state_as_at_a_join_and_is_not_removed_by_it()
    {
        holdHere(Entry.ban(key(USER), nowS() - 100L));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(6, USER, GroupPhotoRules.ROLE_USER);
        GroupModeration.onMadeMember(NUMBER, 6);
        tox.advance(4_999L);
        assertTrue(tox.sent.isEmpty());
        tox.advance(1L);
        assertEquals(Collections.singletonList("to 6 state 1"), tox.sentNames());
        tox.advance(20_000L);
        assertTrue("only a join removes a banned peer (rule 28)", tox.removed.isEmpty());
    }

    @Test
    public void a_banned_peer_that_joins_gets_its_ban_at_once_and_again_right_before_its_removal()
    {
        final Entry ban = Entry.ban(key(USER), nowS() - 500L);
        holdHere(ban);
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);

        GroupModeration.onPeerJoined(NUMBER, 5);
        assertEquals(Collections.singletonList("to 5 entries 1"), tox.sentNames());
        assertEquals(Collections.singletonList(ban), tox.sent.get(0).entries());
        tox.advance(2_999L);
        assertTrue(tox.removed.isEmpty());
        tox.advance(1L);
        assertEquals("the founder: 3 s after the join", Arrays.asList("to 5 entries 1", "to 5 entries 1", "removed 5"),
                     tox.events);
        tox.advance(20_000L);
        assertEquals("nothing after the removal", 3, tox.events.size());

        // A moderator: 5 + random(0..4) s after the join. An observer banned is removed too.
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.randomValue = 2500;
        tox.events.clear();
        tox.peer(6, USER, GroupPhotoRules.ROLE_OBSERVER);
        GroupModeration.onPeerJoined(NUMBER, 6);
        tox.advance(7_499L);
        assertEquals(Collections.singletonList("to 6 entries 1"), tox.events);
        tox.advance(1L);
        assertEquals(Arrays.asList("to 6 entries 1", "to 6 entries 1", "removed 6"), tox.events);
    }

    @Test
    public void a_banned_moderator_or_a_peer_gone_or_a_manager_no_longer_one_removes_nobody()
    {
        holdHere(Entry.ban(key(MODERATOR2), nowS() - 500L));
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        tox.peer(3, MODERATOR2, GroupPhotoRules.ROLE_MODERATOR);
        GroupModeration.onPeerJoined(NUMBER, 3);
        tox.advance(20_000L);
        assertTrue("a moderator is not removed at a join", tox.removed.isEmpty());
        assertEquals("it gets the state", Collections.singletonList("to 3 state 1"), tox.sentNames());

        holdHere(Entry.ban(key(USER), nowS() - 500L));
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);
        GroupModeration.onPeerJoined(NUMBER, 5);
        tox.gone(5);
        tox.advance(20_000L);
        assertEquals(Collections.singletonList("to 5 entries 1"), tox.events);

        holdHere(Entry.ban(key(USER), nowS() - 500L));
        tox.peer(5, USER, GroupPhotoRules.ROLE_USER);
        GroupModeration.onPeerJoined(NUMBER, 5);
        tox.selfRole = GroupPhotoRules.ROLE_USER;
        tox.advance(20_000L);
        assertEquals(Collections.singletonList("to 5 entries 1"), tox.events);
    }

    // ---- the asks of a joiner and the answers (rules 25 and 27) ----

    @Test
    public void a_state_that_differs_is_asked_for_and_the_answer_is_taken_as_it_comes()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(9, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        final List<Entry> theirs = sorted(Entry.ban(key(USER), nowS() - 50L), Entry.purge(key(USER2), nowS() - 40L));
        final byte[] digest = GroupModerationRules.digest(theirs);
        receive(1, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 2, digest));
        assertEquals(Collections.singletonList("to 1 ask 0"), tox.sentNames());
        assertArrayEquals(GroupModerationRules.digest(Collections.emptyList()),
                          GroupModerationRules.readState(tox.sent.get(0).packet).digest);

        // Another manager's state while the ask waits: no second ask.
        receive(9, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 2, digest));
        assertEquals(1, tox.sent.size());

        // The answer, part by part, each taken as it comes.
        receive(1, GroupModerationRules.entriesPacket(0, theirs.subList(0, 1)));
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_LAST, theirs.subList(1, 2)));
        assertEquals(theirs, moderation.held(GROUP));
        assertEquals(Collections.singletonList("purge 7777 late"), tox.applied);
        // The founder's state is what is held now: nobody else is asked.
        tox.advance(30_000L);
        assertEquals(1, tox.sent.size());

        // An ordinary member's state is dropped (rule 21).
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        receive(2, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 5, new byte[32]));
        assertEquals(1, tox.sent.size());
    }

    /**
     * Rule 25: the packet with bit 1 of the manager asked ends its ask, and the next manager whose state still differs
     * from what is held then is asked at once, not after the wait of 10 s.
     */
    @Test
    public void the_end_of_an_answer_asks_the_next_manager_whose_state_still_differs_at_once()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(9, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        final List<Entry> first = Collections.singletonList(Entry.ban(key(USER), nowS() - 50L));
        final List<Entry> more = sorted(first.get(0), Entry.purge(key(USER2), nowS() - 40L));
        receive(1, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 1,
                                                    GroupModerationRules.digest(first)));
        receive(9, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 2,
                                                    GroupModerationRules.digest(more)));
        assertEquals(Collections.singletonList("to 1 ask 0"), tox.sentNames());

        receive(9, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_LAST, Collections.emptyList()));
        assertEquals("bit 1 of a manager not asked", Collections.singletonList("to 1 ask 0"), tox.sentNames());

        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_LAST, first));
        assertEquals(first, moderation.held(GROUP));
        assertEquals("at once, with what is held now", Arrays.asList("to 1 ask 0", "to 9 ask 1"), tox.sentNames());
    }

    /** Rule 25: bit 1 of a manager that was not asked ends nothing: the ask still ends when its 10 s run out. */
    @Test
    public void bit_1_of_a_manager_not_asked_leaves_the_ask_its_10_s()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(9, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        final byte[] other = new byte[32];
        Arrays.fill(other, (byte) 7);
        receive(1, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 1, other));
        receive(9, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 1, other));
        assertEquals(Collections.singletonList("to 1 ask 0"), tox.sentNames());

        receive(9, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_LAST, Collections.emptyList()));
        tox.advance(9_999L);
        assertEquals(Collections.singletonList("to 1 ask 0"), tox.sentNames());
        tox.advance(1L);
        assertEquals("the 10 s of the ask of 1 ran out", Arrays.asList("to 1 ask 0", "to 9 ask 0"), tox.sentNames());
    }

    @Test
    public void an_ask_waits_10_s_and_a_join_of_our_own_asks_at_most_three_times()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(3, MODERATOR2, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(9, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        tox.peer(4, USER2, GroupPhotoRules.ROLE_MODERATOR);
        final byte[] other = new byte[32];
        Arrays.fill(other, (byte) 7);
        for (final long id : new long[]{1, 3, 9, 4})
        {
            receive(id, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 1, other));
        }
        assertEquals(Collections.singletonList("to 1 ask 0"), tox.sentNames());
        tox.advance(9_999L);
        assertEquals(1, tox.sent.size());
        tox.advance(1L);
        assertEquals(Arrays.asList("to 1 ask 0", "to 3 ask 0"), tox.sentNames());
        tox.advance(10_000L);
        assertEquals(Arrays.asList("to 1 ask 0", "to 3 ask 0", "to 9 ask 0"), tox.sentNames());
        tox.advance(60_000L);
        assertEquals("three asks for a join of our own", 3, tox.sent.size());

        // A join of our own: three again, for the states that come after it.
        GroupModeration.onSelfJoined(NUMBER);
        receive(4, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 1, other));
        assertEquals("to 4 ask 0", tox.sentNames().get(3));

        // An observer never asks (rule 26).
        tox.selfRole = GroupPhotoRules.ROLE_OBSERVER;
        GroupModeration.onSelfJoined(NUMBER);
        tox.sent.clear();
        receive(1, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_STATE, 1, other));
        tox.advance(30_000L);
        assertTrue(tox.sent.isEmpty());
    }

    @Test
    public void a_manager_answers_with_every_entry_18_to_a_packet_the_last_with_bit_1()
    {
        final List<Entry> held = new ArrayList<>();
        for (int i = 1; i <= 20; i++)
        {
            held.add(Entry.deletionOfText(key(USER), nowS() - i, i));
        }
        holdHere(held.toArray(new Entry[0]));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_USER);
        receive(5, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 0,
                                                    GroupModerationRules.digest(Collections.emptyList())));
        assertEquals(Arrays.asList("to 5 entries 18", "to 5 entries 2 last"), tox.sentNames());
        final List<Entry> answered = new ArrayList<>(tox.sent.get(0).entries());
        answered.addAll(tox.sent.get(1).entries());
        assertEquals("in ascending order of their bytes", sorted(held.toArray(new Entry[0])), answered);

        // With none held, one packet with no entry and bit 1.
        holdHere();
        tox.peer(6, USER2, GroupPhotoRules.ROLE_USER);
        final byte[] other = new byte[32];
        Arrays.fill(other, (byte) 7);
        receive(6, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 3, other));
        assertEquals(Collections.singletonList("to 6 entries 0 last"), tox.sentNames());
    }

    @Test
    public void answers_are_paced_by_peer_and_by_group_and_a_member_never_answers()
    {
        final Entry one = Entry.ban(key(USER), nowS() - 10L);
        holdHere(one);
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        final byte[] empty = GroupModerationRules.digest(Collections.emptyList());
        for (long id = 10; id <= 22; id++)
        {
            tox.peer(id, String.format(Locale.ROOT, "%064X", id), GroupPhotoRules.ROLE_USER);
        }
        receive(10, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 0, empty));
        receive(10, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 0, empty));
        assertEquals("one ask of a peer in 60 s", 1, tox.sent.size());
        receive(11, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 1,
                                                     GroupModerationRules.digest(Collections.singletonList(one))));
        assertEquals("one that holds what we hold: none, and not counted", 1, tox.sent.size());
        for (long id = 12; id <= 20; id++)
        {
            receive(id, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 0, empty));
        }
        assertEquals(10, tox.sent.size());
        receive(21, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 0, empty));
        assertEquals("ten of a group in 60 s", 10, tox.sent.size());
        tox.advance(60_000L);
        receive(21, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 0, empty));
        assertEquals(11, tox.sent.size());

        tox.selfRole = GroupPhotoRules.ROLE_USER;
        receive(22, GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, 0, empty));
        assertEquals("a member never answers", 11, tox.sent.size());
    }

    // ---- an action made here (rules 1, 3, 8, 13, 23 and 43) ----

    @Test
    public void our_action_is_held_applied_and_sent_to_the_group_18_to_a_packet_then_a_ban_removes()
    {
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        final GroupModeration.Action action = new GroupModeration.Action();
        for (int i = 1; i <= 20; i++)
        {
            action.deleteText(USER, i);
        }
        action.purge(USER).ban(USER);
        assertEquals(GroupModeration.Result.DONE, GroupModeration.moderate(GROUP, action));

        // The entries alone: the removal of the ban is a step of its own, after ours by 01 42 (rule 8, step 3).
        assertEquals(Arrays.asList("group entries 18 change", "group entries 4 change"), tox.events);
        final List<Entry> sent = new ArrayList<>(tox.sent.get(0).entries());
        sent.addAll(tox.sent.get(1).entries());
        for (int i = 0; i < 20; i++)
        {
            assertEquals(GroupModerationRules.KIND_DELETION, sent.get(i).kind());
            assertEquals(i + 1, sent.get(i).textId());
        }
        assertEquals("the deletions, Delete all from, then the ban", GroupModerationRules.KIND_PURGE,
                     sent.get(20).kind());
        assertEquals(GroupModerationRules.KIND_BAN, sent.get(21).kind());
        for (final Entry e : sent)
        {
            assertEquals(USER, e.keyHex());
            assertEquals(nowS(), e.at());
        }
        assertEquals(22, moderation.held(GROUP).size());
        assertEquals("kept with the profile (rule 73)", moderation.held(GROUP), new GroupModeration(tox).held(GROUP));
        assertEquals(21, tox.applied.size());
        for (final String a : tox.applied)
        {
            assertTrue(a, a.endsWith(" moment"));
        }
        assertTrue(GroupModeration.banned(GROUP, USER));
        assertEquals(Collections.singletonList(GROUP), tox.changed);
        GroupModeration.removeTheBanned(GROUP, action);
        assertEquals(Arrays.asList("group entries 18 change", "group entries 4 change", "removed 2"), tox.events);

        // Made again in the same second: a deletion held already goes no more.
        tox.events.clear();
        assertEquals(GroupModeration.Result.DONE,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().deleteText(USER, 1)));
        assertTrue(tox.events.isEmpty());
    }

    @Test
    public void our_action_is_refused_while_it_may_not_be_made()
    {
        tox.peer(3, MODERATOR2, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        assertEquals("a member", GroupModeration.Result.NOT_ALLOWED,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().ban(USER)));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        assertEquals("a moderator by a moderator", GroupModeration.Result.NOT_ALLOWED,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().ban(MODERATOR2)));
        assertEquals("ourselves", GroupModeration.Result.NOT_ALLOWED,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().ban(SELF.toLowerCase(Locale.ROOT))));
        tox.kept.put(USER2, GroupPhotoRules.ROLE_MODERATOR);
        assertEquals("not listed, kept as a moderator", GroupModeration.Result.NOT_ALLOWED,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().ban(USER2)));
        assertEquals("nothing to do", GroupModeration.Result.NOT_ALLOWED,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action()));
        assertEquals("not a group", GroupModeration.Result.NOT_ALLOWED,
                     GroupModeration.moderate("not a group", new GroupModeration.Action().ban(USER)));
        tox.connected = false;
        assertEquals(GroupModeration.Result.NOT_CONNECTED,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().ban(USER)));
        tox.connected = true;
        tox.groupId = NEWCOMER.toLowerCase(Locale.ROOT);
        assertEquals("a group that we left", GroupModeration.Result.NOT_ALLOWED,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().ban(USER)));
        tox.groupId = GROUP;
        assertEquals("a file id of another length", GroupModeration.Result.FAILED, GroupModeration.moderate(
                GROUP, new GroupModeration.Action().deleteFile(USER, new byte[31])));
        assertTrue(tox.events.isEmpty());
        assertTrue(moderation.held(GROUP).isEmpty());

        // The founder bans a moderator, who is removed in the step of its own; one who is not online is banned alone.
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        final GroupModeration.Action moderator = new GroupModeration.Action().ban(MODERATOR2);
        assertEquals(GroupModeration.Result.DONE, GroupModeration.moderate(GROUP, moderator));
        assertTrue(tox.removed.isEmpty());
        GroupModeration.removeTheBanned(GROUP, moderator);
        assertEquals(Collections.singletonList("3"), tox.removed);
        final GroupModeration.Action away = new GroupModeration.Action().ban(NEWCOMER);
        assertEquals(GroupModeration.Result.DONE, GroupModeration.moderate(GROUP, away));
        GroupModeration.removeTheBanned(GROUP, away);
        assertEquals(1, tox.removed.size());
        assertTrue(GroupModeration.banned(GROUP, NEWCOMER));
    }

    /**
     * Rule 8, step 3, a step of its own after the entries and ours: a ban among the action's removes its member while
     * the ban is held and toxcore lists them, and nothing else removes anyone.
     */
    @Test
    public void the_removal_of_a_ban_is_a_step_of_its_own_while_the_ban_is_held_and_toxcore_lists_them()
    {
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        tox.peer(4, USER2, GroupPhotoRules.ROLE_USER);
        final GroupModeration.Action ban = new GroupModeration.Action().deleteText(USER, 7).ban(USER);
        assertEquals(GroupModeration.Result.DONE, GroupModeration.moderate(GROUP, ban));
        assertEquals("the entries alone", Collections.singletonList("group entries 2 change"), tox.events);

        GroupModeration.removeTheBanned(GROUP, ban);
        assertEquals(Arrays.asList("group entries 2 change", "removed 2"), tox.events);
        GroupModeration.removeTheBanned(GROUP, ban);
        assertEquals("no longer listed", Collections.singletonList("2"), tox.removed);

        // No ban among them: a deletion, Delete all from, an unban.
        final GroupModeration.Action none = new GroupModeration.Action().deleteText(USER2, 8).purge(USER2);
        assertEquals(GroupModeration.Result.DONE, GroupModeration.moderate(GROUP, none));
        GroupModeration.removeTheBanned(GROUP, none);
        GroupModeration.removeTheBanned(GROUP, new GroupModeration.Action().unban(USER2));
        assertEquals(1, tox.removed.size());

        // A ban lifted meanwhile, and one of a group that is not held, remove nobody.
        final GroupModeration.Action ban2 = new GroupModeration.Action().ban(USER2);
        assertEquals(GroupModeration.Result.DONE, GroupModeration.moderate(GROUP, ban2));
        assertEquals(GroupModeration.Result.DONE,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().unban(USER2)));
        GroupModeration.removeTheBanned(GROUP, ban2);
        assertEquals(1, tox.removed.size());
        assertEquals(GroupModeration.Result.DONE, GroupModeration.moderate(GROUP, ban2));
        GroupModeration.removeTheBanned("not a group", ban2);
        GroupModeration.removeTheBanned(null, ban2);
        tox.groupId = NEWCOMER.toLowerCase(Locale.ROOT);
        GroupModeration.removeTheBanned(GROUP, ban2);
        tox.groupId = GROUP;
        assertEquals(1, tox.removed.size());
        // Nor an action with no ban, of a member banned already.
        GroupModeration.removeTheBanned(GROUP, none);
        assertEquals(1, tox.removed.size());
        GroupModeration.removeTheBanned(GROUP, ban2);
        assertEquals(Arrays.asList("2", "4"), tox.removed);
    }

    @Test
    public void an_unban_made_on_a_clock_behind_is_newer_than_the_ban_held()
    {
        tox.peer(9, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        final long banAt = nowS() + 200L;
        receive(9, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(USER), banAt))));
        assertTrue(GroupModeration.banned(GROUP, USER));

        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        assertEquals(GroupModeration.Result.DONE,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().unban(USER)));
        assertFalse(GroupModeration.banned(GROUP, USER));
        final Entry unban = tox.sent.get(tox.sent.size() - 1).entries().get(0);
        assertEquals(GroupModerationRules.KIND_UNBAN, unban.kind());
        assertEquals("after the ban held (rule 13)", banAt + 1L, unban.at());

        // Delete all from twice in one second: the second is after the first.
        GroupModeration.moderate(GROUP, new GroupModeration.Action().purge(USER));
        GroupModeration.moderate(GROUP, new GroupModeration.Action().purge(USER));
        final Entry second = tox.sent.get(tox.sent.size() - 1).entries().get(0);
        assertEquals(nowS() + 1L, second.at());
    }

    @Test
    public void a_ban_that_comes_to_hold_is_told_to_the_platform_once_and_an_unban_is_not()
    {
        // KHANDAQ (docs/NETWORK.md rule 74): the device forgets when it first saw a key whose ban came to hold here,
        // from a manager's change, as at a join, or at our own action.
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        tox.peer(3, USER2, GroupPhotoRules.ROLE_USER);
        final byte[] ban = GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                              Collections.singletonList(Entry.ban(key(USER), nowS())));
        receive(1, ban);
        assertEquals(Collections.singletonList(USER), tox.bansHeld);
        receive(1, ban);
        assertEquals("the same again is not taken", 1, tox.bansHeld.size());
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_LAST,
                                                      Collections.singletonList(Entry.ban(key(USER2), nowS()))));
        assertEquals(Arrays.asList(USER, USER2), tox.bansHeld);

        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        assertEquals(GroupModeration.Result.DONE,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().unban(USER)));
        assertEquals("an unban gives nothing back", 2, tox.bansHeld.size());
        assertEquals(GroupModeration.Result.DONE,
                     GroupModeration.moderate(GROUP, new GroupModeration.Action().ban(USER)));
        assertEquals(Arrays.asList(USER, USER2, USER), tox.bansHeld);
    }

    // ---- our own device (rules 39 to 41) ----

    @Test
    public void a_ban_of_our_own_key_leaves_the_group_with_its_line_and_refuses_a_join_until_it_is_deleted()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(SELF), nowS()))));
        assertEquals("the line kept before the leave", Collections.singletonList(GROUP + " banned"), tox.left);
        assertTrue("no member's first sight to forget (docs/NETWORK.md rule 74)", tox.bansHeld.isEmpty());
        assertEquals(GroupModerationRules.LINE_BANNED, GroupModeration.line(GROUP));
        assertTrue(GroupModeration.refusesJoin(GROUP));
        assertTrue(GroupModeration.refusesJoin(GROUP.toUpperCase(Locale.ROOT)));
        assertEquals("air_group_moderation_banned", words(GroupModeration.leftWords(GROUP)));

        GroupModeration.groupGone(GROUP);
        assertNull(GroupModeration.line(GROUP));
        assertFalse("Delete of the group lifts it (rule 40)", GroupModeration.refusesJoin(GROUP));
        assertEquals("group_send_left_group", words(GroupModeration.leftWords(GROUP)));
        assertTrue(moderation.held(GROUP).isEmpty());
    }

    @Test
    public void the_card_of_an_invitation_to_a_group_that_banned_us_says_the_line_of_the_ban()
    {
        final AirInviteStore.Invite invite = AirInviteStore.Invite.of(
                "i1", AirInviteStore.Kind.GROUP, FOUNDER, "G", GROUP.toUpperCase(Locale.ROOT) + "0102", 0, 1L);
        assertNotNull(invite);
        assertEquals("air_invite_join_failed",
                     words(GroupModeration.joinFailedWords(invite, R.string.air_invite_join_failed)));

        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(SELF), nowS()))));
        assertEquals("air_group_moderation_banned",
                     words(GroupModeration.joinFailedWords(invite, R.string.air_invite_join_failed)));
        assertEquals("air_invite_join_failed",
                     words(GroupModeration.joinFailedWords(null, R.string.air_invite_join_failed)));

        // A removal refuses nothing.
        GroupModeration.groupGone(GROUP);
        GroupModeration.onRemoved(NUMBER);
        assertEquals("air_invite_join_failed",
                     words(GroupModeration.joinFailedWords(invite, R.string.air_invite_join_failed)));
    }

    @Test
    public void a_ban_of_our_key_that_rule_14_does_not_take_leaves_nothing()
    {
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(SELF), nowS()))));
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(SELF), nowS()))));
        assertTrue(tox.left.isEmpty());
        assertNull(GroupModeration.line(GROUP));
        assertTrue(moderation.held(GROUP).isEmpty());
    }

    @Test
    public void a_removal_of_ourselves_leaves_the_group_with_its_line_and_a_join_is_allowed()
    {
        GroupModeration.onRemoved(NUMBER);
        assertEquals(Collections.singletonList(GROUP + " removed"), tox.left);
        assertEquals(GroupModerationRules.LINE_REMOVED, GroupModeration.line(GROUP));
        assertFalse(GroupModeration.refusesJoin(GROUP));
        assertEquals("air_group_moderation_removed", words(GroupModeration.leftWords(GROUP)));
        assertEquals(Collections.singletonList(GROUP), tox.changed);

        // In the group again by an invitation or its ID: the line goes.
        GroupModeration.joinedAgain(GROUP);
        assertNull(GroupModeration.line(GROUP));
        assertEquals(2, tox.changed.size());
        GroupModeration.joinedAgain(GROUP);
        assertEquals("nothing more", 2, tox.changed.size());

        // A group that toxcore does not know: nothing.
        GroupModeration.onRemoved(99L);
        assertEquals(1, tox.left.size());
    }

    // ---- gone (rule 74) ----

    @Test
    public void a_group_gone_or_every_group_gone_takes_the_entries_and_the_line()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(USER), nowS()))));
        GroupModeration.onRemoved(NUMBER);
        final int changes = tox.changed.size();
        GroupModeration.groupGone(GROUP);
        assertEquals("said once more", changes + 1, tox.changed.size());
        assertEquals(GROUP, tox.changed.get(changes));
        assertTrue(moderation.held(GROUP).isEmpty());
        assertNull(GroupModeration.line(GROUP));
        assertTrue(tox.prefs.getAll().isEmpty());
        assertTrue(new GroupModeration(tox).held(GROUP).isEmpty());

        receive(1, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                      Collections.singletonList(Entry.ban(key(USER), nowS()))));
        GroupModeration.onRemoved(NUMBER);
        GroupModeration.everythingGone();
        assertTrue(tox.prefs.getAll().isEmpty());
        assertTrue(moderation.held(GROUP).isEmpty());
        assertNull(GroupModeration.line(GROUP));
    }

    @Test
    public void khandaq_community_is_moderated_as_any_group_and_the_ban_list_is_the_newest_first()
    {
        tox.groupId = KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT);
        tox.peer(9, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        receive(9, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE, Arrays.asList(
                Entry.ban(key(NEWCOMER), nowS() - 10L), Entry.ban(key(USER2), nowS()),
                Entry.ban(key(USER), nowS() - 10L), Entry.unban(key(MODERATOR), nowS()))));
        final List<String> keys = new ArrayList<>();
        for (final Entry e : GroupModeration.bans(KhandaqCommunity.CHAT_ID))
        {
            keys.add(e.keyHex());
        }
        assertEquals("the newest first, of two at one second the smaller key first",
                     Arrays.asList(USER2, USER, NEWCOMER), keys);
        assertTrue(GroupModeration.bans("not a group").isEmpty());
    }

    // ---- the test's world ----

    private long nowS()
    {
        return tox.now / 1000L;
    }

    private static byte[] key(final String hex)
    {
        return GroupContactPackets.fromHex(hex, GroupModerationRules.KEY_SIZE);
    }

    private static List<Entry> sorted(final Entry... entries)
    {
        final List<Entry> out = new ArrayList<>(Arrays.asList(entries));
        Collections.sort(out);
        return out;
    }

    /** The name of an app's string by its id, read from R: the app's own resources are not loaded here. */
    private static String words(final int id)
    {
        for (final Field f : R.string.class.getFields())
        {
            try
            {
                if (f.getInt(null) == id)
                {
                    return f.getName();
                }
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(e);
            }
        }
        return "no string " + id;
    }

    private void receive(final long peerId, final byte[] packet)
    {
        assertTrue(GroupModeration.isOurs(packet, packet.length));
        GroupModeration.onPacket(NUMBER, peerId, packet, packet.length);
    }

    /** These entries held, as after a restart of the app; whatever was due before goes. */
    private void holdHere(final Entry... entries)
    {
        tox.cancelAll();
        tox.sent.clear();
        tox.events.clear();
        tox.removed.clear();
        final byte[] bytes = new byte[entries.length * GroupModerationRules.ENTRY_SIZE];
        for (int i = 0; i < entries.length; i++)
        {
            System.arraycopy(entries[i].bytes(), 0, bytes, i * GroupModerationRules.ENTRY_SIZE,
                             GroupModerationRules.ENTRY_SIZE);
        }
        tox.prefs.edit().clear().putString("entries:" + GROUP, Base64.getEncoder().encodeToString(bytes)).commit();
        moderation = new GroupModeration(tox);
        GroupModeration.use(moderation);
    }

    /** toxcore, the clock and the moderation's thread of a test: one group, its peers by number. */
    static final class World implements GroupModeration.Platform
    {
        static final class Sent
        {
            final String to;
            final byte[] packet;

            Sent(final String to, final byte[] packet)
            {
                this.to = to;
                this.packet = packet;
            }

            String name()
            {
                if ((packet[7] & 0xFF) == GroupModerationRules.PKT_STATE)
                {
                    final GroupModerationRules.StateRead read = GroupModerationRules.readState(packet);
                    assertFalse(read.dropped());
                    return to + (read.kind == GroupModerationRules.STATE_KIND_ASK ? " ask " : " state ") + read.count;
                }
                final GroupModerationRules.EntriesRead read = GroupModerationRules.readEntries(packet);
                assertFalse(read.dropped());
                return to + " entries " + read.entries.size() + (read.change ? " change" : "")
                       + (read.last ? " last" : "");
            }

            List<Entry> entries()
            {
                final List<Entry> out = new ArrayList<>();
                for (final GroupModerationRules.EntryRead e : GroupModerationRules.readEntries(packet).entries)
                {
                    assertNotNull(e.entry);
                    out.add(e.entry);
                }
                return out;
            }
        }

        private static final class Task
        {
            final long at;
            final Runnable run;
            boolean cancelled;

            Task(final long at, final Runnable run)
            {
                this.at = at;
                this.run = run;
            }
        }

        final SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("group_moderation_test", Context.MODE_PRIVATE);
        long now = NOW_MS;
        String groupId = GROUP;
        boolean connected = true;
        int selfRole = GroupPhotoRules.ROLE_USER;
        int randomValue;
        final Map<Long, String> keys = new HashMap<>();
        final Map<Long, Integer> roles = new HashMap<>();
        /** The roles kept here for keys toxcore does not list (rule 1). */
        final Map<String, Integer> kept = new HashMap<>();
        final List<Sent> sent = new ArrayList<>();
        /** What went out and whom toxcore removed, in their order. */
        final List<String> events = new ArrayList<>();
        final List<String> removed = new ArrayList<>();
        final List<String> applied = new ArrayList<>();
        final List<String> left = new ArrayList<>();
        final List<String> changed = new ArrayList<>();
        /** The keys whose ban came to hold, as the platform was told (docs/NETWORK.md rule 74). */
        final List<String> bansHeld = new ArrayList<>();
        private final List<Task> tasks = new ArrayList<>();

        void peer(final long id, final String key, final int role)
        {
            keys.put(id, key);
            roles.put(id, role);
        }

        void gone(final long id)
        {
            keys.remove(id);
            roles.remove(id);
        }

        void cancelAll()
        {
            for (final Task t : tasks)
            {
                t.cancelled = true;
            }
            tasks.clear();
        }

        List<String> sentNames()
        {
            final List<String> names = new ArrayList<>();
            for (final Sent s : sent)
            {
                names.add(s.name());
            }
            return names;
        }

        /** The clock goes on, and what was due runs, in order. */
        void advance(final long ms)
        {
            final long end = now + ms;
            while (true)
            {
                Task next = null;
                for (final Task t : tasks)
                {
                    if (!t.cancelled && t.at <= end && (next == null || t.at < next.at))
                    {
                        next = t;
                    }
                }
                if (next == null)
                {
                    break;
                }
                tasks.remove(next);
                now = Math.max(now, next.at);
                next.run.run();
            }
            now = end;
        }

        @Override
        public long nowMs()
        {
            return now;
        }

        @Override
        public int random(final int bound)
        {
            return Math.min(randomValue, bound - 1);
        }

        @Override
        public void run(final Runnable task)
        {
            task.run();
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            final Task t = new Task(now + delayMs, task);
            tasks.add(t);
            return () -> t.cancelled = true;
        }

        @Override
        public <T> T call(final Callable<T> task) throws Exception
        {
            return task.call();
        }

        @Override
        public SharedPreferences prefs()
        {
            return prefs;
        }

        @Override
        public long groupNumber(final String id)
        {
            return groupId.equalsIgnoreCase(id) ? NUMBER : -1L;
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return groupNumber == NUMBER ? groupId : null;
        }

        @Override
        public boolean connected(final long groupNumber)
        {
            return connected;
        }

        @Override
        public int selfRole(final long groupNumber)
        {
            return selfRole;
        }

        @Override
        public String selfKey(final long groupNumber)
        {
            return SELF;
        }

        @Override
        public int peerRole(final long groupNumber, final long peerId)
        {
            final Integer role = roles.get(peerId);
            return role == null ? GroupModerationRules.ROLE_NONE : role;
        }

        @Override
        public String peerKey(final long groupNumber, final long peerId)
        {
            return keys.get(peerId);
        }

        @Override
        public long peerId(final String id, final String peerKey)
        {
            for (final Map.Entry<Long, String> e : keys.entrySet())
            {
                if (e.getValue().equalsIgnoreCase(peerKey))
                {
                    return e.getKey();
                }
            }
            return -2L;
        }

        @Override
        public int memberRole(final String id, final long groupNumber, final String key)
        {
            if (SELF.equalsIgnoreCase(key))
            {
                return selfRole;
            }
            final long peer = peerId(id, key);
            if (peer >= 0)
            {
                return peerRole(groupNumber, peer);
            }
            final Integer role = kept.get(key.toUpperCase(Locale.ROOT));
            return role == null ? GroupPhotoRules.ROLE_USER : role;
        }

        @Override
        public boolean sendGroup(final long groupNumber, final byte[] packet)
        {
            final Sent s = new Sent("group", packet);
            sent.add(s);
            events.add(s.name());
            return true;
        }

        @Override
        public boolean sendPrivate(final long groupNumber, final long peerId, final byte[] packet)
        {
            final Sent s = new Sent("to " + peerId, packet);
            sent.add(s);
            events.add(s.name());
            return true;
        }

        @Override
        public boolean remove(final String id, final long groupNumber, final long peerId, final String key)
        {
            removed.add(String.valueOf(peerId));
            events.add("removed " + peerId);
            gone(peerId);
            return true;
        }

        @Override
        public void apply(final String id, final Entry entry, final boolean moment)
        {
            final String kind = entry.kind() == GroupModerationRules.KIND_PURGE ? "purge" : "deletion";
            applied.add(kind + " " + entry.keyHex().substring(0, 4) + (moment ? " moment" : " late"));
        }

        @Override
        public void leave(final String id, final long groupNumber)
        {
            left.add(id + " " + GroupModeration.line(id));
        }

        @Override
        public void changed(final String id)
        {
            changed.add(id);
        }

        @Override
        public void banHeld(final String id, final String key)
        {
            bansHeld.add(key);
        }
    }
}
