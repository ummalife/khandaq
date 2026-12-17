package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md section 2; PWR-01): the gallery of a chat reads when something
 * tells of a change, not by the clock: without a change it reads once in 30 seconds, as it starts; changes that come
 * together make one read; while an item is under way its progress alone is read every 2 seconds.
 */
public class ChatGalleryPaceTest
{
    private long now;
    private final List<Object[]> steps = new ArrayList<>();
    private int all;
    private int progress;
    private final List<Long> allAt = new ArrayList<>();
    private ChatGalleryPace pace;

    @Before
    public void setUp()
    {
        now = 1_000_000L;
        pace = new ChatGalleryPace(new ChatGalleryPace.Timer()
        {
            @Override
            public void post(final Runnable step, final long delayMs)
            {
                steps.add(new Object[]{now + delayMs, step});
            }

            @Override
            public void cancel(final Runnable step)
            {
                steps.removeIf(s -> s[1] == step);
            }
        }, new ChatGalleryPace.Reads()
        {
            @Override
            public void readAll()
            {
                all++;
                allAt.add(now);
            }

            @Override
            public void readProgress()
            {
                progress++;
            }
        }, () -> now);
    }

    /** The clock moves on by {@code ms}, running each step as it falls due. */
    private void pass(final long ms)
    {
        final long until = now + ms;
        while (true)
        {
            Object[] next = null;
            for (final Object[] s : steps)
            {
                if (((Long) s[0] <= until) && ((next == null) || ((Long) s[0] < (Long) next[0])))
                {
                    next = s;
                }
            }
            if (next == null)
            {
                break;
            }
            steps.remove(next);
            now = Math.max(now, (Long) next[0]);
            ((Runnable) next[1]).run();
        }
        now = until;
    }

    @Test
    public void without_a_change_it_reads_once_in_30_seconds()
    {
        pace.start();
        assertEquals(1, all);
        pace.allRead(false, 0L);
        pass(30_000L);
        assertEquals("reads", 1, all);
        assertEquals("progress", 0, progress);
    }

    @Test
    public void an_item_under_way_reads_its_progress_alone()
    {
        pace.start();
        pace.allRead(true, 0L);
        for (int i = 0; i < 15; i++)
        {
            pass(ChatGalleryPace.PROGRESS_MS);
            pace.progressRead(false, true);
        }
        assertEquals("reads of all", 1, all);
        assertEquals("reads of the progress", 15, progress);
        // It came: the progress is read no more.
        pass(ChatGalleryPace.PROGRESS_MS);
        pace.progressRead(false, false);
        pass(30_000L);
        assertEquals(16, progress);
        assertEquals(1, all);
    }

    @Test
    public void a_state_that_changed_under_way_reads_all_once()
    {
        pace.start();
        pace.allRead(true, 0L);
        pass(ChatGalleryPace.PROGRESS_MS);
        pace.progressRead(true, false);
        pass(ChatGalleryPace.GAP_MS);
        assertEquals(2, all);
        pace.allRead(false, 0L);
        pass(30_000L);
        assertEquals(2, all);
    }

    @Test
    public void changes_that_come_together_make_one_read_and_reads_keep_apart()
    {
        pace.start();
        pace.allRead(false, 0L);
        pass(10_000L);
        for (int i = 0; i < 50; i++)
        {
            pace.changed();
            pass(20L);
        }
        pass(ChatGalleryPace.GAP_MS);
        assertEquals(2, all);
        pace.allRead(false, 0L);
        // A busy chat: a change every 100 ms for 10 seconds reads at most once in each gap.
        int answered = all;
        for (int i = 0; i < 100; i++)
        {
            pace.changed();
            pass(100L);
            if (all > answered)
            {
                answered = all;
                pace.allRead(false, 0L);
            }
        }
        assertTrue("reads " + all, all <= 2 + (10_000 / ChatGalleryPace.GAP_MS) + 1);
        for (int i = 1; i < allAt.size(); i++)
        {
            assertTrue("apart", allAt.get(i) - allAt.get(i - 1) >= ChatGalleryPace.SETTLE_MS);
        }
        for (int i = 2; i < allAt.size(); i++)
        {
            assertTrue("a gap between reads on changes", allAt.get(i) - allAt.get(i - 1) >= ChatGalleryPace.GAP_MS);
        }
    }

    @Test
    public void a_change_while_it_reads_reads_once_more_after()
    {
        pace.start();
        pace.changed();
        pace.changed();
        assertEquals(1, all);
        pace.allRead(false, 0L);
        pass(ChatGalleryPace.GAP_MS);
        assertEquals(2, all);
        pace.allRead(false, 0L);
        pass(30_000L);
        assertEquals(2, all);
    }

    @Test
    public void the_end_of_an_auto_delete_reads_then_and_not_before()
    {
        pace.start();
        pace.allRead(false, now + 20_000L);
        pass(19_000L);
        assertEquals(1, all);
        pass(2_000L);
        assertEquals(2, all);
        pace.allRead(false, 0L);
        pass(30_000L);
        assertEquals(2, all);
    }

    @Test
    public void a_change_before_the_end_is_not_held_until_the_end()
    {
        pace.start();
        pace.allRead(false, now + 3_600_000L);
        pass(5_000L);
        pace.changed();
        pass(ChatGalleryPace.GAP_MS);
        assertEquals(2, all);
    }

    @Test
    public void stopped_it_reads_nothing_and_reads_as_it_starts_again()
    {
        pace.start();
        pace.allRead(true, now + 5_000L);
        pace.stop();
        pace.changed();
        pass(60_000L);
        assertEquals(1, all);
        assertEquals(0, progress);
        pace.start();
        assertEquals(2, all);
    }

    @Test
    public void retry_after_a_failed_read_reads_at_once()
    {
        pace.start();
        pace.allFailed();
        pass(30_000L);
        assertEquals("no read by the clock after a failure", 1, all);
        pace.retry();
        assertEquals(2, all);
    }
}
