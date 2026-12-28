package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (28.12.2026): if what the tests before left on a thread that hands stored rows to the log does not end
 * within 10 s (RowAddsBetweenTests), the test fails with the name of the thread's field, and the profile's database,
 * the logs and the time of the last row added are back as they were. A read of the profile's database that does not
 * end holds the thread here, as before a test. A row that waits for a log goes on at its next turn of 200 ms, not
 * after its 40 turns.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RowAddsBetweenTestsTest
{
    private static final String GROUP = "c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7c7cccc0007";
    private static final String MEMBER = "D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7DDDD0007";
    private static final String PERSON = "C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7CCCC0007";
    private static final long T = 1_795_870_000_000L;
    private static final long WAIT_MS = 20_000L;
    /** A row that goes on at its next turn does so well within this; one waiting its 40 turns takes 8 s. */
    private static final long AT_ONCE_MS = 4_000L;

    /** A database whose reads of a group's or a person's rows hold the thread until it is let go. */
    private static final class Held extends InMemoryOrma
    {
        final CountDownLatch asked = new CountDownLatch(1);
        final CountDownLatch go = new CountDownLatch(1);

        @Override
        public GroupMessage selectFromGroupMessage()
        {
            return new GroupMessage()
            {
                @Override
                public List<GroupMessage> toList()
                {
                    hold();
                    return new ArrayList<>();
                }
            };
        }

        @Override
        public Message selectFromMessage()
        {
            return new Message()
            {
                @Override
                public List<Message> toList()
                {
                    hold();
                    return new ArrayList<>();
                }
            };
        }

        private void hold()
        {
            asked.countDown();
            try
            {
                go.await(3 * WAIT_MS, TimeUnit.MILLISECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }
    }

    private OrmaDatabase ormaBefore;
    private GroupMessageListFragment groupLogBefore;
    private MessageListFragment chatLogBefore;
    private Held held;

    @Before
    public void open()
    {
        ormaBefore = TrifaToxService.orma;
        groupLogBefore = MainActivity.group_message_list_fragment;
        chatLogBefore = MainActivity.message_list_fragment;
        held = new Held();
        TrifaToxService.orma = held;
    }

    @After
    public void close()
    {
        held.go.countDown();
        MainActivity.message_list_fragment = chatLogBefore;
        MainActivity.group_message_list_fragment = groupLogBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test(timeout = 60_000L)
    public void a_thread_of_a_group_s_rows_that_does_not_end_within_10_s_fails_the_test_with_its_field()
            throws Exception
    {
        HelperGroup.add_single_group_message_from_messge_id(1L, true);
        assertTrue("the thread reads", held.asked.await(WAIT_MS, TimeUnit.MILLISECONDS));
        assertEquals("HelperGroup.GROUP_ROW_ADDS: what the tests before left there did not end within 10 s",
                     failure());
    }

    @Test(timeout = 60_000L)
    public void a_thread_of_a_person_s_rows_that_does_not_end_within_10_s_fails_the_test_with_its_field()
            throws Exception
    {
        HelperMessage.add_single_message_from_messge_id(1L, true);
        assertTrue("the thread reads", held.asked.await(WAIT_MS, TimeUnit.MILLISECONDS));
        assertEquals("HelperMessage.ROW_ADDS: what the tests before left there did not end within 10 s", failure());
    }

    @Test(timeout = 60_000L)
    public void a_row_that_waits_for_a_log_goes_on_at_its_next_turn() throws Exception
    {
        final InMemoryOrma orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
        MainActivity.group_message_list_fragment = null;
        MainActivity.message_list_fragment = null;
        HelperGroup.add_single_group_message_from_messge_id(groupRow(orma), true);
        HelperMessage.add_single_message_from_messge_id(personRow(orma), true);
        // Each row is read and waits for a log, 40 turns under Robolectric's clock, which stands still.
        waitFor(() -> (orma.groupMessageReads.size() >= 1) && (orma.messageReads.size() >= 1), WAIT_MS);
        final long start = System.nanoTime();
        new RowAddsBetweenTests().onSetupApplicationState();
        final long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue(took + " ms", took < AT_ONCE_MS);
    }

    /** What the plugin fails with, as before a test; the database, the logs and the time are back as they were. */
    private String failure()
    {
        final GroupMessageListFragment groupLog = MainActivity.group_message_list_fragment;
        final MessageListFragment chatLog = MainActivity.message_list_fragment;
        final long added = MainActivity.update_all_messages_global_timestamp;
        AssertionError failed = null;
        try
        {
            new RowAddsBetweenTests().onSetupApplicationState();
        }
        catch (AssertionError e)
        {
            failed = e;
        }
        assertSame(held, TrifaToxService.orma);
        assertSame(groupLog, MainActivity.group_message_list_fragment);
        assertSame(chatLog, MainActivity.message_list_fragment);
        assertEquals(added, MainActivity.update_all_messages_global_timestamp);
        assertNotNull("the test fails", failed);
        return failed.getMessage();
    }

    /** A text of a member of the group, stored; its row's id. */
    private static long groupRow(final InMemoryOrma orma)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = MEMBER;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T;
        m.rcvd_timestamp = T + 1;
        m.text = "Line";
        return orma.insertIntoGroupMessage(m);
    }

    /** A text of the person, stored; its row's id. */
    private static long personRow(final InMemoryOrma orma)
    {
        final Message m = new Message();
        m.direction = 0;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T;
        m.rcvd_timestamp = T + 1;
        m.text = "Line";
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
