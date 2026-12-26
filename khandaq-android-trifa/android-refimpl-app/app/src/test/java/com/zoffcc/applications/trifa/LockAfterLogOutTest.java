package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;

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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.1, 13.2): Khandaq asks for the PIN when it opens.
 * Log out on You is the one way out of a profile after which the process goes on, and the lock counts a process as
 * unlocked until it ends, so the profile opened again from the sign-in page by Log in asked for nothing. After Log out
 * the lock counts the process as ended: the sign-in page comes as before, and the profile opened from it asks for the
 * PIN first, whatever the interval; the profile's password typed on the page stands for the PIN, as at a start of the
 * app; without a PIN lock nothing asks and nothing waits.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockAfterLogOutTest
{
    private static final String PIN = PinActivity.class.getName();
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Application app;
    private SharedPreferences prefs;
    // The screens of a test, closed after it: the profile's before Log out, the sign-in page and the profile's opened
    // from it (ScreensClosedWiringTest).
    private ActivityController<Activity> chats;
    private ActivityController<CheckPasswordActivity> page;
    private ActivityController<Activity> opened;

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
        // A lock with its PIN, asked again after an hour away: the app never leaves in these tests.
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.savePin(app, "4590");
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 3600).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
             .commit();
    }

    @After
    public void tearDown()
    {
        if (opened != null)
        {
            opened.close();
        }
        if (page != null)
        {
            page.close();
        }
        if (chats != null)
        {
            chats.close();
        }
        AppLockHelper.clearPin(app);
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
        ReflectionHelpers.setStaticField(AppLockHelper.class, "away", false);
    }

    @Test
    public void the_profile_opened_after_log_out_asks_for_the_pin_whatever_the_interval()
    {
        chats = Robolectric.buildActivity(Activity.class).setup();
        assertNull("in the profile before Log out: nothing asks", nextStarted());
        logOut();
        // The sign-in page that Log out opens comes as before, with nothing over it, and the profile's screens go.
        page = Robolectric.buildActivity(CheckPasswordActivity.class);
        comes(page.get());
        assertNull("the sign-in page as before", nextStarted());
        chats.pause().stop().destroy();
        // Log in: the first screen of the profile.
        opened = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("the PIN before the profile", PIN, nextStarted());
        assertTrue("every further screen waits for it", AppLockHelper.isGateUp(app));
        opened.pause().stop().destroy();
        goes(page.get());
    }

    @Test
    public void the_password_typed_on_the_sign_in_page_stands_for_the_pin()
    {
        chats = Robolectric.buildActivity(Activity.class).setup();
        logOut();
        page = Robolectric.buildActivity(CheckPasswordActivity.class);
        comes(page.get());
        chats.pause().stop().destroy();
        // The password opened the profile (CheckPasswordActivity marks it, as at a start of the app).
        AppLockHelper.markProcessUnlocked();
        opened = Robolectric.buildActivity(Activity.class).setup();
        assertNull("no PIN on top of the password", nextStarted());
        assertFalse(AppLockHelper.isGateUp(app));
        opened.pause().stop().destroy();
        goes(page.get());
    }

    @Test
    public void without_a_pin_lock_nothing_asks_and_nothing_waits_after_log_out()
    {
        AppLockHelper.clearPin(app);
        chats = Robolectric.buildActivity(Activity.class).setup();
        logOut();
        assertFalse("nothing waits for a PIN there is none of", AppLockHelper.isGateUp(app));
        assertFalse(AppLockHelper.isLockDue(app));
        page = Robolectric.buildActivity(CheckPasswordActivity.class);
        comes(page.get());
        chats.pause().stop().destroy();
        opened = Robolectric.buildActivity(Activity.class).setup();
        assertNull("no PIN", nextStarted());
        assertTrue("the process is in again", AppLockHelper.processUnlocked());
        opened.pause().stop().destroy();
        goes(page.get());
    }

    @Test
    public void log_out_on_you_tells_the_lock_before_the_sign_in_page_opens()
    {
        final String fragment = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ProfileContentFragment.java"));
        final String logOut = ChatPinsTest.body(fragment, "privatevoidperformLogout()");
        ChatPinsTest.assertInOrder(logOut, "MainActivity.manually_log_out();", "AppLockHelper.loggedOut();",
                                   "finalClass<?>target=CheckPasswordActivity.class;");
    }

    // ---- helpers ----

    /** What Log out on You tells the lock (ProfileContentFragment.performLogout). */
    private static void logOut()
    {
        ReflectionHelpers.callStaticMethod(AppLockHelper.class, "loggedOut");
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
