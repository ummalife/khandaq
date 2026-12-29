package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.robolectric.annotation.internal.DoNotInstrument;
import org.robolectric.pluginapi.TestEnvironmentLifecyclePlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * KHANDAQ (28.12.2026): before each test, what the tests before left on the threads that hand stored rows to the log
 * on the screen ends: HelperGroup.GROUP_ROW_ADDS for a group's rows, HelperMessage.ROW_ADDS for a person's. A row left
 * there reads the database of the test that runs then, waits there for a log, 8 s a row under Robolectric's clock,
 * which stands still, and goes to that test's log if it opens one (GroupRowAddsBetweenTestsTest,
 * ChatRowAddsBetweenTestsTest). Robolectric calls this before each test, in the test's sandbox
 * (META-INF/services/org.robolectric.pluginapi.TestEnvironmentLifecyclePlugin). Where a thread has not started in the
 * sandbox, nothing is done for it. Else the profile's database is one that holds no row and the logs are ones that
 * take none, so that a row waiting for a log goes on at its next turn of 200 ms, and a row no test stores is asked
 * for last on the thread; once it is asked for, the database, the logs and the time of the last row added are back.
 * If it is not asked for within 10 s, they are back too and the test fails with the name of the thread's field; the
 * next test asks again (RowAddsBetweenTestsTest).
 *
 * <p>Not instrumented: testOldAndroid instruments the app's packages (OnOldAndroid), and Robolectric makes its
 * plugins before its class handler is set, so an instrumented constructor of this one could not link and every test
 * of that task failed before it began.
 */
@DoNotInstrument
public final class RowAddsBetweenTests implements TestEnvironmentLifecyclePlugin
{
    /** The id of a row no test stores, asked for last on each thread. */
    static final long MARKER = 9_876_543_210L;
    /** How long what the tests before left on a thread may take to end. */
    static final long WAIT_MS = 10_000L;

    @Override
    public void onSetupApplicationState()
    {
        if (started("kq-group-row-adds"))
        {
            drain("HelperGroup.GROUP_ROW_ADDS",
                  () -> HelperGroup.add_single_group_message_from_messge_id(MARKER, true));
        }
        if (started("kq-row-adds"))
        {
            drain("HelperMessage.ROW_ADDS", () -> HelperMessage.add_single_message_from_messge_id(MARKER, true));
        }
    }

    /** Whether the thread {@code name} runs in this sandbox: it starts with the first row handed to it. */
    private static boolean started(final String name)
    {
        final ClassLoader sandbox = RowAddsBetweenTests.class.getClassLoader();
        ThreadGroup root = Thread.currentThread().getThreadGroup();
        while (root.getParent() != null)
        {
            root = root.getParent();
        }
        final Thread[] threads = new Thread[root.activeCount() + 16];
        final int count = root.enumerate(threads, true);
        for (int i = 0; i < count; i++)
        {
            if (name.equals(threads[i].getName()) && (threads[i].getContextClassLoader() == sandbox))
            {
                return true;
            }
        }
        return false;
    }

    /** The rows left on the thread of {@code field} end: {@code askMarker} asks for the marker on it, last. */
    private static void drain(final String field, final Runnable askMarker)
    {
        final OrmaDatabase ormaBefore = TrifaToxService.orma;
        final GroupMessageListFragment groupLogBefore = MainActivity.group_message_list_fragment;
        final MessageListFragment chatLogBefore = MainActivity.message_list_fragment;
        final long addedBefore = MainActivity.update_all_messages_global_timestamp;
        final Empty empty = new Empty();
        boolean asked = false;
        try
        {
            TrifaToxService.orma = empty;
            MainActivity.group_message_list_fragment = new NoGroupLog();
            MainActivity.message_list_fragment = new NoChatLog();
            askMarker.run();
            asked = empty.marker.await(WAIT_MS, TimeUnit.MILLISECONDS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
        finally
        {
            MainActivity.update_all_messages_global_timestamp = addedBefore;
            MainActivity.message_list_fragment = chatLogBefore;
            MainActivity.group_message_list_fragment = groupLogBefore;
            TrifaToxService.orma = ormaBefore;
        }
        if (!asked)
        {
            throw new AssertionError(
                    field + ": what the tests before left there did not end within " + (WAIT_MS / 1000L) + " s");
        }
    }

    /** A database that holds no row; it tells when the marker is asked for. */
    private static final class Empty extends InMemoryOrma
    {
        final CountDownLatch marker = new CountDownLatch(1);

        @Override
        public GroupMessage selectFromGroupMessage()
        {
            return new GroupMessage()
            {
                @Override
                public GroupMessage idEq(final long id)
                {
                    asked(id);
                    return this;
                }

                @Override
                public List<GroupMessage> toList()
                {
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
                public Message idEq(final long id)
                {
                    asked(id);
                    return this;
                }

                @Override
                public List<Message> toList()
                {
                    return new ArrayList<>();
                }
            };
        }

        private void asked(final long id)
        {
            if (id == MARKER)
            {
                marker.countDown();
            }
        }
    }

    /** A group's log that takes no row: it shows no group. */
    private static final class NoGroupLog extends GroupMessageListFragment
    {
        NoGroupLog()
        {
            current_group_id = "";
        }

        @Override
        void add_message(final GroupMessage m)
        {
            // Taken by none.
        }
    }

    /** A chat's list that takes no row. */
    private static final class NoChatLog extends MessageListFragment
    {
        @Override
        void add_message(final Message m, final boolean is_real_new_message, final boolean stay_at_top)
        {
            // Taken by none.
        }
    }
}
