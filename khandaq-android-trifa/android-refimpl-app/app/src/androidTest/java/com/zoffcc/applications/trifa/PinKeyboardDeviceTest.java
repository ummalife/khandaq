package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static com.zoffcc.applications.trifa.PinActivityDeviceTest.type;
import static com.zoffcc.applications.trifa.PinActivityDeviceTest.waitForWords;
import static com.zoffcc.applications.trifa.PinActivityDeviceTest.waitUntilClosed;
import static com.zoffcc.applications.trifa.SpokenLineDeviceTest.READER;
import static com.zoffcc.applications.trifa.SpokenLineDeviceTest.caughtUp;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (accessibility, 22.12.2026; docs/DESIGN-spaces.md 7.4): the PIN screen on a device with a hardware keyboard
 * and with a screen reader. The keyboard's keys come through the window's input out of touch mode, as after a PIN typed
 * on a keyboard before; the screen reader is the test's own UiAutomation, which hears what the app announces, the new
 * titles of its panes and the changes of its live regions, the ways a change is said since accessibility A
 * (docs/SPOKEN.md section 4). Each test makes a lock of six digits and ends without a lock.
 */
@RunWith(AndroidJUnit4.class)
public class PinKeyboardDeviceTest
{
    private static final String PIN = "582039";
    private static final long ANSWER_MS = 20_000L;

    private final List<String> said = new ArrayList<>();
    private Instrumentation instrumentation;
    private Context context;
    @Nullable
    private UiAutomation listening;

    @Before
    public void aLockOfSixDigits()
    {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        AppLockHelper.vaultOn = true;
        AppLockHelper.clearPin(context);
        final LockVault.Slot made = AppLockHelper.lockSession(context).make(PIN, LockVault.FORMAT_SIX);
        assertNotNull(made);
        made.wipe();
    }

    @After
    public void takeTheLockAway()
    {
        if (listening != null)
        {
            listening.setOnAccessibilityEventListener(null);
        }
        instrumentation.setInTouchMode(true);
        AppLockHelper.clearPin(context);
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    @Test
    public void out_of_touch_mode_the_first_focus_is_on_a_key()
    {
        instrumentation.setInTouchMode(false);
        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            instrumentation.waitForIdleSync();
            final String focus = read(lock, a -> named(a.getCurrentFocus()));
            assertTrue("the first focus is on key 1, where it shows; it is on " + focus,
                       read(lock, a -> a.getCurrentFocus() != null && a.getCurrentFocus() == key(a, "1")));
        }
    }

