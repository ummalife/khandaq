package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox 9639, 19.12.2026): a crash goes to our crash screen at most twice a minute, never from the making of
 * the Application or from the crash screen's own process; else to the system's handler, which says the app stopped and
 * counts it in Play's vitals, instead of a crash screen that makes the next crash.
 */
public class CrashLoopGuardTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long NOW = 1_800_000_000_000L;

    @Test
    public void a_first_crash_of_a_running_app_shows_the_crash_screen()
    {
        assertFalse(CrashLoopGuard.toSystem(false, false, null, NOW));
        assertFalse(CrashLoopGuard.toSystem(false, false, "", NOW));
        assertFalse(CrashLoopGuard.toSystem(false, false, String.valueOf(NOW - 30_000L), NOW));
    }

    @Test
    public void the_start_of_the_app_and_the_crash_screen_s_process_go_to_the_system()
    {
        assertTrue(CrashLoopGuard.toSystem(true, false, null, NOW));
        assertTrue(CrashLoopGuard.toSystem(false, true, null, NOW));
    }

    @Test
    public void a_third_crash_within_a_minute_goes_to_the_system()
    {
        String stored = CrashLoopGuard.record(null, NOW - 50_000L);
        assertFalse(CrashLoopGuard.toSystem(false, false, stored, NOW - 20_000L));
        stored = CrashLoopGuard.record(stored, NOW - 20_000L);
        assertEquals(2, CrashLoopGuard.recent(stored, NOW));
        assertTrue(CrashLoopGuard.toSystem(false, false, stored, NOW));
        // A minute on, the crash screen comes back.
        assertFalse(CrashLoopGuard.toSystem(false, false, stored, NOW + 60_000L));
    }

    @Test
    public void the_record_keeps_only_the_last_times_within_the_window()
    {
        String stored = null;
        for (int i = 0; i < 20; i++)
        {
            stored = CrashLoopGuard.record(stored, NOW + i * 1_000L);
        }
        assertEquals(3, stored.split(",").length);
        assertEquals((NOW + 17_000L) + "," + (NOW + 18_000L) + "," + (NOW + 19_000L), stored);
        assertEquals(String.valueOf(NOW), CrashLoopGuard.record((NOW - 61_000L) + ",x", NOW));
        // A clock set back keeps no time from the future.
        assertEquals(0, CrashLoopGuard.recent(String.valueOf(NOW + 5_000L), NOW));
    }

    @Test
    public void the_handler_keeps_the_system_s_and_the_crash_screen_marks_its_process()
    {
        final String app = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "MainApplication.java"));
        ChatPinsTest.assertInOrder(app, "CrashLoopGuard.appStarting=true;", "armCrashHandler(base);");
        assertTrue(app.contains("CrashLoopGuard.appStarting=false;}"));
        ChatPinsTest.assertInOrder(app, "finalThread.UncaughtExceptionHandlerbefore="
                                        + "Thread.getDefaultUncaughtExceptionHandler();",
                                   "if(!(beforeinstanceofAppCrashHandler)){systemHandler=before;}",
                                   "Thread.setDefaultUncaughtExceptionHandler(newAppCrashHandler(this));");
        final String handle = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "MainApplication.java"),
                                                                  "private void handleUncaughtException("));
        ChatPinsTest.assertInOrder(handle,
                                   "toSystem=CrashLoopGuard.toSystem(CrashLoopGuard.appStarting,"
                                   + "CrashLoopGuard.inCrashScreen,stored,now);",
                                   "prefs.edit().putString(CrashLoopGuard.PREF_TIMES,CrashLoopGuard.record(stored,now))"
                                   + ".commit();",
                                   "if(toSystem&&system!=null){system.uncaughtException(thread,e);return;}",
                                   "newIntent(this,com.zoffcc.applications.trifa.CrashActivity.class);");
        final String crash = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "CrashActivity.java"),
                                                                 "protected void onCreate("));
        assertTrue(crash.startsWith("{CrashLoopGuard.inCrashScreen=true;"));
    }
}
