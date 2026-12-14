package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 5.1): the timer of a chat with a person as this device keeps it
 * (AutoDeleteBook): written and read back whole, the kept changes among it, and a line this version cannot read taken
 * for no timer rather than for a wrong one.
 */
public class AutoDeleteBookTest
{
    @Test
    public void the_timer_of_a_chat_reads_back_as_it_was_written()
    {
        final List<AutoDelete.Change> changes = new ArrayList<>();
        changes.add(new AutoDelete.Change(1, AutoDelete.DAY, 1_797_000_000_000L));
        changes.add(new AutoDelete.Change(2, AutoDelete.HOUR, 1_797_100_000_000L));
        for (final Boolean confirmed : new Boolean[]{null, Boolean.TRUE, Boolean.FALSE})
        {
            final AutoDeleteBook.Held held = new AutoDeleteBook.Held(
                    new AutoDelete.Timer(AutoDelete.HOUR, 2, AutoDelete.Timer.THEM, 1_797_100_000_000L, true), confirmed,
                    changes);
            final AutoDeleteBook.Held back = AutoDeleteBook.decode(AutoDeleteBook.encode(held));
            assertEquals(held.timer, back.timer);
            assertEquals(confirmed, back.confirmed);
            assertEquals(2, back.changes.size());
            assertEquals(1L, back.changes.get(0).version);
            assertEquals(AutoDelete.HOUR, back.changes.get(1).period);
            assertEquals(1_797_100_000_000L, back.changes.get(1).atMs);
        }
    }

    @Test
    public void no_change_yet_reads_back_as_none()
    {
        final AutoDeleteBook.Held back = AutoDeleteBook.decode(AutoDeleteBook.encode(AutoDeleteBook.Held.NONE));
        assertEquals(AutoDelete.Timer.NONE, back.timer);
        assertNull(back.confirmed);
        assertTrue(back.changes.isEmpty());
    }

    @Test
    public void a_line_this_version_cannot_read_is_no_timer()
    {
        for (final String line : new String[]{null, "", "v2;86400,1,1,5,0,1;", "v1;86401,1,1,5,0,1;", "v1;x",
                                              "v1;86400,1,7,5,0,1;", "v1;86400,1,1,5,0,1;1:2"})
        {
            assertSame(String.valueOf(line), AutoDeleteBook.Held.NONE, AutoDeleteBook.decode(line));
        }
    }

    @Test
    public void a_change_taken_is_held_and_kept()
    {
        AutoDeleteBook.Held held = AutoDeleteBook.Held.NONE;
        for (int v = 1; v <= 20; v++)
        {
            held = held.taking(new AutoDelete.Timer(AutoDelete.DAY * v, v, AutoDelete.Timer.ME, 1_000L * v, false),
                               Boolean.FALSE);
        }
        assertEquals(20L, held.timer.version);
        assertEquals(AutoDelete.KEPT_CHANGES, held.changes.size());
        assertEquals(5L, held.changes.get(0).version);
        assertEquals(Boolean.TRUE, held.confirming(Boolean.TRUE).confirmed);
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2e; section 11, rule 3): when toxcore took our change is kept as the last field of
     * the timer, past the fields a version before it reads; a line written before it reads with none, and a change
     * confirmed has none left.
     */
    @Test
    public void the_time_our_change_was_taken_is_kept_past_what_older_versions_read()
    {
        final AutoDeleteBook.Held held = new AutoDeleteBook.Held(
                new AutoDelete.Timer(AutoDelete.DAY, 3, AutoDelete.Timer.ME, 1_797_100_000_000L, false), Boolean.FALSE,
                new ArrayList<>(), 1_797_100_005_000L);
        final String line = AutoDeleteBook.encode(held);
        assertEquals("v1;" + AutoDelete.DAY + ",3,1,1797100000000,0,0,1797100005000;", line);
        assertEquals(1_797_100_005_000L, AutoDeleteBook.decode(line).sentAtMs);
        final AutoDeleteBook.Held before = AutoDeleteBook.decode("v1;" + AutoDelete.DAY + ",3,1,1797100000000,0,0;");
        assertEquals(held.timer, before.timer);
        assertEquals(Boolean.FALSE, before.confirmed);
        assertEquals(0L, before.sentAtMs);
        assertEquals(1_797_100_005_000L, held.taking(held.timer, Boolean.FALSE).sentAtMs);
        assertEquals(1_797_100_005_000L, held.confirming(null).sentAtMs);
        assertEquals("confirmed", 0L, held.taking(held.timer, Boolean.TRUE).sentAtMs);
        assertEquals("confirmed", 0L, held.confirming(Boolean.TRUE).sentAtMs);
    }

    @Test
    public void a_person_chat_is_named_as_the_chat_list_names_it()
    {
        assertEquals("f:ABCDEF", AutoDeleteBook.personChat("abcdef"));
    }
}
