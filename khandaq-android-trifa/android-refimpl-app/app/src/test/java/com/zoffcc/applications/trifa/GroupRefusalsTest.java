package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity GRP-05 and GRP-10, docs/GROUP-SETTINGS.md section 4): what the app does when the members of a group
 * do not let it in, through GroupRefusals over a stand-in of toxcore and the screens. On the code before (HelperGroup's
 * handle_group_join_fail_async), every refusal was answered with a reconnect at once and four joins by the group's ID
 * within 25 s, and nobody was told.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupRefusalsTest
{
    private static final String GROUP = "AB" + new String(new char[31]).replace("\0", "cd");
    private static final int FULL = ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_PEER_LIMIT.value;
    private static final int WRONG = ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_INVALID_PASSWORD.value;
    private static final int UNKNOWN = ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_UNKNOWN.value;

    private final Map<String, String> stored = new HashMap<>();
    private GroupSettingsVectorsTest.StandIn core;

    @Before
    public void setUp()
    {
        stored.clear();
        GroupPasswordJoin.useStoreForTest(new GroupPasswordJoin.Store()
        {
            @Override
            public String read(final String key)
            {
                return stored.get(key);
            }

            @Override
            public void write(final String key, final String value)
            {
                if (value == null)
                {
                    stored.remove(key);
                }
                else
                {
                    stored.put(key, value);
                }
            }
        });
        GroupRefusals.RUNS.clear();
        core = new GroupSettingsVectorsTest.StandIn();
    }

    @After
    public void tearDown()
    {
        GroupPasswordJoin.useStoreForTest(null);
        GroupRefusals.RUNS.clear();
    }

    @Test
    public void a_refusal_is_never_answered_with_a_reconnect_at_once_and_is_held_until_its_time()
    {
        GroupRefusals.refused(core, GROUP, FULL);
        assertEquals(Collections.singletonList("dropAssistedJoin"), core.did);
        assertTrue(GroupRefusals.holds(GROUP));
        assertTrue(GroupRefusals.holds(GROUP.toLowerCase(java.util.Locale.ROOT)));
        assertEquals(20_000L + 100L, core.scheduled);
        // Before its time nothing is asked.
        core.now += 19_000L;
        GroupRefusals.retryDue(core);
        assertFalse(core.did.contains("reconnect"));
        // In its time the group is reconnected once, and the next try waits the longest (nobody answered).
        core.now += 1_000L;
        GroupRefusals.retryDue(core);
        assertEquals(1, Collections.frequency(core.did, "reconnect"));
        assertEquals(600_000L + 100L, core.scheduled);
        assertTrue(GroupRefusals.holds(GROUP));
    }

    @Test
    public void the_person_is_told_once_for_each_reason_and_community_never()
    {
        GroupRefusals.refused(core, GROUP, FULL);
        GroupRefusals.refused(core, GROUP, FULL);
        GroupRefusals.refused(core, GROUP, FULL);
        assertEquals(Collections.singletonList("PEER_LIMIT"), core.told);
        GroupRefusals.refused(core, GROUP, UNKNOWN);
        GroupRefusals.refused(core, GROUP, UNKNOWN);
        assertEquals(Arrays.asList("PEER_LIMIT", "UNKNOWN"), core.told);
        // An unknown refusal keeps an invitation asked of our friends, which may still come.
        assertEquals(3, Collections.frequency(core.did, "dropAssistedJoin"));

        final GroupSettingsVectorsTest.StandIn community = new GroupSettingsVectorsTest.StandIn();
        community.community = true;
        GroupRefusals.RUNS.clear();
        GroupRefusals.refused(community, GROUP, UNKNOWN);
        assertTrue(community.told.isEmpty());
        assertTrue("asked again as any other", GroupRefusals.RUNS.dueMs(GROUP) > 0);
    }

    @Test
    public void a_wrong_password_of_a_group_never_synced_is_not_asked_again_by_itself()
    {
        GroupRefusals.refused(core, GROUP, WRONG);
        assertEquals(-1L, GroupRefusals.RUNS.dueMs(GROUP));
        assertEquals(-1L, core.scheduled);
        assertTrue("and nothing reconnects it", GroupRefusals.holds(GROUP));
        core.now += 3_600_000L;
        GroupRefusals.retryDue(core);
        assertFalse(core.did.contains("reconnect"));
        // A member's: a password the founder changed while they were away; asked again in 20 s.
        final GroupSettingsVectorsTest.StandIn member = new GroupSettingsVectorsTest.StandIn();
        member.synced = true;
        GroupRefusals.RUNS.clear();
        GroupRefusals.refused(member, GROUP, WRONG);
        assertEquals(20_000L, GroupRefusals.RUNS.dueMs(GROUP) - member.now);
    }

    @Test
    public void a_group_deleted_or_left_meanwhile_is_forgotten_by_its_retry()
    {
        GroupRefusals.refused(core, GROUP, FULL);
        core.wanted = false;
        core.now += 20_000L;
        GroupRefusals.retryDue(core);
        assertFalse(core.did.contains("reconnect"));
        assertFalse(GroupRefusals.holds(GROUP));
    }

    @Test
    public void connected_left_or_asked_again_forgets_the_refusal()
    {
        GroupRefusals.refused(core, GROUP, FULL);
        GroupRefusals.connected(GROUP);
        assertFalse(GroupRefusals.holds(GROUP));
        GroupRefusals.refused(core, GROUP, FULL);
        assertEquals("said again after they let us in", 2, core.told.size());
        GroupRefusals.left(GROUP);
        assertFalse(GroupRefusals.holdsAnything(GROUP));
        GroupRefusals.refused(core, GROUP, FULL);
        GroupRefusals.askedAgain(GROUP);
        assertFalse(GroupRefusals.holds(GROUP));
    }

    @Test
    public void enter_password_is_offered_where_the_group_can_be_joined_by_its_id()
    {
        assertFalse("no refusal for the password", GroupRefusals.offersPasswordEntry(core, GROUP));
        GroupRefusals.refused(core, GROUP, FULL);
        assertFalse("a full group", GroupRefusals.offersPasswordEntry(core, GROUP));
        GroupRefusals.refused(core, GROUP, WRONG);
        // Never synced: loses nothing.
        assertTrue(GroupRefusals.offersPasswordEntry(core, GROUP));
        assertFalse(GroupRefusals.rejoinsAsNewMember(core, GROUP));
        // Synced and public: joined again as a new member, told so first.
        core.synced = true;
        assertTrue(GroupRefusals.offersPasswordEntry(core, GROUP));
        assertTrue(GroupRefusals.rejoinsAsNewMember(core, GROUP));
        // Synced and by invitation only: cannot be joined by its ID, nothing is offered.
        core.isPublic = false;
        assertFalse(GroupRefusals.offersPasswordEntry(core, GROUP));
        final GroupPasswordJoin.Step refused = GroupRefusals.enterPassword(core, GROUP, "secret");
        assertTrue(refused.has(GroupPasswordJoin.REFUSE_EMPTY));
        assertFalse(core.did.contains("leave"));
    }

    @Test
    public void enter_password_leaves_the_instance_and_joins_by_the_id_with_the_password_cleaned()
    {
        GroupRefusals.refused(core, GROUP, WRONG);
        assertTrue(GroupRefusals.enterPassword(core, GROUP, "   ").has(GroupPasswordJoin.REFUSE_EMPTY));
        assertTrue(GroupRefusals.enterPassword(core, GROUP, new String(new char[33]).replace("\0", "x"))
                                .has(GroupPasswordJoin.REFUSE_TOO_LONG));
        assertFalse(core.did.contains("leave"));
        final GroupPasswordJoin.Step step = GroupRefusals.enterPassword(core, GROUP, "\tsecret ");
        assertTrue(step.has(GroupPasswordJoin.JOIN_BY_ID));
        assertEquals(Arrays.asList("dropAssistedJoin", "leave", "joinById:secret"), core.did);
        assertFalse("asked by the person: a refusal from now on is said again", GroupRefusals.holds(GROUP));
        assertTrue(GroupPasswordJoin.waitsFor(GROUP));
        assertFalse("offered no more", GroupRefusals.offersPasswordEntry(core, GROUP));
        // toxcore no longer holds the group: nothing to leave, the join goes on.
        GroupRefusals.refused(core, GROUP, WRONG);
        core.inTox = false;
        core.did.clear();
        GroupRefusals.enterPassword(core, GROUP, "again");
        assertEquals(Collections.singletonList("joinById:again"), core.did);
    }

    @Test
    public void the_fail_types_of_toxcore()
    {
        assertEquals(GroupJoinRefusals.Reason.PEER_LIMIT, GroupJoinRefusals.reasonOf(FULL));
        assertEquals(GroupJoinRefusals.Reason.INVALID_PASSWORD, GroupJoinRefusals.reasonOf(WRONG));
        assertEquals(GroupJoinRefusals.Reason.UNKNOWN, GroupJoinRefusals.reasonOf(UNKNOWN));
        assertEquals(GroupJoinRefusals.Reason.UNKNOWN, GroupJoinRefusals.reasonOf(77));
    }

    @Test
    public void the_field_refuses_a_keystroke_past_32_bytes_and_enter_password_needs_one()
    {
        final String full = new String(new char[32]).replace("\0", "x");
        assertTrue(AirGroupPasswordPrompt.takes(full));
        assertTrue("white space around does not count", AirGroupPasswordPrompt.takes("  " + full + "\n"));
        assertFalse(AirGroupPasswordPrompt.takes(full + "y"));
        assertTrue(AirGroupPasswordPrompt.canJoin("", false));
        assertFalse(AirGroupPasswordPrompt.canJoin("  ", true));
        assertTrue(AirGroupPasswordPrompt.canJoin(" a ", true));
        assertFalse(AirGroupPasswordPrompt.canJoin(full + "y", false));
        final AirGroupPasswordPrompt.LimitFilter filter = new AirGroupPasswordPrompt.LimitFilter();
        final android.text.SpannableStringBuilder field = new android.text.SpannableStringBuilder(full);
        assertEquals("", filter.filter("y", 0, 1, field, 32, 32).toString());
        assertEquals(null, filter.filter(" ", 0, 1, field, 32, 32));
        assertEquals(null, filter.filter("", 0, 0, field, 31, 32));
    }
}
