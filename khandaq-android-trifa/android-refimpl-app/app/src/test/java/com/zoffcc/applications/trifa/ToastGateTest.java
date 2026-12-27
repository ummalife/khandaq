package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): what a toast says waits while a lock is up (ToastGate). Under the PIN,
 * while the app is away past its interval, while a page of a lock is in front and while the phone is locked, a toast
 * shows nothing; as a screen of ours comes back with no lock up, its words come once, if still to the point: one kept
 * for its own life only within it, one kept until the lock goes within ten minutes and while its own check says so.
 * The lock comes over a toast's delay too; a toast taken back sooner is taken back as soon after the lock; the same
 * words come once, three at most. The call screen stays the one screen over the lock, and words wait over it too. The
 * two toasts with a name that come with no tap of the person's: a contact a group added, and the answer that one
 * invited is in the group already.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ToastGateTest
{
    private static final String PERSON_A_KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    private Application app;
    /** The app's own words: the unit tests run without its resources (GroupRelayedHistoryTest.AppStrings). */
    private Context strings;
    private SharedPreferences prefs;
    private Handler handlerBefore;
    private Context contextBefore;
    private Predicate<String> contactThereBefore;
    private ActivityController<Activity> screen;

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
        ToastGate.register(app);
        ToastGate.HELD.clear();
        ToastGate.lockScreens = 0;
        ShadowToast.reset();
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        contextBefore = MainActivity.context_s;
        strings = new GroupRelayedHistoryTest.AppStrings(app);
        MainActivity.context_s = strings;
        contactThereBefore = GroupContactExchange.contactThere;
        phoneLocked(false);
    }

    @After
    public void tearDown()
    {
        if (screen != null)
        {
            screen.pause().stop().destroy();
            screen = null;
        }
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
        ToastGate.HELD.clear();
        ToastGate.lockScreens = 0;
        MainActivity.main_handler_s = handlerBefore;
        MainActivity.context_s = contextBefore;
        GroupContactExchange.contactThere = contactThereBefore;
    }

    // ---- the gate ----

    @Test
    public void a_toast_with_no_lock_up_shows_at_once()
    {
        HelperGeneric.display_toast_with_context(app, "Copied", false, 0);
        idle();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("Copied", ShadowToast.getTextOfLatestToast());
        assertTrue(ToastGate.HELD.isEmpty());
    }

    @Test
    public void under_the_pin_a_toast_waits_and_comes_once_as_a_screen_comes_back_after_it()
    {
        pinLock(60);
        AppLockHelper.markGateRaised();
        HelperGeneric.display_toast_with_context(app, "Saved to Download: clip.mov", false, 0,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals("a toast over the PIN", 0, ShadowToast.shownToastCount());

        // A screen that comes back with the PIN still up lets nothing go.
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("a toast as a screen came back under the PIN", 0, ShadowToast.shownToastCount());

        AppLockHelper.markProcessUnlocked();
        backAgain();
        assertEquals("the toast after the PIN", 1, ShadowToast.shownToastCount());
        assertEquals("Saved to Download: clip.mov", ShadowToast.getTextOfLatestToast());
        backAgain();
        assertEquals("the toast said again", 1, ShadowToast.shownToastCount());
    }

    @Test
    public void a_toast_while_the_app_is_away_past_its_interval_waits_for_the_pin()
    {
        pinLock(0);
        screen = Robolectric.buildActivity(Activity.class).setup();
        screen.pause().stop();
        // Away past the interval: the PIN is due, though no gate is up yet.
        assertFalse(AppLockHelper.isGateUp(app));
        assertTrue(AppLockHelper.isLockDue(app));
        HelperGeneric.display_toast_with_context(app, "Saved to Download: clip.mov", false, 0,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals("a toast over another app with the PIN due", 0, ShadowToast.shownToastCount());

        // Back: the PIN comes over the screen as it starts; its resume lets nothing go.
        screen.restart().resume();
        assertEquals(0, ShadowToast.shownToastCount());

        AppLockHelper.markProcessUnlocked();
        backAgain();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("Saved to Download: clip.mov", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void a_toast_while_the_page_of_a_lock_without_a_pin_is_up_waits_until_it_goes()
    {
        // The lock of the builds before the PIN: the profile's password, on its own page, asked again after the
        // interval.
        AppLockHelper.turnedOn(prefs);
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 0).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
             .commit();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "the password of the profile";
        screen = Robolectric.buildActivity(Activity.class).setup();
        screen.pause().stop().restart();
        assertEquals(CheckPasswordActivity.class.getName(),
                     shadowOf(app).getNextStartedActivity().getComponent().getClassName());
        screen.resume().pause();

        final Activity page = Robolectric.buildActivity(CheckPasswordActivity.class).get();
        dispatch("dispatchActivityStarted", page);
        dispatch("dispatchActivityResumed", page);
        HelperGeneric.display_toast_with_context(app, "Request sent", false, 0, ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals("a toast over the password's page", 0, ShadowToast.shownToastCount());

        dispatch("dispatchActivityPaused", page);
        dispatch("dispatchActivityStopped", page);
        screen.resume();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("Request sent", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void a_toast_while_the_phone_is_locked_waits_until_it_is_not()
    {
        phoneLocked(true);
        HelperGeneric.display_toast_with_context(app, "Saved to Download: clip.mov", false, 0,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals("a toast on the phone's lock screen", 0, ShadowToast.shownToastCount());
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("a toast as a screen came over the phone's lock", 0, ShadowToast.shownToastCount());

        phoneLocked(false);
        backAgain();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("Saved to Download: clip.mov", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void a_toast_kept_for_its_own_life_comes_after_the_lock_only_within_it()
    {
        pinLock(60);
        AppLockHelper.markGateRaised();
        HelperGeneric.display_toast_with_context(app, "Copied", false, 0);
        idle();
        idleFor(Duration.ofMillis(ToastGate.SHORT_MS + 500L));
        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("a short toast past its two seconds", 0, ShadowToast.shownToastCount());

        AppLockHelper.markGateRaised();
        HelperGeneric.display_toast_with_context(app, "Link copied", true, 0);
        idle();
        idleFor(Duration.ofMillis(ToastGate.LONG_MS - 1500L));
        AppLockHelper.markProcessUnlocked();
        backAgain();
        assertEquals("a long toast within its three and a half seconds", 1, ShadowToast.shownToastCount());
        assertEquals("Link copied", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void a_toast_kept_until_the_lock_goes_comes_within_ten_minutes_and_not_after()
    {
        pinLock(60);
        AppLockHelper.markGateRaised();
        HelperGeneric.display_toast_with_context(app, "Saved to Download: a.pdf", false, 0,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        idleFor(Duration.ofMinutes(9));
        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("nine minutes after it", 1, ShadowToast.shownToastCount());
        assertEquals("Saved to Download: a.pdf", ShadowToast.getTextOfLatestToast());

        AppLockHelper.markGateRaised();
        HelperGeneric.display_toast_with_context(app, "Saved to Download: b.pdf", false, 0,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        idleFor(Duration.ofMinutes(11));
        AppLockHelper.markProcessUnlocked();
        backAgain();
        assertEquals("eleven minutes after it", 1, ShadowToast.shownToastCount());
        assertTrue(ToastGate.HELD.isEmpty());
    }

    @Test
    public void a_lock_that_comes_within_a_toasts_delay_holds_it()
    {
        pinLock(60);
        // The delay on the main thread's clock: the toast taken back after its time, as a file saved says.
        HelperGeneric.display_toast_with_context_custom_duration(app, "Saved to Download: clip.mov", 4500, 300,
                                                                 ToastGate.Keep.UNTIL_UNLOCK);
        AppLockHelper.markGateRaised();
        idleFor(Duration.ofMillis(400));
        assertEquals("a toast asked before the lock came over it", 0, ShadowToast.shownToastCount());

        // The delay on a thread of its own.
        HelperGeneric.display_toast_with_context(app, "Not sent to Ample: offline", false, 300,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        settle(() -> ToastGate.HELD.size() == 2 || ShadowToast.shownToastCount() > 0);
        assertEquals("a toast asked before the lock came over it", 0, ShadowToast.shownToastCount());

        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals(2, ShadowToast.shownToastCount());
        assertTrue(ShadowToast.showedToast("Saved to Download: clip.mov"));
        assertTrue(ShadowToast.showedToast("Not sent to Ample: offline"));
    }

    @Test
    public void a_toast_taken_back_sooner_is_taken_back_as_soon_after_the_lock()
    {
        pinLock(60);
        AppLockHelper.markGateRaised();
        HelperGeneric.display_toast_with_context_custom_duration(app, "Saved to Download: clip.mov", 1500, 0,
                                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals(0, ShadowToast.shownToastCount());

        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals(1, ShadowToast.shownToastCount());
        final Toast toast = ShadowToast.getLatestToast();
        assertEquals(Toast.LENGTH_SHORT, toast.getDuration());
        assertFalse(shadowOf(toast).isCancelled());
        idleFor(Duration.ofMillis(1400));
        assertFalse("taken back before its time", shadowOf(toast).isCancelled());
        idleFor(Duration.ofMillis(200));
        assertTrue("not taken back at its time", shadowOf(toast).isCancelled());
    }

    @Test
    public void the_same_words_wait_once_and_three_toasts_at_most_the_newest()
    {
        pinLock(60);
        AppLockHelper.markGateRaised();
        for (final String words : new String[]{"First", "Second", "First", "Third", "Fourth"})
        {
            HelperGeneric.display_toast_with_context(app, words, false, 0, ToastGate.Keep.UNTIL_UNLOCK);
        }
        idle();
        assertEquals(0, ShadowToast.shownToastCount());
        assertEquals(3, ToastGate.HELD.size());

        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals(3, ShadowToast.shownToastCount());
        assertFalse("the oldest past three came", ShadowToast.showedToast("Second"));
        assertTrue(ShadowToast.showedToast("First"));
        assertTrue(ShadowToast.showedToast("Third"));
        assertEquals("in the order they came", "Fourth", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void words_wait_while_the_page_of_the_pin_is_in_front_with_no_lock_up()
    {
        // The PIN being set (Profile, Lock): its page in front, though no lock is up or due.
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        dispatch("dispatchActivityStarted", page);
        assertFalse(AppLockHelper.isLockDue(app));
        HelperGeneric.display_toast_with_context(app, "Copied", false, 0, ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals("a toast over the PIN's page", 0, ShadowToast.shownToastCount());
        dispatch("dispatchActivityResumed", page);
        assertEquals("a toast as the PIN's page came back", 0, ShadowToast.shownToastCount());

        dispatch("dispatchActivityPaused", page);
        dispatch("dispatchActivityStopped", page);
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("Copied", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void the_call_screen_stays_the_one_screen_over_the_lock_and_words_wait_over_it_too()
    {
        // The call screen comes over the lock with the caller's name, by design: a person must reach a call under
        // the lock (AppLockHelper.isColdStartLockExempt). The gate leaves it as it is.
        final Activity call = Robolectric.buildActivity(CallingActivity.class).get();
        assertTrue("the call screen no longer comes over the lock",
                   (Boolean) ReflectionHelpers.callStaticMethod(AppLockHelper.class, "isColdStartLockExempt",
                                                                ClassParameter.from(Activity.class, call)));
        pinLock(60);
        AppLockHelper.markGateRaised();
        dispatch("dispatchActivityStarted", call);
        assertEquals("the PIN over the call screen", null, shadowOf(app).getNextStartedActivity());
        dispatch("dispatchActivityResumed", call);
        HelperGeneric.display_toast_with_context(app, "Ample is now in your contacts", false, 0,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals("a toast over the call screen under the lock", 0, ShadowToast.shownToastCount());

        AppLockHelper.markProcessUnlocked();
        dispatch("dispatchActivityPaused", call);
        dispatch("dispatchActivityResumed", call);
        assertEquals(1, ShadowToast.shownToastCount());
        dispatch("dispatchActivityPaused", call);
        dispatch("dispatchActivityStopped", call);
    }

    @Test
    public void under_the_pin_words_come_as_its_page_stops_after_the_screen_under_it_came_back()
    {
        // As Android takes the PIN's page away once the PIN is in: the screen under it is back (resumed) first, and
        // the page stops after.
        pinLock(60);
        screen = Robolectric.buildActivity(Activity.class).setup();
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        AppLockHelper.markGateRaised();
        screen.pause();
        dispatch("dispatchActivityStarted", page);
        dispatch("dispatchActivityResumed", page);
        screen.stop();
        HelperGeneric.display_toast_with_context(app, "Saved to Download: clip.mov", false, 0,
                                                 ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        assertEquals("a toast over the PIN", 0, ShadowToast.shownToastCount());

        AppLockHelper.markProcessUnlocked();
        dispatch("dispatchActivityPaused", page);
        screen.restart().resume();
        assertEquals("a toast while the PIN's page is still there", 0, ShadowToast.shownToastCount());
        dispatch("dispatchActivityStopped", page);
        assertEquals("the toast as the PIN's page stops", 1, ShadowToast.shownToastCount());
        assertEquals("Saved to Download: clip.mov", ShadowToast.getTextOfLatestToast());
        dispatch("dispatchActivityDestroyed", page);
        backAgain();
        assertEquals("the toast said again", 1, ShadowToast.shownToastCount());
    }

    @Test
    public void a_page_of_a_lock_that_stops_as_the_app_goes_lets_no_words_go()
    {
        // The PIN being set (Profile, Lock): its page in front, a toast waits; the person goes to another app from it.
        screen = Robolectric.buildActivity(Activity.class).setup();
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        screen.pause();
        dispatch("dispatchActivityStarted", page);
        dispatch("dispatchActivityResumed", page);
        screen.stop();
        HelperGeneric.display_toast_with_context(app, "Copied", false, 0, ToastGate.Keep.UNTIL_UNLOCK);
        idle();
        dispatch("dispatchActivityPaused", page);
        dispatch("dispatchActivityStopped", page);
        assertEquals("a toast over another app", 0, ShadowToast.shownToastCount());

        // Back: the screen of the app comes again, its words with it.
        screen.restart().resume();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("Copied", ShadowToast.getTextOfLatestToast());
        dispatch("dispatchActivityDestroyed", page);
    }

    // ---- the two toasts with a name and no tap ----

    @Test
    public void a_contact_a_group_added_is_said_after_the_lock_and_only_while_still_a_contact()
    {
        final boolean[] there = {false};
        GroupContactExchange.contactThere = key -> PERSON_A_KEY.equals(key) && there[0];
        pinLock(60);
        AppLockHelper.markGateRaised();
        GroupContactExchange.sayAdded(PERSON_A_KEY, "Ample");
        settle(() -> !ToastGate.HELD.isEmpty() || ShadowToast.shownToastCount() > 0);
        assertEquals("a contact's name over the lock", 0, ShadowToast.shownToastCount());
        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("a contact gone meanwhile said to be added", 0, ShadowToast.shownToastCount());

        there[0] = true;
        AppLockHelper.markGateRaised();
        GroupContactExchange.sayAdded(PERSON_A_KEY, "Ample");
        settle(() -> !ToastGate.HELD.isEmpty() || ShadowToast.shownToastCount() > 0);
        assertEquals(0, ShadowToast.shownToastCount());
        idleFor(Duration.ofMinutes(5));
        AppLockHelper.markProcessUnlocked();
        backAgain();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(strings.getString(R.string.air_group_contact_added_format, NameRules.isolate("Ample")),
                     ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void the_answer_that_one_invited_is_in_the_group_is_said_after_the_lock_within_two_minutes()
    {
        pinLock(60);
        AppLockHelper.markGateRaised();
        GroupInviteMembers.sayAlreadyIn(strings, "Yucca");
        idle();
        assertEquals("a contact's name over the lock", 0, ShadowToast.shownToastCount());
        idleFor(Duration.ofSeconds(90));
        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("within the two minutes of the answer", 1, ShadowToast.shownToastCount());
        assertEquals(strings.getString(R.string.air_invite_already_in_group_format, "Yucca"),
                     ShadowToast.getTextOfLatestToast());

        AppLockHelper.markGateRaised();
        GroupInviteMembers.sayAlreadyIn(strings, "Birch");
        idle();
        idleFor(Duration.ofMillis(GroupInviteMembers.SAY_WITHIN_MS + 10_000L));
        AppLockHelper.markProcessUnlocked();
        backAgain();
        assertEquals("past the two minutes of the answer", 1, ShadowToast.shownToastCount());
    }

    // ---- helpers ----

    /** A lock with its PIN, asked again after {@code intervalSec} away. */
    private void pinLock(final int intervalSec)
    {
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.savePin(app, "4590");
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, intervalSec)
             .putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true).commit();
    }

    private void phoneLocked(final boolean locked)
    {
        shadowOf((KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE)).setKeyguardLocked(locked);
    }

    /** The screen of the test comes back, as from under a page in front of it. */
    private void backAgain()
    {
        screen.pause().resume();
    }

    /** The lifecycle's callbacks as Android calls them, for a screen that cannot be made here in full. */
    private void dispatch(final String step, final Activity activity)
    {
        ReflectionHelpers.callInstanceMethod(Application.class, app, step, ClassParameter.from(Activity.class, activity));
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void idleFor(final Duration duration)
    {
        shadowOf(Looper.getMainLooper()).idleFor(duration);
    }

    /** The main thread run until {@code done}, for what a thread of its own posts to it: five seconds at most. */
    private static void settle(final BooleanSupplier done)
    {
        for (int i = 0; i < 250; i++)
        {
            idle();
            if (done.getAsBoolean())
            {
                return;
            }
            try
            {
                Thread.sleep(20L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                break;
            }
        }
        fail("the toast's thread posted nothing in five seconds");
    }
}
