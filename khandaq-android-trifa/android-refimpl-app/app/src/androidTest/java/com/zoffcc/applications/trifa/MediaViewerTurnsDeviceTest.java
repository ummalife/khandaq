package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-12): on a device, the photo viewer (ImageviewerActivity_SD) of an album of three photos of
 * ours that the test writes into the app's cache, opened from the app's first screen as the chat opens one
 * (MediaAlbumViewer.pages, ChatMediaHelper). Previous and Next stand beside "1 of 3", named, the size of a finger's
 * target, each off and dimmed at its end, and one item has neither; a tap turns the page. TalkBack's double tap keeps
 * its focus on the button on the page that comes, which says its new place once; a keyboard's Enter keeps the
 * keyboard's focus there, on the other button where this one is off at an end; a finger's tap moves no focus and says
 * nothing; a second tap before the page comes opens it no second time. TalkBack is the test's own UiAutomation, which
 * asks for touch exploration as TalkBack does. No profile is made: UDP and the local network are off before the app's
 * first start.
 */
@RunWith(AndroidJUnit4.class)
public class MediaViewerTurnsDeviceTest
{
    private static final String PKG = "com.khandaq.messenger";
    private static final long VIEWER_MS = 15_000L;

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    /** The album: three photos of ours, here. */
    private static final List<Object> ROWS = new ArrayList<>();

    @Nullable
    private Activity screen;
    /** The words of each change of a line that an accessibility service got, in order. */
    private final List<String> lineChanges = new ArrayList<>();

