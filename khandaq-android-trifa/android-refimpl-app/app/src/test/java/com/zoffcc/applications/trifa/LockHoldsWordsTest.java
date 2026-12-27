package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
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
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): what a screen of ours says by itself waits while a lock holds words
 * (ToastGate.say, ToastGate.later), as its toasts do. Under the PIN, while the app is away past its interval, from the
 * start of a page of a lock (the PIN's, and the password's of a lock without a PIN, which raises no gate) and while
 * the phone is locked, nothing is said; once a screen of ours is back with no lock up, the words are said once, right
 * after it shows, if their element is on the screen then, within ten minutes. A lock back before that holds them again;
 * the same words wait once, three at most; one that fails takes none of the others with it. The words of the composer
 * and the outcome for a sheet wait too, to go where they would have gone then. The in-app band and the chat's speech
 * ask the same (ToastGate.holdsWords).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockHoldsWordsTest
{
    private static final String PERSON_A_KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String GROUP_ID = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0";

    /** A screen of ours: a column with a line, which says what the screen says. */
    public static class Screen extends ComponentActivity
    {
        LinearLayout column;
        TextView line;

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            line = new TextView(this);
            column.addView(line);
            setContentView(column);
        }
    }

    private Application app;
    private SharedPreferences prefs;
    private ActivityController<Screen> controller;
    private Screen screen;
    private AccessibilityManager accessibility;
    private Handler handlerBefore;
    private Context contextBefore;
    private MessageListActivity chatBefore;
    private GroupMessageListActivity groupBefore;

    @Before
    public void setUp() throws Exception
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
        phoneLocked(false);
        ShadowToast.reset();
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = app;
        // No conversation on screen: the composer's words that come by themselves come as a toast, or not at all.
        chatBefore = MainActivity.message_list_activity;
        groupBefore = MainActivity.group_message_list_activity;
        MainActivity.message_list_activity = null;
        MainActivity.group_message_list_activity = null;
        controller = Robolectric.buildActivity(Screen.class).setup();
        screen = controller.get();
        accessibility = ShadowAccessibilityManager.getInstance(screen);
        shadowOf(accessibility).setEnabled(true);
        assertTrue("the line is on the screen", ToastGate.onScreen(screen.line));
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
        controller.pause().stop().destroy();
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
        ToastGate.HELD.clear();
        ToastGate.lockScreens = 0;
        phoneLocked(false);
        MainActivity.main_handler_s = handlerBefore;
        MainActivity.context_s = contextBefore;
        MainActivity.message_list_activity = chatBefore;
        MainActivity.group_message_list_activity = groupBefore;
    }

    // ---- with no lock ----

    @Test
    public void with_no_lock_up_a_screen_says_its_words_at_once()
    {
        ToastGate.say(screen.line, "Unread messages");
        assertEquals(List.of("Unread messages"), said());
        final List<String> ran = new ArrayList<>();
        ToastGate.later(screen, "Request sent", ToastGate.Keep.UNTIL_UNLOCK, () -> ran.add("Request sent"));
        assertEquals(List.of("Request sent"), ran);
        assertTrue(ToastGate.HELD.isEmpty());
    }

    // ---- under a lock ----

    @Test
    public void under_the_pin_the_words_wait_and_are_said_once_right_after_the_screen_is_back()
    {
        pinLock(60);
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        AppLockHelper.markGateRaised();
        controller.pause();
        dispatch("dispatchActivityStarted", page);
        // The screen under the PIN's page still says what it says, until it stops.
        ToastGate.say(screen.line, "Unread messages");
        idle();
        assertEquals("words under the PIN", List.of(), said());
        dispatch("dispatchActivityResumed", page);
        controller.stop();
        idle();
        assertEquals(List.of(), said());

        // The PIN is in: as Android takes its page away, the screen is back first, and the page stops after.
        AppLockHelper.markProcessUnlocked();
        dispatch("dispatchActivityPaused", page);
        controller.restart().resume();
        idle();
        assertEquals("words while the PIN's page is still there", List.of(), said());
        dispatch("dispatchActivityStopped", page);
        assertEquals("words before the screen shows", List.of(), said());
        idle();
        assertEquals(List.of("Unread messages"), said());
        dispatch("dispatchActivityDestroyed", page);

        controller.pause().resume();
        idle();
        assertEquals("the words said again", List.of("Unread messages"), said());
    }

    @Test
    public void words_wait_from_the_start_of_the_password_page_of_a_lock_without_a_pin()
    {
        // The lock of the builds before the PIN raises no gate (AppLockHelper.isGateUp and isLockDue are false): its
        // page counts from its start.
        final Activity page = Robolectric.buildActivity(CheckPasswordActivity.class).get();
        controller.pause();
        dispatch("dispatchActivityStarted", page);
        assertFalse(AppLockHelper.isLockDue(app));
        ToastGate.say(screen.line, "Saved");
        idle();
        assertEquals("words under the password's page", List.of(), said());
        dispatch("dispatchActivityResumed", page);
        controller.stop();

        dispatch("dispatchActivityPaused", page);
        controller.restart().resume();
        idle();
        assertEquals(List.of(), said());
        dispatch("dispatchActivityStopped", page);
        idle();
        assertEquals(List.of("Saved"), said());
        dispatch("dispatchActivityDestroyed", page);
    }

    @Test
    public void words_wait_while_the_app_is_away_past_its_interval_and_come_after_the_pin()
    {
        pinLock(0);
        controller.pause().stop();
        // Away past the interval: the PIN is due, though no gate is up yet.
        assertFalse(AppLockHelper.isGateUp(app));
        assertTrue(AppLockHelper.isLockDue(app));
        ToastGate.say(screen.line, "Messages not sent are on their way");
        idle();
        assertEquals(1, ToastGate.HELD.size());

        // Back: the PIN comes over the screen as it starts; its resume lets nothing go.
        controller.restart().resume();
        idle();
        assertTrue(AppLockHelper.isGateUp(app));
        assertEquals(List.of(), said());

        AppLockHelper.markProcessUnlocked();
        controller.pause().resume();
        idle();
        assertEquals(List.of("Messages not sent are on their way"), said());
    }

    @Test
    public void words_wait_while_the_phone_is_locked()
    {
        phoneLocked(true);
        ToastGate.say(screen.line, "Unread messages");
        controller.pause().resume();
        idle();
        assertEquals("words on the phone's lock screen", List.of(), said());

        phoneLocked(false);
        controller.pause().resume();
        idle();
        assertEquals(List.of("Unread messages"), said());
    }

    // ---- what comes once the lock goes ----

    @Test
    public void words_whose_element_left_the_screen_meanwhile_are_not_said()
    {
        final TextView hidden = new TextView(screen);
        screen.column.addView(hidden);
        underThePin();
        ToastGate.say(screen.line, "Unread messages");
        ToastGate.say(hidden, "Saved");
        screen.column.removeView(screen.line);
        hidden.setVisibility(View.GONE);
        unlockAndComeBack();
        assertEquals("words of an element gone or hidden", List.of(), said());
        assertTrue(ToastGate.HELD.isEmpty());
    }

    @Test
    public void words_wait_ten_minutes_at_most()
    {
        underThePin();
        ToastGate.say(screen.line, "Unread messages");
        idleFor(Duration.ofMinutes(9));
        unlockAndComeBack();
        assertEquals("within the ten minutes", List.of("Unread messages"), said());

        underThePin();
        ToastGate.say(screen.line, "Saved");
        idleFor(Duration.ofMillis(ToastGate.UNTIL_UNLOCK_MS + 1_000L));
        unlockAndComeBack();
        assertEquals("past the ten minutes", List.of("Unread messages"), said());
    }

    @Test
    public void a_lock_back_before_the_screen_shows_holds_the_words_again()
    {
        underThePin();
        ToastGate.say(screen.line, "Unread messages");
        AppLockHelper.markProcessUnlocked();
        // A screen of ours is back with no lock up; before it shows, the PIN is up again.
        ToastGate.release(screen);
        AppLockHelper.markGateRaised();
        idle();
        assertEquals("words over a lock come back", List.of(), said());
        assertEquals(1, ToastGate.HELD.size());

        unlockAndComeBack();
        assertEquals(List.of("Unread messages"), said());
    }

    @Test
    public void the_same_words_wait_once_and_three_at_most_the_newest_in_the_order_they_came()
    {
        underThePin();
        for (final String words : new String[]{"First", "Second", "First", "Third", "Fourth"})
        {
            ToastGate.say(screen.line, words);
        }
        assertEquals(3, ToastGate.HELD.size());
        unlockAndComeBack();
        assertEquals(List.of("First", "Third", "Fourth"), said());
    }

    @Test
    public void words_that_fail_as_they_are_said_take_none_of_the_others_with_them()
    {
        underThePin();
        ToastGate.later(screen, "Could not save", ToastGate.Keep.UNTIL_UNLOCK, () -> {
            throw new IllegalStateException("the screen went");
        });
        ToastGate.say(screen.line, "Unread messages");
        unlockAndComeBack();
        assertEquals(List.of("Unread messages"), said());
    }

    @Test
    public void words_from_another_thread_are_held_or_said_on_the_main_thread()
    {
        final AtomicReference<Thread> ranOn = new AtomicReference<>();
        final Thread worker = new Thread(() -> ToastGate.later(app, "Request sent", ToastGate.Keep.UNTIL_UNLOCK,
                                                               () -> ranOn.set(Thread.currentThread())));
        worker.start();
        join(worker);
        idle();
        assertSame("said on the main thread", Looper.getMainLooper().getThread(), ranOn.get());

        ranOn.set(null);
        underThePin();
        final Thread underLock = new Thread(() -> ToastGate.later(app, "Request sent", ToastGate.Keep.UNTIL_UNLOCK,
                                                                  () -> ranOn.set(Thread.currentThread())));
        underLock.start();
        join(underLock);
        idle();
        assertEquals("nothing over the PIN", null, ranOn.get());
        assertEquals(1, ToastGate.HELD.size());
        unlockAndComeBack();
        assertSame(Looper.getMainLooper().getThread(), ranOn.get());
    }

    // ---- the composer's words and a sheet's outcome ----

    @Test
    public void the_composers_words_with_no_chat_on_screen_come_after_the_lock_within_ten_minutes()
    {
        underThePin();
        AirComposerNotice.say("Not sent: no room on the phone", true);
        idle();
        idleFor(Duration.ofSeconds(5));
        assertEquals("a toast over the lock", 0, ShadowToast.shownToastCount());
        unlockAndComeBack();
        assertEquals("past a toast's own life, within ten minutes", 1, ShadowToast.shownToastCount());
        assertEquals("Not sent: no room on the phone", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void the_words_of_a_group_wait_for_the_lock_and_go_where_the_group_is_then()
    {
        underThePin();
        AirComposerNotice.sayInGroup(GROUP_ID, "The file was not received: no room", true);
        idle();
        assertEquals("the group's words wait", 1, ToastGate.HELD.size());
        unlockAndComeBack();
        // No group on the screen then: nowhere, as with no lock.
        assertEquals(0, ShadowToast.shownToastCount());
        assertTrue(ToastGate.HELD.isEmpty());
    }

    @Test
    public void the_words_of_a_chat_wait_for_the_lock_as_words_of_a_screen()
    {
        underThePin();
        AirComposerNotice.sayInChat(PERSON_A_KEY, "The file of Ample was not received: too large", true);
        idle();
        assertEquals(1, ToastGate.HELD.size());
        assertTrue("held to stand under the chat's field if it is on the screen then",
                   ToastGate.HELD.get(0).said != null);
        unlockAndComeBack();
        // No chat on the screen then: a toast.
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("The file of Ample was not received: too large", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void words_left_for_a_conversation_coming_back_under_the_lock_wait_for_it_to_go()
    {
        final List<CharSequence> field = new ArrayList<>();
        final AirComposerNotice.Field line = (text, failed) -> field.add(text);
        AirComposerNotice.sayOnReturn("The file cannot be shown", true);
        idle();
        underThePin();
        AirComposerNotice.deliverOnReturn(line);
        assertEquals("words under a field as the PIN comes over its conversation", List.of(), field);
        idleFor(Duration.ofMillis(AirComposerNotice.RETURN_MS + 5_000L));
        assertEquals(0, ShadowToast.shownToastCount());
        unlockAndComeBack();
        assertEquals("the toast they come as, past its own life", 1, ShadowToast.shownToastCount());
        assertEquals("The file cannot be shown", ShadowToast.getTextOfLatestToast());
        AirComposerNotice.deliverOnReturn(line);
        assertEquals("said once", List.of(), field);
    }

    @Test
    public void an_outcome_for_a_sheet_waits_for_the_lock_to_stand_where_it_would_have_then()
    {
        underThePin();
        AirSheet.sayUnderOrTell(null, app, "Group photo", "Could not save the photo", true);
        assertEquals(1, ToastGate.HELD.size());
        assertTrue("held to stand under its row if it is on the screen then", ToastGate.HELD.get(0).said != null);
        unlockAndComeBack();
        // Its screen gone: a toast.
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals("Could not save the photo", ShadowToast.getTextOfLatestToast());
    }

    // ---- the band and the chat's speech ask the same ----

    @Test
    public void the_band_leaves_out_the_sender_and_the_text_from_the_start_of_the_password_page()
    {
        assertFalse(bandLocked(screen));
        final Activity page = Robolectric.buildActivity(CheckPasswordActivity.class).get();
        dispatch("dispatchActivityStarted", page);
        assertFalse("no gate is up for a lock without a PIN", AppLockHelper.isGateUp(app));
        assertTrue("the band's sender and text under the password's page", bandLocked(screen));
        dispatch("dispatchActivityStopped", page);
        assertFalse(bandLocked(screen));
    }

    @Test
    public void the_chats_speech_keeps_quiet_from_the_start_of_the_password_page()
    {
        assertTrue(AirChatSpeech.open(screen.line));
        final Activity page = Robolectric.buildActivity(CheckPasswordActivity.class).get();
        dispatch("dispatchActivityStarted", page);
        assertFalse("the chat's speech under the password's page", AirChatSpeech.open(screen.line));
        dispatch("dispatchActivityStopped", page);
        assertTrue(AirChatSpeech.open(screen.line));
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

    /** The PIN up over the screen: a lock with its PIN, raised. */
    private void underThePin()
    {
        pinLock(60);
        AppLockHelper.markGateRaised();
    }

    /** The PIN is in and the screen comes back, as from under a page in front of it; then it shows. */
    private void unlockAndComeBack()
    {
        AppLockHelper.markProcessUnlocked();
        controller.pause().resume();
        idle();
    }

    private void phoneLocked(final boolean locked)
    {
        shadowOf((KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE)).setKeyguardLocked(locked);
    }

    /** Whether the in-app band would leave out the sender and the text over {@code front}. */
    private static boolean bandLocked(final Activity front)
    {
        return ReflectionHelpers.callStaticMethod(AirBand.class, "isLocked", ClassParameter.from(Activity.class,
                                                                                                    front));
    }

    /** The lifecycle's callbacks as Android calls them, for a screen that cannot be made here in full. */
    private void dispatch(final String step, final Activity activity)
    {
        ReflectionHelpers.callInstanceMethod(Application.class, app, step,
                                             ClassParameter.from(Activity.class, activity));
    }

    /** What TalkBack was told, in order. */
    private List<String> said()
    {
        final List<String> words = new ArrayList<>();
        for (final AccessibilityEvent event : shadowOf(accessibility).getSentAccessibilityEvents())
        {
            if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                words.add(String.valueOf(event.getText().get(0)));
            }
        }
        return words;
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void idleFor(final Duration duration)
    {
        shadowOf(Looper.getMainLooper()).idleFor(duration);
    }

    private static void join(final Thread thread)
    {
        try
        {
            thread.join(5_000L);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            fail("the thread did not end");
        }
    }
}
