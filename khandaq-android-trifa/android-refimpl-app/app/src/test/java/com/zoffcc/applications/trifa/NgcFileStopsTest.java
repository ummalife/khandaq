package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): what the sender of a group file keeps of the STOPs (0x15) of
 * its members, and how often the receiver answers a BEGIN of a file it stopped. In memory, and bounded.
 */
public class NgcFileStopsTest
{
    private static final String FILE = "4d16:7a0f";
    private static final String A = "C0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0A";
    private static final String B = "C0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0B";

    @Test
    public void a_member_stops_a_file_until_it_asks_for_it_again()
    {
        final NgcFileStops stops = new NgcFileStops();
        assertFalse(stops.any(FILE));
        assertTrue(stops.stop(FILE, A));
        assertFalse("once is enough", stops.stop(FILE, A));
        assertTrue(stops.has(FILE, A));
        assertFalse("another member's stop is its own", stops.has(FILE, B));
        assertTrue(stops.any(FILE));
        assertFalse("another file", stops.any("4d16:7a10"));

        assertTrue(stops.asks(FILE, A));
        assertFalse(stops.has(FILE, A));
        assertFalse(stops.any(FILE));
        assertFalse("asked again with nothing stopped", stops.asks(FILE, A));
    }

    @Test
    public void the_case_of_a_key_plays_no_part()
    {
        final NgcFileStops stops = new NgcFileStops();
        stops.stop(FILE.toUpperCase(Locale.ROOT), A.toLowerCase(Locale.ROOT));
        assertTrue(stops.has(FILE, A));
        assertTrue(stops.asks(FILE, A.toLowerCase(Locale.ROOT)));
        assertFalse(stops.any(FILE.toUpperCase(Locale.ROOT)));
    }

    @Test
    public void nothing_is_kept_of_no_file_or_no_member()
    {
        final NgcFileStops stops = new NgcFileStops();
        assertFalse(stops.stop(null, A));
        assertFalse(stops.stop(FILE, null));
        assertFalse(stops.stop(FILE, ""));
        assertFalse(stops.any(null));
        assertFalse(stops.has(FILE, null));
        assertFalse(stops.asks(null, A));
    }

    @Test
    public void the_files_least_used_go_first_past_the_most_it_keeps()
    {
        final NgcFileStops stops = new NgcFileStops();
        for (int i = 0; i < NgcFileStops.FILES_MOST; i++)
        {
            assertTrue(stops.stop(file(i), A));
        }
        // A send of the first file asks about it: it is used, and the second is the least used now.
        assertTrue(stops.has(file(0), A));
        assertTrue(stops.stop(file(NgcFileStops.FILES_MOST), A));
        assertTrue(stops.has(file(0), A));
        assertFalse("the least used file went", stops.any(file(1)));
        for (int i = 2; i <= NgcFileStops.FILES_MOST; i++)
        {
            assertTrue(file(i), stops.has(file(i), A));
        }
    }

    @Test
    public void a_file_keeps_the_stops_of_so_many_members_at_most()
    {
        final NgcFileStops stops = new NgcFileStops();
        for (int i = 0; i < NgcFileStops.MEMBERS_MOST; i++)
        {
            assertTrue(stops.stop(FILE, member(i)));
        }
        assertFalse("past the most: not kept", stops.stop(FILE, member(NgcFileStops.MEMBERS_MOST)));
        assertFalse(stops.has(FILE, member(NgcFileStops.MEMBERS_MOST)));
        assertTrue(stops.has(FILE, member(0)));
        // One that asks again makes room.
        assertTrue(stops.asks(FILE, member(0)));
        assertTrue(stops.stop(FILE, member(NgcFileStops.MEMBERS_MOST)));
    }

    @Test
    public void a_begin_of_a_file_stopped_here_is_answered_once_in_5_s_by_file_and_sender()
    {
        final NgcFileStops stops = new NgcFileStops();
        final long gap = NgcFileStops.ANSWER_GAP_MS;
        assertTrue(stops.mayAnswer(FILE, A, 1_000L));
        assertFalse(stops.mayAnswer(FILE, A, 1_000L + gap - 1L));
        assertTrue("another sender", stops.mayAnswer(FILE, B, 1_001L));
        assertTrue("another file", stops.mayAnswer("4d16:7a10", A, 1_002L));
        assertTrue(stops.mayAnswer(FILE, A, 1_000L + gap));
        assertFalse(stops.mayAnswer(FILE, A.toLowerCase(Locale.ROOT), 1_000L + gap + 1L));
        assertFalse("nobody to answer", stops.mayAnswer(FILE, null, 99_000L));
    }

    @Test
    public void the_answers_it_keeps_are_bounded_too()
    {
        final NgcFileStops stops = new NgcFileStops();
        assertTrue(stops.mayAnswer(file(0), A, 1_000L));
        for (int i = 1; i <= NgcFileStops.ANSWERS_MOST; i++)
        {
            assertTrue(stops.mayAnswer(file(i), A, 1_000L + i));
        }
        // The first answer went past the most kept: its file is answered again within the gap.
        assertTrue(stops.mayAnswer(file(0), A, 2_000L));
    }

    private static String file(final int i)
    {
        return String.format(Locale.ROOT, "4d16:%064x", i);
    }

    private static String member(final int i)
    {
        return String.format(Locale.ROOT, "%064X", 0xC0FFEEL * 100_000L + i);
    }
}