    @BeforeClass
    public static void threePhotosOfOurs() throws IOException
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
        ROWS.clear();
        final int[] colours = {Color.rgb(46, 125, 50), Color.rgb(21, 101, 192), Color.rgb(198, 40, 40)};
        for (int i = 0; i < colours.length; i++)
        {
            final File file = new File(app.getCacheDir(), "a11y-viewer-" + (i + 1) + ".jpg");
            final Bitmap bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
            new Canvas(bitmap).drawColor(colours[i]);
            try (FileOutputStream out = new FileOutputStream(file))
            {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
            }
            bitmap.recycle();
            final Message m = new Message();
            m.id = 990301L + i;
            m.direction = 1;
            m.filename_fullpath = file.getAbsolutePath();
            m.text = file.getName();
            m.sent_timestamp = System.currentTimeMillis();
            ROWS.add(m);
        }
    }

    /** The app's first screen opened: the runner finishes every screen as a test starts. */
    @Before
    public void theAppInFront()
    {
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        screen = steady();
        assertNotNull("a screen of the app that stays in front", screen);
        listen();
    }

    @After
    public void theViewersClosed()
    {
        spoken(false);
        ui.setOnAccessibilityEventListener(null);
        instr.setInTouchMode(true);
        instr.runOnMainSync(() -> {
            for (final Activity viewer : viewers())
            {
                viewer.finish();
            }
        });
        waitFor(() -> onMain(() -> viewers().isEmpty()), 5_000L);
    }

    @Test
    public void previous_and_next_stand_beside_the_page_named_each_off_and_dimmed_at_its_end()
    {
        final Activity first = openOn(0);
        assertEquals(place(1), words(first, R.id.media_viewer_where));
        assertTurns(first, false, true);
        tap(first, R.id.media_viewer_next);
        final Activity second = viewerAfter(first);
        assertEquals(place(2), words(second, R.id.media_viewer_where));
        assertTurns(second, true, true);
        tap(second, R.id.media_viewer_next);
        final Activity third = viewerAfter(second);
        assertEquals(place(3), words(third, R.id.media_viewer_where));
        assertTurns(third, true, false);
        tap(third, R.id.media_viewer_previous);
        assertEquals(place(2), words(viewerAfter(third), R.id.media_viewer_where));

        // An album of one item, opened by the chat in front again: neither.
        instr.runOnMainSync(() -> {
            for (final Activity viewer : viewers())
            {
                viewer.finish();
            }
        });
        assertTrue("the chat in front again", waitFor(() -> resumed() == screen, VIEWER_MS));
        instr.runOnMainSync(() -> MediaAlbumViewer.pages(screen, ROWS.subList(0, 1), places(1), captions(1), 0));
        final Activity one = viewerAfter(screen);
        assertEquals(View.GONE, (int) onMain(() -> one.findViewById(R.id.media_viewer_previous).getVisibility()));
        assertEquals(View.GONE, (int) onMain(() -> one.findViewById(R.id.media_viewer_next).getVisibility()));
    }

    @Test
    public void talkbacks_double_tap_keeps_its_focus_on_the_button_and_the_page_says_its_new_place_once()
    {
        spoken(true);
        final Activity first = openOn(0);
        doubleTap(first, R.id.media_viewer_next);
        final Activity second = viewerAfter(first);
        assertTrue("TalkBack's focus on Next of the page that came",
                   waitFor(() -> focused(second, R.id.media_viewer_next), 5_000L));
        assertTrue("its new place said", waitFor(() -> said(place(2)) == 1, 5_000L));

        doubleTap(second, R.id.media_viewer_next);
        final Activity third = viewerAfter(second);
        assertTrue("at the end, on Next, which says it is off",
                   waitFor(() -> focused(third, R.id.media_viewer_next), 5_000L));
        assertTrue(waitFor(() -> said(place(3)) == 1, 5_000L));

        doubleTap(third, R.id.media_viewer_previous);
        final Activity back = viewerAfter(third);
        assertTrue(waitFor(() -> focused(back, R.id.media_viewer_previous), 5_000L));
        assertTrue(waitFor(() -> said(place(2)) == 2, 5_000L));

        SystemClock.sleep(SpokenOnce.SAYING_MS + 500L);
        assertEquals("each said once", 2, said(place(2)));
        assertEquals(1, said(place(3)));
        assertEquals("the page the chat opened said nothing by itself", 0, said(place(1)));
    }

    @Test
    public void a_keyboards_enter_keeps_its_focus_on_the_button_or_on_the_other_one_at_an_end()
    {
        instr.setInTouchMode(false);
        final Activity first = openOn(0);
        assertTrue(onMain(() -> first.findViewById(R.id.media_viewer_next).requestFocus()));
        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        final Activity second = viewerAfter(first);
        assertTrue("a keyboard's focus on Next of the page that came",
                   waitFor(() -> onMain(() -> second.getCurrentFocus() == second.findViewById(R.id.media_viewer_next)),
                           5_000L));

        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        final Activity third = viewerAfter(second);
        assertTrue("Next is off at the end: Previous holds the focus",
                   waitFor(() -> onMain(() -> third.getCurrentFocus()
                                              == third.findViewById(R.id.media_viewer_previous)), 5_000L));

        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        final Activity back = viewerAfter(third);
        assertEquals(place(2), words(back, R.id.media_viewer_where));
        assertTrue(waitFor(() -> onMain(() -> back.getCurrentFocus() == back.findViewById(R.id.media_viewer_previous)),
                           5_000L));
    }

    @Test
    public void a_fingers_tap_says_nothing_and_a_second_tap_before_the_page_comes_opens_it_no_second_time()
    {
        instr.setInTouchMode(true);
        final Activity first = openOn(0);
        instr.runOnMainSync(() -> {
            final View next = first.findViewById(R.id.media_viewer_next);
            next.performClick();
            next.performClick();
        });
        final Activity second = viewerAfter(first);
        assertEquals(place(2), words(second, R.id.media_viewer_where));
        SystemClock.sleep(SpokenOnce.SAYING_MS + 500L);
        assertEquals("one viewer for two taps", 1, (int) onMain(() -> viewers().size()));
        assertEquals("nothing said to a finger", 0, said(place(2)));
        assertFalse(focused(second, R.id.media_viewer_next));
        final TextView where = second.findViewById(R.id.media_viewer_where);
        assertEquals("no live region: the page shows its place", View.ACCESSIBILITY_LIVE_REGION_NONE,
                     (int) onMain(where::getAccessibilityLiveRegion));
    }

    // ---- the means ----

    /** The chat opens the viewer on the item {@code at} of the three. */
    private Activity openOn(final int at)
    {
        final Activity before = resumed();
        instr.runOnMainSync(() -> MediaAlbumViewer.pages(screen, ROWS, places(ROWS.size()), captions(ROWS.size()), at));
        return viewerAfter(before);
    }

    /**
     * The viewer that came after {@code before}: in front, its bar laid out and its window with the focus; the viewer
     * before it gone.
     */
    private static Activity viewerAfter(@Nullable final Activity before)
    {
        final AtomicReference<Activity> came = new AtomicReference<>();
        assertTrue("a viewer came", waitFor(() -> {
            final Activity now = resumed();
            if ((now instanceof ImageviewerActivity_SD) && (now != before))
            {
                came.set(now);
                return true;
            }
            return false;
        }, VIEWER_MS));
        final Activity viewer = came.get();
        assertTrue("its bar laid out, its window with the focus", waitFor(() -> onMain(
                () -> viewer.findViewById(R.id.media_viewer_bottom_bar).getHeight() > 0 && viewer.hasWindowFocus()),
                                                                           VIEWER_MS));
        if (before instanceof ImageviewerActivity_SD)
        {
            assertTrue("the viewer before goes", waitFor(() -> onMain(before::isFinishing), 5_000L));
        }
        return viewer;
    }

    /** Previous and Next: shown, named, the size of a finger's target, on or off and dimmed. */
    private static void assertTurns(final Activity viewer, final boolean previous, final boolean next)
    {
        final float target = viewer.getResources().getDimension(R.dimen.kq_size_target_android);
        final Object[][] buttons = {{R.id.media_viewer_previous, R.string.album_viewer_previous, previous},
                                    {R.id.media_viewer_next, R.string.album_viewer_next, next}};
        for (final Object[] each : buttons)
        {
            final int id = (Integer) each[0];
            final String name = viewer.getString((Integer) each[1]);
            final boolean on = (Boolean) each[2];
            final String seen = onMain(() -> {
                final View button = viewer.findViewById(id);
                final AccessibilityNodeInfo info = button.createAccessibilityNodeInfo();
                try
                {
                    return "shown " + (button.getVisibility() == View.VISIBLE && info.isVisibleToUser()) + ", named "
                           + info.getContentDescription() + ", on " + info.isEnabled() + ", alpha "
                           + button.getAlpha() + ", target " + (Math.min(button.getWidth(), button.getHeight())
                                                                >= Math.round(target) - 1);
                }
                finally
                {
                    info.recycle();
                }
            });
            assertEquals("shown true, named " + name + ", on " + on + ", alpha "
                         + (on ? 1f : AirChatPanel.DISABLED_ALPHA) + ", target true", seen);
        }
    }

    /** A finger's tap on the control, as its click. */
    private static void tap(final Activity viewer, final int id)
    {
        instr.runOnMainSync(() -> viewer.findViewById(id).performClick());
    }

    /**
     * TalkBack's focus put on the control where it does not stand yet, then its double tap: the click of its node. A
     * control that holds TalkBack's focus takes no action that asks for it (View.requestAccessibilityFocus).
     */
    private static void doubleTap(final Activity viewer, final int id)
    {
        if (!focused(viewer, id))
        {
            assertTrue("TalkBack's focus put on it", onMain(() -> viewer.findViewById(id).performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)));
        }
        assertTrue(waitFor(() -> focused(viewer, id), 5_000L));
        assertTrue("its double tap", onMain(() -> viewer.findViewById(id).performAccessibilityAction(
                AccessibilityNodeInfo.ACTION_CLICK, null)));
    }

    /** Whether TalkBack's focus stands on the control (View.isAccessibilityFocused is public from API 34 only). */
    private static boolean focused(final Activity viewer, final int id)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = viewer.findViewById(id).createAccessibilityNodeInfo();
            try
            {
                return info.isAccessibilityFocused();
            }
            finally
            {
                info.recycle();
            }
        });
    }

    private static String words(final Activity viewer, final int id)
    {
        return onMain(() -> ((TextView) viewer.findViewById(id)).getText().toString());
    }

    private static String place(final int at)
    {
        return app.getString(R.string.album_viewer_count, at, ROWS.size());
    }

    private static List<int[]> places(final int count)
    {
        final List<int[]> places = new ArrayList<>();
        for (int i = 0; i < count; i++)
        {
            places.add(new int[]{i + 1, count});
        }
        return places;
    }

    private static List<String> captions(final int count)
    {
        return new ArrayList<>(Collections.nCopies(count, (String) null));
    }

    /** The viewers of photos that are open and not closing (main thread). */
    private static List<Activity> viewers()
    {
        final List<Activity> open = new ArrayList<>();
        for (final Stage stage : new Stage[]{Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED,
                                             Stage.STOPPED, Stage.RESTARTED})
        {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))
            {
                if ((a instanceof ImageviewerActivity_SD) && !a.isFinishing() && !open.contains(a))
                {
                    open.add(a);
                }
            }
        }
        return open;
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
        final AccessibilityManager manager = (AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE);
        assertTrue("touch exploration " + (on ? "on" : "off") + " for the app",
                   waitFor(() -> onMain(() -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on),
                           5_000L));
    }

    /** Every change of a line that an accessibility service gets, by the words it tells. */
    private void listen()
    {
        final String lineClass = TextView.class.getName();
        ui.setOnAccessibilityEventListener(event -> {
            // The event's own fields only: a node read here would wait on the app's main thread (SpokenLineDeviceTest).
            if ((event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                && ((event.getContentChangeTypes() & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
                && lineClass.contentEquals(String.valueOf(event.getClassName()))
                && (event.getContentDescription() != null))
            {
                synchronized (lineChanges)
                {
                    lineChanges.add(event.getContentDescription().toString());
                }
            }
        });
    }

    /** How many changes of a line told {@code words}. */
    private int said(final String words)
    {
        synchronized (lineChanges)
        {
            int n = 0;
            for (final String told : lineChanges)
            {
                n += words.equals(told) ? 1 : 0;
            }
            return n;
        }
    }

    @Nullable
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

    @Nullable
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
