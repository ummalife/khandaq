package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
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
 * KHANDAQ (task 48): the rows stored for the chat on the screen go to its log through one thread, one after the
 * other, in the order they were stored (HelperMessage.add_single_message_from_messge_id). A thread of its own for each
 * started 500 threads for the 500 texts of a sync, and two of them could hand their rows to the log in the other
 * order. A row waits for the chat's list up to 8 s from when it was stored, as each thread did; the rows stored with
 * it wait no longer than it does, not 8 s each after it. The rows are read from the profile's tables in memory.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OpenChatRowAddsTest
{
    private static final String PERSON = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final long T = 1_795_870_000_000L;
    private static final long WAIT_MS = 20_000L;
    /** Rows given up at once are given up well within this; one waiting its 40 turns takes 8 s. */
    private static final long AT_ONCE_MS = 4_000L;
    /** The id of a row no test stores, which the thread of the adds is asked to read last when it is let go. */
    private static final long MARKER = 987_654_321L;

    /** The chat's list: the rows it is handed, in their order, and the threads that hand them; they wait for go. */
    private static final class ChatLog extends MessageListFragment
    {
        final List<Long> rows = new CopyOnWriteArrayList<>();
        final Set<Thread> threads = ConcurrentHashMap.newKeySet();
        final CountDownLatch go = new CountDownLatch(1);

        @Override
        void add_message(final Message m, final boolean is_real_new_message, final boolean stay_at_top)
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
    private MessageListFragment shownBefore;

    @Before
    public void open() throws InterruptedException
    {
        ormaBefore = TrifaToxService.orma;
        shownBefore = MainActivity.message_list_fragment;
        drain();
        orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
    }

    @After
    public void close() throws InterruptedException
    {
        drain();
        MainActivity.message_list_fragment = shownBefore;
        TrifaToxService.orma = ormaBefore;
    }

    /**
     * What waits on the thread of the adds, of an earlier test too, is let go, and the thread is free: a list is on the
     * screen, so no row waits for one, and the thread reads a row no other asks for, last, from a database of its own;
     * a row stored before is read from that database too, which holds none. A row of the test's own database, as the
     * drain read it before, could be asked for by a row stored in an earlier test with the same id, and seen too soon.
     */
    private static void drain() throws InterruptedException
    {
        final Asked none = new Asked();
        TrifaToxService.orma = none;
        final ChatLog drain = new ChatLog();
        drain.go.countDown();
        MainActivity.message_list_fragment = drain;
        HelperMessage.add_single_message_from_messge_id(MARKER, true);
        waitFor(() -> none.ids.contains(MARKER), WAIT_MS);
        assertTrue("the thread of the adds is free", none.ids.contains(MARKER));
    }

    /** A database that holds no row and keeps the ids of the rows it is asked for. */
    private static final class Asked extends InMemoryOrma
    {
        final Set<Long> ids = ConcurrentHashMap.newKeySet();

        @Override
        public Message selectFromMessage()
        {
            return new Message()
            {
                @Override
                public Message idEq(final long id)
                {
                    ids.add(id);
                    return this;
                }

                @Override
                public List<Message> toList()
                {
                    return new ArrayList<>();
                }
            };
        }
    }

    @Test(timeout = 60_000L)
    public void texts_stored_one_after_the_other_join_the_log_in_that_order_through_one_thread() throws Exception
    {
        final List<Long> stored = new ArrayList<>();
        for (int i = 0; i < 300; i++)
        {
            stored.add(line());
        }
        final ChatLog log = new ChatLog();
        MainActivity.message_list_fragment = log;
        for (final long id : stored)
        {
            HelperMessage.add_single_message_from_messge_id(id, true);
        }
        // The first row is held at the list until all are stored: the others wait behind it, or pass it.
        log.go.countDown();
        waitFor(() -> log.rows.size() >= stored.size(), WAIT_MS);

        assertEquals(stored, log.rows);
        assertEquals(log.threads.toString(), 1, log.threads.size());
        assertNotSame(Looper.getMainLooper().getThread(), log.threads.iterator().next());
    }

    @Test(timeout = 60_000L)
    public void texts_stored_while_the_chat_is_away_wait_for_it_together_not_one_after_the_other() throws Exception
    {
        MainActivity.message_list_fragment = null;
        for (int i = 0; i < 5; i++)
        {
            HelperMessage.add_single_message_from_messge_id(line(), true);
        }
        // The first row is read, and waits for the list.
        waitFor(() -> orma.messageReads.size() >= 1, WAIT_MS);
        assertEquals(1, orma.messageReads.size());

        // 8 s after they were stored, none of them waits any longer: each is read and given up at once.
        ShadowSystemClock.advanceBy(Duration.ofMillis(HelperMessage.ROW_WAITS_MS + 1L));
        waitFor(() -> orma.messageReads.size() >= 5, AT_ONCE_MS);
        assertEquals(5, orma.messageReads.size());

        // A row stored now goes to the list that is back; of those given up, only the last one read may meet it.
        final ChatLog log = new ChatLog();
        log.go.countDown();
        MainActivity.message_list_fragment = log;
        final long now = line();
        HelperMessage.add_single_message_from_messge_id(now, true);
        waitFor(() -> log.rows.contains(now), WAIT_MS);
        assertEquals(now, (long) log.rows.get(log.rows.size() - 1));
        assertTrue(log.rows.toString(), log.rows.size() <= 2);
    }

    /** A text of the person, stored; its row's id. */
    private long line()
    {
        final int n = orma.messages.all().size();
        final Message m = new Message();
        m.direction = 0;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T + (n * 1000L);
        m.rcvd_timestamp = m.sent_timestamp + 1;
        m.text = "Line " + n;
        return orma.insertIntoMessage(m);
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
