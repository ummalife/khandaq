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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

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
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1, docs/SPOKEN.md section 6): a line said once (SpokenOnce) tells nothing
 * while a lock holds words (ToastGate.holdsWords), its own live region either, and its words wait for the lock to go:
 * said once then, within ToastGate.UNTIL_UNLOCK_MS, only if nothing was said, held or ended on it since, it is on the
 * screen and it shows what it showed. A line of a lock's own page and the call's line speak over the lock. Every
 * other live region of the app is as quiet (SpokenOnce.quietUnderLock, which AirErrorDetails keeps). On views of the
 * framework in a window, with every event of them as it goes out to the window, as a field's note is made
 * (AirStepKit.fieldNote: a polite live region kept quiet): the unit tests run without the app's resources, which the
 * note's colours come from. Where each live region of the app is kept quiet, and that AirUi.sayOnLine announces
 * through the lock's gate, is LockHoldsWordsSitesTest's and SpokenWiringTest's.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): when a change of a live region goes out is the framework's.
@Config(sdk = {30, 32, 33, 34}, application = Application.class)
public class SpokenOnceLockTest
{
    private static final String WORDS = "2 of 3";
    private static final String SHOWN = "2 / 3";

    /** A screen of ours: a column in a frame that keeps every event of its views as it goes out to the window. */
    public static class Screen extends Activity
    {
        final List<AccessibilityEvent> sent = new ArrayList<>();
        LinearLayout column;
        TextView line;

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            final FrameLayout root = new FrameLayout(this)
            {
                @Override
                public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
                {
                    final AccessibilityEvent copy = AccessibilityEvent.obtain(event);
                    copy.setSource(child);
                    sent.add(copy);
                    return super.requestSendAccessibilityEvent(child, event);
                }
            };
            column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            line = new TextView(this);
            line.setText(SHOWN);
            column.addView(line);
            root.addView(column);
            setContentView(root);
        }
    }

    private Application app;
    private SharedPreferences prefs;
    private ActivityController<Screen> controller;
    private Screen screen;
    private AccessibilityManager accessibility;
    private Handler handlerBefore;
    private Context contextBefore;
    private int seen;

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
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = app;
        controller = Robolectric.buildActivity(Screen.class).setup();
        controller.windowFocusChanged(true);
        screen = controller.get();
        accessibility = ShadowAccessibilityManager.getInstance(screen);
        shadowOf(accessibility).setEnabled(true);
        idle(0L);
        assertTrue("the line is on the screen", ToastGate.onScreen(screen.line));
        assertFalse("no lock holds words", ToastGate.holdsWords(screen));
        mark();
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
    }

    // ---- a line said once ----

    @Test
    public void under_the_pin_a_line_tells_nothing_and_says_its_words_once_the_screen_is_back()
    {
        final SpokenOnce spoken = new SpokenOnce(screen.line);
        underThePin();
        spoken.say(WORDS);
        idle(0L);
        assertEquals("nothing of the line under the PIN: " + since(), 0, since().size());
        assertNull("not described as the words", screen.line.getContentDescription());
        assertEquals("no live region", View.ACCESSIBILITY_LIVE_REGION_NONE, screen.line.getAccessibilityLiveRegion());
        assertEquals("the words wait", 1, ToastGate.HELD.size());

        unlockAndComeBack();
        assertEquals("said once the screen is back: " + since(), List.of(WORDS), told());
        idle(SpokenOnce.SAYING_MS + 100L);
        assertFalse("the words' time is over", spoken.saying());
        controller.pause().resume();
        idle(SpokenOnce.SAYING_MS);
        assertEquals("said once: " + since(), List.of(WORDS), told());
    }

    @Test
    public void the_words_wait_from_the_start_of_a_page_of_a_lock_and_while_the_phone_is_locked()
    {
        final SpokenOnce spoken = new SpokenOnce(screen.line);
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        controller.pause();
        dispatch("dispatchActivityStarted", page);
        spoken.say(WORDS);
        idle(0L);
        assertEquals("nothing of the line under the page: " + since(), 0, since().size());
        dispatch("dispatchActivityResumed", page);
        dispatch("dispatchActivityPaused", page);
        controller.resume();
        idle(0L);
        assertEquals("nothing while the page is still there: " + since(), 0, since().size());
        dispatch("dispatchActivityStopped", page);
        idle(0L);
        assertEquals("said as the page stops: " + since(), List.of(WORDS), told());
        dispatch("dispatchActivityDestroyed", page);
        idle(SpokenOnce.SAYING_MS + 100L);

        mark();
        phoneLocked(true);
        spoken.say(WORDS);
        controller.pause().resume();
        idle(0L);
        assertEquals("nothing on the phone's lock screen: " + since(), 0, since().size());
        phoneLocked(false);
        controller.pause().resume();
        idle(0L);
        assertEquals("said once the phone is unlocked: " + since(), List.of(WORDS), told());
    }

    @Test
    public void words_said_again_held_or_ended_since_are_not_said_after_the_lock()
    {
        final SpokenOnce spoken = new SpokenOnce(screen.line);
        underThePin();
        spoken.say("1 of 3");
        spoken.say(WORDS);
        unlockAndComeBack();
        assertEquals("the newest words alone: " + since(), List.of(WORDS), told());
        idle(SpokenOnce.SAYING_MS + 100L);

        mark();
        underThePin();
        spoken.say(WORDS);
        spoken.end();
        unlockAndComeBack();
        assertEquals("ended: " + since(), List.of(), told());

        underThePin();
        spoken.say(WORDS);
        spoken.hold();
        unlockAndComeBack();
        idle(SpokenOnce.SAYING_MS + 100L);
        assertEquals("held for other words: " + since(), List.of(), told());
    }

    @Test
    public void words_whose_line_left_the_screen_or_shows_other_text_are_not_said_after_the_lock()
    {
        final SpokenOnce spoken = new SpokenOnce(screen.line);
        underThePin();
        spoken.say(WORDS);
        screen.line.setVisibility(View.GONE);
        unlockAndComeBack();
        assertNull("not described as the words", screen.line.getContentDescription());
        screen.line.setVisibility(View.VISIBLE);
        idle(SpokenOnce.SAYING_MS);
        assertEquals("gone from the screen: " + since(), List.of(), told());

        underThePin();
        spoken.say(WORDS);
        screen.line.setText("3 / 3");
        unlockAndComeBack();
        assertEquals("it shows other words: " + since(), List.of(), told());
    }

    @Test
    public void words_wait_ten_minutes_at_most()
    {
        final SpokenOnce spoken = new SpokenOnce(screen.line);
        underThePin();
        spoken.say(WORDS);
        idle(Duration.ofMinutes(9).toMillis());
        unlockAndComeBack();
        assertEquals("within the ten minutes: " + since(), List.of(WORDS), told());
        idle(SpokenOnce.SAYING_MS + 100L);

        mark();
        underThePin();
        spoken.say(WORDS);
        idle(ToastGate.UNTIL_UNLOCK_MS + 1_000L);
        unlockAndComeBack();
        assertEquals("past the ten minutes: " + since(), List.of(), told());
    }

    @Test
    public void a_lines_own_live_region_tells_nothing_under_the_lock()
    {
        // A field's note: a live region of its own, which says its words through SpokenOnce too (AirUi.sayOnLine).
        screen.line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        new SpokenOnce(screen.line);
        underThePin();
        mark();
        screen.line.setText("Too short");
        idle(0L);
        assertEquals("no change of it under the PIN: " + since(), 0, changes(since()));

        unlockAndComeBack();
        mark();
        screen.line.setText("Too long");
        idle(0L);
        assertTrue("its changes told with no lock: " + since(), changes(since()) > 0);
    }

    // ---- over the lock ----

    @Test
    public void a_line_of_a_locks_own_page_speaks_over_its_lock()
    {
        final Activity page = Robolectric.buildActivity(PinActivity.class).get();
        dispatch("dispatchActivityStarted", page);
        assertTrue("the PIN's page holds words", ToastGate.holdsWords(screen));
        final TextView refusal = new TextView(page);
        refusal.setText(WORDS);
        screen.column.addView(refusal);
        assertTrue("a line of the PIN's page", ToastGate.onLockPage(refusal));
        assertFalse("a line of a screen of ours", ToastGate.onLockPage(screen.line));
        idle(0L);
        mark();
        new SpokenOnce(refusal).say(WORDS);
        idle(0L);
        assertEquals("said at once on its page: " + since(), List.of(WORDS), told());

        // A field's note of the page (AirStepKit.fieldNote), quiet as every note under a lock but on its page.
        final TextView note = fieldNote(page);
        screen.column.addView(note);
        idle(SpokenOnce.SAYING_MS + 100L);
        mark();
        note.setText("Wrong PIN");
        idle(0L);
        assertTrue("its changes told on its page: " + since(), changes(since()) > 0);

        // What its screen says by itself (ToastGate.say), as the fallback of AirUi.sayOnLine: at once.
        ToastGate.say(refusal, "Wait 30 seconds");
        assertEquals("announced at once on its page", List.of("Wait 30 seconds"), announced());
        assertTrue("nothing waits", ToastGate.HELD.isEmpty());
        dispatch("dispatchActivityStopped", page);
    }

    @Test
    public void the_calls_line_says_connected_over_the_lock()
    {
        final CallStateSpeech speech = new CallStateSpeech(screen.line, "Connected");
        speech.state(false);
        underThePin();
        speech.state(true);
        idle(0L);
        assertEquals("the call screen comes over the lock (docs/DESIGN-spaces.md 9.4): " + since(),
                     List.of("Connected"), told());
        assertTrue("nothing waits", ToastGate.HELD.isEmpty());
    }

    // ---- the other live regions ----

    @Test
    public void a_live_region_kept_quiet_tells_nothing_under_a_lock_and_all_with_none()
    {
        final TextView count = new TextView(screen);
        count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        SpokenOnce.quietUnderLock(count);
        screen.column.addView(count);
        idle(0L);
        mark();
        count.setText("2 chosen");
        idle(0L);
        assertTrue("told with no lock: " + since(), changes(since()) > 0);

        underThePin();
        mark();
        count.setText("3 chosen");
        idle(0L);
        assertEquals("nothing under the PIN: " + since(), 0, changes(since()));
        count.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_CLICKED);
        assertEquals("but its changes: the answer to a touch goes out: " + since(), 1,
                     of(AccessibilityEvent.TYPE_VIEW_CLICKED, since()));

        unlockAndComeBack();
        mark();
        count.setText("4 chosen");
        idle(0L);
        assertTrue("told again once the lock is gone: " + since(), changes(since()) > 0);
    }

    @Test
    public void the_details_of_a_failure_keep_a_notes_quiet_and_give_it_back()
    {
        final TextView note = fieldNote(screen);
        note.setText("At least 8 characters");
        screen.column.addView(note);
        AirErrorDetails.attach(note, "E-1234");
        idle(0L);
        underThePin();
        mark();
        note.setText("Not saved. Details");
        idle(0L);
        assertEquals("nothing under the PIN with its Details: " + since(), 0, changes(since()));

        AirErrorDetails.attach(note, null);
        mark();
        note.setText("At least 8 characters");
        idle(0L);
        assertEquals("nothing under the PIN once its Details went: " + since(), 0, changes(since()));

        unlockAndComeBack();
        AirErrorDetails.attach(note, "E-1234");
        mark();
        note.setText("Not saved again. Details");
        idle(0L);
        assertTrue("told with no lock, with its Details: " + since(), changes(since()) > 0);
    }

    @Test
    public void the_details_of_a_failure_keep_a_line_said_once_quiet()
    {
        // A note that said its words (AirUi.sayOnLine: SpokenOnce's delegate in the filter's place), then its Details.
        final TextView note = fieldNote(screen);
        screen.column.addView(note);
        final SpokenOnce spoken = new SpokenOnce(note);
        AirErrorDetails.attach(note, "E-1234");
        idle(0L);
        underThePin();
        mark();
        note.setText("Not saved. Details");
        spoken.say("Not saved. Details");
        idle(0L);
        assertEquals("nothing under the PIN with its Details: " + since(), 0, changes(since()));
        assertNull("not described as the words", note.getContentDescription());

        unlockAndComeBack();
        assertEquals("said once the screen is back: " + since(), List.of("Not saved. Details"), told());
    }

    // ---- helpers ----

    /** A field's note as AirStepKit.fieldNote makes it, but its colours and type: a polite live region kept quiet. */
    private static TextView fieldNote(final Context context)
    {
        final TextView note = new TextView(context);
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        SpokenOnce.quietUnderLock(note);
        return note;
    }

    /** The PIN up over the screen: a lock with its PIN, raised. */
    private void underThePin()
    {
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.savePin(app, "4590");
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 60).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
             .commit();
        AppLockHelper.markGateRaised();
        assertTrue("the PIN holds words", ToastGate.holdsWords(screen));
    }

    /** The PIN is in and the screen comes back, as from under a page in front of it; then it shows. */
    private void unlockAndComeBack()
    {
        AppLockHelper.markProcessUnlocked();
        controller.pause().resume();
        idle(0L);
    }

    private void phoneLocked(final boolean locked)
    {
        shadowOf((KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE)).setKeyguardLocked(locked);
    }

    /** The lifecycle's callbacks as Android calls them, for a page of a lock that cannot be made here in full. */
    private void dispatch(final String step, final Activity activity)
    {
        ReflectionHelpers.callInstanceMethod(Application.class, app, step,
                                             ClassParameter.from(Activity.class, activity));
    }

    private void mark()
    {
        seen = screen.sent.size();
    }

    /** The events of the screen's views since the mark. */
    private List<AccessibilityEvent> since()
    {
        return new ArrayList<>(screen.sent.subList(seen, screen.sent.size()));
    }

    /** What a screen reader speaks since the mark: each change of a live region that tells a description. */
    private List<String> told()
    {
        final List<String> words = new ArrayList<>();
        for (final AccessibilityEvent event : since())
        {
            if ((event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                && ((event.getContentChangeTypes() & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
                && (event.getContentDescription() != null))
            {
                words.add(event.getContentDescription().toString());
            }
        }
        return words;
    }

    /** How many changes of a view's content went out. */
    private static int changes(final List<AccessibilityEvent> events)
    {
        return of(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, events);
    }

    /** How many events of the type went out. */
    private static int of(final int type, final List<AccessibilityEvent> events)
    {
        int n = 0;
        for (final AccessibilityEvent event : events)
        {
            if (event.getEventType() == type)
            {
                n++;
            }
        }
        return n;
    }

    /** What was announced (View.announceForAccessibility), in order. */
    private List<String> announced()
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

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
