package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #105): when a key that is gone from a group is back (docs/MEMBERS.md, the table g1 to g8), on the two
 * states that decide it: the marks (GroupDepartures) and what waits for an exit (GroupPeerKeys), used as HelperGroup
 * uses them (GroupMemberCountsWiringTest has those lines).
 */
public class GroupDeparturesTest
{
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String OTHER = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0";

    private static final int QUIT = ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_QUIT.value;
    private static final int KICK = ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_KICK.value;

    private static final long NOW = 1_764_604_800_000L;
    private static final long SECOND = 1_000L;
    private static final long WINDOW = GroupPeerKeys.LEAVE_NOTICE_WINDOW_MS;

    /** What GroupPeerKeys keeps is kept for the process: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    /** One group as HelperGroup keeps it; the lines in comments are its functions. */
    private static final class Group
    {
        final String id = "departures-" + GROUPS.incrementAndGet();
        GroupDepartures marks = new GroupDepartures(Collections.<String>emptySet());

        // on_group_leave_notice
        void notice(final long now)
        {
            if (GroupPeerKeys.noteLeaveNotice(id, KEY, now))
            {
                marks.mark(KEY, now);
            }
        }

        // remove_group_peer_from_db_on_exit; toxcore has dropped the peer
        void exit(final int type, final long now)
        {
            if (GroupPeerKeys.leftForGood(type, GroupPeerKeys.takeLeaveNotice(id, KEY, now)))
            {
                marks.mark(KEY, now);
            }
        }

        // forget_group_member_we_removed
        void removedByUs(final long now)
        {
            GroupPeerKeys.noteRemoved(id, KEY, now);
            GroupPeerKeys.forgetLeaveNotice(id, KEY);
            marks.mark(KEY, now);
        }

        // record_group_peer_on_join
        void join()
        {
            GroupPeerKeys.forgetLeaveNotice(id, KEY);
            GroupPeerKeys.forgetRemoved(id, KEY);
            marks.clear(KEY);
        }

        // on_group_message_received_from_peer
        void text(final long now)
        {
            if (marks.liveText(KEY, now))
            {
                GroupPeerKeys.forgetLeaveNotice(id, KEY);
                GroupPeerKeys.forgetRemoved(id, KEY);
            }
        }

        // sync_group_peers_from_tox_to_db, with the key in toxcore's list
        void listed(final long now)
        {
            marks.listed(KEY, waits(now), now, now + SECOND);
        }

        // a start: what is in memory goes, the keys are stored
        void restart()
        {
            marks = new GroupDepartures(GroupPeerKeys.decodeDepartures(GroupPeerKeys.encodeDepartures(marks.keys())));
            GroupPeerKeys.forgetLeaveNotice(id, KEY);
            GroupPeerKeys.forgetRemoved(id, KEY);
        }

        boolean waits(final long now)
        {
            return GroupPeerKeys.goneKeys(id, now).contains(KEY.toLowerCase(Locale.ROOT));
        }

        boolean gone()
        {
            return marks.contains(KEY);
        }
    }

    @Test
    public void g1_a_notice_an_exit_and_a_join()
    {
        final Group group = new Group();
        group.notice(NOW);
        assertTrue(group.gone());
        group.listed(NOW + SECOND);
        assertTrue(group.gone());
        group.exit(QUIT, NOW + 2 * SECOND);
        assertTrue(group.gone());
        group.join();
        assertFalse(group.gone());
        assertFalse(group.waits(NOW + 3 * SECOND));
    }

    @Test
    public void g2_a_notice_an_exit_and_a_live_text_without_a_join()
    {
        final Group group = new Group();
        group.notice(NOW);
        group.exit(QUIT, NOW + SECOND);
        group.text(NOW + 61 * SECOND);
        assertFalse(group.gone());
    }

    @Test
    public void g3_removed_by_us_a_text_a_second_later_and_one_a_minute_later()
    {
        final Group group = new Group();
        group.removedByUs(NOW);
        group.listed(NOW + SECOND);
        group.text(NOW + SECOND);
        assertTrue(group.gone());
        assertTrue(group.waits(NOW + SECOND));
        group.text(NOW + 60 * SECOND);
        assertFalse(group.gone());
        assertFalse(group.waits(NOW + 60 * SECOND));
    }

    @Test
    public void g4_removed_by_a_moderator_and_a_join()
    {
        final Group group = new Group();
        group.exit(KICK, NOW);
        assertTrue(group.gone());
        group.join();
        assertFalse(group.gone());
    }

    @Test
    public void g5_a_notice_without_an_exit_still_listed_after_the_window()
    {
        final Group group = new Group();
        group.notice(NOW);
        group.listed(NOW + WINDOW);
        assertTrue(group.gone());
        group.listed(NOW + WINDOW + SECOND);
        assertFalse(group.gone());
    }

    @Test
    public void g6_a_notice_without_an_exit_not_listed_after_the_window()
    {
        final Group group = new Group();
        group.notice(NOW);
        assertFalse(group.waits(NOW + WINDOW + SECOND));
        assertTrue(group.gone());
    }

    @Test
    public void g7_an_exit_without_a_notice_is_an_offline_member()
    {
        final Group group = new Group();
        group.exit(QUIT, NOW);
        assertFalse(group.gone());
        group.exit(ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_TIMEOUT.value, NOW + SECOND);
        assertFalse(group.gone());
    }

