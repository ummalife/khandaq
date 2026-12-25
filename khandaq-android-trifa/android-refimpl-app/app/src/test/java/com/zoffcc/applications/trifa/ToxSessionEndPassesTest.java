package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static com.zoffcc.applications.trifa.ToxThreadTasksTest.count;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 48, docs/NETWORK.md rule 20): once a tox session has ended, ToxThreadTasks drops a pass rather than run
 * it in the session after. Two passes would leave something behind with that drop: the end of the check of a whole
 * group file, and the file would stay checked for good, never checked again; and the release of a text held back as
 * the notice of a large file, and the text would be lost. The first ends its own check when it is dropped, only if
 * that is still the check of the file; the second is released by the tox thread itself, once, before its session ends.
 */
public class ToxSessionEndPassesTest
{
    private static final long WAIT_S = 10;

    /** A tox thread with its queue: open, drained until told to stop, then {@code atEnd}, then closed. */
    private static final class Session
    {
        final Thread thread;
        private final CountDownLatch opened = new CountDownLatch(1);
        private volatile boolean stop;

        Session(final ToxThreadTasks tasks, final Runnable atEnd) throws InterruptedException
        {
            thread = new Thread(() -> {
                tasks.open();
                opened.countDown();
                while (!stop)
                {
                    tasks.drain();
                    try
                    {
                        Thread.sleep(1L);
                    }
                    catch (InterruptedException e)
                    {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                atEnd.run();
                tasks.close();
            }, "tox_iterate()");
            thread.start();
            assertTrue(opened.await(WAIT_S, TimeUnit.SECONDS));
        }

        void end() throws InterruptedException
        {
            stop = true;
            thread.join(TimeUnit.SECONDS.toMillis(WAIT_S));
            assertFalse(thread.isAlive());
        }
    }

    private static ToxThreadTasks tasks(final List<String> failures, final List<String> dropped)
    {
        return new ToxThreadTasks(() -> false, r -> fail("no work from the UI thread here"), () -> {
        }, (what, t) -> failures.add(what + ":" + t), dropped::add);
    }

    private static void awaitCount(final AtomicInteger count, final int expected) throws InterruptedException
    {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_S);
        while (count.get() < expected && System.nanoTime() < deadline)
        {
            Thread.sleep(1L);
        }
        assertEquals(expected, count.get());
    }

    // ---------------------------------------------------------------------------------------------
    // the check of a whole group file
    // ---------------------------------------------------------------------------------------------

    @Test
    public void a_check_of_a_whole_file_ends_only_itself_never_one_begun_after_it()
    {
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        final long first = NgcGroupFileTransfer.beginCheck(asm);
        assertTrue(first > 0L);
        assertEquals("one check of a file at a time", 0L, NgcGroupFileTransfer.beginCheck(asm));
        assertTrue(NgcGroupFileTransfer.endCheck(asm, first));
        final long second = NgcGroupFileTransfer.beginCheck(asm);
        assertTrue("each check its own number", second > first);
        assertFalse("a late end of the first leaves the second under way", NgcGroupFileTransfer.endCheck(asm, first));
        assertEquals(second, asm.checking.get());
        assertEquals(0L, NgcGroupFileTransfer.beginCheck(asm));
        assertTrue(NgcGroupFileTransfer.endCheck(asm, second));
        assertFalse(NgcGroupFileTransfer.endCheck(asm, second));
        assertTrue(NgcGroupFileTransfer.beginCheck(asm) > second);
    }

