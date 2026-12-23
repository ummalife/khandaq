package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.Duration;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): the app's returns from an absence past its interval, counted
 * for the pages of the lock (AppLockHelper.longLeaves), which take no absence of the app themselves: a page compares
 * the count with the one it last saw, and a step after its check goes back to it (LockAwayStepsTest). A return is
 * counted on whatever screen the person comes back to, a page of the lock too, from the app's first leave; a call or
 * the crash screen that comes while the app is away is no return (9.4).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockAwayCountTest
{
    private Application app;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        AppLockHelper.markProcessUnlocked();
        ReflectionHelpers.setStaticField(AppLockHelper.class, "started_count", 0);
        ReflectionHelpers.setStaticField(AppLockHelper.class, "suppress_next_lock", false);
        ReflectionHelpers.setStaticField(AppLockHelper.class, "away", false);
        AppLockHelper.register(app);
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.savePin(app, "4590");
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 60).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
             .commit();
    }

    @After
    public void tearDown()
    {
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
        ReflectionHelpers.setStaticField(AppLockHelper.class, "away", false);
    }

    @Test
    public void a_return_within_the_interval_is_not_counted()
    {
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        final int before = AppLockHelper.longLeaves();
        chat.pause().stop();
        away(59);
        chat.restart().resume();
        assertEquals(before, AppLockHelper.longLeaves());
        chat.pause().stop().destroy();
    }

    @Test
    public void a_return_past_the_interval_is_counted_once_on_the_first_screen_a_page_of_the_lock_too()
    {
        // Settings, and over it a page of the lock at its next step; the app leaves from the page.
        final ActivityController<Activity> settings = Robolectric.buildActivity(Activity.class).setup();
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        comes(page);
        settings.pause().stop();
        final int before = AppLockHelper.longLeaves();
        goes(page);
        away(61);
        comes(page);
        assertEquals("counted as the page is back", before + 1, AppLockHelper.longLeaves());
        // The page goes and Settings is back: the same return.
        dispatch("dispatchActivityPaused", page);
        settings.restart().resume();
        dispatch("dispatchActivityStopped", page);
        assertEquals(before + 1, AppLockHelper.longLeaves());
        settings.pause().stop().destroy();
    }

    @Test
    public void each_return_past_the_interval_is_counted()
    {
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        final int before = AppLockHelper.longLeaves();
        for (int n = 1; n <= 3; n++)
        {
            chat.pause().stop();
            away(n == 2 ? 10 : 90);
            chat.restart().resume();
            AppLockHelper.markProcessUnlocked();
        }
        assertEquals("the first and the third", before + 2, AppLockHelper.longLeaves());
        chat.pause().stop().destroy();
    }

    @Test
    public void a_call_while_the_app_is_away_is_no_return_and_the_next_screen_counts_from_the_first_leave()
    {
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        final int before = AppLockHelper.longLeaves();
        chat.pause().stop();
        away(30);
        final Activity call = Robolectric.buildActivity(CallingActivity.class).get();
        comes(call);
        away(40);
        assertEquals("the call is up 70 s after the leave", before, AppLockHelper.longLeaves());
        goes(call);
        away(5);
        chat.restart().resume();
        assertEquals("the chat, 75 s after the leave and 5 s after the call", before + 1, AppLockHelper.longLeaves());
        chat.pause().stop().destroy();
    }

    @Test
    public void a_call_past_the_interval_is_no_return_either_and_the_return_is_counted_once()
    {
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        final int before = AppLockHelper.longLeaves();
        chat.pause().stop();
        away(70);
        final Activity call = Robolectric.buildActivity(CallingActivity.class).get();
        comes(call);
        assertEquals("the call came 70 s after the leave", before, AppLockHelper.longLeaves());
        away(10);
        goes(call);
        away(5);
        chat.restart().resume();
        assertEquals(before + 1, AppLockHelper.longLeaves());
        chat.pause().stop().destroy();
    }

    // ---- helpers ----

    /** So many seconds pass, by both clocks. */
    private static void away(final long seconds)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds));
    }

    private void comes(final Activity screen)
    {
        dispatch("dispatchActivityStarted", screen);
        dispatch("dispatchActivityResumed", screen);
    }

    private void goes(final Activity screen)
    {
        dispatch("dispatchActivityPaused", screen);
        dispatch("dispatchActivityStopped", screen);
    }

    private void dispatch(final String step, final Activity screen)
    {
        ReflectionHelpers.callInstanceMethod(Application.class, app, step, ClassParameter.from(Activity.class, screen));
    }
}
