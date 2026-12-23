package com.zoffcc.applications.trifa;

import android.app.Application;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowActivity;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): the saves of the Tox profile as the tox thread, a stop and a start make them, through
 * HelperGeneric: what toxcore says of a group again at each connection asks for a save within 3 s
 * (update_savedata_file_wrapper_soon), our own action off the tox thread asks for one at its next pass
 * (update_savedata_file_wrapper_async), and the tox thread's loop writes it between two tox_iterate calls
 * (update_savedata_file_wrapper_if_due), or before it stops iterating (update_savedata_file_wrapper_if_waiting). The
 * native save is a stand-in ({@link Core}) that counts each save with the thread it ran on; the test's own thread is
 * the tox thread, and the window runs on a clock of the test's own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class,
        instrumentedPackages = "com.zoffcc.applications.trifa.MainActivity", shadows = ToxProfileSavesTest.Core.class)
public class ToxProfileSavesTest
{
    private static final long START = 5_000_000L;

    private long now = START;
    private ToxSaveWindow windowBefore;
    private boolean startedBefore;
    private boolean blockedBefore;
    private String keyBefore;
    private Thread toxThread;

    @Before
    public void setUp()
    {
        windowBefore = HelperGeneric.tox_save_window;
        startedBefore = TrifaToxService.is_tox_started;
        blockedBefore = MainActivity.identity_load_blocked;
        keyBefore = MainActivity.PREF__DB_secrect_key;
        HelperGeneric.tox_save_window = new ToxSaveWindow(() -> now);
        TrifaToxService.is_tox_started = true;
        MainActivity.identity_load_blocked = false;
        MainActivity.PREF__DB_secrect_key = "the database key";
        toxThread = Thread.currentThread();
        Core.reset();
    }

    @After
    public void tearDown()
    {
        HelperGeneric.tox_save_window = windowBefore;
        TrifaToxService.is_tox_started = startedBefore;
        MainActivity.identity_load_blocked = blockedBefore;
        MainActivity.PREF__DB_secrect_key = keyBefore;
        Core.reset();
    }

    @Test
    public void three_hundred_asks_in_a_window_save_the_profile_once_three_seconds_after_the_first()
    {
        // A group of 300 members online connects: each member's join asks, one every 10 ms, the loop passing between.
        for (int i = 0; i < 300; i++)
        {
            now = START + 10L * i;
            HelperGeneric.update_savedata_file_wrapper_soon();
            pass();
            assertEquals("nothing written within the window", 0, Core.saves.size());
        }
        now = START + 2999L;
        pass();
        assertEquals(0, Core.saves.size());
        now = START + 3000L;
        pass();
        assertEquals(1, Core.saves.size());
        for (now = START + 3000L; now <= START + 60_000L; now += 50L)
        {
            pass();
        }
        assertEquals("once", 1, Core.saves.size());
        assertSame("on the tox thread", toxThread, Core.saves.get(0));
    }

    @Test
    public void a_save_at_once_in_the_window_takes_what_waits()
    {
        HelperGeneric.update_savedata_file_wrapper_soon();
        now = START + 1000L;
        // Our own action, or the self join: written at once.
        HelperGeneric.update_savedata_file_wrapper();
        assertEquals(1, Core.saves.size());
        for (now = START + 1000L; now <= START + 60_000L; now += 50L)
        {
            pass();
        }
        assertEquals("no second save of what the first held", 1, Core.saves.size());
    }

    @Test
    public void an_ask_while_the_profile_is_written_opens_a_window_of_its_own()
    {
        HelperGeneric.update_savedata_file_wrapper_soon();
        // Asked as the save is written (a save at once of another thread waits for it): it may not be in it.
        Core.during = HelperGeneric::update_savedata_file_wrapper_soon;
        now = START + 3000L;
        pass();
        assertEquals(1, Core.saves.size());
        now = START + 5999L;
        pass();
        assertEquals(1, Core.saves.size());
        now = START + 6000L;
        pass();
        assertEquals("its own save, three seconds after it was asked for", 2, Core.saves.size());
        now = START + 60_000L;
        pass();
        assertEquals(2, Core.saves.size());
    }

    @Test
    public void what_waits_as_the_tox_thread_stops_is_written_once()
    {
        HelperGeneric.update_savedata_file_wrapper_soon();
        now = START + 1000L;
        // stop_tox_fg saves at once, on a thread of its own, then the tox thread leaves its loop.
        final Thread stop = run(HelperGeneric::update_savedata_file_wrapper);
        assertEquals(1, Core.saves.size());
        assertSame(stop, Core.saves.get(0));
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        assertEquals("the stop's save held what waited", 1, Core.saves.size());

        // Asked for in the last tox_iterate of the loop, after the stop's save: written once, at the loop's end.
        Core.reset();
        HelperGeneric.update_savedata_file_wrapper_soon();
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        assertEquals(1, Core.saves.size());
        assertSame(toxThread, Core.saves.get(0));
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        now = START + 60_000L;
        pass();
        assertEquals("once", 1, Core.saves.size());
    }

