package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2): the founder's word on an admin's phone (GroupFounderWord),
 * with toxcore, the clock and the word's thread played here. A word that we are its admin is asked about by member
 * proof, of the key that toxcore gives as the group's founder, and stands on its contact's yes within 10 s; a no, no
 * answer, a word taken back and its contact gone offline take it away (rules 50 and 51). While it stands, a change of
 * role goes to that contact as a why 07 with a nonce, and its why 08 says what came of it, or 10 s say that the founder
 * did not answer (rule 52). A word that comes before toxcore lists the founder waits for it, one for a group, while
 * its contact is online and for 10 minutes at most, and is checked again from the start at a join of its own group
 * once toxcore gives that group's founder; a join of any group drops it once its contact is one no longer. A question
 * goes with its contact, and its no or its end takes nothing of another contact's word that stands. A group left or
 * deleted and a new session take the words away, and a word from no contact or about a group not held is dropped at
 * once. What rule 58 drops changes nothing; member proof's answers, the packets of a friend and the peers that join
 * reach the word where the app meets toxcore.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFounderWordTest
{
    private static final String GROUP = GroupModerationTest.GROUP;
    /** The key in the group of the peer that toxcore gives as its founder. */
    private static final String FOUNDER = GroupModerationTest.FOUNDER;
    private static final String MEMBER = GroupModerationTest.USER;
    /** The contact that gives the word, and another one. */
    private static final String F = "F0E1D2C3B4A5968778695A4B3C2D1E0FF0E1D2C3B4A5968778695A4B3C2D1E0F";
    private static final String OTHER = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0";
    private static final long FN = 5L;
    private static final long OTHER_FN = 6L;
    private static final long GROUP_NUMBER = 3L;

    private Tox tox;
    private final List<GroupFounderWord.Outcome> told = new ArrayList<>();
    /** Each outcome told, and whether it came on the main thread. */
    private final List<Boolean> toldOnMain = new ArrayList<>();
    private final GroupFounderWord.Answer answer = outcome -> {
        told.add(outcome);
        toldOnMain.add(tox.inMain);
    };
    private GroupMemberProof.Native proofBefore;
    private Executor proofWorkBefore;
    private GroupContactExchange.Scan scanBefore;

    @Before
    public void setUp()
    {
        tox = new Tox();
        tox.friends.put(FN, F);
        tox.friends.put(OTHER_FN, OTHER);
        tox.groups.put(GROUP, GROUP_NUMBER);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.use(new GroupFounderWord(tox));
        proofBefore = GroupMemberProof.NATIVE;
        proofWorkBefore = GroupMemberProof.WORK;
        scanBefore = GroupContactExchange.SCAN;
    }

    @After
    public void tearDown()
    {
        GroupFounderWord.use(null);
        GroupModeration.use(null);
        GroupMemberProof.NATIVE = proofBefore;
        GroupMemberProof.WORK = proofWorkBefore;
        GroupContactExchange.SCAN = scanBefore;
    }

    // ---- the word (rules 50 and 51) ----

    @Test
    public void a_word_that_we_are_its_admin_is_asked_about_and_stands_on_the_yes_of_its_contact()
    {
        assertTrue(GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE));
        assertEquals("one question of member proof, to the contact of the word", 1, tox.sent.size());
        assertEquals(FN, tox.sent.get(0).friendNumber);
        final GroupMemberProof.Packet question = GroupMemberProof.read(tox.sent.get(0).packet,
                                                                       tox.sent.get(0).packet.length);
        assertNotNull(question);
        assertEquals(GroupMemberProof.WHY_QUESTION, question.why);
        assertArrayEquals("about the key that toxcore gives as the founder", founderSubject(), question.subject);
        assertFalse("not before the yes", GroupFounderWord.stands(GROUP));

        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
        assertTrue("by the group's id in any case", GroupFounderWord.stands(GROUP.toUpperCase(Locale.ROOT)));
        assertFalse("another group", GroupFounderWord.stands(GroupModerationTest.NEWCOMER));
    }

    @Test
    public void a_no_or_no_answer_in_10_s_drops_the_word()
    {
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.answered(F, founderSubject(), false);
        assertFalse(GroupFounderWord.stands(GROUP));
        GroupFounderWord.answered(F, founderSubject(), true);
        assertFalse("a yes after the no asks nothing and makes nothing stand", GroupFounderWord.stands(GROUP));

        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.advance(GroupFounderWord.CHECK_MS);
        GroupFounderWord.answered(F, founderSubject(), true);
        assertFalse("a yes past 10 s", GroupFounderWord.stands(GROUP));

        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.advance(GroupFounderWord.CHECK_MS - 1);
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue("a yes within 10 s", GroupFounderWord.stands(GROUP));
        assertEquals(10_000L, GroupFounderWord.CHECK_MS);
    }

    @Test
    public void a_word_taken_back_or_its_contact_gone_offline_takes_the_items_away()
    {
        stand();
        GroupFounderWord.onPacket(FN, word(0), GroupModerationRules.WORD_SIZE);
        assertFalse("you are no longer my admin", GroupFounderWord.stands(GROUP));
        assertEquals("a word that we are not its admin asks nothing", 1, tox.sent.size());

        stand();
        GroupFounderWord.contactWent(F);
        assertFalse(GroupFounderWord.stands(GROUP));

        // The word of another contact does not take away the one that stands, nor does it going offline.
        stand();
        GroupFounderWord.onPacket(OTHER_FN, word(0), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.contactWent(OTHER);
        assertTrue(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void a_word_that_comes_before_its_founder_is_listed_waits_and_is_checked_again_from_the_start()
    {
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        assertTrue("no founder that toxcore lists: nothing to ask about yet", tox.sent.isEmpty());
        GroupFounderWord.answered(F, founderSubject(), true);
        assertFalse(GroupFounderWord.stands(GROUP));
        // A peer of another group joins: nothing yet.
        GroupFounderWord.peerCame(GROUP_NUMBER + 1);
        assertTrue(tox.sent.isEmpty());
        // The founder joins: the word is asked about now, once, and stands on the yes alone.
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals(1, tox.sent.size());
        assertEquals(FN, tox.sent.get(0).friendNumber);
        assertFalse("not before the yes", GroupFounderWord.stands(GROUP));
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals(1, tox.sent.size());
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));

        // From the start: a contact that is one no longer, or a group no longer held, asks nothing, and the word
        // that waited is gone.
        GroupFounderWord.contactWent(F);
        tox.sent.clear();
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.friends.remove(FN);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        tox.friends.put(FN, F);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue("no longer a contact", tox.sent.isEmpty());
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.groups.clear();
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        tox.groups.put(GROUP, GROUP_NUMBER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue("the group no longer held", tox.sent.isEmpty());
        assertFalse(GroupFounderWord.stands(GROUP));

        // A word that waits goes with its contact, and with the word taken back.
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.contactWent(F);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue(tox.sent.isEmpty());
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.onPacket(FN, word(0), GroupModerationRules.WORD_SIZE);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue(tox.sent.isEmpty());
        assertFalse(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void a_word_from_no_contact_or_about_a_group_that_we_do_not_hold_is_dropped_at_once()
    {
        tox.groups.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.groups.put(GROUP, GROUP_NUMBER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue("nothing waited for the group", tox.sent.isEmpty());

        tox.founders.clear();
        GroupFounderWord.onPacket(99L, word(1), GroupModerationRules.WORD_SIZE);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue("nothing waited for the founder", tox.sent.isEmpty());
        assertFalse(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void one_word_waits_for_a_group_and_a_newer_one_takes_its_place()
    {
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.onPacket(OTHER_FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals("the newer word alone is asked about", 1, tox.sent.size());
        assertEquals(OTHER_FN, tox.sent.get(0).friendNumber);
        GroupFounderWord.answered(F, founderSubject(), true);
        assertFalse(GroupFounderWord.stands(GROUP));
        GroupFounderWord.answered(OTHER, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));

        // Another contact taking its word back leaves the one that waits.
        GroupFounderWord.contactWent(OTHER);
        assertFalse(GroupFounderWord.stands(GROUP));
        tox.sent.clear();
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.onPacket(OTHER_FN, word(0), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.contactWent(OTHER);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals(1, tox.sent.size());
        assertEquals(FN, tox.sent.get(0).friendNumber);
    }

    /** A newer word takes the place of the one that waits also when its founder is there and it is asked at once. */
    @Test
    public void a_newer_word_asked_about_at_once_takes_the_place_of_the_one_that_waits()
    {
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        // toxcore gives the founder before a join is told: the newer word is asked about at once.
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.onPacket(OTHER_FN, word(1), GroupModerationRules.WORD_SIZE);
        assertEquals(1, tox.sent.size());
        assertEquals(OTHER_FN, tox.sent.get(0).friendNumber);
        // A join after it asks the older contact nothing: its word went.
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals(1, tox.sent.size());
    }

    @Test
    public void a_word_that_waits_goes_10_minutes_after_it_came()
    {
        assertEquals(600_000L, GroupFounderWord.WAIT_MS);
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.advance(GroupFounderWord.WAIT_MS);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue("past its 10 minutes", tox.sent.isEmpty());
        assertFalse(GroupFounderWord.stands(GROUP));

        // Within them it is asked about; a newer word waits 10 minutes of its own.
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.advance(GroupFounderWord.WAIT_MS / 2);
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.advance(GroupFounderWord.WAIT_MS - 1);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals(1, tox.sent.size());
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
        // The word that stands is held while its contact is online, past the minutes of the one that waited.
        tox.advance(GroupFounderWord.WAIT_MS);
        assertTrue(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void a_group_left_or_deleted_or_a_new_session_takes_the_words_away()
    {
        // A word that waits and one that stands go with their group.
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.groupGone(GROUP.toUpperCase(Locale.ROOT));
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue(tox.sent.isEmpty());
        stand();
        GroupFounderWord.groupGone(GROUP);
        assertFalse(GroupFounderWord.stands(GROUP));
        // A question out when the group goes makes nothing stand.
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.groupGone(GROUP);
        GroupFounderWord.answered(F, founderSubject(), true);
        assertFalse(GroupFounderWord.stands(GROUP));
        // Another group going takes nothing of this one.
        stand();
        GroupFounderWord.groupGone(GroupModerationTest.NEWCOMER);
        GroupFounderWord.groupGone(null);
        assertTrue(GroupFounderWord.stands(GROUP));

        // A new session: nothing of the last one stands or waits.
        GroupFounderWord.forgetAll();
        assertFalse(GroupFounderWord.stands(GROUP));
        tox.sent.clear();
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.forgetAll();
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue(tox.sent.isEmpty());
    }

    @Test
    public void a_word_given_again_is_asked_about_again_and_the_one_that_stands_stays_until_the_answer()
    {
        stand();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        assertEquals(2, tox.sent.size());
        assertTrue(GroupFounderWord.stands(GROUP));
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.answered(F, founderSubject(), false);
        assertFalse("the no of the new question drops it", GroupFounderWord.stands(GROUP));
    }

    @Test
    public void the_yes_of_another_contact_or_about_another_key_makes_nothing_stand()
    {
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.answered(OTHER, founderSubject(), true);
        assertFalse(GroupFounderWord.stands(GROUP));
        GroupFounderWord.answered(F, GroupMemberProof.subject(GROUP, MEMBER), true);
        assertFalse(GroupFounderWord.stands(GROUP));
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue("the wait went on", GroupFounderWord.stands(GROUP));
    }

    // ---- the joins that a word waits on, its contact gone, and another contact's word ----

    @Test
    public void a_join_of_its_group_while_toxcore_gives_no_founder_leaves_the_word_waiting()
    {
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        // A peer of the group joins and toxcore gives no founder yet: nothing to ask about, and the word waits on.
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue(tox.sent.isEmpty());
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals(1, tox.sent.size());
        assertEquals(FN, tox.sent.get(0).friendNumber);
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void a_join_of_another_group_asks_nothing_whatever_founder_that_group_or_ours_has()
    {
        final long another = GROUP_NUMBER + 1;
        tox.groups.put(GroupModerationTest.NEWCOMER, another);
        tox.founders.clear();
        tox.founders.put(another, GroupModerationTest.MODERATOR);
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.peerCame(another);
        assertTrue("the founder of another group is not asked about", tox.sent.isEmpty());
        // toxcore gives the founder of ours too: the word is asked about at a join of its own group alone.
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(another);
        assertTrue(tox.sent.isEmpty());
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertEquals(1, tox.sent.size());
        final GroupMemberProof.Packet question = GroupMemberProof.read(tox.sent.get(0).packet,
                                                                       tox.sent.get(0).packet.length);
        assertNotNull(question);
        assertArrayEquals("about the founder of its own group", founderSubject(), question.subject);
    }

    @Test
    public void a_join_of_any_group_drops_a_word_that_waits_once_its_contact_is_one_no_longer()
    {
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.friends.remove(FN);
        // A peer of another group joins: the word goes now, as its contact is one no longer.
        GroupFounderWord.peerCame(GROUP_NUMBER + 1);
        tox.friends.put(FN, F);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupFounderWord.peerCame(GROUP_NUMBER);
        assertTrue(tox.sent.isEmpty());
        assertFalse(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void a_question_out_goes_with_its_contact()
    {
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        assertEquals(1, tox.sent.size());
        GroupFounderWord.contactWent(F);
        GroupFounderWord.answered(F, founderSubject(), true);
        assertFalse("a yes after its contact went makes nothing stand", GroupFounderWord.stands(GROUP));
    }

    @Test
    public void the_no_of_a_contact_whose_question_was_out_leaves_the_word_of_another_that_stands()
    {
        GroupFounderWord.onPacket(OTHER_FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.answered(OTHER, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        assertEquals("the question of the newer word goes to its contact", FN,
                     tox.sent.get(tox.sent.size() - 1).friendNumber);
        GroupFounderWord.answered(F, founderSubject(), false);
        assertTrue(GroupFounderWord.stands(GROUP));
        // It is still the other contact's word: it goes with that contact.
        GroupFounderWord.contactWent(OTHER);
        assertFalse(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void the_question_of_a_contact_that_runs_out_leaves_the_word_of_another_that_stands()
    {
        GroupFounderWord.onPacket(OTHER_FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.answered(OTHER, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.advance(GroupFounderWord.CHECK_MS);
        assertTrue("no answer to the newer question in 10 s", GroupFounderWord.stands(GROUP));
        GroupFounderWord.contactWent(OTHER);
        assertFalse(GroupFounderWord.stands(GROUP));
    }

    @Test
    public void the_founders_packets_are_read_here_and_rule_58_drops_change_nothing()
    {
        // Why 06, 07 and 08 are the word's, whatever came of them; why 01 to 05 and other packets are not.
        assertTrue(GroupFounderWord.onPacket(FN, GroupModerationRules.roleAskPacket(chatId(), key(MEMBER), 1, 7L),
                                             GroupModerationRules.ROLE_ASK_SIZE));
        assertTrue(GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(7L, 0),
                                             GroupModerationRules.RESULT_SIZE));
        final byte[] proof = GroupMemberProof.build(GroupMemberProof.WHY_YES, founderSubject());
        assertFalse(GroupFounderWord.onPacket(FN, proof, proof.length));
        final byte[] invite = word(1);
        invite[4] = 0x01;
        assertFalse(GroupFounderWord.onPacket(FN, invite, invite.length));
        final byte[] other = word(1);
        other[0] = (byte) 0xA1;
        assertFalse(GroupFounderWord.onPacket(FN, other, other.length));
        assertFalse(GroupFounderWord.onPacket(FN, null, 0));
        assertTrue("a why 07 asks nothing of an app", tox.sent.isEmpty());

        // A word of another length, or whose admin is neither 00 nor 01, asks nothing.
        final byte[] longer = Arrays.copyOf(word(1), GroupModerationRules.WORD_SIZE + 1);
        assertTrue(GroupFounderWord.onPacket(FN, longer, longer.length));
        final byte[] shorter = Arrays.copyOf(word(1), GroupModerationRules.WORD_SIZE - 1);
        assertTrue(GroupFounderWord.onPacket(FN, shorter, shorter.length));
        assertTrue(GroupFounderWord.onPacket(FN, word(2), GroupModerationRules.WORD_SIZE));
        assertTrue(tox.sent.isEmpty());
        // Nor does one from a number that is no friend.
        GroupFounderWord.onPacket(99L, word(1), GroupModerationRules.WORD_SIZE);
        assertTrue(tox.sent.isEmpty());

        // The length toxcore gives is the packet's: a word with fewer bytes than it says is the founder's, dropped.
        assertTrue(GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE + 2));
        assertTrue(tox.sent.isEmpty());
        // And the bytes past it are not read.
        final byte[] padded = Arrays.copyOf(word(1), GroupModerationRules.WORD_SIZE + 4);
        assertTrue(GroupFounderWord.onPacket(FN, padded, GroupModerationRules.WORD_SIZE));
        assertEquals(1, tox.sent.size());

        // A word dropped does not take away the one that stands.
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
        GroupFounderWord.onPacket(FN, word(2), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.onPacket(FN, longer, longer.length);
        assertTrue(GroupFounderWord.stands(GROUP));
    }

    // ---- a change of role asked (rule 52) ----

    @Test
    public void a_change_of_role_goes_to_the_founders_contact_with_a_nonce_and_its_answer_is_told_once()
    {
        stand();
        tox.nonces.add(0xFFFFFFF0L);
        GroupFounderWord.ask(GROUP, MEMBER.toLowerCase(Locale.ROOT), GroupPhotoRules.ROLE_MODERATOR, answer);
        assertEquals(2, tox.sent.size());
        final Tox.Sent asked = tox.sent.get(1);
        assertEquals(FN, asked.friendNumber);
        final GroupModerationRules.ProofRead read = GroupModerationRules.readProof(asked.packet);
        assertFalse(read.dropped());
        assertEquals(GroupModerationRules.WHY_ROLE_ASK, read.why);
        assertArrayEquals(chatId(), read.chatId);
        assertArrayEquals(key(MEMBER), read.member);
        assertEquals(1, read.role);
        assertEquals(0xFFFFFFF0L, read.nonce);
        assertTrue("nothing before the answer", told.isEmpty());

        GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(0xFFFFFFF0L, 0),
                                  GroupModerationRules.RESULT_SIZE);
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.DONE), told);
        assertEquals("on the main thread", Collections.singletonList(true), toldOnMain);
        // The same answer again, and the end of the wait, tell nothing more.
        GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(0xFFFFFFF0L, 0),
                                  GroupModerationRules.RESULT_SIZE);
        tox.advance(GroupFounderWord.ANSWER_MS);
        assertEquals(1, told.size());
    }

    @Test
    public void the_answers_of_the_founder_are_told_as_rule_52_says()
    {
        stand();
        final int[] values = {0, 1, 2, 3, 4, 5, 6, 7, 255};
        final GroupFounderWord.Outcome[] outcomes = {
                GroupFounderWord.Outcome.DONE, GroupFounderWord.Outcome.NOT_HERE, GroupFounderWord.Outcome.FAILED,
                GroupFounderWord.Outcome.FAILED, GroupFounderWord.Outcome.FAILED, GroupFounderWord.Outcome.FAILED,
                GroupFounderWord.Outcome.FAILED, GroupFounderWord.Outcome.FAILED, GroupFounderWord.Outcome.FAILED};
        for (int i = 0; i < values.length; i++)
        {
            told.clear();
            tox.nonces.add(100L + i);
            GroupFounderWord.ask(GROUP, MEMBER, GroupPhotoRules.ROLE_USER, answer);
            assertEquals(GroupPhotoRules.ROLE_USER,
                         GroupModerationRules.readProof(tox.sent.get(tox.sent.size() - 1).packet).role);
            GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(100L + i, values[i]),
                                      GroupModerationRules.RESULT_SIZE);
            assertEquals("result " + values[i], Collections.singletonList(outcomes[i]), told);
        }
    }

    @Test
    public void no_answer_in_10_s_says_that_the_founder_did_not_answer()
    {
        stand();
        tox.nonces.add(41L);
        GroupFounderWord.ask(GROUP, MEMBER, GroupPhotoRules.ROLE_MODERATOR, answer);
        tox.advance(GroupFounderWord.ANSWER_MS - 1);
        assertTrue(told.isEmpty());
        tox.advance(1);
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.NO_ANSWER), told);
        assertEquals(Collections.singletonList(true), toldOnMain);
        assertEquals(10_000L, GroupFounderWord.ANSWER_MS);
        // A late answer is no longer waited for (rule 58).
        GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(41L, 0), GroupModerationRules.RESULT_SIZE);
        assertEquals(1, told.size());
    }

    @Test
    public void a_why_08_of_a_nonce_not_waited_for_or_from_another_contact_is_dropped()
    {
        stand();
        tox.nonces.add(77L);
        GroupFounderWord.ask(GROUP, MEMBER, GroupPhotoRules.ROLE_MODERATOR, answer);
        GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(78L, 0), GroupModerationRules.RESULT_SIZE);
        GroupFounderWord.onPacket(OTHER_FN, GroupModerationRules.resultPacket(77L, 0),
                                  GroupModerationRules.RESULT_SIZE);
        final byte[] longer = Arrays.copyOf(GroupModerationRules.resultPacket(77L, 0),
                                            GroupModerationRules.RESULT_SIZE + 1);
        GroupFounderWord.onPacket(FN, longer, longer.length);
        assertTrue(told.isEmpty());
        GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(77L, 1), GroupModerationRules.RESULT_SIZE);
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.NOT_HERE), told);
    }

    @Test
    public void two_changes_asked_at_once_have_two_nonces_and_each_answer_is_its_own()
    {
        stand();
        tox.nonces.addAll(Arrays.asList(9L, 9L, 10L));
        final List<GroupFounderWord.Outcome> first = new ArrayList<>();
        final List<GroupFounderWord.Outcome> second = new ArrayList<>();
        GroupFounderWord.ask(GROUP, MEMBER, GroupPhotoRules.ROLE_MODERATOR, first::add);
        GroupFounderWord.ask(GROUP, GroupModerationTest.USER2, GroupPhotoRules.ROLE_MODERATOR, second::add);
        assertEquals(9L, GroupModerationRules.readProof(tox.sent.get(1).packet).nonce);
        assertEquals("a nonce that waits already is drawn again", 10L,
                     GroupModerationRules.readProof(tox.sent.get(2).packet).nonce);
        GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(10L, 0), GroupModerationRules.RESULT_SIZE);
        assertTrue(first.isEmpty());
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.DONE), second);
        GroupFounderWord.onPacket(FN, GroupModerationRules.resultPacket(9L, 4), GroupModerationRules.RESULT_SIZE);
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.FAILED), first);
    }

    @Test
    public void a_change_of_role_without_a_word_that_stands_goes_nowhere_and_fails()
    {
        GroupFounderWord.ask(GROUP, MEMBER, GroupPhotoRules.ROLE_MODERATOR, answer);
        assertTrue(tox.sent.isEmpty());
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.FAILED), told);
        assertEquals(Collections.singletonList(true), toldOnMain);

        // One that toxcore does not take fails at once too.
        stand();
        told.clear();
        tox.sends = false;
        GroupFounderWord.ask(GROUP, MEMBER, GroupPhotoRules.ROLE_MODERATOR, answer);
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.FAILED), told);
        tox.advance(GroupFounderWord.ANSWER_MS);
        assertEquals(1, told.size());
    }

    // ---- where the app meets toxcore ----

    @Test
    public void member_proofs_answers_and_a_friends_packets_reach_the_word()
    {
        GroupMemberProof.NATIVE = new Proof();
        GroupMemberProof.WORK = Runnable::run;
        // No claim of the group exchange waits on these answers.
        GroupContactExchange.SCAN = (like, prefix) -> Collections.emptyList();

        // A friend's packet 162 of why 06 reaches the word past member proof and the invitations.
        GroupInviteMembers.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        assertEquals(1, tox.sent.size());
        // Member proof's yes of the contact makes the word stand.
        final byte[] yes = GroupMemberProof.build(GroupMemberProof.WHY_YES, founderSubject());
        assertTrue(GroupMemberProof.onPacket(FN, yes, yes.length));
        assertTrue(GroupFounderWord.stands(GROUP));
        // The contact going offline takes it away.
        GroupMemberProof.onConnectionChanged(F, ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value,
                                             ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value);
        assertFalse(GroupFounderWord.stands(GROUP));
        // A no of member proof drops the word too.
        GroupInviteMembers.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        final byte[] no = GroupMemberProof.build(GroupMemberProof.WHY_NO, founderSubject());
        assertTrue(GroupMemberProof.onPacket(FN, no, no.length));
        GroupFounderWord.answered(F, founderSubject(), true);
        assertFalse(GroupFounderWord.stands(GROUP));
        // A why 08 reaches the word the same way.
        stand();
        tox.nonces.add(5L);
        GroupFounderWord.ask(GROUP, MEMBER, GroupPhotoRules.ROLE_MODERATOR, answer);
        GroupInviteMembers.onPacket(FN, GroupModerationRules.resultPacket(5L, 0), GroupModerationRules.RESULT_SIZE);
        assertEquals(Collections.singletonList(GroupFounderWord.Outcome.DONE), told);

        // A peer that joins, and our own join, reach a word that waits for its founder.
        GroupModeration.use(new GroupModeration(new GroupModerationTest.World()));
        GroupFounderWord.contactWent(F);
        tox.founders.clear();
        tox.sent.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupModeration.onPeerJoined(GROUP_NUMBER, 9L);
        assertEquals(1, tox.sent.size());
        GroupFounderWord.contactWent(F);
        tox.founders.clear();
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        tox.founders.put(GROUP_NUMBER, FOUNDER);
        GroupModeration.onSelfJoined(GROUP_NUMBER);
        assertEquals(2, tox.sent.size());

        // The app's delete of the group takes its word away.
        stand();
        GroupModeration.groupGone(GROUP);
        assertFalse(GroupFounderWord.stands(GROUP));
    }

    // ---- helpers ----

    /** The word stands: given by F and checked. */
    private void stand()
    {
        GroupFounderWord.onPacket(FN, word(1), GroupModerationRules.WORD_SIZE);
        GroupFounderWord.answered(F, founderSubject(), true);
        assertTrue(GroupFounderWord.stands(GROUP));
    }

    private static byte[] word(final int admin)
    {
        return GroupModerationRules.wordPacket(chatId(), admin);
    }

    private static byte[] chatId()
    {
        return key(GROUP);
    }

    private static byte[] key(final String hex)
    {
        return GroupContactPackets.fromHex(hex.toUpperCase(Locale.ROOT), GroupModerationRules.KEY_SIZE);
    }

    private static byte[] founderSubject()
    {
        return GroupMemberProof.subject(GROUP, FOUNDER);
    }

    /** toxcore, the clock and the word's thread of a test: the word's packets to friends by number. */
    static final class Tox implements GroupFounderWord.Platform
    {
        static final class Sent
        {
            final long friendNumber;
            final byte[] packet;

            Sent(final long friendNumber, final byte[] packet)
            {
                this.friendNumber = friendNumber;
                this.packet = packet;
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

        final Map<Long, String> friends = new HashMap<>();
        final Map<String, Long> groups = new HashMap<>();
        final Map<Long, String> founders = new HashMap<>();
        final ArrayDeque<Long> nonces = new ArrayDeque<>();
        final List<Sent> sent = new ArrayList<>();
        boolean sends = true;
        /** A task given to main() runs now. */
        boolean inMain;
        long now;
        private final List<Task> tasks = new ArrayList<>();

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
        public String friendKey(final long friendNumber)
        {
            return friends.get(friendNumber);
        }

        @Override
        public long friendNumber(final String contactKey)
        {
            for (final Map.Entry<Long, String> e : friends.entrySet())
            {
                if (e.getValue().equalsIgnoreCase(contactKey))
                {
                    return e.getKey();
                }
            }
            return -1L;
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            if (!sends)
            {
                return false;
            }
            sent.add(new Sent(friendNumber, packet.clone()));
            return true;
        }

        @Override
        public long groupNumber(final String groupId)
        {
            final Long n = groups.get(groupId.toLowerCase(Locale.ROOT));
            return n == null ? -1L : n;
        }

        @Override
        public String founderKey(final long groupNumber)
        {
            return founders.get(groupNumber);
        }

        @Override
        public long nonce()
        {
            return nonces.isEmpty() ? 1L : nonces.poll();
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
        public void main(final Runnable task)
        {
            inMain = true;
            try
            {
                task.run();
            }
            finally
            {
                inMain = false;
            }
        }
    }

    /** Member proof's toxcore: the same friends, and no group held. */
    private final class Proof implements GroupMemberProof.Native
    {
        @Override
        public String friendKey(final long friendNumber)
        {
            return tox.friendKey(friendNumber);
        }

        @Override
        public long friendNumber(final String contactKey)
        {
            return tox.friendNumber(contactKey);
        }

        @Override
        public boolean online(final String contactKey)
        {
            return true;
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            return true;
        }

        @Override
        public Map<String, List<String>> heldGroups()
        {
            return Collections.emptyMap();
        }

        @Override
        public void removeContact(final String contactKey)
        {
        }
    }
}
