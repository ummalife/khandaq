package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): an old list reads itself again at once after a quiet window, else once at the end of the window,
 * however many changes come within it, and no thread is started for them (ListReloadWindow). The list here asks again
 * when the read that waited comes, as FriendListFragment.add_all_friends_clear does; the main thread's handler runs
 * what was posted when its clock reaches it.
 */
public class ListReloadWindowTest
{
    private static final long START = 1_000_000L;
    private static final long WINDOW_END = ListReloadWindow.WINDOW_MS + ListReloadWindow.PAST_THE_END_MS;

    /** The main thread's handler, on a clock of its own. */
    private static final class Main implements ListReloadWindow.Later
    {
        long now = START;
        boolean accepts = true;
        private final List<Long> times = new ArrayList<>();
        private final List<Runnable> runs = new ArrayList<>();

        @Override
        public boolean postDelayed(final Runnable run, final long delayMs)
        {
            if (!accepts)
            {
                return false;
            }
            times.add(now + delayMs);
            runs.add(run);
            return true;
        }

        int waiting()
        {
            return runs.size();
        }

        /** The clock goes to {@code until}; what was posted for that time or before runs, in its order. */
        void passTo(final long until)
        {
            while (true)
            {
                int first = -1;
                for (int i = 0; i < times.size(); i++)
                {
                    if ((times.get(i) <= until) && ((first < 0) || (times.get(i) < times.get(first))))
                    {
                        first = i;
                    }
                }
                if (first < 0)
                {
                    break;
                }
                now = times.remove(first);
                runs.remove(first).run();
            }
            now = until;
        }
    }

    /** An old list: a change asks the window, as FriendListFragment.add_all_friends_clear does, and a read counts. */
    private static final class OldList
    {
        final Main main;
        final ListReloadWindow window;
        int reads = 0;
        long lastRead = Long.MIN_VALUE;

        OldList(final Main main)
        {
            this.main = main;
            this.window = new ListReloadWindow(() -> main.now, main, this::change);
        }

        void change()
        {
            if (window.ask())
            {
                reads++;
                lastRead = main.now;
            }
        }
    }

    @Test
    public void the_sync_of_500_rows_reads_the_list_now_and_once_at_the_end_of_the_window_with_no_thread()
    {
        final Main main = new Main();
        final OldList list = new OldList(main);
        for (int row = 0; row < 500; row++)
        {
            list.change();
            main.passTo(main.now + 1L);
        }
        assertEquals(new ArrayList<Thread>(), threadsOfTheWindow());
        assertEquals(1, list.reads);
        assertEquals(1, main.waiting());

        main.passTo(START + WINDOW_END);
        assertEquals(2, list.reads);
        assertEquals(0, main.waiting());
        assertEquals(new ArrayList<Thread>(), threadsOfTheWindow());
    }

    @Test
    public void a_message_a_second_reads_once_a_window_never_leaves_two_reads_waiting_and_shows_the_last()
    {
        final Main main = new Main();
        final OldList list = new OldList(main);
        long lastChange = START;
        for (int second = 0; second < 60; second++)
        {
            lastChange = START + (second * 1000L);
            main.passTo(lastChange);
            list.change();
            assertTrue(String.valueOf(main.waiting()), main.waiting() <= 1);
        }
        main.passTo(lastChange + WINDOW_END);
        assertEquals(0, main.waiting());
        assertTrue(list.lastRead + " " + lastChange, list.lastRead >= lastChange);
        // A read about every 2.5 s over the minute and one after it: 25, give or take one.
        assertTrue(String.valueOf(list.reads), (list.reads >= 24) && (list.reads <= 26));
        assertEquals(new ArrayList<Thread>(), threadsOfTheWindow());
    }

    @Test
    public void a_change_after_a_quiet_window_reads_at_once()
    {
        final Main main = new Main();
        final OldList list = new OldList(main);
        list.change();
        main.passTo(START + ListReloadWindow.WINDOW_MS);
        list.change();
        assertEquals(2, list.reads);
        assertEquals(0, main.waiting());
    }

    @Test
    public void a_list_that_comes_to_the_front_reads_at_its_next_change_at_once()
    {
        final Main main = new Main();
        final OldList list = new OldList(main);
        list.change();
        main.passTo(START + 10L);
        list.window.reset();
        list.change();
        assertEquals(2, list.reads);
        assertEquals(0, main.waiting());
    }

    @Test
    public void with_no_handler_to_post_on_nothing_waits_and_a_later_change_posts_its_read()
    {
        final Main main = new Main();
        final OldList list = new OldList(main);
        list.change();
        main.accepts = false;
        main.passTo(START + 10L);
        list.change();
        assertEquals(0, main.waiting());

        main.accepts = true;
        main.passTo(START + 20L);
        list.change();
        assertEquals(1, main.waiting());
        main.passTo(START + 20L + WINDOW_END);
        assertEquals(2, list.reads);
        assertEquals(0, main.waiting());
    }

    /** The live threads that run code of the window: none, unless a change started one again. */
    private static List<Thread> threadsOfTheWindow()
    {
        final String window = ListReloadWindow.class.getName();
        final List<Thread> found = new ArrayList<>();
        for (final Map.Entry<Thread, StackTraceElement[]> thread : Thread.getAllStackTraces().entrySet())
        {
            if (thread.getKey() == Thread.currentThread())
            {
                continue;
            }
            for (final StackTraceElement frame : thread.getValue())
            {
                if (frame.getClassName().equals(window) || frame.getClassName().startsWith(window + "$"))
                {
                    found.add(thread.getKey());
                    break;
                }
            }
        }
        return found;
    }
}
