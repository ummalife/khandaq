package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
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
 * KHANDAQ (28.12.2026): what a test leaves on the thread that hands a group's stored rows to its log
 * (HelperGroup.GROUP_ROW_ADDS) ends before the next test begins. The first test stores rows with no log open, as a
 * test of a group's texts does: the first of them waits for a log, the others wait behind it. The second, run after
 * it, stores rows of the same ids, as the database of each test has them, and opens its log: the log gets only the
 * row the test hands it, none that the test before left. The rows are read from the profile's tables in memory.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class GroupRowAddsBetweenTestsTest
{
    private static final String GROUP = "c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6c6cccc0006";
    private static final String MEMBER = "D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6D6DDDD0006";
    private static final long T = 1_795_870_000_000L;
    /** The rows the first test leaves on the thread. */
    private static final int LEFT = 5;
    private static final long WAIT_MS = 20_000L;

    /** The group's log: the ids of the rows it is handed, in their order. */
    private static final class GroupLog extends GroupMessageListFragment
    {
        final List<Long> rows = new CopyOnWriteArrayList<>();

        GroupLog()
        {
            current_group_id = GROUP;
        }

        @Override
        void add_message(final GroupMessage m)
        {
            rows.add(m.id);
        }
    }

    private OrmaDatabase ormaBefore;
    private GroupMessageListFragment shownBefore;
    private InMemoryOrma orma;

    @Before
    public void open()
    {
        ormaBefore = TrifaToxService.orma;
        shownBefore = MainActivity.group_message_list_fragment;
        orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
        MainActivity.group_message_list_fragment = null;
    }

    @After
    public void close()
    {
        MainActivity.group_message_list_fragment = shownBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test(timeout = 60_000L)
    public void a_rows_stored_with_no_log_open_wait_for_one() throws Exception
    {
        for (int i = 0; i < LEFT; i++)
        {
            HelperGroup.add_single_group_message_from_messge_id(line(), true);
        }
        // The first row is read and waits for a log; the others wait behind it.
        waitFor(() -> orma.groupMessageReads.size() >= 1, WAIT_MS);
        assertEquals(1, orma.groupMessageReads.size());
    }

    @Test(timeout = 60_000L)
    public void b_the_log_of_the_next_test_gets_only_the_rows_it_is_handed() throws Exception
    {
        for (int i = 0; i < LEFT; i++)
        {
            line();
        }
        final GroupLog log = new GroupLog();
        MainActivity.group_message_list_fragment = log;
        final long now = line();
        HelperGroup.add_single_group_message_from_messge_id(now, true);
        waitFor(() -> log.rows.contains(now), WAIT_MS);
        assertEquals(Collections.singletonList(now), log.rows);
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
