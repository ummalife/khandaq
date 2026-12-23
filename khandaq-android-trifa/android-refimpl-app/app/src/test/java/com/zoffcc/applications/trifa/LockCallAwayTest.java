package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.annotation.Nullable;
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
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 9.4): a call that rings while the app is away is no return of the
 * person. Its screen, as the crash screen, comes without the PIN, takes nothing of the absence and, as it goes, starts
 * none: the next screen of the app asks the PIN once the interval has passed since the first leave. Before, the call's
 * screen took the absence (past the interval the PIN came over the call), and its end started a new one, so a call put
 * the lock off by as long as it rang. A return within the interval and a leave from a page of the lock count as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockCallAwayTest
{
    private static final String PIN = PinActivity.class.getName();

    private Application app;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        // The lock as a test after any other finds it: nothing raised, no screen of ours started, the app not away.
        AppLockHelper.markProcessUnlocked();
        ReflectionHelpers.setStaticField(AppLockHelper.class, "started_count", 0);
        ReflectionHelpers.setStaticField(AppLockHelper.class, "suppress_next_lock", false);
        ReflectionHelpers.setStaticField(AppLockHelper.class, "away", false);
        AppLockHelper.register(app);
        // A lock with its PIN, asked again after 60 s away.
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
    public void a_call_that_rings_while_the_app_is_away_does_not_put_its_lock_off()
    {
        for (final Class<? extends Activity> exempt : Arrays.asList(CallingActivity.class, CallingWaitingActivity.class,
                                                                    CrashActivity.class))
        {
            final String name = exempt.getSimpleName();
            final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
            chat.pause().stop();
            // 30 s after the app left the call rings, and is not taken: its screen goes 10 s later.
            away(30);
            final Activity call = Robolectric.buildActivity(exempt).get();
            comes(call);
            assertNull(name + ": no PIN over it within the interval", nextStarted());
            away(10);
            goes(call);
            // 70 s after the app left, 30 s after the call went: the interval of 60 s counts from the first leave.
            away(30);
            chat.restart().resume();
            assertEquals(name + ": the PIN 70 s after the app left", PIN, nextStarted());
            chat.pause().stop().destroy();
            AppLockHelper.markProcessUnlocked();
        }
    }

    @Test
    public void a_call_past_the_interval_rings_without_the_pin_and_the_next_screen_asks_it()
    {
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        chat.pause().stop();
        away(70);
        final Activity call = Robolectric.buildActivity(CallingActivity.class).get();
        comes(call);
        assertNull("no PIN over the call", nextStarted());
        assertFalse("no gate over the call", AppLockHelper.isGateUp(app));
        assertTrue("the lock is due for the app's next screen", AppLockHelper.isLockDue(app));
        // The call is taken for two minutes, then it ends; the chat is back 5 s later.
        away(120);
        goes(call);
        away(5);
        chat.restart().resume();
        assertEquals("the PIN, 195 s after the app left", PIN, nextStarted());
        chat.pause().stop().destroy();
    }

    @Test
    public void a_screen_of_the_app_opened_from_the_call_asks_the_pin_past_the_interval()
    {
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        chat.pause().stop();
        away(70);
        final Activity call = Robolectric.buildActivity(CallingActivity.class).get();
        comes(call);
        assertNull(nextStarted());
        // From the call the person opens the app.
        final ActivityController<Activity> opened = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("the PIN over the app's screen", PIN, nextStarted());
        assertTrue(AppLockHelper.isGateUp(app));
        opened.pause().stop().destroy();
        goes(call);
        chat.destroy();
    }

    @Test
    public void back_within_the_interval_asks_nothing_with_a_call_in_between_or_without_as_before()
    {
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        chat.pause().stop();
        away(30);
        chat.restart().resume();
        assertNull("30 s away", nextStarted());

        chat.pause().stop();
        away(10);
        final Activity call = Robolectric.buildActivity(CallingActivity.class).get();
        comes(call);
        away(10);
        goes(call);
        away(30);
        chat.restart().resume();
        assertNull("50 s from the leave, a call in between", nextStarted());
        chat.pause().stop().destroy();
    }

    @Test
    public void a_leave_from_a_page_of_the_lock_counts_from_then_as_before()
    {
        // Settings, and over it a page of the lock (Change the PIN), which takes no absence as it starts.
        final ActivityController<Activity> settings = Robolectric.buildActivity(Activity.class).setup();
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        comes(page);
        settings.pause().stop();
        // The person leaves from the page and is back on it 50 s later; leaves again 5 s after that, and is back 45 s
        // later. The page goes: Settings is back 100 s after the first leave, 45 s after the last.
        goes(page);
        away(50);
        comes(page);
        away(5);
        goes(page);
        away(45);
        comes(page);
        dispatch("dispatchActivityPaused", page);
        settings.restart().resume();
        dispatch("dispatchActivityStopped", page);
        assertNull("the last leave, from the page, was 45 s ago", nextStarted());
        settings.pause().stop().destroy();
    }

    // ---- helpers ----

    /** The app away, or a screen up, for so many seconds, by both clocks. */
    private static void away(final long seconds)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds));
    }

    /** A screen that cannot be made here in full comes to the front, as Android calls the lock's callbacks. */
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

    /** The screen started next, or null. */
    @Nullable
    private String nextStarted()
    {
        final Intent next = shadowOf(app).getNextStartedActivity();
        return next == null ? null : next.getComponent().getClassName();
    }
}
