package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-08): on a device, the attach sheet's row of recent photos and videos: MediaGridAdapter with
 * its own cells (item_media_grid) and the row's own layout (AttachSheet.recentRow), in a row added to the app's first
 * screen, over made-up content Uris that no file stands behind (nothing of the phone's media is read; the pictures
 * stay empty). Each cell says its kind and its place, the corner circle is not read, a double tap says Send while
 * nothing is chosen and Select or Deselect once a choice has started, the action Select starts a choice without
 * sending, and TalkBack's focus stays on a cell as it is chosen and taken out. UDP and the local network are off
 * before the app's first start; no profile is made.
 */
@RunWith(AndroidJUnit4.class)
public class MediaGridDeviceTest
{
    private static final String PKG = "com.khandaq.messenger";
    private static final Uri PHOTO_1 = Uri.parse("content://media/external/images/media/900001");
    private static final Uri VIDEO_2 = Uri.parse("content://media/external/video/media/900002");
    private static final Uri PHOTO_3 = Uri.parse("content://media/external/images/media/900003");

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;

    @Nullable
    private LinearLayout column;
    @Nullable
    private RecyclerView grid;
    @Nullable
    private Activity screen;
    /** What a double tap sent at once, and every choice the row told, in order (main thread). */
    private final List<Uri> sent = new ArrayList<>();
    private final List<List<Uri>> choices = new ArrayList<>();

