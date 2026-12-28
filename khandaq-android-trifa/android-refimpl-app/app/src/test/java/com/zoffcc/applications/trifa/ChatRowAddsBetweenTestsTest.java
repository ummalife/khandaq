package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (28.12.2026): what a test leaves on the thread that hands a person's stored rows to the chat's list
 * (HelperMessage.ROW_ADDS) ends before the next test begins. The first test stores rows with no list open, as a test
 * of a person's texts does: the first of them waits for a list, the others wait behind it. The second, run after it,
 * stores rows of the same ids, as the database of each test has them, and opens its list: the list gets only the row
 * the test hands it, none that the test before left. The rows are read from the profile's tables in memory.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class ChatRowAddsBetweenTestsTest
{
    private static final String PERSON = "C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6C6CCCC0006";
    private static final long T = 1_795_870_000_000L;
    /** The rows the first test leaves on the thread. */
    private static final int LEFT = 5;
    private static final long WAIT_MS = 20_000L;

    /** The chat's list: the ids of the rows it is handed, in their order. */
    private static final class ChatLog extends MessageListFragment
    {
        final List<Long> rows = new CopyOnWriteArrayList<>();

        @Override
        void add_message(final Message m, final boolean is_real_new_message, final boolean stay_at_top)
        {
            rows.add(m.id);
        }
    }

    private OrmaDatabase ormaBefore;
    private MessageListFragment shownBefore;
    private InMemoryOrma orma;

    @Before
    public void open()
    {
        ormaBefore = TrifaToxService.orma;
        shownBefore = MainActivity.message_list_fragment;
        orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
        MainActivity.message_list_fragment = null;
    }

    @After
    public void close()
    {
        MainActivity.message_list_fragment = shownBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test(timeout = 60_000L)
    public void a_rows_stored_with_no_list_open_wait_for_one() throws Exception
    {
        for (int i = 0; i < LEFT; i++)
        {
            HelperMessage.add_single_message_from_messge_id(line(), true);
        }
        // The first row is read and waits for a list; the others wait behind it.
        waitFor(() -> orma.messageReads.size() >= 1, WAIT_MS);
        assertEquals(1, orma.messageReads.size());
    }

    @Test(timeout = 60_000L)
    public void b_the_list_of_the_next_test_gets_only_the_rows_it_is_handed() throws Exception
    {
        for (int i = 0; i < LEFT; i++)
        {
            line();
        }
        final ChatLog log = new ChatLog();
        MainActivity.message_list_fragment = log;
        final long now = line();
        HelperMessage.add_single_message_from_messge_id(now, true);
        waitFor(() -> log.rows.contains(now), WAIT_MS);
        assertEquals(Collections.singletonList(now), log.rows);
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
