package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.view.WindowManager;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 18, A12; DESIGN-spaces.md 9.7): Block screenshots marks every screen from the setting itself, the
 * first one made after a start included, follows a change, and always marks the lock screen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ScreenshotGuardTest
{
    private Application app;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
    }

    private static boolean secure(final Activity screen)
    {
        return (screen.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }

    private void blockScreenshots(final boolean on)
    {
        prefs.edit().putBoolean(ScreenshotGuard.PREF_KEY, on).commit();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void the_first_screen_made_after_a_start_is_marked_when_it_is_made()
    {
        blockScreenshots(true);
        ScreenshotGuard.register(app);
        // Only made, not yet shown: no other screen ran before it to read the setting.
        final Activity screen = Robolectric.buildActivity(Activity.class).create().get();
        assertTrue(secure(screen));
    }

    @Test
    public void with_the_setting_off_a_screen_is_not_marked()
    {
        ScreenshotGuard.register(app);
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        assertFalse(secure(screen));
    }

    @Test
    public void a_change_reaches_the_screen_in_front_at_once()
    {
        ScreenshotGuard.register(app);
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        blockScreenshots(true);
        assertTrue(secure(screen));
        blockScreenshots(false);
        assertFalse(secure(screen));
    }

    @Test
    public void a_screen_behind_takes_the_change_when_it_comes_back()
    {
        ScreenshotGuard.register(app);
        final ActivityController<Activity> behind = Robolectric.buildActivity(Activity.class).setup();
        behind.pause();
        blockScreenshots(true);
        behind.resume();
        assertTrue(secure(behind.get()));
    }

    @Test
    public void the_lock_screen_is_always_marked()
    {
        assertTrue(ScreenshotGuard.wantsSecure(PinActivity.class, prefs));
        assertFalse(ScreenshotGuard.wantsSecure(Activity.class, prefs));
        blockScreenshots(true);
        assertTrue(ScreenshotGuard.wantsSecure(Activity.class, prefs));
    }
}