    @BeforeClass
    public static void theNetworkOff()
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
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
    }

    @After
    public void theRowAway()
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

    @Test
    public void each_cell_says_its_kind_and_its_place_and_the_circle_is_not_read()
    {
        build();
        final String parts = SpokenJoin.of(screen).parts;
        final String photo = screen.getString(R.string.media_label_photo);
        final String video = screen.getString(R.string.media_label_video);
        assertEquals(photo + parts + screen.getString(R.string.album_grid_place, 1, 3), words(0));
        assertEquals(video + parts + screen.getString(R.string.album_grid_place, 2, 3), words(1));
        assertEquals(photo + parts + screen.getString(R.string.album_grid_place, 3, 3), words(2));
        for (int i = 0; i < 3; i++)
        {
            final int at = i;
            assertFalse("the corner circle of cell " + at + " is not read",
                        onMain(() -> cell(at).findViewById(R.id.media_grid_select).isImportantForAccessibility()));
        }
    }

    @Test
    public void a_double_tap_says_send_until_a_choice_starts_then_select_or_deselect()
    {
        build();
        final String send = screen.getString(R.string.air_compose_send);
        final String select = screen.getString(R.string.album_select);
        final String deselect = screen.getString(R.string.album_deselect);

        // Nothing chosen: a double tap sends at once, and the action Select starts a choice.
        for (int i = 0; i < 3; i++)
        {
            assertEquals("cell " + i + " before a choice", send, clickLabel(i));
            assertTrue("cell " + i + " has Select", actionId(i, select) != 0);
            assertFalse(selected(i));
        }

        // The action Select chooses the cell and sends nothing.
        assertTrue(perform(0, actionId(0, select)));
        settle();
        assertTrue("nothing sent", sent.isEmpty());
        assertEquals(Collections.singletonList(PHOTO_1), lastChoice());
        assertTrue(selected(0));
        assertEquals(deselect, clickLabel(0));
        assertEquals(select, clickLabel(1));
        assertEquals(select, clickLabel(2));
        for (int i = 0; i < 3; i++)
        {
            assertEquals("cell " + i + ": the double tap alone, once a choice is made", 0, actionId(i, select));
        }

        // A double tap chooses another cell and takes a chosen one out.
        assertTrue(perform(1, AccessibilityNodeInfo.ACTION_CLICK));
        settle();
        assertEquals(Arrays.asList(PHOTO_1, VIDEO_2), lastChoice());
        assertEquals(deselect, clickLabel(1));
        assertTrue(perform(0, AccessibilityNodeInfo.ACTION_CLICK));
        settle();
        assertEquals(Collections.singletonList(VIDEO_2), lastChoice());
        assertFalse(selected(0));
        assertEquals(select, clickLabel(0));
        assertEquals(deselect, clickLabel(1));

        // The last one out: nothing chosen, Send and the action Select again, and a double tap sends.
        assertTrue(perform(1, AccessibilityNodeInfo.ACTION_CLICK));
        settle();
        assertTrue(lastChoice().isEmpty());
        for (int i = 0; i < 3; i++)
        {
            assertEquals("cell " + i + " after the choice", send, clickLabel(i));
            assertTrue(actionId(i, select) != 0);
        }
        assertTrue("nothing sent while choosing", sent.isEmpty());
        assertTrue(perform(2, AccessibilityNodeInfo.ACTION_CLICK));
        settle();
        assertEquals(Collections.singletonList(PHOTO_3), sent);
    }

    @Test
    public void talkbacks_focus_stays_on_a_cell_as_it_is_chosen_and_taken_out()
    {
        build();
        spoken(true);
        final String select = screen.getString(R.string.album_select);
        final View first = onMain(() -> cell(0));
        assertTrue(onMain(
                () -> first.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)));
        assertTrue("TalkBack's focus on the first cell", waitFor(() -> focused(first), 3_000L));

        assertTrue(perform(0, actionId(0, select)));
        settle();
        assertSame("the chosen cell keeps its view", first, onMain(() -> cell(0)));
        assertTrue("TalkBack's focus stays on the chosen cell", focused(first));
        assertTrue(selected(0));

        assertTrue(perform(0, AccessibilityNodeInfo.ACTION_CLICK));
        settle();
        assertSame("the cell taken out keeps its view", first, onMain(() -> cell(0)));
        assertTrue("TalkBack's focus stays on the cell taken out", focused(first));
        assertFalse(selected(0));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** The row of three over made-up Uris, two photos and a video between them, laid out as the sheet lays it. */
    private void build()
    {
        final Activity on = screen;
        onMain(() -> {
            column = new LinearLayout(on);
            column.setOrientation(LinearLayout.VERTICAL);
            grid = new RecyclerView(on);
            grid.setLayoutManager(AttachSheet.recentRow(on, grid));
            grid.setAdapter(new MediaGridAdapter(new ArrayList<>(Arrays.asList(PHOTO_1, VIDEO_2, PHOTO_3)), sent::add,
                                                 choices::add));
            column.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
            on.addContentView(column, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            return null;
        });
        assertTrue("the three cells laid out", waitFor(() -> onMain(() -> {
            for (int i = 0; i < 3; i++)
            {
                if (cell(i) == null)
                {
                    return false;
                }
            }
            return true;
        }), 10_000L));
        settle();
    }

    /** The view of the cell at {@code at}, null while it has none (main thread). */
    @Nullable
    private View cell(final int at)
    {
        final RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition(at);
        return (holder == null) ? null : holder.itemView;
    }

    private String words(final int at)
    {
        return onMain(() -> String.valueOf(cell(at).getContentDescription()));
    }

    private boolean selected(final int at)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = cell(at).createAccessibilityNodeInfo();
            try
            {
                return info.isSelected();
            }
            finally
            {
                info.recycle();
            }
        });
    }

    /** The words TalkBack says for a double tap on the cell: the label of its click, null for none. */
    @Nullable
    private String clickLabel(final int at)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = cell(at).createAccessibilityNodeInfo();
            try
            {
                for (final AccessibilityNodeInfo.AccessibilityAction action : info.getActionList())
                {
                    if (action.getId() == AccessibilityNodeInfo.ACTION_CLICK)
                    {
                        return (action.getLabel() == null) ? null : action.getLabel().toString();
                    }
                }
                return null;
            }
            finally
            {
                info.recycle();
            }
        });
    }

    /** The id of the cell's action named {@code label} other than its click, 0 for none. */
    private int actionId(final int at, final String label)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = cell(at).createAccessibilityNodeInfo();
            try
            {
                for (final AccessibilityNodeInfo.AccessibilityAction action : info.getActionList())
                {
                    if ((action.getId() != AccessibilityNodeInfo.ACTION_CLICK) && (action.getLabel() != null)
                        && label.contentEquals(action.getLabel()))
                    {
                        return action.getId();
                    }
                }
                return 0;
            }
            finally
            {
                info.recycle();
            }
        });
    }

    /** Whether TalkBack's focus stands on {@code view}, as an accessibility service reads it. */
    private static boolean focused(final View view)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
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

    private boolean perform(final int at, final int action)
    {
        return onMain(() -> cell(at).performAccessibilityAction(action, null));
    }

    @Nullable
    private List<Uri> lastChoice()
    {
        return onMain(() -> choices.isEmpty() ? null : choices.get(choices.size() - 1));
    }

    /** The row at rest: its changes laid out and its animations ended. */
    private void settle()
    {
        assertTrue("the row at rest", waitFor(() -> onMain(
                () -> !grid.hasPendingAdapterUpdates() && !grid.isComputingLayout() && !grid.isAnimating()
                      && !grid.isLayoutRequested()), 5_000L));
        instr.waitForIdleSync();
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

    /**
     * A screen of the app that stays in front: the same one resumed for three seconds, never the start's trampoline
     * (StartMainActivityWrapper), which hands on to the next screen and goes.
     */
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
