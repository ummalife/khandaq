package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md): what an accessibility service is given by the state line of the
 * call screen, on a device: every change of the line, each with the line's node as the service reads it on the change
 * (a screen reader speaks a change of a live region by its node). The line stands in the app's first screen with no
 * call, since the call screen would ask for the microphone: the words, then the timer as the call is up, a tick a
 * second. UDP and the local network are off before the app's first start; no profile is made.
 */
@RunWith(AndroidJUnit4.class)
public class CallStateSpeechDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;
    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    private static String lineId;
    private TextView line;

    /** A change of the line, and its node as the service read it then. */
    private static final class Seen
    {
        final long at;
        final int live;
        final String description;
        final String text;

        Seen(final long at, final AccessibilityNodeInfo node)
        {
            this.at = at;
            this.live = node.getLiveRegion();
            this.description = (node.getContentDescription() == null) ? "" : node.getContentDescription().toString();
            this.text = String.valueOf(node.getText());
        }

        @Override
        public String toString()
        {
            return "+" + at + " live=" + live + " '" + description + "' '" + text + "'";
        }
    }

    @BeforeClass
    public static void theNetworkOff()
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ui.setServiceInfo(info);
        app = instr.getTargetContext();
        lineId = app.getResources().getResourceName(R.id.right_left_text_1);
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
    }

    /** The app's first screen, opened for the test: the runner finishes every screen as a test starts. */
    @Before
    public void theAppInFront()
    {
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        assertNotNull("a screen of the app that stays in front", steady());
        assertTrue("accessibility on in the app", waitFor(() -> onMain(
                () -> ((AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE)).isEnabled()),
                                                         10_000L));
    }

    @After
    public void lineAway()
    {
        ui.setOnAccessibilityEventListener(null);
        if (line != null)
        {
            instr.runOnMainSync(() -> {
                if (line.getParent() instanceof ViewGroup)
                {
                    ((ViewGroup) line.getParent()).removeView(line);
                }
            });
        }
    }

    @Test
    public void the_line_says_connected_once_as_the_call_is_up_and_never_its_time()
    {
        final String connected = app.getString(R.string.air_call_connected);
        final Activity screen = steady();
        assertNotNull("a screen of the app that stays in front", screen);
        Log.i(TAG, "call speech: the line goes into " + screen.getClass().getSimpleName());
        final CallStateSpeech speech = onMain(() -> {
            line = new TextView(screen);
            line.setId(R.id.right_left_text_1);
            line.setText(app.getString(R.string.air_call_calling));
            screen.addContentView(line, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                     ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                     Gravity.CENTER));
            final CallStateSpeech words = new CallStateSpeech(line, connected);
            words.state(false);
            return words;
        });
        assertTrue("the line in the window", waitFor(() -> node() != null, 10_000L));
        final List<Seen> seen = new ArrayList<>();
        final long t0 = SystemClock.uptimeMillis();
        ui.setOnAccessibilityEventListener(event -> {
            if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            {
                return;
            }
            final AccessibilityNodeInfo node = event.getSource();
            if ((node != null) && lineId.equals(node.getViewIdResourceName()))
            {
                final Seen s = new Seen(SystemClock.uptimeMillis() - t0, node);
                synchronized (seen)
                {
                    seen.add(s);
                }
            }
        });
        // The words stand: what is seen from here on follows them.
        SystemClock.sleep(1500L);
        final int before;
        synchronized (seen)
        {
            before = seen.size();
        }
        final long up = SystemClock.uptimeMillis() - t0;
        instr.runOnMainSync(() -> {
            speech.state(true);
            line.setText("0:00");
        });
        for (int second = 1; second <= 6; second++)
        {
            SystemClock.sleep(1000L);
            final String time = "0:0" + second;
            instr.runOnMainSync(() -> {
                speech.state(true);
                line.setText(time);
            });
        }
        SystemClock.sleep(1500L);
        ui.setOnAccessibilityEventListener(null);
        final List<Seen> after;
        synchronized (seen)
        {
            after = new ArrayList<>(seen.subList(before, seen.size()));
        }
        Log.i(TAG, "call speech: up at +" + up + ", " + after.size() + " changes of the line");
        for (final Seen s : after)
        {
            Log.i(TAG, "call speech: " + s);
        }
        assertTrue("the line stayed in its window", onMain(() -> line.isAttachedToWindow()));
        // What a screen reader speaks: the changes of the line while it is a live region.
        final List<Seen> said = new ArrayList<>();
        int told = 0;
        for (final Seen s : after)
        {
            if (s.live != NONE)
            {
                said.add(s);
                assertFalse("nothing said with no description: " + after, s.description.isEmpty());
            }
            else if (s.at > up + CallStateSpeech.SAYING_MS)
            {
                told++;
            }
        }
        // A change of the line goes out from it alone only when nothing else in its window changed at that moment.
        Log.i(TAG, "call speech: " + told + " changes after Connected reached the service as no live region");
        assertEquals("one change of the line said: " + after, 1, said.size());
        assertEquals(connected, said.get(0).description);
        assertTrue("said as the call is up: " + said.get(0), said.get(0).at - up < 1000L);
        final AccessibilityNodeInfo end = node();
        assertNotNull(end);
        end.refresh();
        assertEquals("no live region in the end", NONE, end.getLiveRegion());
        assertNull("no description in the end", end.getContentDescription());
        assertEquals("its time", "0:06", String.valueOf(end.getText()));
        assertFalse(onMain(speech::waiting));
    }

    // ---- plumbing ----

    /** The line in the active window, as the service reads it. */
    private static AccessibilityNodeInfo node()
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        if (root == null)
        {
            return null;
        }
        final List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByViewId(lineId);
        return found.isEmpty() ? null : found.get(0);
    }

    /**
     * A screen of the app that stays in front: the same one resumed for three seconds, never the start's trampoline
     * (StartMainActivityWrapper), which hands on to the next screen and goes.
     */
    private static Activity steady()
    {
        Activity last = null;
        long since = 0L;
        final long end = SystemClock.uptimeMillis() + 60_000L;
        while (SystemClock.uptimeMillis() < end)
        {
            final Activity now = resumed();
            if ((now == null) || (now instanceof StartMainActivityWrapper))
            {
                last = null;
            }
            else if (now != last)
            {
                last = now;
                since = SystemClock.uptimeMillis();
            }
            else if (SystemClock.uptimeMillis() - since >= 3000L)
            {
                return now;
            }
            SystemClock.sleep(250L);
        }
        return null;
    }

    private static Activity resumed()
    {
        return onMain(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                return a;
            }
            return null;
        });
    }

    /**
     * What {@code what} gives on the main thread. No assertion runs there: one that failed would end the app's process,
     * and the run with it.
     */
    private static <T> T onMain(final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        instr.runOnMainSync(() -> got.set(what.get()));
        return got.get();
    }

    private static boolean waitFor(final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(200L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