    @Test
    public void the_end_of_a_check_dropped_with_its_session_still_ends_it_once_and_says_so() throws Exception
    {
        final List<String> failures = Collections.synchronizedList(new ArrayList<>());
        final List<String> dropped = Collections.synchronizedList(new ArrayList<>());
        final ToxThreadTasks tasks = tasks(failures, dropped);
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        final AtomicInteger then = new AtomicInteger();
        final AtomicInteger said = new AtomicInteger();
        final AtomicLong checkingAtThen = new AtomicLong(-1L);
        final List<Thread> thenOn = Collections.synchronizedList(new ArrayList<>());

        // In its session: on the tox thread, the check is over, then the pass goes on.
        final Session session = new Session(tasks, () -> {
        });
        final long check = NgcGroupFileTransfer.beginCheck(asm);
        NgcGroupFileTransfer.endCheckOnToxThread(tasks, asm, check, said::incrementAndGet, () -> {
            checkingAtThen.set(asm.checking.get());
            thenOn.add(Thread.currentThread());
            then.incrementAndGet();
        });
        awaitCount(then, 1);
        session.end();
        assertEquals(Collections.singletonList(session.thread), thenOn);
        assertEquals("over before the pass goes on", 0L, checkingAtThen.get());
        assertEquals(0, said.get());

        // Its session has ended: the pass is dropped, and its check is over all the same, once, with its line.
        final long late = NgcGroupFileTransfer.beginCheck(asm);
        assertTrue(late > check);
        NgcGroupFileTransfer.endCheckOnToxThread(tasks, asm, late, said::incrementAndGet, then::incrementAndGet);
        assertEquals(1, then.get());
        assertEquals(1, said.get());
        assertEquals(0L, asm.checking.get());

        // A drop that comes when its check is no longer the one under way leaves that one, and says nothing.
        final long other = NgcGroupFileTransfer.beginCheck(asm);
        assertTrue(other > late);
        NgcGroupFileTransfer.endCheckOnToxThread(tasks, asm, late, said::incrementAndGet, then::incrementAndGet);
        assertEquals(other, asm.checking.get());
        assertEquals(1, then.get());
        assertEquals(1, said.get());
        assertTrue(failures.isEmpty());
        assertTrue("its own drop, not the default one", dropped.isEmpty());
    }

    @Test
    public void the_check_of_a_whole_file_ends_through_its_number_alone() throws IOException
    {
        final String ngc = bare(AntispamOnRequestTest.code(source("NgcGroupFileTransfer.java")));
        final String check = body(ngc, "privatestaticvoidcheckWholeThenComplete(");
        assertTrue(check.startsWith("{finallongcheck=beginCheck(asm);if(check==0L){return;}"));
        assertEquals(1, count(check, "endCheckOnToxThread(TrifaToxService.tox_thread_tasks,asm,check,dropped,()->{"));
        assertTrue(check.contains("catch(RuntimeExceptione){endCheck(asm,check);"));
        assertEquals(1, count(check, "endCheck(asm,check);"));
        // The number of the check is read and written there alone, and the pass is asked for there alone.
        assertEquals(2, count(ngc, "asm.checking."));
        assertEquals(1, count(ngc, "beginCheck(asm)"));
        assertEquals(1, count(ngc, "\"ngc_file_check\""));
        final String onTox = body(ngc, "staticvoidendCheckOnToxThread(");
        assertEquals("{tasks.run(\"ngc_file_check\",()->{endCheck(asm,check);then.run();},()->{if(endCheck(asm,check))"
                     + "{dropped.run();}});}", onTox);
    }

    // ---------------------------------------------------------------------------------------------
    // a text held back as the notice of a large file
    // ---------------------------------------------------------------------------------------------

    @Test
    public void a_text_held_when_its_session_ends_is_shown_once_and_its_timer_then_does_nothing() throws Exception
    {
        final List<String> failures = Collections.synchronizedList(new ArrayList<>());
        final List<String> dropped = Collections.synchronizedList(new ArrayList<>());
        final ToxThreadTasks tasks = tasks(failures, dropped);
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final LargeFileNotices.Holds holds = new LargeFileNotices.Holds(log::add);
        final AtomicInteger releasedAtEnd = new AtomicInteger(-1);
        final List<Thread> shownOn = Collections.synchronizedList(new ArrayList<>());
        final Session session = new Session(tasks, () -> releasedAtEnd.set(holds.releaseAll()));

        // It came on the tox thread and is held; its timer asks for its release 10 s later. The session ends first.
        final LargeFileNotices.Holds.Hold hold = holds.hold("gn=1", () -> shownOn.add(Thread.currentThread()));
        assertEquals(1, holds.held());
        session.end();
        assertEquals(0, holds.held());
        assertEquals(1, releasedAtEnd.get());
        assertEquals("shown once, by the tox thread before its close", Collections.singletonList(session.thread),
                     new ArrayList<>(shownOn));

        // Its timer: the pass is dropped, the text was shown, nothing more; nor a line of a text lost.
        tasks.run("ngc_notice_release", hold::release, hold::lost);
        hold.release();
        hold.lost();
        assertEquals(1, shownOn.size());
        assertTrue(log.isEmpty());
        assertEquals(0, holds.releaseAll());
        assertTrue(failures.isEmpty());
        assertTrue(dropped.isEmpty());
    }

