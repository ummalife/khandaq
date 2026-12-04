package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #137): what a device keeps for the history of new members (docs/DESIGN-history-new-members.md): the
 * setting held and the founder's own choice (section 1), the join and its attempt (rules 8, 20 and 21), the serves of
 * rule 22 and the previews of rule 31.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class NewMemberHistoryStoreTest
{
    private static final String GROUP = "5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a";
    private static final String ASKER = "1010101010101010101010101010101010101010101010101010101010101010";
    private static final long NOW = 1_764_806_400_000L;
    private static final long HOUR = 3_600_000L;

    private SharedPreferences prefs;

    @Before
    public void clean()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        prefs = NewMemberHistoryStore.prefs(context);
        prefs.edit().clear().commit();
    }

    @Test
    public void a_group_never_heard_of_holds_no_value_and_community_holds_visible()
    {
        assertEquals(NewMemberHistory.SETTING_UNKNOWN, NewMemberHistoryStore.held(prefs, GROUP));
        assertEquals(NewMemberHistory.SETTING_VISIBLE, NewMemberHistoryStore.held(prefs, KhandaqCommunity.CHAT_ID));
        NewMemberHistoryStore.hold(prefs, KhandaqCommunity.CHAT_ID, NewMemberHistory.SETTING_HIDDEN);
        assertEquals(NewMemberHistory.SETTING_VISIBLE, NewMemberHistoryStore.held(prefs, KhandaqCommunity.CHAT_ID));
    }

    @Test
    public void the_value_heard_is_kept_in_any_case_of_the_id_and_a_bad_value_is_not()
    {
        NewMemberHistoryStore.hold(prefs, GROUP.toUpperCase(), NewMemberHistory.SETTING_VISIBLE);
        assertEquals(NewMemberHistory.SETTING_VISIBLE, NewMemberHistoryStore.held(prefs, GROUP));
        NewMemberHistoryStore.hold(prefs, GROUP, 7);
        assertEquals(NewMemberHistory.SETTING_VISIBLE, NewMemberHistoryStore.held(prefs, GROUP));
        NewMemberHistoryStore.hold(prefs, GROUP, NewMemberHistory.SETTING_HIDDEN);
        assertEquals(NewMemberHistory.SETTING_HIDDEN, NewMemberHistoryStore.held(prefs, GROUP));
    }

    @Test
    public void the_founders_choice_is_its_own_and_held_too()
    {
        assertEquals(NewMemberHistory.SETTING_UNKNOWN, NewMemberHistoryStore.own(prefs, GROUP));
        NewMemberHistoryStore.choose(prefs, GROUP, true);
        assertEquals(NewMemberHistory.SETTING_VISIBLE, NewMemberHistoryStore.own(prefs, GROUP));
        assertEquals(NewMemberHistory.SETTING_VISIBLE, NewMemberHistoryStore.held(prefs, GROUP));
        NewMemberHistoryStore.choose(prefs, GROUP, false);
        assertEquals(NewMemberHistory.SETTING_HIDDEN, NewMemberHistoryStore.own(prefs, GROUP));
        assertEquals(NewMemberHistory.SETTING_HIDDEN, NewMemberHistoryStore.held(prefs, GROUP));
    }

    @Test
    public void a_new_member_waits_with_an_attempt_and_a_group_made_here_does_not()
    {
        NewMemberHistoryStore.joined(prefs, GROUP, NOW, true);
        assertEquals(NOW / 1000L, NewMemberHistoryStore.joinedAt(prefs, GROUP));
        assertEquals(NOW, NewMemberHistoryStore.attemptSince(prefs, GROUP));
        assertEquals(Collections.singletonList(GROUP), NewMemberHistoryStore.attempts(prefs));
        NewMemberHistoryStore.attemptOver(prefs, GROUP);
        assertEquals(0L, NewMemberHistoryStore.attemptSince(prefs, GROUP));
        assertEquals(NOW / 1000L, NewMemberHistoryStore.joinedAt(prefs, GROUP));

        NewMemberHistoryStore.joined(prefs, GROUP, NOW + HOUR, false);
        assertEquals(0L, NewMemberHistoryStore.attemptSince(prefs, GROUP));
        assertEquals((NOW + HOUR) / 1000L, NewMemberHistoryStore.joinedAt(prefs, GROUP));
    }

    @Test
    public void leaving_forgets_the_setting_the_join_the_serves_of_the_group_and_its_previews()
    {
        NewMemberHistoryStore.joined(prefs, GROUP, NOW, true);
        NewMemberHistoryStore.choose(prefs, GROUP, true);
        NewMemberHistoryStore.served(prefs, GROUP, ASKER, NOW);
        NewMemberHistoryStore.markPreview(prefs, GROUP, "AB", true);
        NewMemberHistoryStore.forget(prefs, GROUP.toUpperCase());
        assertEquals(NewMemberHistory.SETTING_UNKNOWN, NewMemberHistoryStore.held(prefs, GROUP));
        assertEquals(NewMemberHistory.SETTING_UNKNOWN, NewMemberHistoryStore.own(prefs, GROUP));
        assertEquals(0L, NewMemberHistoryStore.joinedAt(prefs, GROUP));
        assertEquals(0L, NewMemberHistoryStore.attemptSince(prefs, GROUP));
        assertFalse(NewMemberHistoryStore.servedToday(prefs, GROUP, ASKER, NOW));
        assertFalse(NewMemberHistoryStore.isPreview(prefs, GROUP, "AB"));
        // The count of the device's serves is the device's, not the group's.
        assertEquals(1, NewMemberHistoryStore.servesLastDay(prefs, NOW));
    }

    @Test
    public void the_serves_are_counted_in_the_last_hour_and_day_and_older_ones_drop_off()
    {
        NewMemberHistoryStore.served(prefs, GROUP, "A", NOW - 23 * HOUR);
        NewMemberHistoryStore.served(prefs, GROUP, "B", NOW - 2 * HOUR);
        NewMemberHistoryStore.served(prefs, GROUP, "C", NOW - HOUR / 2);
        NewMemberHistoryStore.served(prefs, GROUP, ASKER, NOW - 1);
        assertEquals(2, NewMemberHistoryStore.servesLastHour(prefs, NOW));
        assertEquals(4, NewMemberHistoryStore.servesLastDay(prefs, NOW));
        assertEquals(3, NewMemberHistoryStore.servesLastDay(prefs, NOW + 2 * HOUR));
        assertTrue(NewMemberHistoryStore.servedToday(prefs, GROUP, ASKER.toLowerCase(), NOW));
        assertFalse(NewMemberHistoryStore.servedToday(prefs, GROUP, ASKER, NOW + 24 * HOUR));
        assertFalse(NewMemberHistoryStore.servedToday(prefs, "other", ASKER, NOW));
    }

    @Test
    public void a_damaged_list_of_serves_counts_what_it_can()
    {
        prefs.edit().putString("serves", "x," + (NOW - HOUR / 4) + ",,12a").commit();
        assertEquals(1, NewMemberHistoryStore.servesLastHour(prefs, NOW));
        NewMemberHistoryStore.served(prefs, GROUP, ASKER, NOW);
        assertEquals(2, NewMemberHistoryStore.servesLastHour(prefs, NOW));
    }

    @Test
    public void a_preview_is_marked_by_group_and_id_in_any_case()
    {
        assertFalse(NewMemberHistoryStore.isPreview(prefs, GROUP, "abcd"));
        NewMemberHistoryStore.markPreview(prefs, GROUP.toUpperCase(), "abcd", true);
        assertTrue(NewMemberHistoryStore.isPreview(prefs, GROUP, "ABCD"));
        assertFalse(NewMemberHistoryStore.isPreview(prefs, GROUP, null));
        NewMemberHistoryStore.markPreview(prefs, GROUP, "ABCD", false);
        assertFalse(NewMemberHistoryStore.isPreview(prefs, GROUP, "abcd"));
    }
}
