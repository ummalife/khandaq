package com.zoffcc.applications.trifa;

import android.app.Application;
import android.os.Looper;
import android.os.PowerManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPowerManager;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, section 8, commit 8): while Khandaq starts by itself the phone
 * stays awake, from the command to the service until Tox is online, three minutes at most (StartWakeLock): a partial
 * wake lock that goes when Tox is online, when the start brings no Tox, and by its own timeout. How the start holds and
 * lets go of it runs in StartByItselfTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StartWakeLockTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_system_lock_is_partial_and_goes_by_itself_after_three_minutes()
    {
        final Application app = RuntimeEnvironment.getApplication();
        final StartWakeLock.SystemLock lock = new StartWakeLock.SystemLock();
        assertEquals(TimeUnit.MINUTES.toMillis(3L), StartWakeLock.HOLD_MS);
        lock.hold(app, StartWakeLock.HOLD_MS);
        final PowerManager.WakeLock held = ShadowPowerManager.getLatestWakeLock();
        assertNotNull(held);
        assertTrue(held.isHeld());
        assertEquals("khandaq:start_by_itself", shadowOf(held).getTag());
        assertFalse(shadowOf(held).isReferenceCounted());
        idle(StartWakeLock.HOLD_MS - 1_000L);
        assertTrue("held for its time", held.isHeld());
        idle(2_000L);
        assertFalse("gone by itself", held.isHeld());

        // Held again, and let go before its time.
        lock.hold(app, StartWakeLock.HOLD_MS);
        assertSame("one lock", held, ShadowPowerManager.getLatestWakeLock());
        assertTrue(held.isHeld());
        lock.release();
        assertFalse(held.isHeld());
        // Let go twice, or when it went by itself: nothing, and no crash.
        lock.release();
    }

    @Test
    public void only_a_start_that_holds_it_lets_go_of_it()
    {
        final StartWakeLock.Lock before = StartWakeLock.lock;
        final int[] holds = {0};
        final int[] releases = {0};
        StartWakeLock.lock = new StartWakeLock.Lock()
        {
            @Override
            public void hold(final android.content.Context context, final long ms)
            {
                assertEquals(StartWakeLock.HOLD_MS, ms);
                holds[0]++;
            }

            @Override
            public void release()
            {
                releases[0]++;
            }
        };
        try
        {
            // Every Tox that comes online asks it to go: with no start by itself, nothing is let go.
            StartWakeLock.release();
            assertEquals(0, releases[0]);
            StartWakeLock.hold(RuntimeEnvironment.getApplication());
            assertTrue(StartWakeLock.held());
            StartWakeLock.release();
            StartWakeLock.release();
            assertEquals(1, holds[0]);
            assertEquals(1, releases[0]);
            assertFalse(StartWakeLock.held());
        }
        finally
        {
            StartWakeLock.lock = before;
        }
    }

    /** Where it is held and let go: the command of the start by itself, the end with no Tox, the first online. */
    @Test
    public void the_start_by_itself_holds_it_and_online_or_no_tox_lets_it_go()
    {
        final String toxStart = read(JAVA + "ToxStart.java");
        final String alone = bare(body(toxStart, "static void alone("));
        assertTrue(alone.indexOf("StartWakeLock.hold(app);") > alone.indexOf("if(!foreground){ended(app,End.GAVE_BACK);"
                                                                               + "return;}"));
        assertTrue(bare(body(toxStart, "private static void ended(")).startsWith(
                "{aloneUnderWay=false;StartWakeLock.release();"));
        final String online = bare(body(read(JAVA + "MainActivity.java"),
                                        "static void android_tox_callback_self_connection_status_cb_method("));
        assertTrue(online.contains("if((connection_status_prev==TOX_CONNECTION_NONE.value)&&(a_TOX_CONNECTION!="
                                   + "TOX_CONNECTION_NONE.value)){StartWakeLock.release();"
                                   + "DeliveryRestoreCoordinator.onConnectionRestored();"));
        assertEquals("one wake lock of its own", 1,
                     bare(read(JAVA + "StartWakeLock.java")).split("newWakeLock\\(", -1).length - 1);
        assertTrue(bare(read(JAVA + "StartWakeLock.java")).contains(
                "wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,\"khandaq:start_by_itself\");"
                + "wakeLock.setReferenceCounted(false);"));
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
