package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a group's open): the first open of a group of 2000
 * lines stood 2 s on the main thread on an emulator, in GroupMessageListFragment.onCreateView, which read what was
 * unread, cleared the "new" flags and read the whole log there; its onResume read the unread and cleared the flags on
 * the main thread again, then read the log a second time. The database's one connection made each of them wait for any
 * long write. They are read once now, on the load's worker (read_log): the open through FirstRead, which the main
 * thread waits for a moment at most, and its log is shown once (OpenLog); a later resume through
 * update_all_messages_async.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupOpenOffMainTest
{
    private static final String GROUP = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b20002";
    private static final String PEER = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final long T = 1_795_870_000_000L;

    /** The profile's tables in memory, each ask of GroupMessage and g_opts kept with the thread that made it. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();
        final List<String> asks = new CopyOnWriteArrayList<>();

        private void asked(final String what)
        {
            askedOn.add(Thread.currentThread());
            asks.add(what);
        }

        @Override
        public GroupMessage selectFromGroupMessage()
        {
            asked("select GroupMessage");
            return super.selectFromGroupMessage();
        }

        @Override
        public GroupMessage updateGroupMessage()
        {
            asked("update GroupMessage");
            return super.updateGroupMessage();
        }

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            asked("select TRIFADatabaseGlobalsNew");
            return super.selectFromTRIFADatabaseGlobalsNew();
        }

        /** The asks made on {@code thread}. */
        List<String> on(final Thread thread)
        {
            final List<String> found = new ArrayList<>();
            for (int i = 0; i < asks.size(); i++)
            {
                if (askedOn.get(i) == thread)
                {
                    found.add(asks.get(i));
                }
            }
            return found;
        }
    }

    private OrmaDatabase before;
    private AskedOrma orma;
    private GroupMessageListFragment shownBefore;
    private boolean onScreenBefore;
    private boolean filesBefore;
    private String searchBefore;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        orma = new AskedOrma();
        TrifaToxService.orma = orma;
        shownBefore = MainActivity.group_message_list_fragment;
        onScreenBefore = TRIFAGlobals.global_showing_anygroupview;
        filesBefore = GroupMessageListFragment.group_show_only_files;
        searchBefore = GroupMessageListFragment.group_search_messages_text;
        GroupMessageListFragment.group_show_only_files = false;
        GroupMessageListFragment.group_search_messages_text = null;
    }

    @After
    public void close() throws Exception
    {
        // A load a test began ends before the profile goes back.
        settle();
        TrifaToxService.orma = before;
        MainActivity.group_message_list_fragment = shownBefore;
        TRIFAGlobals.global_showing_anygroupview = onScreenBefore;
        GroupMessageListFragment.group_show_only_files = filesBefore;
        GroupMessageListFragment.group_search_messages_text = searchBefore;
    }

    @Test(timeout = 30_000L)
    public void the_open_reads_what_is_unread_then_clears_it_then_reads_the_log_on_the_worker_only()
    {
        final long[] ids = {line(1, false), line(2, true), line(3, true)};
        line(4, false);

        final Thread main = Looper.getMainLooper().getThread();
        assertSame(main, Thread.currentThread());
        final FirstRead<GroupMessageListFragment.LogRead> first = group().read_open_log();
        assertTrue(first.awaitInTime(20_000L, Runnable::run, late -> fail("came later: " + late)));
        final GroupMessageListFragment.LogRead read = first.value();
        assertNotNull("the log was read", read);

        // What was unread was read before the reset cleared it: the mark has the two unread lines.
        assertEquals(new HashSet<>(Arrays.asList(ids[1], ids[2])), read.unread);
        assertEquals(4, read.log.size());
        assertFalse(read.drawn);
        for (final GroupMessage m : orma.groupMessages.all())
        {
            assertFalse("line " + m.id + " is still new", m.is_new);
        }
        assertTrue(orma.asks.toString(), orma.asks.contains("update GroupMessage"));
        assertTrue(orma.asks.toString(), orma.asks.indexOf("select GroupMessage") < orma.asks.indexOf(
                "update GroupMessage"));
        // Every ask on the worker, none on the main thread.
        for (final Thread asked : orma.askedOn)
        {
            assertNotSame(asked.getName(), main, asked);
        }
    }

    @Test(timeout = 30_000L)
    public void a_resume_asks_the_database_nothing_on_the_main_thread_and_loads_the_log_off_it() throws Exception
    {
        line(1, true);
        line(2, false);
        final GroupMessageListFragment group = group();

        group.onResume();
        assertEquals("asked on the main thread", new ArrayList<String>(),
                     orma.on(Looper.getMainLooper().getThread()));

        // The resume's load reads what is unread, clears the "new" flags and reads the log, on the load's worker.
        settle();
        assertTrue(orma.asks.toString(), orma.asks.contains("update GroupMessage"));
        assertTrue(orma.asks.toString(), orma.asks.indexOf("select GroupMessage") < orma.asks.indexOf(
                "update GroupMessage"));
        for (final GroupMessage m : orma.groupMessages.all())
        {
            assertFalse("line " + m.id + " is still new", m.is_new);
        }
    }

    @Test(timeout = 30_000L)
    public void the_first_resume_reads_the_log_no_more_while_the_open_reads_it() throws Exception
    {
        line(1, true);
        final GroupMessageListFragment group = group();
        final List<GroupMessageListFragment.LogRead> shown = new ArrayList<>();
        group.open_log = new GroupMessageListFragment.OpenLog(Runnable::run, shown::add);

        group.onResume();
        settle();
        assertEquals("the log was read again", new ArrayList<String>(), orma.asks);
        assertTrue(group.open_log.pending());

        // The open's read comes: shown once, then the resumes load the log again.
        final GroupMessageListFragment.LogRead read = new GroupMessageListFragment.LogRead(null, new ArrayList<>(),
                                                                                           false);
        group.open_log.read(read);
        assertEquals(1, shown.size());
        assertSame(read, shown.get(0));
        assertFalse(group.open_log.pending());
        group.onResume();
        settle();
        assertTrue(orma.asks.toString(), orma.asks.contains("select GroupMessage"));
    }

    @Test
    public void a_log_read_before_the_resume_is_shown_after_it_once()
    {
        final List<Runnable> later = new ArrayList<>();
        final List<GroupMessageListFragment.LogRead> shown = new ArrayList<>();
        final GroupMessageListFragment.OpenLog open = new GroupMessageListFragment.OpenLog(later::add, shown::add);
        final GroupMessageListFragment.LogRead read = new GroupMessageListFragment.LogRead(null, new ArrayList<>(),
                                                                                           true);

        open.read(read);
        assertTrue(shown.isEmpty());
        assertTrue(open.pending());

        // In front: shown after the resume, not in it.
        open.resumed();
        assertTrue(shown.isEmpty());
        assertFalse(open.pending());
        assertEquals(1, later.size());
        later.get(0).run();
        assertEquals(1, shown.size());
        assertSame(read, shown.get(0));

        open.resumed();
        open.read(read);
        assertEquals(1, later.size());
        assertEquals(1, shown.size());
    }

    @Test
    public void a_log_read_after_the_resume_is_shown_as_it_comes_once()
    {
        final List<Runnable> later = new ArrayList<>();
        final List<GroupMessageListFragment.LogRead> shown = new ArrayList<>();
        final GroupMessageListFragment.OpenLog open = new GroupMessageListFragment.OpenLog(later::add, shown::add);
        final GroupMessageListFragment.LogRead read = new GroupMessageListFragment.LogRead(null, new ArrayList<>(),
                                                                                           false);

        open.resumed();
        assertTrue(shown.isEmpty());
        assertTrue(open.pending());

        // Its answer is already on the main thread, in the order the worker read it: shown there.
        open.read(read);
        assertTrue(later.isEmpty());
        assertEquals(1, shown.size());
        assertSame(read, shown.get(0));
        assertFalse(open.pending());

        open.read(read);
        open.resumed();
        assertEquals(1, shown.size());
        assertTrue(later.isEmpty());
    }

    @Test
    public void a_read_that_gave_nothing_is_shown_as_nothing_once()
    {
        final List<GroupMessageListFragment.LogRead> shown = new ArrayList<>();
        final int[] heard = {0};
        final GroupMessageListFragment.OpenLog open = new GroupMessageListFragment.OpenLog(Runnable::run, read -> {
            heard[0]++;
            shown.add(read);
        });

        open.resumed();
        open.read(null);
        assertEquals(1, heard[0]);
        assertNull(shown.get(0));
        open.read(null);
        assertEquals(1, heard[0]);
    }

    @Test
    public void nothing_is_shown_after_the_screen_let_it_go()
    {
        final List<Runnable> later = new ArrayList<>();
        final List<GroupMessageListFragment.LogRead> shown = new ArrayList<>();
        final GroupMessageListFragment.OpenLog open = new GroupMessageListFragment.OpenLog(later::add, shown::add);

        open.resumed();
        open.drop();
        assertFalse(open.pending());
        open.read(new GroupMessageListFragment.LogRead(null, new ArrayList<>(), false));
        assertTrue(shown.isEmpty());
        assertTrue(later.isEmpty());

        final GroupMessageListFragment.OpenLog gone = new GroupMessageListFragment.OpenLog(later::add, shown::add);
        gone.read(new GroupMessageListFragment.LogRead(null, new ArrayList<>(), true));
        gone.drop();
        gone.resumed();
        assertTrue(shown.isEmpty());
        assertTrue(later.isEmpty());
    }

    private static GroupMessageListFragment group()
    {
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.current_group_id = GROUP;
        return group;
    }

    /** A line of a member of the group; {@code fresh}: one that came while the group was not in front. */
    private long line(final long id, final boolean fresh)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.direction = 0;
        m.is_new = fresh;
        m.tox_group_peer_pubkey = PEER;
        m.group_identifier = GROUP;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T + id * 60_000L;
        m.rcvd_timestamp = m.sent_timestamp + 600;
        m.text = "Line " + id;
        m.msg_id_hash = String.format("%064x", id);
        orma.insertIntoGroupMessage(m);
        return id;
    }

    /** The loads begun so far have ended. */
    private static void settle() throws Exception
    {
        GroupMessageListFragment.group_message_load_executor.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
    }
}
