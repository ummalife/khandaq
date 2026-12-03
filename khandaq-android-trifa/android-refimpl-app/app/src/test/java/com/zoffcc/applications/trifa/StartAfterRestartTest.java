package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, SYS-03): Start after a restart opens Khandaq when the phone restarts. Android 10 and later let
 * no app open a screen from the background, so there the switch changed nothing and still said On. It is shown, and
 * tried, on Android 8 and 9 only.
 */
public class StartAfterRestartTest
{
    @Test
    public void only_android_8_and_9_let_the_app_open_itself_after_a_restart()
    {
        assertTrue(BootReceiver.opensAfterRestart(26));
        assertTrue(BootReceiver.opensAfterRestart(28));
        assertFalse(BootReceiver.opensAfterRestart(29));
        assertFalse(BootReceiver.opensAfterRestart(34));
        assertFalse(BootReceiver.opensAfterRestart(36));
    }

    @Test
    public void advanced_draws_the_switch_only_where_it_works()
    {
        final String settings = java("SettingsActivity.java");
        final String notDrawn = body(settings, "private static boolean notDrawn(final String key)");
        assertTrue(notDrawn.contains(
                "if (START_ON_BOOT_KEY.equals(key) && !BootReceiver.opensAfterRestart(Build.VERSION.SDK_INT)) "
                + "{ return true; }"));
        assertTrue(settings.contains("private static final String START_ON_BOOT_KEY = \"start_on_boot\";"));
        // The key keeps its section: on Android 8 and 9 the row stands where it stood.
        assertTrue(settings.contains("{\"start_on_boot\""));
    }

    @Test
    public void a_choice_kept_from_an_older_android_is_not_tried_after_a_restart()
    {
        final String receiver = java("BootReceiver.java");
        final int check = receiver.indexOf("if (start_on_boot && opensAfterRestart(Build.VERSION.SDK_INT))");
        final int start = receiver.indexOf("context.startActivity(i);");
        assertTrue(check > 0 && start > check);
        assertFalse(receiver.contains("if (start_on_boot) {"));
    }
}
