package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.viewpager2.widget.ViewPager2;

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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-14, WCAG 2.5.7, 2.1.1): on a device, Move earlier and Move later at the sides of the
 * preview's strip (MediaSendPreviewActivity), opened on three photos the test writes into the app's cache. They stand
 * at the sides of the strip, named, a finger's target each, off and dimmed at their ends, gone for one item. TalkBack's
 * double tap moves the item on screen one place and keeps its focus on the button, off at the end too, and the counter
 * says the new place once; a keyboard's Enter keeps its focus on the button, or on the other one at an end; a finger's
 * tap moves it and says nothing. The item on screen stays on screen, and Send gives the new order. No profile is made:
 * UDP and the local network are off before the app's first start.
 */
@RunWith(AndroidJUnit4.class)
public class MediaPreviewMovesDeviceTest
{
    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    private static final ArrayList<Uri> PHOTOS = new ArrayList<>();

    @Nullable
    private ActivityScenario<MediaSendPreviewActivity> scenario;
    @Nullable
    private MediaSendPreviewActivity screen;
    /** What an accessibility service got of the lines of the screen: the words of each change of one, in order. */
    private final List<String> lineChanges = new ArrayList<>();

    @BeforeClass
    public static void threePhotos() throws IOException
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
        PHOTOS.clear();
        final int[] colours = {Color.rgb(46, 125, 50), Color.rgb(21, 101, 192), Color.rgb(198, 40, 40)};
        for (int i = 0; i < colours.length; i++)
        {
            final File file = new File(app.getCacheDir(), "a11y-moves-" + (i + 1) + ".jpg");
            final Bitmap bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
            new Canvas(bitmap).drawColor(colours[i]);
            try (FileOutputStream out = new FileOutputStream(file))
            {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
            }
            bitmap.recycle();
            PHOTOS.add(Uri.fromFile(file));
        }
    }

    /** The preview open on the three photos, its strip laid out. */
    @Before
    public void thePreviewOpen()
    {
        final Intent open = new Intent(app, MediaSendPreviewActivity.class)
                .putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST, new ArrayList<>(PHOTOS));
        scenario = ActivityScenario.launchActivityForResult(open);
        final AtomicReference<MediaSendPreviewActivity> opened = new AtomicReference<>();
        scenario.onActivity(opened::set);
        screen = opened.get();
        assertNotNull("the preview open", screen);
        final RecyclerView strip = onMain(() -> screen.findViewById(R.id.media_preview_thumbs));
        assertTrue("the three thumbnails laid out", waitFor(() -> onMain(
                () -> strip.findViewHolderForAdapterPosition(2) != null && screen.hasWindowFocus()), 10_000L));
        listen();
    }

    @After
    public void thePreviewClosed()
    {
        spoken(false);
        ui.setOnAccessibilityEventListener(null);
        instr.setInTouchMode(true);
        if (scenario != null)
        {
            scenario.close();
        }
    }

    @Test
    public void move_earlier_and_later_stand_at_the_sides_of_the_strip_named_each_off_and_dimmed_at_its_end()
    {
        assertEquals(counter(1), words(R.id.media_preview_counter));
        assertMoves(false, true);
        // The strip between them, the row no higher than the strip: the bottom grew by nothing.
        final String sides = onMain(() -> {
            final View earlier = screen.findViewById(R.id.media_preview_earlier);
            final View strip = screen.findViewById(R.id.media_preview_thumbs);
            final View later = screen.findViewById(R.id.media_preview_later);
            final boolean rtl = strip.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            final View left = rtl ? later : earlier;
            final View right = rtl ? earlier : later;
            final int[] a = new int[2];
            final int[] s = new int[2];
            final int[] b = new int[2];
            left.getLocationInWindow(a);
            strip.getLocationInWindow(s);
            right.getLocationInWindow(b);
            return "left of the strip " + (a[0] + left.getWidth() <= s[0]) + ", right of it "
                   + (s[0] + strip.getWidth() <= b[0]) + ", row as high as the strip "
                   + (((View) strip.getParent()).getHeight() == strip.getHeight());
        });
        assertEquals("left of the strip true, right of it true, row as high as the strip true", sides);

        page(2);
        assertEquals(counter(3), words(R.id.media_preview_counter));
        assertMoves(true, false);
        page(1);
        assertMoves(true, true);

        // One item left once the others are removed: neither.
        instr.runOnMainSync(() -> screen.findViewById(R.id.media_preview_remove).performClick());
        instr.runOnMainSync(() -> screen.findViewById(R.id.media_preview_remove).performClick());
        instr.waitForIdleSync();
        assertEquals(counter(1, 1), words(R.id.media_preview_counter));
        assertEquals(View.GONE, (int) onMain(() -> screen.findViewById(R.id.media_preview_earlier).getVisibility()));
        assertEquals(View.GONE, (int) onMain(() -> screen.findViewById(R.id.media_preview_later).getVisibility()));
    }

    @Test
    public void talkbacks_double_tap_keeps_its_focus_on_the_button_and_the_counter_says_the_new_place_once()
    {
        spoken(true);
        doubleTap(R.id.media_preview_later);
        assertShown(1, counter(2));
        assertTrue("TalkBack's focus stays on Move later", waitFor(() -> focused(R.id.media_preview_later), 3_000L));
        assertTrue("the counter says the new place", waitFor(() -> said(place(2)) == 1, 3_000L));

        doubleTap(R.id.media_preview_later);
        assertShown(2, counter(3));
        assertMoves(true, false);
        SystemClock.sleep(1_000L);
        assertTrue("on Move later, which says it is off: the end", focused(R.id.media_preview_later));
        assertTrue("the counter says the new place", waitFor(() -> said(place(3)) == 1, 3_000L));
        SystemClock.sleep(SpokenOnce.SAYING_MS);
        assertEquals("each place said once", Arrays.asList(1, 1), Arrays.asList(said(place(2)), said(place(3))));

        assertEquals("Send gives the new order", Arrays.asList(PHOTOS.get(1), PHOTOS.get(2), PHOTOS.get(0)), sent());
    }

    @Test
    public void a_keyboards_enter_keeps_its_focus_on_the_button_or_on_the_other_one_at_an_end()
    {
        // The screen out of touch mode, as a keyboard's first key takes it: a window that shows already keeps its
        // touch mode at Instrumentation.setInTouchMode until it takes the focus again.
        instr.setInTouchMode(false);
        assertTrue("Move later takes a keyboard's focus",
                   onMain(() -> screen.findViewById(R.id.media_preview_later).requestFocusFromTouch()));
        assertFalse("out of touch mode", onMain(() -> screen.findViewById(R.id.media_preview_later).isInTouchMode()));
        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        assertShown(1, counter(2));
        assertTrue("a keyboard's focus on Move later", waitFor(() -> hasFocus(R.id.media_preview_later), 3_000L));

        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        assertShown(2, counter(3));
        final boolean handed = waitFor(() -> hasFocus(R.id.media_preview_earlier), 3_000L);
        assertTrue("Move later is off at the end: Move earlier holds the focus, not " + focusName(), handed);

        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        assertShown(1, counter(2));
        assertTrue("a keyboard's focus kept on Move earlier", waitFor(() -> hasFocus(R.id.media_preview_earlier),
                                                                     3_000L));
        assertEquals("nothing said to a keyboard", 0, said(place(2)) + said(place(3)));

        assertEquals("Send gives the new order", Arrays.asList(PHOTOS.get(1), PHOTOS.get(0), PHOTOS.get(2)), sent());
    }

    @Test
    public void a_fingers_tap_moves_the_item_on_screen_and_says_nothing()
    {
        page(2);
        tap(R.id.media_preview_earlier);
        assertShown(1, counter(2));
        SystemClock.sleep(SpokenOnce.SAYING_MS + 500L);
        assertEquals("nothing said to a finger", 0, said(place(2)));
        final TextView line = onMain(() -> screen.findViewById(R.id.media_preview_counter));
        assertEquals("no live region: the counter shows the place", View.ACCESSIBILITY_LIVE_REGION_NONE,
                     (int) onMain(line::getAccessibilityLiveRegion));
        assertFalse("TalkBack's focus not put on the button by a finger", focused(R.id.media_preview_earlier));

        assertEquals("Send gives the new order", Arrays.asList(PHOTOS.get(0), PHOTOS.get(2), PHOTOS.get(1)), sent());
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** Move earlier and Move later: shown, named, the size of a finger's target, on or off and dimmed. */
    private void assertMoves(final boolean earlier, final boolean later)
    {
        final float target = screen.getResources().getDimension(R.dimen.kq_size_target_android);
        final Object[][] buttons = {{R.id.media_preview_earlier, R.string.album_move_earlier, earlier},
                                    {R.id.media_preview_later, R.string.album_move_later, later}};
        for (final Object[] each : buttons)
        {
            final int id = (Integer) each[0];
            final String name = screen.getString((Integer) each[1]);
            final boolean on = (Boolean) each[2];
            final String seen = onMain(() -> {
                final View button = screen.findViewById(id);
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

    /** The item on screen at {@code at}, the counter showing {@code shows}, and its thumbnail the one selected. */
    private void assertShown(final int at, final String shows)
    {
        final ViewPager2 pager = onMain(() -> screen.findViewById(R.id.media_preview_pager));
        assertTrue("the item on screen at " + (at + 1) + ", the counter " + shows, waitFor(() -> onMain(
                () -> pager.getCurrentItem() == at
                      && shows.equals(((TextView) screen.findViewById(R.id.media_preview_counter)).getText()
                                                                                                .toString())), 3_000L));
        final RecyclerView strip = onMain(() -> screen.findViewById(R.id.media_preview_thumbs));
        assertTrue("its thumbnail selected", waitFor(() -> onMain(() -> {
            final RecyclerView.ViewHolder holder = strip.findViewHolderForAdapterPosition(at);
            return (holder != null) && holder.itemView.isSelected();
        }), 3_000L));
    }

    /** The pager turned to the item {@code at}, as a swipe of the photo turns it. */
    private void page(final int at)
    {
        instr.runOnMainSync(() -> ((ViewPager2) screen.findViewById(R.id.media_preview_pager)).setCurrentItem(at,
                                                                                                         false));
        instr.waitForIdleSync();
    }

    /** A finger's tap in the middle of the control, through the screen. */
    private void tap(final int id)
    {
        final int[] at = onMain(() -> {
            final View button = screen.findViewById(id);
            final int[] where = new int[2];
            button.getLocationOnScreen(where);
            return new int[]{where[0] + button.getWidth() / 2, where[1] + button.getHeight() / 2};
        });
        final long down = SystemClock.uptimeMillis();
        instr.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, at[0], at[1], 0));
        instr.sendPointerSync(MotionEvent.obtain(down, down + 50L, MotionEvent.ACTION_UP, at[0], at[1], 0));
        instr.waitForIdleSync();
    }

    /**
     * TalkBack's focus put on the control where it does not stand yet, then its double tap: the click of its node. A
     * control that holds TalkBack's focus takes no action that asks for it (View.requestAccessibilityFocus).
     */
    private void doubleTap(final int id)
    {
        if (!focused(id))
        {
            assertTrue("TalkBack's focus put on it", onMain(() -> screen.findViewById(id).performAccessibilityAction(
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)));
        }
        assertTrue("TalkBack's focus on it", waitFor(() -> focused(id), 5_000L));
        assertTrue("its double tap", onMain(() -> screen.findViewById(id).performAccessibilityAction(
                AccessibilityNodeInfo.ACTION_CLICK, null)));
        instr.waitForIdleSync();
    }

    /** Whether TalkBack's focus stands on the control (View.isAccessibilityFocused is public from API 34 only). */
    private boolean focused(final int id)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = screen.findViewById(id).createAccessibilityNodeInfo();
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

    /** Whether a keyboard's focus stands on the control. */
    private boolean hasFocus(final int id)
    {
        return onMain(() -> screen.getCurrentFocus() == screen.findViewById(id));
    }

    /** The control a keyboard's focus stands on, by its id, for a message. */
    private String focusName()
    {
        return onMain(() -> {
            final View focus = screen.getCurrentFocus();
            if (focus == null)
            {
                return "none";
            }
            if (focus.getId() == View.NO_ID)
            {
                return focus.getClass().getSimpleName();
            }
            try
            {
                return screen.getResources().getResourceEntryName(focus.getId());
            }
            catch (Resources.NotFoundException generated)
            {
                // An id made at run time, not one of the app's: the pager's own list, the first control of the page.
                return focus.getClass().getSimpleName() + " " + focus.getId();
            }
        });
    }

    /** Send: the photos in the order they go. */
    private List<Uri> sent()
    {
        instr.runOnMainSync(() -> screen.findViewById(R.id.media_preview_send).performClick());
        final Instrumentation.ActivityResult result = scenario.getResult();
        assertEquals(Activity.RESULT_OK, result.getResultCode());
        return result.getResultData().getParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST);
    }

    private String words(final int id)
    {
        return onMain(() -> ((TextView) screen.findViewById(id)).getText().toString());
    }

    private static String counter(final int at)
    {
        return counter(at, PHOTOS.size());
    }

    private static String counter(final int at, final int count)
    {
        return app.getString(R.string.media_send_counter_format, at, count);
    }

    /** The words of a place, as a thumbnail of the strip says its own: "2 of 3". */
    private static String place(final int at)
    {
        return app.getString(R.string.album_strip_place, at, PHOTOS.size());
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

    /** Every change of a line of the screen that an accessibility service gets, by the words it tells. */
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
