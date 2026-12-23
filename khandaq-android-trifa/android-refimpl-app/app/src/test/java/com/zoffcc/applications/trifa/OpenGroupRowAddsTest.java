package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): the rows stored for the group on the screen go to its log through one thread, one after the
 * other, in the order they were stored (HelperGroup.add_single_group_message_from_messge_id), as a person's do
 * (OpenChatRowAddsTest). A thread of its own for each started 500 threads for the 500 texts of a group's history
 * sync. A row waits for the group's log up to 8 s from when it was stored, as each thread did; the rows stored with it
 * wait no longer than it does, not 8 s each after it. The rows are read from the profile's tables in memory.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OpenGroupRowAddsTest
{
    private static final String GROUP = "c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4c4cccc0004";
    private static final String MEMBER = "D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5D5DDDD0005";
    private static final long T = 1_795_870_000_000L;
    private static final long WAIT_MS = 20_000L;
    /** Rows given up at once are given up well within this; one waiting its 40 turns takes 8 s. */
    private static final long AT_ONCE_MS = 4_000L;
    /** The id of a row no test stores, which the thread of the adds is asked to read last when it is let go. */
    private static final long MARKER = 987_654_321L;

    /** The group's log: the rows it is handed, in their order, and the threads that hand them; they wait for go. */
    private static final class GroupLog extends GroupMessageListFragment
    {
        final List<Long> rows = new CopyOnWriteArrayList<>();
        final Set<Thread> threads = ConcurrentHashMap.newKeySet();
        final CountDownLatch go = new CountDownLatch(1);

        GroupLog()
        {
            current_group_id = GROUP;
        }

        @Override
        void add_message(final GroupMessage m)
        {
            try
            {
                go.await(WAIT_MS, TimeUnit.MILLISECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            threads.add(Thread.currentThread());
            rows.add(m.id);
        }
    }

    private OrmaDatabase ormaBefore;
    private InMemoryOrma orma;
    private GroupMessageListFragment shownBefore;

    @Before
    public void open() throws InterruptedException
    {
        ormaBefore = TrifaToxService.orma;
        shownBefore = MainActivity.group_message_list_fragment;
        drain();
        orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
    }

    @After
    public void close() throws InterruptedException
    {
        drain();
        MainActivity.group_message_list_fragment = shownBefore;
        TrifaToxService.orma = ormaBefore;
    }

    /**
     * What waits on the thread of the adds, of an earlier test too, is let go, and the thread is free: a log is on the
     * screen, so no row waits for one, and the thread reads a row no other asks for, last, from a database of its own;
     * a row stored before is read from that database too, which holds none.
     */
    private static void drain() throws InterruptedException
    {
        final InMemoryOrma none = new InMemoryOrma();
        TrifaToxService.orma = none;
        final GroupLog drain = new GroupLog();
        drain.go.countDown();
        MainActivity.group_message_list_fragment = drain;
        HelperGroup.add_single_group_message_from_messge_id(MARKER, true);
        waitFor(() -> readOf(none, MARKER), WAIT_MS);
        assertTrue("the thread of the adds is free", readOf(none, MARKER));
    }

    /** Whether the row {@code id} was asked of {@code orma}. */
    private static boolean readOf(final InMemoryOrma orma, final long id)
    {
        synchronized (orma.groupMessageReads)
        {
            for (final String read : orma.groupMessageReads)
            {
                if (read.startsWith("id=" + id + " "))
                {
                    return true;
                }
            }
        }
        return false;
    }

    @Test(timeout = 60_000L)
    public void texts_stored_one_after_the_other_join_the_log_in_that_order_through_one_thread() throws Exception
    {
        final List<Long> stored = new ArrayList<>();
        for (int i = 0; i < 300; i++)
        {
            stored.add(line());
        }
        final GroupLog log = new GroupLog();
        MainActivity.group_message_list_fragment = log;
        for (final long id : stored)
        {
            HelperGroup.add_single_group_message_from_messge_id(id, true);
        }
        // The first row is held at the log until all are stored: the others wait behind it, or pass it.
        log.go.countDown();
        waitFor(() -> log.rows.size() >= stored.size(), WAIT_MS);

        assertEquals(stored, log.rows);
        assertEquals(log.threads.toString(), 1, log.threads.size());
        assertNotSame(Looper.getMainLooper().getThread(), log.threads.iterator().next());
    }

    @Test(timeout = 60_000L)
    public void texts_stored_while_the_group_is_away_wait_for_it_together_not_one_after_the_other() throws Exception
    {
        MainActivity.group_message_list_fragment = null;
        for (int i = 0; i < 5; i++)
        {
            HelperGroup.add_single_group_message_from_messge_id(line(), true);
        }
        // The first row is read, and waits for the log.
        waitFor(() -> orma.groupMessageReads.size() >= 1, WAIT_MS);
        assertEquals(1, orma.groupMessageReads.size());

        // 8 s after they were stored, none of them waits any longer: each is read and given up at once.
        ShadowSystemClock.advanceBy(Duration.ofMillis(HelperMessage.ROW_WAITS_MS + 1L));
        waitFor(() -> orma.groupMessageReads.size() >= 5, AT_ONCE_MS);
        assertEquals(5, orma.groupMessageReads.size());

        // A row stored now goes to the log that is back; of those given up, only the last one read may meet it.
        final GroupLog log = new GroupLog();
        log.go.countDown();
        MainActivity.group_message_list_fragment = log;
        final long now = line();
        HelperGroup.add_single_group_message_from_messge_id(now, true);
        waitFor(() -> log.rows.contains(now), WAIT_MS);
        assertEquals(now, (long) log.rows.get(log.rows.size() - 1));
        assertTrue(log.rows.toString(), log.rows.size() <= 2);
    }

    /** A text of a member of the group, stored; its row's id. */
    private long line()
    {
        final int n = orma.groupMessages.all().size();
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = MEMBER;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T + (n * 1000L);
        m.rcvd_timestamp = m.sent_timestamp + 1;
        m.text = "Line " + n;
        return orma.insertIntoGroupMessage(m);
    }

    /** Waits up to {@code ms} of real time for {@code done}. */
    private static void waitFor(final BooleanSupplier done, final long ms) throws InterruptedException
    {
        final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
        while (!done.getAsBoolean() && (System.nanoTime() < until))
        {
            Thread.sleep(10L);
        }
    }
}