    @Test
    public void a_text_whose_timer_came_in_its_session_is_shown_once_and_the_end_finds_nothing() throws Exception
    {
        final List<String> failures = Collections.synchronizedList(new ArrayList<>());
        final ToxThreadTasks tasks = tasks(failures, new ArrayList<>());
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final LargeFileNotices.Holds holds = new LargeFileNotices.Holds(log::add);
        final AtomicInteger releasedAtEnd = new AtomicInteger(-1);
        final AtomicInteger shown = new AtomicInteger();
        final Session session = new Session(tasks, () -> releasedAtEnd.set(holds.releaseAll()));

        final LargeFileNotices.Holds.Hold hold = holds.hold("gn=2", shown::incrementAndGet);
        tasks.run("ngc_notice_release", hold::release, hold::lost);
        awaitCount(shown, 1);
        assertEquals("released: no longer held", 0, holds.held());
        session.end();
        assertEquals(0, releasedAtEnd.get());
        assertEquals(1, shown.get());
        assertTrue(log.isEmpty());
        assertTrue(failures.isEmpty());
    }

    @Test
    public void a_text_whose_session_ended_without_its_release_is_lost_with_a_line() throws Exception
    {
        final ToxThreadTasks tasks = tasks(Collections.synchronizedList(new ArrayList<>()), new ArrayList<>());
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final LargeFileNotices.Holds holds = new LargeFileNotices.Holds(log::add);
        final AtomicInteger shown = new AtomicInteger();
        // A session that ends without the release (a Throwable out of the loop of its tox thread).
        final Session session = new Session(tasks, () -> {
        });
        final LargeFileNotices.Holds.Hold hold = holds.hold("gn=3", shown::incrementAndGet);
        session.end();

        tasks.run("ngc_notice_release", hold::release, hold::lost);
        assertEquals(0, shown.get());
        assertEquals("lost: no longer held", 0, holds.held());
        assertEquals(Collections.singletonList("gn=3: held text lost, its tox session ended before its release"), log);
        hold.lost();
        hold.release();
        assertEquals(0, holds.releaseAll());
        assertEquals(0, shown.get());
        assertEquals(1, log.size());
    }

    @Test
    public void a_release_that_throws_at_the_end_is_told_and_the_others_are_still_shown()
    {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final LargeFileNotices.Holds holds = new LargeFileNotices.Holds(log::add);
        final AtomicInteger shown = new AtomicInteger();
        holds.hold("gn=4", () -> {
            throw new IllegalStateException("boom");
        });
        holds.hold("gn=5", shown::incrementAndGet);
        holds.hold("gn=6", shown::incrementAndGet);
        assertEquals(3, holds.held());
        assertEquals(3, holds.releaseAll());
        assertEquals(0, holds.held());
        assertEquals(2, shown.get());
        assertEquals(Collections.singletonList(
                "gn=4: release at the end of the session threw java.lang.IllegalStateException: boom"), log);
        assertEquals(0, holds.releaseAll());
    }

    @Test
    public void each_held_text_goes_through_its_hold_and_the_tox_thread_releases_them_before_its_close()
            throws IOException
    {
        final String helper = bare(AntispamOnRequestTest.code(source("HelperGroup.java")));
        final String hold = body(helper, "privatestaticvoidhold_large_file_notice(");
        assertTrue(hold.startsWith("{finalLargeFileNotices.Holds.Holdhold=held_large_file_notices.hold(\"gn=\"+"
                                   + "group_number,()->{"));
        assertEquals(1, count(hold, "finalRunnablerelease=()->TrifaToxService.tox_thread_tasks.run("
                                    + "\"ngc_notice_release\",hold::release,hold::lost);"));
        assertEquals(1, count(helper, "\"ngc_notice_release\""));
        assertEquals(1, count(helper, "held_large_file_notices.hold("));
        assertTrue(body(helper, "staticvoidrelease_held_large_file_notices()").startsWith(
                "{finalintreleased=held_large_file_notices.releaseAll();"));
        // Where the tox thread does it: ToxThreadTasksTest.the_service_hands_every_pass_to_the_tox_thread.
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        assertEquals(1, count(service, "HelperGroup.release_held_large_file_notices();tox_thread_tasks.close();"));
    }
}
