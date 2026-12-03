package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 6): a file entry under way, on screen, is drawn again once a second
 * while no tick of its transfer comes (EntryRefresh), so a transfer that stalled does not keep "3.4 MB/s, 5 min left":
 * its speed falls and its time left goes at a speed as good as 0 (TransferRates). The row's clock and queue are fake
 * here; the entry's calls are read from the source (comments left out).
 */
public class EntryRefreshTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** A row on a fake clock: what is posted runs when the clock passes its time. */
    private static final class FakeRow implements EntryRefresh.Row
    {
        long now = 10_000L;
        boolean onScreen = true;
        final List<Runnable> tasks = new ArrayList<>();
        final List<Long> at = new ArrayList<>();
        int posts;

        @Override
        public long nowMs()
        {
            return now;
        }

        @Override
        public boolean onScreen()
        {
            return onScreen;
        }

        @Override
        public void postDelayed(final Runnable task, final long delayMs)
        {
            tasks.add(task);
            at.add(now + delayMs);
            posts++;
        }

        @Override
        public void remove(final Runnable task)
        {
            for (int i = tasks.size() - 1; i >= 0; i--)
            {
                if (tasks.get(i) == task)
                {
                    tasks.remove(i);
                    at.remove(i);
                }
            }
        }

        /** The clock goes on to {@code untilMs}, running what is due on the way. */
        void advanceTo(final long untilMs)
        {
            while (true)
            {
                int next = -1;
                for (int i = 0; i < at.size(); i++)
                {
                    if (at.get(i) <= untilMs && (next < 0 || at.get(i) < at.get(next)))
                    {
                        next = i;
                    }
                }
                if (next < 0)
                {
                    break;
                }
                now = at.remove(next);
                tasks.remove(next).run();
            }
            now = untilMs;
        }
    }

    /** An entry whose drawing says it moves, as AirFileEntry does while its file is under way. */
    private static final class Entry
    {
        final EntryRefresh refresh;
        final FakeRow row;
        int drawn;
        boolean moving = true;

        Entry(final FakeRow row)
        {
            this.row = row;
            refresh = new EntryRefresh(row);
        }

        void draw()
        {
            drawn++;
            if (moving)
            {
                refresh.moving(this::draw);
            }
            else
            {
                refresh.stopped();
            }
        }
    }

    @Test
    public void with_no_tick_the_entry_is_drawn_once_a_second()
    {
        final FakeRow row = new FakeRow();
        final Entry entry = new Entry(row);
        entry.draw();
        row.advanceTo(row.now + 999L);
        assertEquals(1, entry.drawn);
        row.advanceTo(row.now + 1L);
        assertEquals(2, entry.drawn);
        row.advanceTo(row.now + 10_000L);
        assertEquals(12, entry.drawn);
        assertEquals("one task waits, never more", 1, row.tasks.size());
    }

    @Test
    public void while_the_ticks_come_it_draws_nothing_of_its_own()
    {
        final FakeRow row = new FakeRow();
        final Entry entry = new Entry(row);
        // The ticks of a transfer that moves: twice a second, for ten seconds.
        for (int tick = 0; tick < 20; tick++)
        {
            entry.draw();
            row.advanceTo(row.now + 500L);
        }
        assertEquals(20, entry.drawn);
        assertEquals("one task a second at most", 1, row.tasks.size());
        assertTrue(row.posts <= 11);
        // The ticks stop (the last one 500 ms ago): it draws at its next look, within 2 s of that tick.
        row.advanceTo(row.now + 999L);
        assertEquals(20, entry.drawn);
        row.advanceTo(row.now + 1L);
        assertEquals(21, entry.drawn);
    }

    @Test
    public void off_screen_or_not_moving_nothing_runs()
    {
        final FakeRow row = new FakeRow();
        final Entry entry = new Entry(row);
        entry.draw();
        row.onScreen = false;
        row.advanceTo(row.now + 60_000L);
        assertEquals("scrolled away", 1, entry.drawn);
        assertEquals(0, row.tasks.size());
        // Back on screen without a bind (from the list's cache, or its chat to the front): drawn at once, then each
        // second.
        row.onScreen = true;
        entry.refresh.backOnScreen();
        entry.refresh.backOnScreen();
        assertEquals("one task", 1, row.tasks.size());
        row.advanceTo(row.now);
        assertEquals(2, entry.drawn);
        row.advanceTo(row.now + 1000L);
        assertEquals(3, entry.drawn);
        // Off screen again, then bound by the list: the refresh starts again with the drawing.
        row.onScreen = false;
        row.advanceTo(row.now + 5000L);
        row.onScreen = true;
        entry.draw();
        row.advanceTo(row.now + 1000L);
        assertEquals(5, entry.drawn);

        // Paused, failed, done, or the row given to a file that does not move: nothing, back on screen or not.
        entry.moving = false;
        entry.draw();
        assertEquals(0, row.tasks.size());
        entry.refresh.backOnScreen();
        row.advanceTo(row.now + 60_000L);
        assertEquals(6, entry.drawn);
        assertEquals(0, row.tasks.size());
    }

    @Test
    public void a_stalled_transfer_drawn_each_second_loses_its_speed_and_then_its_time_left()
    {
        // 3.4 MB/s for 5 s, then nothing; the entry is drawn each second as the refresh does.
        final TransferRates rates = new TransferRates();
        final long size = 2_000_000_000L;
        long now = 0L;
        long done = 0L;
        TransferRates.Figures figures = rates.moving("m1", now, done, size);
        for (int second = 0; second < 5; second++)
        {
            now += 1000L;
            done += 3_400_000L;
            figures = rates.moving("m1", now, done, size);
        }
        assertEquals(3_400_000.0, figures.bytesPerSecond, 1e-6);
        final long etaMoving = figures.etaSeconds;
        assertEquals((long) Math.ceil((size - done) / 3_400_000.0), etaMoving);

        int shown = 0;
        double before = figures.bytesPerSecond;
        for (int second = 1; second <= 30; second++)
        {
            now += EntryRefresh.PERIOD_MS;
            figures = rates.moving("m1", now, done, size);
            assertTrue("it falls", figures.bytesPerSecond < before);
            assertEquals(3_400_000.0 * Math.pow(0.7, second), figures.bytesPerSecond, 1e-3);
            before = figures.bytesPerSecond;
            if (figures.etaSeconds >= 0L)
            {
                shown++;
                assertTrue("it grows", figures.etaSeconds > etaMoving);
            }
        }
        assertEquals("shown for 22 s of nothing, gone at under 1 kB/s", 22, shown);
        assertEquals(-1L, figures.etaSeconds);
    }

    @Test
    public void the_entry_refreshes_a_file_under_way_and_stops_otherwise() throws IOException
    {
        final String entry = AntispamOnRequestTest.code(read(JAVA + "AirFileEntry.java")).replaceAll("\\s+", " ");
        final String direct = body(entry, "static void applyDirectState(");
        assertTrue(direct.contains("EntryRefresh.stoppedOn(itemRoot);"));
        assertTrue(direct.contains(
                "EntryRefresh.of(itemRoot).moving(() -> applyDirectState(context, itemRoot, m, outgoing));"));
        final String group = body(entry, "static void applyGroupState(");
        assertTrue(group.contains("EntryRefresh.stoppedOn(itemRoot);"));
        assertTrue(group.contains("EntryRefresh.of(itemRoot).moving(() -> applyGroupState( context, itemRoot, m,"
                                  + " outgoing, ChatTransferProgressHelper.snapshotFromGroupMessage(context, m,"
                                  + " outgoing)));"));
        // On screen: attached, its window visible, itself shown.
        final String refresh = AntispamOnRequestTest.code(read(JAVA + "EntryRefresh.java")).replaceAll("\\s+", " ");
        assertTrue(refresh.contains("return itemRoot.isAttachedToWindow() && (itemRoot.getWindowVisibility() =="
                                    + " View.VISIBLE) && itemRoot.isShown();"));
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if (text.charAt(i) == '}' && --depth == 0)
            {
                return text.substring(at, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }

    private static String read(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