    @Test
    public void a_pin_typed_on_a_keyboard_opens_the_lock()
    {
        instrumentation.setInTouchMode(false);
        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            instrumentation.waitForIdleSync();
            keys(PIN);
            // Before, the first digit moved the focus and was lost: five digits stood, and the lock waited for a sixth.
            waitUntilClosed(lock);
        }
    }

    @Test
    public void after_a_wrong_try_the_focus_is_back_on_its_key()
    {
        instrumentation.setInTouchMode(false);
        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            instrumentation.waitForIdleSync();
            // On key 1, as a keyboard's user puts it there (the first focus is the test above).
            lock.onActivity(a -> key(a, "1").requestFocus());
            keys("000000");
            waitForWords(R.string.air_pin_wrong);
            waitUntil(ANSWER_MS, "the keys come back", () -> read(lock, a -> key(a, "1").isEnabled()));
            instrumentation.waitForIdleSync();
            assertTrue("the focus is back on key 1; it is on " + read(lock, a -> named(a.getCurrentFocus())),
                       read(lock, a -> a.getCurrentFocus() == key(a, "1")));
        }
    }

    @Test
    public void change_pin_says_the_step_of_the_new_pin()
    {
        listen();
        final String fresh = context.getString(R.string.air_lock_new_pin);
        final String repeat = context.getString(R.string.air_pin_repeat_title);
        try (ActivityScenario<PinActivity> change = ActivityScenario.launchActivityForResult(
                screen(PinActivity.MODE_CHANGE)))
        {
            type(PIN);
            waitForWords(R.string.air_lock_new_pin);
            waitUntil(5_000L, "'" + fresh + "' said", () -> heard(fresh) == 1);
            type("907316");
            waitForWords(R.string.air_pin_repeat_title);
            waitUntil(5_000L, "'" + repeat + "' said", () -> heard(repeat) == 1);
            type("907316");
            assertEquals(Activity.RESULT_OK, change.getResult().getResultCode());
        }
        caughtUp(instrumentation);
        assertEquals("each step once: " + saidSoFar(), 1, heard(fresh));
        assertEquals("each step once: " + saidSoFar(), 1, heard(repeat));
    }

    /**
     * The refusal under the keys says its words once each time it shows them, by the line itself (AirUi.sayOnLine),
     * and the same words the second time too: a live region is silent when its text stays as it was. Before, the
     * line was announced and changed as a live region besides, the words twice and more each time.
     */
    @Test
    public void a_wrong_pin_twice_is_said_once_each_time()
    {
        listen();
        final String wrong = context.getString(R.string.air_pin_wrong);
        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            for (int shown = 1; shown <= 2; shown++)
            {
                type("000000");
                waitForWords(R.string.air_pin_wrong);
                final int times = shown;
                waitUntil(5_000L, "'" + wrong + "' said after wrong try " + shown, () -> heard(wrong) >= times);
                // All that is told of a show has come once the line has said its words.
                SystemClock.sleep(SpokenOnce.SAYING_MS + 1_000L);
                caughtUp(instrumentation);
                assertEquals("once each time it shows: " + saidSoFar(), shown, heard(wrong));
                // The answer of a try comes 600 ms after its last key at the earliest; the keys wait for it.
                SystemClock.sleep(PinActivity.ANSWER_FLOOR_MS + 400);
            }
        }
    }

    @Test
    public void the_end_of_a_wait_is_said()
    {
        listen();
        final String wait = context.getString(R.string.air_lock_wait, "\u0000").split("\u0000")[0];
        final String title = context.getString(R.string.air_pin_enter_title);
        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            for (int i = 1; i <= 4; i++)
            {
                type("000000");
                waitForWords(R.string.air_pin_wrong);
                // The answer of a try comes 600 ms after its last key at the earliest; the keys wait for it.
                SystemClock.sleep(PinActivity.ANSWER_FLOOR_MS + 400);
            }
            // The fifth wrong try: a wait of 30 seconds, said once.
            type("000000");
            waitUntil(ANSWER_MS, "the wait said", () -> first(wait) >= 0);
            final int began = first(wait);
            waitUntil(45_000L, "'" + title + "' said when the wait ended", () -> saidAfter(began, title));
            assertTrue("the keys work again", read(lock, a -> key(a, "1").isEnabled()));
        }
    }

    private Intent screen(final String mode)
    {
        return new Intent(context, PinActivity.class).putExtra(PinActivity.EXTRA_MODE, mode);
    }

    /** Digits as a hardware keyboard sends them, through the window's input. */
    private void keys(final String digits)
    {
        for (int i = 0; i < digits.length(); i++)
        {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_0 + digits.charAt(i) - '0');
        }
    }

    /** What the page has, read on its own thread. */
    private static <T> T read(final ActivityScenario<PinActivity> lock, final Function<PinActivity, T> what)
    {
        final AtomicReference<T> value = new AtomicReference<>();
        lock.onActivity(a -> value.set(what.apply(a)));
        return value.get();
    }

    /** The key of a digit: its words are the digit itself in English. */
    @Nullable
    private static View key(final Activity activity, final String digit)
    {
        return find(activity.getWindow().getDecorView(), digit);
    }

    @Nullable
    private static View find(final View view, final String words)
    {
        if (view instanceof TextView && view.isClickable() && words.contentEquals(((TextView) view).getText()))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = find(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    private static String named(@Nullable final View view)
    {
        if (view == null)
        {
            return "nothing";
        }
        final CharSequence words = view instanceof TextView ? ((TextView) view).getText()
                                                            : view.getContentDescription();
        return view.getClass().getSimpleName() + (words == null ? "" : " '" + words + "'");
    }

    /**
     * The test hears the app's announcements, the new titles of its panes and the changes of its live regions as a
     * screen reader does, a live region by its words then (its description, else its text): the words of the line
     * under the input are said by the line itself (AirUi.sayOnLine). Its nodes are read off the main thread, all in
     * the order they come (SpokenLineDeviceTest.READER). The app knows that one listens.
     */
    private void listen()
    {
        listening = instrumentation.getUiAutomation();
        listening.setOnAccessibilityEventListener(event -> {
            final boolean pane = (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                                 && ((event.getContentChangeTypes()
                                      & (AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED
                                         | AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE)) != 0);
            final boolean live = event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
            if ((event.getEventType() != AccessibilityEvent.TYPE_ANNOUNCEMENT) && !pane && !live)
            {
                return;
            }
            final AccessibilityEvent heard = AccessibilityEvent.obtain(event);
            READER.execute(() -> {
                final String words = live ? liveWords(heard.getSource()) : TextUtils.join("", heard.getText());
                if (words != null)
                {
                    synchronized (said)
                    {
                        said.add(words);
                    }
                }
            });
        });
        final AccessibilityManager manager = (AccessibilityManager) context.getSystemService(
                Context.ACCESSIBILITY_SERVICE);
        waitUntil(5_000L, "accessibility on for the app", manager::isEnabled);
    }

    /** The words of a live region as a screen reader reads it on its change: its description, else its text. */
    @Nullable
    private static String liveWords(@Nullable final AccessibilityNodeInfo node)
    {
        if ((node == null) || (node.getLiveRegion() == View.ACCESSIBILITY_LIVE_REGION_NONE))
        {
            return null;
        }
        final CharSequence words = TextUtils.isEmpty(node.getContentDescription()) ? node.getText()
                                                                                   : node.getContentDescription();
        return TextUtils.isEmpty(words) ? null : words.toString();
    }

    private int heard(final String words)
    {
        synchronized (said)
        {
            int n = 0;
            for (final String one : said)
            {
                if (one.equals(words))
                {
                    n++;
                }
            }
            return n;
        }
    }

    /** The place of the first announcement that begins with these words, or -1. */
    private int first(final String begins)
    {
        synchronized (said)
        {
            for (int i = 0; i < said.size(); i++)
            {
                if (said.get(i).startsWith(begins))
                {
                    return i;
                }
            }
            return -1;
        }
    }

    private boolean saidAfter(final int at, final String words)
    {
        synchronized (said)
        {
            for (int i = at + 1; i < said.size(); i++)
            {
                if (said.get(i).equals(words))
                {
                    return true;
                }
            }
            return false;
        }
    }

    private String saidSoFar()
    {
        synchronized (said)
        {
            return said.toString();
        }
    }

    private void waitUntil(final long ms, final String what, final BooleanSupplier check)
    {
        final long until = SystemClock.uptimeMillis() + ms;
        while (!check.getAsBoolean())
        {
            if (SystemClock.uptimeMillis() > until)
            {
                fail(what + " within " + ms + " ms; said: " + saidSoFar());
            }
            SystemClock.sleep(100);
        }
    }
}