    @Test
    public void what_waits_before_the_long_sleep_to_save_the_battery_is_written_once()
    {
        HelperGeneric.update_savedata_file_wrapper_soon();
        now = START + 500L;
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        assertEquals("written before the sleep, not minutes later", 1, Core.saves.size());
        assertSame(toxThread, Core.saves.get(0));
        // The sleep, then the loop again.
        now = START + 15L * 60_000L;
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        pass();
        now += 3000L;
        pass();
        assertEquals("no second save after it", 1, Core.saves.size());
    }

    @Test
    public void a_save_asked_for_with_no_tox_thread_is_held_by_the_save_of_the_next_start()
    {
        TrifaToxService.is_tox_started = false;
        HelperGeneric.update_savedata_file_wrapper_soon();
        now = START + 60_000L;
        assertEquals("nothing written while no tox thread runs", 0, Core.saves.size());

        // The next start: its own save on the tox thread, before its first tox_iterate (TrifaToxService), then the loop.
        TrifaToxService.is_tox_started = true;
        HelperGeneric.update_savedata_file_wrapper();
        pass();
        now += 3000L;
        pass();
        assertEquals("the start's save held it", 1, Core.saves.size());
        assertSame(toxThread, Core.saves.get(0));
    }

    @Test
    public void a_save_that_throws_leaves_the_tox_thread_going()
    {
        HelperGeneric.update_savedata_file_wrapper_soon();
        Core.during = () -> {
            throw new IllegalStateException("no space left on the device");
        };
        now = START + 3000L;
        pass();
        HelperGeneric.update_savedata_file_wrapper_soon();
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        assertEquals("the next save is written", 2, Core.saves.size());
    }

    @Test
    public void our_own_action_off_the_tox_thread_is_written_by_the_tox_thread_at_its_next_pass()
    {
        // A role, a kick, a group or a conference deleted, a friend added: asked for on a screen or another thread.
        run(HelperGeneric::update_savedata_file_wrapper_async);
        assertEquals("nothing written beside the tox thread's tox_iterate", 0, Core.saves.size());
        pass();
        assertEquals("at the next pass, not 3 s later", 1, Core.saves.size());
        assertSame("on the tox thread", toxThread, Core.saves.get(0));
        for (now = START; now <= START + 60_000L; now += 50L)
        {
            pass();
        }
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        assertEquals("once", 1, Core.saves.size());
    }

    @Test
    public void ten_actions_of_our_own_before_a_pass_save_the_profile_once_with_what_waits()
    {
        HelperGeneric.update_savedata_file_wrapper_soon();
        now = START + 1000L;
        for (int i = 0; i < 10; i++)
        {
            run(HelperGeneric::update_savedata_file_wrapper_async);
        }
        assertEquals(0, Core.saves.size());
        pass();
        assertEquals(1, Core.saves.size());
        now = START + 3000L;
        pass();
        now = START + 60_000L;
        pass();
        assertEquals("what waited its window went with it", 1, Core.saves.size());
        assertSame(toxThread, Core.saves.get(0));
    }

    @Test
    public void our_own_action_with_no_tox_thread_is_held_by_the_save_of_the_next_start()
    {
        // Before a start, or once stop_tox_fg saw the tox thread end: nothing iterates and nothing writes.
        TrifaToxService.is_tox_started = false;
        run(HelperGeneric::update_savedata_file_wrapper_async);
        now = START + 60_000L;
        assertEquals("no native save beside the tox thread, none while it does not run", 0, Core.saves.size());

        // The next start: its own save on the tox thread before its first tox_iterate (TrifaToxService), then the loop.
        TrifaToxService.is_tox_started = true;
        HelperGeneric.update_savedata_file_wrapper();
        pass();
        now += 3000L;
        pass();
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        assertEquals("the start's save held it", 1, Core.saves.size());
        assertSame(toxThread, Core.saves.get(0));
    }

    @Test
    public void our_own_action_on_the_tox_thread_is_written_at_its_pass_and_interrupts_nothing() throws Exception
    {
        // A join or an invitation in a callback of toxcore, on the tox thread itself, which slept once to save the
        // battery: a wakeup would interrupt it, and a save at once later in its pass would give up at the semaphore.
        final Thread toxBefore = TrifaToxService.ToxServiceThread;
        final Thread sleeperBefore = TrifaToxService.trifa_service_thread;
        final boolean wakeupBefore = TrifaToxService.need_wakeup_now;
        final long activityBefore = TRIFAGlobals.global_last_activity_for_battery_savings_ts;
        TrifaToxService.ToxServiceThread = toxThread;
        TrifaToxService.trifa_service_thread = toxThread;
        try
        {
            lastWakeup(0L);
            HelperGeneric.update_savedata_file_wrapper_async();
            assertFalse("the tox thread does not interrupt itself", Thread.interrupted());
            assertEquals(0, Core.saves.size());
            pass();
            assertEquals("written at its pass", 1, Core.saves.size());
            assertSame(toxThread, Core.saves.get(0));
        }
        finally
        {
            Thread.interrupted();
            TrifaToxService.ToxServiceThread = toxBefore;
            TrifaToxService.trifa_service_thread = sleeperBefore;
            TrifaToxService.need_wakeup_now = wakeupBefore;
            TRIFAGlobals.global_last_activity_for_battery_savings_ts = activityBefore;
        }
    }