    @Test
    public void g8_gone_a_start_and_toxcore_lists_the_key_again()
    {
        for (final boolean removed : new boolean[]{true, false})
        {
            final Group group = new Group();
            if (removed)
            {
                group.removedByUs(NOW);
            }
            else
            {
                group.notice(NOW);
                group.exit(QUIT, NOW + SECOND);
            }
            group.restart();
            assertTrue(group.gone());
            group.listed(NOW + 5 * SECOND);
            assertFalse(group.gone());
            // Offline after that, with no notice: a member still.
            group.exit(QUIT, NOW + 60 * SECOND);
            assertFalse(group.gone());
        }
    }

    @Test
    public void a_live_text_ends_the_mark_ten_seconds_after_it_and_not_before()
    {
        final GroupDepartures marks = new GroupDepartures(Collections.<String>emptySet());
        assertTrue(marks.mark(KEY, NOW));
        assertFalse(marks.liveText(KEY, NOW));
        assertFalse(marks.liveText(KEY, NOW + GroupDepartures.LIVE_TEXT_AFTER_MS - 1L));
        assertTrue(marks.liveText(KEY, NOW + GroupDepartures.LIVE_TEXT_AFTER_MS));
        assertFalse(marks.contains(KEY));
        // Nothing left to end.
        assertFalse(marks.liveText(KEY, NOW + WINDOW));
        assertFalse(marks.clear(KEY));
    }

    @Test
    public void an_exit_marks_anew_what_its_notice_marked()
    {
        final GroupDepartures marks = new GroupDepartures(Collections.<String>emptySet());
        assertTrue(marks.mark(KEY, NOW));
        // Nothing to store: the key is in the row.
        assertFalse(marks.mark(KEY, NOW + 54 * SECOND));
        assertFalse(marks.liveText(KEY, NOW + 60 * SECOND));
        assertTrue(marks.liveText(KEY, NOW + 64 * SECOND));
    }

    @Test
    public void a_mark_made_after_the_list_was_read_is_not_ended_by_it()
    {
        final GroupDepartures marks = new GroupDepartures(Collections.<String>emptySet());
        // The list is read, the member is removed by a moderator, and the read goes on.
        marks.mark(KEY, NOW + 5L);
        assertFalse(marks.listed(KEY, false, NOW, NOW + 9L));
        assertTrue(marks.contains(KEY));
        // The next read has it: it was in the group when that began.
        assertTrue(marks.listed(KEY, false, NOW + 6L, NOW + 9L));
        assertFalse(marks.contains(KEY));
        // One made in the millisecond the read began holds as well: which of the two came first is not known.
        marks.mark(KEY, NOW + 20L);
        assertFalse(marks.listed(KEY, false, NOW + 20L, NOW + 29L));
        assertTrue(marks.contains(KEY));
    }

    @Test
    public void a_mark_of_a_clock_that_was_moved_back_holds_nobody()
    {
        final GroupDepartures text = new GroupDepartures(Collections.<String>emptySet());
        text.mark(KEY, NOW);
        assertTrue(text.liveText(KEY, NOW - WINDOW));
        final GroupDepartures list = new GroupDepartures(Collections.<String>emptySet());
        list.mark(KEY, NOW);
        assertTrue(list.listed(KEY, false, NOW - WINDOW, NOW - WINDOW + SECOND));
    }

    @Test
    public void a_stored_mark_has_no_time_so_it_is_older_than_any_wait()
    {
        final GroupDepartures marks = new GroupDepartures(GroupPeerKeys.decodeDepartures(KEY + "," + OTHER));
        assertTrue(marks.contains(KEY));
        assertTrue(marks.contains(OTHER.toLowerCase(Locale.ROOT)));
        assertTrue(marks.liveText(KEY, NOW));
        assertFalse(marks.listed(OTHER, true, NOW, NOW));
        assertTrue(marks.listed(OTHER, false, NOW, NOW));
        assertTrue(marks.isEmpty());
        assertFalse(new GroupDepartures(GroupPeerKeys.decodeDepartures(KEY)).mark(KEY, NOW));
    }

    @Test
    public void the_keys_are_stored_as_before_in_lower_case()
    {
        final GroupDepartures marks = new GroupDepartures(Collections.<String>emptySet());
        marks.mark(KEY, NOW);
        marks.mark(OTHER, NOW);
        final String stored = GroupPeerKeys.encodeDepartures(marks.keys());
        assertEquals(OTHER.toLowerCase(Locale.ROOT) + "," + KEY.toLowerCase(Locale.ROOT), stored);
        assertEquals(marks.keys(), new GroupDepartures(GroupPeerKeys.decodeDepartures(stored)).keys());
    }

    @Test
    public void the_marks_of_keys_toxcore_no_longer_keeps_are_dropped()
    {
        final GroupDepartures marks = new GroupDepartures(Arrays.asList(KEY, OTHER));
        assertFalse(marks.retain(new HashSet<>(Arrays.asList(KEY.toLowerCase(Locale.ROOT),
                                                             OTHER.toLowerCase(Locale.ROOT)))));
        assertTrue(marks.retain(Collections.singleton(KEY.toLowerCase(Locale.ROOT))));
        assertTrue(marks.contains(KEY));
        assertFalse(marks.contains(OTHER));
    }
}
