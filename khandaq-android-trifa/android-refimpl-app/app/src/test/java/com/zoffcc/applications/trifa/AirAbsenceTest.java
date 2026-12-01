package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #104): where "Unread messages" goes as a chat that was left is back (AirAbsence.lineOf).
 * The letters are those of the cases the clients share, as in airabsence_test of the desktop; what AirUnreadMark
 * makes of it is in AirUnreadMarkTest.
 */
public class AirAbsenceTest
{
    private static final long SECOND = 1_000L;
    private static final long HOUR = 3_600L * SECOND;
    /** When the chat was left: the rows 1 to 9 were in its log. */
    private static final long LEAVING = 1_700_000_000_000L;
    private static final long LAST_ROW = 9L;
    private static final long FIRST_TO_COME = 10L;
    private static final long BACK = LEAVING + HOUR;
    /** How long the phone had slept by the leaving. */
    private static final long SLEPT = 7L * HOUR;

    private static AirAbsence absenceOf(final boolean atEnd)
    {
        final AirAbsence absence = new AirAbsence(LAST_ROW, LEAVING, SLEPT, atEnd);
        absence.back(BACK, SLEPT, false);
        return absence;
    }

    /** The same, of a phone that had no connection as the chat was back. */
    private static AirAbsence cutOffAbsence()
    {
        final AirAbsence absence = absenceOf(true);
        absence.back(BACK, SLEPT, true);
        return absence;
    }

    private static AirAbsence.Row theirs(final long id, final long dateMs)
    {
        return new AirAbsence.Row(id, dateMs, true, id);
    }

    /** Ours, or a line of the app. */
    private static AirAbsence.Row notCounted(final long id, final long dateMs)
    {
        return new AirAbsence.Row(id, dateMs, false, id);
    }

    private static AirAbsence.Row albumItem(final long id, final long dateMs, final long album)
    {
        return new AirAbsence.Row(id, dateMs, true, album);
    }

    /** Rows of others, a second apart from a second after the leaving. */
    private static List<AirAbsence.Row> came(final int count)
    {
        final List<AirAbsence.Row> shown = new ArrayList<>();
        for (int i = 0; i < count; i++)
        {
            shown.add(theirs(FIRST_TO_COME + i, LEAVING + (i + 1) * SECOND));
        }
        return shown;
    }

    private static void assertLine(final int count, final long entry, final boolean moves, final AirAbsence.Line line)
    {
        assertEquals("entries that came", count, line.count);
        assertEquals("the entry it stands over", entry, line.entry);
        assertEquals("the log goes to it", moves, line.moves);
    }

    private static void assertNoLine(final AirAbsence.Line line)
    {
        assertLine(0, AirUnreadMark.NONE, false, line);
    }

    @Test
    public void vector_a_at_the_end_the_log_goes_to_the_first_that_came()
    {
        assertLine(3, FIRST_TO_COME, true, AirAbsence.lineOf(came(3), absenceOf(true), BACK));
    }

    @Test
    public void vector_b_further_up_the_line_stands_and_the_log_stays()
    {
        assertLine(3, FIRST_TO_COME, false, AirAbsence.lineOf(came(3), absenceOf(false), BACK));
    }