    @Test
    public void our_own_action_off_the_tox_thread_cuts_the_sleep_of_the_tox_thread_short() throws Exception
    {
        final CountDownLatch asleep = new CountDownLatch(1);
        final CountDownLatch woken = new CountDownLatch(1);
        final Thread tox = new Thread(() -> {
            asleep.countDown();
            try
            {
                Thread.sleep(60_000L);
            }
            catch (InterruptedException e)
            {
                woken.countDown();
            }
        }, "the tox thread, asleep");
        final Thread toxBefore = TrifaToxService.ToxServiceThread;
        final Thread sleeperBefore = TrifaToxService.trifa_service_thread;
        final boolean wakeupBefore = TrifaToxService.need_wakeup_now;
        final long activityBefore = TRIFAGlobals.global_last_activity_for_battery_savings_ts;
        TrifaToxService.ToxServiceThread = tox;
        TrifaToxService.trifa_service_thread = tox;
        try
        {
            tox.start();
            assertTrue(asleep.await(10L, TimeUnit.SECONDS));
            lastWakeup(0L);
            // On a screen: this test's thread is not the tox thread here.
            HelperGeneric.update_savedata_file_wrapper_async();
            assertTrue("its sleep cut short", woken.await(10L, TimeUnit.SECONDS));
            assertEquals("nothing written beside it", 0, Core.saves.size());
            pass();
            assertEquals("written at its pass", 1, Core.saves.size());
        }
        finally
        {
            tox.interrupt();
            tox.join(10_000L);
            TrifaToxService.ToxServiceThread = toxBefore;
            TrifaToxService.trifa_service_thread = sleeperBefore;
            TrifaToxService.need_wakeup_now = wakeupBefore;
            TRIFAGlobals.global_last_activity_for_battery_savings_ts = activityBefore;
        }
    }

    @Test
    public void a_save_the_tox_thread_takes_with_an_interrupt_pending_is_written_and_the_interrupt_stays()
    {
        // stop_tox_fg and wakeup_tox_thread interrupt the tox thread to cut its sleep short; a pending interrupt makes
        // a semaphore refuse at once.
        HelperGeneric.update_savedata_file_wrapper_soon();
        now = START + 3000L;
        Thread.currentThread().interrupt();
        try
        {
            pass();
            assertTrue("the interrupt stays for the loop's sleep", Thread.currentThread().isInterrupted());
        }
        finally
        {
            Thread.interrupted();
        }
        assertEquals(1, Core.saves.size());

        // The end of the loop after stop_tox_fg's interrupt: what the last tox_iterate asked for.
        HelperGeneric.update_savedata_file_wrapper_soon();
        Thread.currentThread().interrupt();
        try
        {
            HelperGeneric.update_savedata_file_wrapper_if_waiting();
            assertTrue(Thread.currentThread().isInterrupted());
        }
        finally
        {
            Thread.interrupted();
        }
        assertEquals(2, Core.saves.size());
        assertSame(toxThread, Core.saves.get(1));
    }

    @Test
    public void with_an_identity_the_start_refused_the_window_writes_nothing()
    {
        MainActivity.identity_load_blocked = true;
        HelperGeneric.update_savedata_file_wrapper_soon();
        for (now = START; now <= START + 60_000L; now += 50L)
        {
            pass();
        }
        HelperGeneric.update_savedata_file_wrapper_if_waiting();
        assertEquals(0, Core.saves.size());
    }

    /** A pass of the tox thread's loop, after its tox_iterate and the work other threads asked for. */
    private static void pass()
    {
        HelperGeneric.update_savedata_file_wrapper_if_due();
    }

    /** When the tox thread was last woken: wakeup_tox_thread lets one wakeup through in 150 ms. */
    private static void lastWakeup(final long ms) throws ReflectiveOperationException
    {
        final Field field = TrifaToxService.class.getDeclaredField("last_wakeup_ms");
        field.setAccessible(true);
        field.setLong(null, ms);
    }

    /** Runs work on a thread of its own and waits for it; returns that thread. */
    private static Thread run(final Runnable work)
    {
        final Thread thread = new Thread(work, "not the tox thread");
        thread.start();
        try
        {
            thread.join(10_000L);
        }
        catch (InterruptedException e)
        {
            throw new AssertionError(e);
        }
        return thread;
    }

    /** The native save of the main screen's class: counts each save with its thread; a shadow of an activity. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Core extends ShadowActivity
    {
        /** The thread each save ran on, in order. */
        static final List<Thread> saves = new CopyOnWriteArrayList<>();
        /** Runs inside the next save, as an ask that comes while the profile is written. */
        static volatile Runnable during;

        static void reset()
        {
            saves.clear();
            during = null;
        }

        @Implementation
        protected static void update_savedata_file(String tox_encrypt_passphrase_hash)
        {
            saves.add(Thread.currentThread());
            final Runnable inside = during;
            during = null;
            if (inside != null)
            {
                inside.run();
            }
        }
    }
}
