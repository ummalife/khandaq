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
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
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
import org.khandaq.messenger.R;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md sections 4 and 6): what an accessibility service is given when the line of
 * AirUi.sayOnLine shows its words, on a device. Every event of the line, timed when the app sent it, each with the
 * line's node as the service reads it right after (a screen reader speaks a change of a live region by its node), and
 * every announcement. A plain line (AirScreenKit.note, as AirUi.sayUnder makes one) and a field note
 * (AirStepKit.fieldNote), each with no code and with a failure's code for support, show the same words twice, with the
 * system's animations on and off. The lines stand in the app's first screen; UDP and the local network are off before
 * the app's first start; no profile is made.
 */
@RunWith(AndroidJUnit4.class)
public class SpokenLineDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final String WORDS = "Wrong PIN";
    private static final String CODE = "E-104";
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;
    /** Past the words (SpokenOnce.SAYING_MS) and the fade, so each show stands alone. */
    private static final long SHOW_MS = 3000L;
    /**
     * Reads the nodes of the events UiAutomation's listener gets, in the order they come. The listener runs on the
     * app's main thread, and a node read there waits for UiAutomation's cache, which a new event has refresh its node
     * from the app on the main thread: the two wait on each other for 5 s each time, the app stands still, and its
     * events come late (PinKeyboardDeviceTest reads its nodes here too).
     */
    static final ExecutorService READER = Executors.newSingleThreadExecutor(work -> {
        final Thread reader = new Thread(work, "KQA11Y reader");
        reader.setDaemon(true);
        return reader;
    });
    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    @Nullable
    private LinearLayout column;
    @Nullable
    private String scaleBefore;

    /** An event of the line, or an announcement, as the service got it: the line's node read right after it came. */
    private static final class Seen
    {
        final long at;
        final boolean announcement;
        final int live;
        final boolean visible;
        final String className;
        final String words;

        Seen(final long at, final AccessibilityEvent event, @Nullable final AccessibilityNodeInfo node)
        {
            this.at = at;
            this.announcement = event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT;
            this.live = (node == null) ? NONE : node.getLiveRegion();
            this.visible = (node != null) && node.isVisibleToUser();
            this.className = (node == null) ? "" : String.valueOf(node.getClassName());
            if (announcement)
            {
                this.words = TextUtils.join("", event.getText());
            }
            else if ((node != null) && !TextUtils.isEmpty(node.getContentDescription()))
            {
                this.words = node.getContentDescription().toString();
            }
            else
            {
                this.words = (node == null) ? "" : String.valueOf(node.getText());
            }
        }

        /** The same, timed from {@code from}. */
        Seen(final Seen seen, final long from)
        {
            this.at = seen.at - from;
            this.announcement = seen.announcement;
            this.live = seen.live;
            this.visible = seen.visible;
            this.className = seen.className;
            this.words = seen.words;
        }

        /** What a screen reader speaks of it: an announcement, or a change of the line while it is a live region. */
        boolean told()
        {
            return announcement || (live != NONE);
        }

        @Override
        public String toString()
        {
            return "+" + at + (announcement ? " announcement" : " change live=" + live) + " visible=" + visible + " '"
                   + words + "'";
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
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
    }

    /** The app's first screen, opened for the test: the runner finishes every screen as a test starts. */
    @Before
    public void theAppInFront()
    {
        scaleBefore = shell("settings get global animator_duration_scale").trim();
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
    public void linesAway()
    {
        ui.setOnAccessibilityEventListener(null);
        if (column != null)
        {
            instr.runOnMainSync(() -> {
                if (column.getParent() instanceof ViewGroup)
                {
                    ((ViewGroup) column.getParent()).removeView(column);
                }
            });
        }
        if ((scaleBefore != null) && !scaleBefore.isEmpty() && !"null".equals(scaleBefore))
        {
            shell("settings put global animator_duration_scale " + scaleBefore);
        }
        else
        {
            shell("settings delete global animator_duration_scale");
        }
    }

    @Test
    public void a_plain_line_says_its_words_itself_once_each_time_it_shows_them()
    {
        for (final boolean motion : new boolean[]{true, false})
        {
            final List<List<Seen>> shows = showTwice("plain", motion, false, null);
            for (final List<Seen> show : shows)
            {
                assertSaidOnceByTheLine(show, WORDS, motion);
            }
        }
    }

    @Test
    public void a_field_note_says_the_same_words_once_each_time_they_come()
    {
        for (final boolean motion : new boolean[]{true, false})
        {
            final List<List<Seen>> shows = showTwice("field note", motion, true, null);
            for (final List<Seen> show : shows)
            {
                assertSaidOnceByTheLine(show, WORDS, motion);
            }
        }
        assertTrue("a polite live region of its own still", onMain(
                () -> ((TextView) column.getChildAt(1)).getAccessibilityLiveRegion() != NONE));
    }

    @Test
    public void a_field_note_with_details_says_them_once_each_time_they_come()
    {
        final String shown = WORDS + "  " + app.getString(R.string.error_details);
        for (final boolean motion : new boolean[]{true, false})
        {
            final List<List<Seen>> shows = showTwice("field note with details", motion, true, CODE);
            for (final List<Seen> show : shows)
            {
                assertSaidOnceByTheLine(show, shown, motion);
                assertEquals("a button: " + show, Button.class.getName(), told(show).get(0).className);
            }
        }
    }

    @Test
    public void a_plain_line_with_details_still_announces_its_words()
    {
        for (final boolean motion : new boolean[]{true, false})
        {
            final List<List<Seen>> shows = showTwice("plain with details", motion, false, CODE);
            for (final List<Seen> show : shows)
            {
                final List<Seen> told = told(show);
                assertEquals("said once: " + show, 1, told.size());
                assertTrue("as the announcement it was: " + show, told.get(0).announcement);
                assertEquals(WORDS, told.get(0).words);
            }
        }
    }

    /**
     * One change of the line said, its words, by the line itself and not an announcement; with animations on not
     * before its fade ended (AirUi.sayOnLine), so the line is seen when it says them.
     */
    private static void assertSaidOnceByTheLine(final List<Seen> show, final String words, final boolean motion)
    {
        final List<Seen> told = told(show);
        assertEquals("said once: " + show, 1, told.size());
        final Seen said = told.get(0);
        assertTrue("by the line, as a live region: " + show, !said.announcement && (said.live != NONE));
        assertEquals(words, said.words);
        assertTrue("seen as it is said: " + show, said.visible);
        if (motion)
        {
            final long fade = onMain(() -> AirUi.duration(app, R.integer.kq_dur_state));
            assertTrue("once its fade of " + fade + " ms ended: " + show, said.at >= fade);
        }
    }

    private static List<Seen> told(final List<Seen> show)
    {
        final List<Seen> told = new ArrayList<>();
        for (final Seen one : show)
        {
            if (one.told())
            {
                told.add(one);
            }
        }
        return told;
    }

    /**
     * The words shown twice on a new line of {@code kind}, each time on their own: what the service got after each
     * show, timed from it. Logged before any check, so a run on code that does otherwise shows what it does.
     */
    private List<List<Seen>> showTwice(final String kind, final boolean motion, final boolean fieldNote,
                                       @Nullable final String code)
    {
        shell("settings put global animator_duration_scale " + (motion ? "1" : "0"));
        assertTrue("the animations " + (motion ? "on" : "off") + " in the app",
                   waitFor(() -> onMain(AirUi::reducedMotion) != motion, 10_000L));
        final Activity screen = resumed();
        assertNotNull("the app's screen still in front", screen);
        final int id = fieldNote ? R.id.air_gs_field_note : R.id.air_note_under;
        final String lineId = app.getResources().getResourceName(id);
        final TextView line = onMain(() -> {
            if (column != null && column.getParent() instanceof ViewGroup)
            {
                ((ViewGroup) column.getParent()).removeView(column);
            }
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            final TextView above = new TextView(screen);
            above.setText("Send");
            column.addView(above);
            final TextView made;
            if (fieldNote)
            {
                made = AirStepKit.fieldNote(screen, null);
            }
            else
            {
                // As AirUi.sayUnder makes its line: a note, gone until it has words.
                made = AirScreenKit.note(screen, "");
                made.setVisibility(View.GONE);
            }
            made.setId(id);
            column.addView(made, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.CENTER));
            return made;
        });
        SystemClock.sleep(1500L);
        final List<Seen> seen = new ArrayList<>();
        final long t0 = SystemClock.uptimeMillis();
        ui.setOnAccessibilityEventListener(event -> {
            final int type = event.getEventType();
            final boolean announcement = type == AccessibilityEvent.TYPE_ANNOUNCEMENT;
            if (!announcement && (type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))
            {
                return;
            }
            // When the app sent it; its node is read off this thread, the app's main one.
            final long at = ((event.getEventTime() > 0L) ? event.getEventTime() : SystemClock.uptimeMillis()) - t0;
            final AccessibilityEvent got = AccessibilityEvent.obtain(event);
            READER.execute(() -> {
                final AccessibilityNodeInfo node = announcement ? null : got.getSource();
                if (announcement || ((node != null) && lineId.equals(node.getViewIdResourceName())))
                {
                    final Seen s = new Seen(at, got, node);
                    synchronized (seen)
                    {
                        seen.add(s);
                    }
                }
            });
        });
        final long[] shownAt = new long[2];
        for (int time = 0; time < 2; time++)
        {
            shownAt[time] = SystemClock.uptimeMillis() - t0;
            instr.runOnMainSync(() -> AirUi.sayOnLine(line, WORDS, true, code));
            SystemClock.sleep(SHOW_MS);
        }
        ui.setOnAccessibilityEventListener(null);
        caughtUp(instr);
        final List<List<Seen>> shows = new ArrayList<>();
        synchronized (seen)
        {
            for (int time = 0; time < 2; time++)
            {
                final long from = shownAt[time];
                final long to = (time == 0) ? shownAt[1] : Long.MAX_VALUE;
                final List<Seen> show = new ArrayList<>();
                for (final Seen s : seen)
                {
                    if (s.at >= from && s.at < to)
                    {
                        show.add(new Seen(s, from));
                    }
                }
                shows.add(show);
                Log.i(TAG, "spoken line: " + kind + ", animations " + (motion ? "on" : "off") + ", show " + (time + 1)
                           + ": " + told(show).size() + " said of " + show.size() + " " + show);
            }
        }
        return shows;
    }

    // ---- plumbing ----

    /**
     * Every event that came by now read: those on their way through the main thread, where UiAutomation's listener
     * runs, and then READER's.
     */
    static void caughtUp(final Instrumentation on)
    {
        on.runOnMainSync(() -> {
        });
        try
        {
            READER.submit(() -> {
            }).get(30L, TimeUnit.SECONDS);
        }
        catch (final InterruptedException | ExecutionException | TimeoutException e)
        {
            throw new AssertionError("the events read", e);
        }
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
            SystemClock.sleep(200L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
