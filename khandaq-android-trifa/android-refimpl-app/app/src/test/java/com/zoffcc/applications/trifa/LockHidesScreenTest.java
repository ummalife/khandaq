package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;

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

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md §4): the PIN comes over a screen a moment after the screen
 * started, and the screen draws before it. So a screen the lock comes over shows nothing of itself until the PIN is in:
 * a chat the system brings back from the recent apps, the main screen it makes again after the process died, a screen
 * left past the interval. No screen stays hidden after the PIN: each shows again as it comes back, also one that comes
 * back only later, from under a chat. A lock without a PIN, no lock, the call screens and the crash screen hide
 * nothing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockHidesScreenTest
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
        // The lock as a test after any other finds it: nothing raised, no screen of ours started.
        AppLockHelper.markProcessUnlocked();
        ReflectionHelpers.setStaticField(AppLockHelper.class, "started_count", 0);
        ReflectionHelpers.setStaticField(AppLockHelper.class, "suppress_next_lock", false);
        AppLockHelper.register(app);
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
    }

    /** A lock with its PIN, asked again after {@code intervalSec} away. */
    private void pinLock(final int intervalSec)
    {
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.savePin(app, "4590");
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, intervalSec)
             .putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true).commit();
    }

    /** The lock in a process never unlocked: one the system starts for a screen it brings back. */
    private static void newProcess()
    {
        AppLockHelper.markProcessUnlocked();
        ReflectionHelpers.setStaticField(AppLockHelper.class, "started_count", 0);
        ReflectionHelpers.setStaticField(AppLockHelper.class, "process_unlocked", false);
    }

    private static boolean shown(final Activity screen)
    {
        return screen.getWindow().getDecorView().findViewById(android.R.id.content).getVisibility() == View.VISIBLE;
    }

    /** The screen started next, or null. */
    @Nullable
    private String nextStarted()
    {
        final Intent next = shadowOf(app).getNextStartedActivity();
        return next == null ? null : next.getComponent().getClassName();
    }

    /** The lock's callbacks as Android calls them, for a screen of the app that cannot be made here in full. */
    private void dispatch(final String step, final Activity screen)
    {
        ReflectionHelpers.callInstanceMethod(Application.class, app, step, ClassParameter.from(Activity.class, screen));
    }

    @Test
    public void a_screen_the_system_brings_back_shows_nothing_until_the_pin_is_in()
    {
        pinLock(60);
        newProcess();
        // The main screen the system makes again after the process died: the PIN comes over it.
        final ActivityController<Activity> main = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("the PIN over the main screen", PIN, nextStarted());
        assertFalse("the main screen under the PIN", shown(main.get()));
        // A chat of the same start (a notification) comes over it, under the same PIN, and is hidden as well.
        final ActivityController<Activity> chat = Robolectric.buildActivity(Activity.class).setup();
        main.pause().stop();
        assertEquals(PIN, nextStarted());
        assertFalse("the chat under the PIN", shown(chat.get()));
        chat.pause().stop();

        // The PIN is in (PinActivity), and it goes: the chat comes back and shows; the main screen, under the chat,
        // shows when it comes back later.
        AppLockHelper.markProcessUnlocked();
        chat.restart().resume();
        assertTrue("the chat after the PIN", shown(chat.get()));
        chat.pause();
        main.restart().resume();
        chat.stop().destroy();
        assertTrue("the main screen back from under the chat", shown(main.get()));
        assertNull("no PIN again", nextStarted());
        main.pause().stop().destroy();
    }

    @Test
    public void a_screen_left_past_the_interval_shows_nothing_under_the_pin_and_shows_again_after_it()
    {
        pinLock(0);
        final ActivityController<Activity> main = Robolectric.buildActivity(Activity.class).setup();
        assertNull("no PIN in a process unlocked before", nextStarted());
        assertTrue(shown(main.get()));

        main.pause().stop();
        main.restart().resume();
        assertEquals("the PIN after the interval", PIN, nextStarted());
        assertFalse("the main screen under the PIN", shown(main.get()));
        main.pause().stop();

        AppLockHelper.markProcessUnlocked();
        main.restart().resume();
        assertTrue("the main screen after the PIN", shown(main.get()));
        assertNull("no PIN again", nextStarted());
        main.pause().stop().destroy();
    }

    @Test
    public void a_lock_without_a_pin_no_lock_the_calls_and_the_crash_screen_hide_nothing()
    {
        // Each is looked at as it starts, where the lock would hide it, before it resumes: a screen hidden there and
        // shown again at its resume would still have been hidden for that moment.
        // No lock: a new process and the way back from away show everything, and nothing is asked.
        newProcess();
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).create().start();
        assertTrue("no lock, a new process", shown(screen.get()));
        screen.postCreate(null).resume().visible();
        screen.pause().stop().restart();
        assertNull(nextStarted());
        assertTrue("no lock, back from away", shown(screen.get()));
        screen.resume();

        // The lock of the builds before the PIN: the profile's password, on its own page; nothing is hidden for it.
        AppLockHelper.turnedOn(prefs);
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 0).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
             .commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "the password of the profile";
        screen.pause().stop().restart();
        assertEquals(CheckPasswordActivity.class.getName(), nextStarted());
        assertTrue("a lock without a PIN", shown(screen.get()));
        screen.resume().pause().stop().destroy();

        // A PIN: a call and the crash screen as the first screen of a new process, and a call after the interval.
        AppLockHelper.savePin(app, "4590");
        for (final Class<? extends Activity> exempt : Arrays.asList(CallingActivity.class, CallingWaitingActivity.class,
                                                                    CrashActivity.class))
        {
            newProcess();
            final Activity first = Robolectric.buildActivity(exempt).get();
            dispatch("dispatchActivityStarted", first);
            assertNull(exempt.getSimpleName() + ": no PIN at a cold start", nextStarted());
            assertTrue(exempt.getSimpleName() + " at a cold start", shown(first));
            dispatch("dispatchActivityResumed", first);
            assertTrue(exempt.getSimpleName() + " at a cold start, resumed", shown(first));
            dispatch("dispatchActivityPaused", first);
            dispatch("dispatchActivityStopped", first);
        }
        AppLockHelper.markProcessUnlocked();
        for (final Class<? extends Activity> exempt : Arrays.asList(CallingActivity.class, CrashActivity.class))
        {
            final Activity left = Robolectric.buildActivity(Activity.class).setup().get();
            dispatch("dispatchActivityPaused", left);
            dispatch("dispatchActivityStopped", left);
            final Activity after = Robolectric.buildActivity(exempt).get();
            dispatch("dispatchActivityStarted", after);
            assertTrue(exempt.getSimpleName() + " after the interval", shown(after));
            dispatch("dispatchActivityResumed", after);
            assertTrue(exempt.getSimpleName() + " after the interval, resumed", shown(after));
            dispatch("dispatchActivityPaused", after);
            dispatch("dispatchActivityStopped", after);
            AppLockHelper.markProcessUnlocked();
        }
    }
}