    @Test
    public void vector_d_ours_from_another_device_make_no_line()
    {
        final List<AirAbsence.Row> shown = Collections.singletonList(notCounted(FIRST_TO_COME, LEAVING + SECOND));
        assertNoLine(AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    @Test
    public void vector_e_an_album_counts_once()
    {
        final List<AirAbsence.Row> shown = came(3);
        final long album = FIRST_TO_COME + 3;
        for (int i = 0; i < 4; i++)
        {
            shown.add(albumItem(album + i, LEAVING + (4 + i) * SECOND, album));
        }
        assertLine(4, FIRST_TO_COME, true, AirAbsence.lineOf(shown, absenceOf(true), BACK));

        // The album first: the line stands over it, whole.
        final List<AirAbsence.Row> albumFirst = Arrays.asList(
                albumItem(FIRST_TO_COME, LEAVING + SECOND, FIRST_TO_COME),
                albumItem(FIRST_TO_COME + 1, LEAVING + SECOND, FIRST_TO_COME),
                theirs(FIRST_TO_COME + 2, LEAVING + 2 * SECOND));
        assertLine(2, FIRST_TO_COME, true, AirAbsence.lineOf(albumFirst, absenceOf(true), BACK));
    }

    /** Its first items were seen, the rest came meanwhile: as in a chat that opens, over the album. */
    @Test
    public void vector_e_an_album_begun_before_the_leaving_carries_the_line()
    {
        final List<AirAbsence.Row> shown = Arrays.asList(
                albumItem(LAST_ROW, LEAVING - SECOND, LAST_ROW),
                albumItem(FIRST_TO_COME, LEAVING + SECOND, LAST_ROW),
                theirs(FIRST_TO_COME + 1, LEAVING + 2 * SECOND));
        assertLine(2, LAST_ROW, true, AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    @Test
    public void vector_f_a_second_absence_counts_from_its_own_leaving()
    {
        final List<AirAbsence.Row> shown = came(3);
        final AirAbsence again = new AirAbsence(FIRST_TO_COME, shown.get(0).dateMs + 1, SLEPT, true);
        again.back(BACK, SLEPT, false);
        assertLine(2, FIRST_TO_COME + 1, true, AirAbsence.lineOf(shown, again, BACK));
    }

    @Test
    public void vector_h_nothing_came()
    {
        assertNoLine(AirAbsence.lineOf(Collections.<AirAbsence.Row>emptyList(), absenceOf(true), BACK));
    }

    @Test
    public void vector_k_back_twice_with_nothing_between()
    {
        final List<AirAbsence.Row> shown = came(3);
        final AirAbsence again = new AirAbsence(FIRST_TO_COME + 2, shown.get(2).dateMs + 1, SLEPT, true);
        again.back(BACK, SLEPT, false);
        assertNoLine(AirAbsence.lineOf(shown, again, BACK));
    }

    @Test
    public void vector_l_a_row_dated_before_the_leaving_carries_no_line()
    {
        final List<AirAbsence.Row> shown = Arrays.asList(
                theirs(FIRST_TO_COME + 1, LEAVING - HOUR),
                theirs(FIRST_TO_COME, LEAVING + SECOND));
        assertLine(1, FIRST_TO_COME, true, AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    @Test
    public void vector_m_only_rows_dated_before_the_leaving_make_no_line()
    {
        final List<AirAbsence.Row> shown = Arrays.asList(
                theirs(FIRST_TO_COME, LEAVING - HOUR),
                theirs(FIRST_TO_COME + 1, LEAVING - HOUR / 2));
        assertNoLine(AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    @Test
    public void vector_n_what_was_missed_comes_once_the_chat_is_back()
    {
        final long now = BACK + 29 * SECOND;
        final AirAbsence absence = cutOffAbsence();
        assertTrue(absence.goesOn(now));
        final List<AirAbsence.Row> shown = Collections.singletonList(theirs(FIRST_TO_COME, now));
        assertLine(1, FIRST_TO_COME, true, AirAbsence.lineOf(shown, absence, now));

        // Of a row dated then, its own date decides, as at the return.
        final List<AirAbsence.Row> relayed = Collections.singletonList(theirs(FIRST_TO_COME, LEAVING - HOUR));
        assertNoLine(AirAbsence.lineOf(relayed, absence, now));
    }

    @Test
    public void vector_n_a_phone_that_slept_was_cut_off()
    {
        final AirAbsence slept = new AirAbsence(LAST_ROW, LEAVING, SLEPT, true);
        slept.back(BACK, SLEPT + AirAbsence.SLEPT_MS + 1, false);
        assertTrue(slept.goesOn(BACK + 29 * SECOND));

        final AirAbsence awake = new AirAbsence(LAST_ROW, LEAVING, SLEPT, true);
        awake.back(BACK, SLEPT + AirAbsence.SLEPT_MS, false);
        assertFalse(awake.goesOn(BACK + SECOND));
    }

    @Test
    public void vector_o_half_a_minute_later_it_is_seen_as_it_comes()
    {
        final long now = BACK + 31 * SECOND;
        final AirAbsence absence = cutOffAbsence();
        assertTrue(absence.goesOn(BACK + AirAbsence.CATCH_UP_MS));
        assertFalse(absence.goesOn(now));
        assertNoLine(AirAbsence.lineOf(Collections.singletonList(theirs(FIRST_TO_COME, now)), absence, now));
    }

    @Test
    public void vector_p_so_it_is_once_the_person_is_at_work()
    {
        final long now = BACK + 10 * SECOND;
        final AirAbsence absence = cutOffAbsence();
        final List<AirAbsence.Row> shown = Collections.singletonList(theirs(FIRST_TO_COME, now));
        assertLine(1, FIRST_TO_COME, true, AirAbsence.lineOf(shown, absence, now));
        absence.touched = true;
        assertFalse(absence.goesOn(now));
        assertNoLine(AirAbsence.lineOf(shown, absence, now));
    }

    /** Online all along, it has missed nothing: what comes now was written now. */
    @Test
    public void what_comes_to_a_phone_never_cut_off_is_seen_as_it_comes()
    {
        final long now = BACK + SECOND;
        assertFalse(absenceOf(true).goesOn(now));
        assertNoLine(AirAbsence.lineOf(Collections.singletonList(theirs(FIRST_TO_COME, now)), absenceOf(true), now));
    }

    /** The date is the receipt, in a group and with one person. */
    @Test
    public void vector_q_a_clock_behind_of_the_sender_counts_by_the_receipt()
    {
        final long receipt = LEAVING + 10 * SECOND;
        assertTrue("written by their clock before the leaving", receipt - 300 * SECOND < LEAVING);
        final List<AirAbsence.Row> shown = Collections.singletonList(theirs(FIRST_TO_COME, receipt));
        assertLine(1, FIRST_TO_COME, true, AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    /** A row of the history of a group with a date of its own; Android dates it by its receipt (rows_after). */
    @Test
    public void vector_r1_a_row_of_a_groups_history_dated_before_the_leaving_makes_no_line()
    {
        final List<AirAbsence.Row> shown = Collections.singletonList(theirs(FIRST_TO_COME, LEAVING - 600 * SECOND));
        assertNoLine(AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    /** Written while the phone was offline, received while the chat was away: nobody has seen it. */
    @Test
    public void vector_r2_a_private_message_written_before_the_leaving_makes_the_line()
    {
        final List<AirAbsence.Row> shown = Collections.singletonList(theirs(FIRST_TO_COME, LEAVING + 5 * SECOND));
        assertLine(1, FIRST_TO_COME, true, AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    /** A row written later than another may stand over it. */
    @Test
    public void the_first_as_shown_carries_the_line_whatever_came_first()
    {
        final List<AirAbsence.Row> shown = Arrays.asList(
                theirs(FIRST_TO_COME + 1, LEAVING + 5 * SECOND),
                theirs(FIRST_TO_COME, LEAVING + 20 * SECOND));
        assertLine(2, FIRST_TO_COME + 1, true, AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    @Test
    public void what_is_not_counted_carries_no_line()
    {
        final List<AirAbsence.Row> shown = Arrays.asList(
                theirs(LAST_ROW, LEAVING + SECOND),
                notCounted(FIRST_TO_COME, LEAVING + SECOND),
                theirs(FIRST_TO_COME + 1, LEAVING + 2 * SECOND),
                notCounted(FIRST_TO_COME + 2, LEAVING + 3 * SECOND));
        assertLine(1, FIRST_TO_COME + 1, true, AirAbsence.lineOf(shown, absenceOf(true), BACK));
    }

    @Test
    public void a_row_is_written_a_moment_before_the_leaving_is_noted()
    {
        final List<AirAbsence.Row> within =
                Collections.singletonList(theirs(FIRST_TO_COME, LEAVING - AirAbsence.SLACK_MS));
        assertLine(1, FIRST_TO_COME, true, AirAbsence.lineOf(within, absenceOf(true), BACK));
        final List<AirAbsence.Row> before =
                Collections.singletonList(theirs(FIRST_TO_COME, LEAVING - AirAbsence.SLACK_MS - 1));
        assertNoLine(AirAbsence.lineOf(before, absenceOf(true), BACK));
    }
}
