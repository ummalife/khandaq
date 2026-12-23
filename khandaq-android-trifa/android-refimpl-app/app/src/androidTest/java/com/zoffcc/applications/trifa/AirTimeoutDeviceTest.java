package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-05 and A-15, WCAG 2.2.1 Timing Adjustable): on a device, what goes by itself stays the time
 * asked in the system's "Time to take action": the secure settings of the time for reading and the time for acting,
 * set by the shell for each test and put back after it as they were. The words under a field (an AirComposerNotice
 * on a line in the app's first screen) stay the time asked for reading, with Details the time asked for acting, and
 * go then; with nothing asked they go after their own 6 s. A video's controls stay while TalkBack is on (the touch
 * exploration the test's UiAutomation asks for), and take the time asked for acting otherwise. UDP and the local
 * network are off before the app's first start; no profile is made.
 */
@RunWith(AndroidJUnit4.class)
public class AirTimeoutDeviceTest
{
    private static final String PKG = "com.khandaq.messenger";
    private static final String READ = "accessibility_non_interactive_ui_timeout_ms";
    private static final String ACT = "accessibility_interactive_ui_timeout_ms";
    /** The times asked here: longer than the words' own 6 s and 12 s, short enough for a test. */
    private static final int READ_MS = 9000;
    private static final int ACT_MS = 16000;
    /** Media3's own time for the controls of a video (PlayerControlView.DEFAULT_SHOW_TIMEOUT_MS). */
    private static final long CONTROLS_MS = 5000L;
    /** How late an end may come after its time on a busy emulator. */
    private static final long LATE_MS = 1500L;

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    private static AccessibilityManager manager;

    @Nullable
    private String readBefore;
    @Nullable
    private String actBefore;
    @Nullable
    private LinearLayout column;

    @BeforeClass
    public static void theNetworkOff()
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        app = instr.getTargetContext();
        manager = (AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE);
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
    }

    /**
     * The settings as they were, and the app's first screen opened: the runner finishes every screen as a test
     * starts.
     */
    @Before
    public void theAppInFront()
    {
        readBefore = shell("settings get secure " + READ).trim();
        actBefore = shell("settings get secure " + ACT).trim();
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        assertNotNull("a screen of the app that stays in front", steady());
    }

    @After
    public void theSettingsBack()
    {
        try
        {
            spoken(false);
            if (column != null)
            {
                instr.runOnMainSync(() -> {
                    if (column.getParent() instanceof ViewGroup)
                    {
                        ((ViewGroup) column.getParent()).removeView(column);
                    }
                });
            }
        }
        finally
        {
            putBack(READ, readBefore);
            putBack(ACT, actBefore);
        }
    }

    @Test
    public void the_system_gives_the_times_asked()
    {
        ask(READ_MS, ACT_MS);
        assertEquals(READ_MS, onMain(() -> AirTimeout.recommendedMs(app, 6000L, false)).longValue());
        assertEquals(ACT_MS, onMain(() -> AirTimeout.recommendedMs(app, 12000L, true)).longValue());
        assertEquals(READ_MS, onMain(() -> AirComposerNotice.stayMs(app, false)).longValue());
        assertEquals(ACT_MS, onMain(() -> AirComposerNotice.stayMs(app, true)).longValue());
        assertEquals(ACT_MS, onMain(() -> AirTimeout.recommendedMs(app, AirBandRule.BAND_MS, true)).longValue());
    }

    @Test
    public void the_words_under_a_field_stay_the_time_asked_and_go_then()
    {
        final AtomicInteger restored = new AtomicInteger();
        final AirComposerNotice notice = noticeInTheApp(restored);

        ask(READ_MS, ACT_MS);
        assertEnds("the words", notice, restored, 1, () -> notice.show("The file is too big", false), READ_MS);
        assertEnds("the words with Details", notice, restored, 2, () -> notice.show("Not sent", true, "E-104"),
                   ACT_MS);

        ask(0, 0);
        assertEnds("the words with nothing asked", notice, restored, 3,
                   () -> notice.show("The file is too big", false), AirComposerNotice.SHOW_MS);
    }

    @Test
    public void a_videos_controls_stay_while_talkback_is_on_and_take_the_time_asked_otherwise()
    {
        ask(READ_MS, ACT_MS);
        spoken(false);
        assertEquals(ACT_MS, onMain(() -> AirTimeout.controlsMs(app, CONTROLS_MS)).longValue());
        spoken(true);
        assertEquals(AirTimeout.STAYS, onMain(() -> AirTimeout.controlsMs(app, CONTROLS_MS)).longValue());
        // From Android 10 the words with Details keep to the time asked under TalkBack too (Material's Snackbar).
        assertEquals(ACT_MS, onMain(() -> AirComposerNotice.stayMs(app, true)).longValue());
        spoken(false);
        assertEquals(ACT_MS, onMain(() -> AirTimeout.controlsMs(app, CONTROLS_MS)).longValue());
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /**
     * Shows the words and waits for their end: they still stand at their time less {@link #LATE_MS}, and the line is
     * given back (the {@code count}th time) no sooner than their time and no later than {@link #LATE_MS} after it.
     */
    private static void assertEnds(final String what, final AirComposerNotice notice, final AtomicInteger restored,
                                   final int count, final Runnable show, final long ms)
    {
        final long shownAt = onMain(() -> {
            show.run();
            return SystemClock.uptimeMillis();
        });
        SystemClock.sleep(Math.max(0L, shownAt + ms - LATE_MS - SystemClock.uptimeMillis()));
        assertTrue(what + " still stand before their time", onMain(notice::isShown));
        assertEquals(what + ": the line not given back yet", count - 1, restored.get());
        assertTrue(what + " gone after their time",
                   waitFor(() -> !onMain(notice::isShown), shownAt + ms + LATE_MS - SystemClock.uptimeMillis()));
        final long endedAt = SystemClock.uptimeMillis();
        assertEquals(what + ": the line given back once", count, restored.get());
        assertTrue(what + " gone " + (endedAt - shownAt) + " ms after they came, not before " + ms,
                   endedAt - shownAt >= ms);
    }

    /** A line under a field and its dot, in a row of the app's first screen, with a notice of its own. */
    private AirComposerNotice noticeInTheApp(final AtomicInteger restored)
    {
        final Activity screen = resumed();
        assertNotNull("the app's screen still in front", screen);
        return onMain(() -> {
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            final LinearLayout row = new LinearLayout(screen);
            row.setOrientation(LinearLayout.HORIZONTAL);
            final View dot = new View(screen);
            row.addView(dot, new LinearLayout.LayoutParams(12, 12));
            final TextView line = new TextView(screen);
            line.setText("Message");
            row.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.WRAP_CONTENT));
            column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.CENTER));
            return new AirComposerNotice(line, dot, () -> {
                restored.incrementAndGet();
                line.setText("Message");
            });
        });
    }

    /** The times for reading and for acting asked through the shell (0: nothing asked), once the app has them. */
    private static void ask(final int readMs, final int actMs)
    {
        set(READ, readMs);
        set(ACT, actMs);
        assertTrue("the app has the times asked, " + readMs + " and " + actMs,
                   waitFor(() -> onMain(() -> has(readMs, actMs)), 10_000L));
    }

    /** Whether the app's AccessibilityManager has the times for reading and for acting (0: none asked). */
    private static boolean has(final int readMs, final int actMs)
    {
        return (manager.getRecommendedTimeoutMillis(0, AccessibilityManager.FLAG_CONTENT_TEXT) == readMs)
               && (manager.getRecommendedTimeoutMillis(0, AccessibilityManager.FLAG_CONTENT_CONTROLS) == actMs);
    }

    private static void set(final String key, final int ms)
    {
        shell(ms > 0 ? "settings put secure " + key + " " + ms : "settings delete secure " + key);
    }

    /** A setting as it was before the test: its value, or none ("null"). */
    private static void putBack(final String key, @Nullable final String before)
    {
        if ((before != null) && !before.isEmpty() && !"null".equals(before))
        {
            shell("settings put secure " + key + " " + before);
        }
        else
        {
            shell("settings delete secure " + key);
        }
    }

    /** TalkBack's touch exploration for the app, asked by the test's UiAutomation, or given back. */
    private static void spoken(final boolean on)
    {
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        if (on)
        {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        else
        {
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        ui.setServiceInfo(info);
        assertTrue("touch exploration " + (on ? "on" : "off") + " for the app",
                   waitFor(() -> onMain(() -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on),
                           5_000L));
    }

    /** What the shell gives for a command, run as the shell. */
    private static String shell(final String command)
    {
        final ParcelFileDescriptor out = ui.executeShellCommand(command);
        final StringBuilder text = new StringBuilder();
        try (InputStream in = new FileInputStream(out.getFileDescriptor()))
        {
            final byte[] buffer = new byte[1024];
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer))
            {
                text.append(new String(buffer, 0, n, StandardCharsets.UTF_8));
            }
        }
        catch (final IOException e)
        {
            throw new AssertionError(command, e);
        }
        finally
        {
            try
            {
                out.close();
            }
            catch (final IOException ignored)
            {
                // Nothing more is read from it.
            }
        }
        return text.toString();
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
            SystemClock.sleep(100L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
