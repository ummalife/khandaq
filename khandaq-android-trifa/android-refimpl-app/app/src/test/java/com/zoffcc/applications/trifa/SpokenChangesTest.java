package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 4): the two other ways the app tells a screen reader of a change,
 * as they go out to the window, on views of the framework. The step of a page is the title of its pane (the PIN's
 * steps, Request on its way and Request accepted); the picture a person moved takes the screen reader's focus (the
 * swap of a call's pictures), and nothing moves it for a finger with no screen reader. Where the app does each is
 * SpokenWiringTest's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 32, 33, 34})
public class SpokenChangesTest
{
    @Rule
    public final Screens screens = new Screens();

    private ActivityController<Activity> screen;
    private ShadowAccessibilityManager accessibility;
    private FrameLayout root;
    /** The column of a page, in the window from its first frame, as a screen's column is. */
    private LinearLayout column;
    private final List<AccessibilityEvent> sent = new ArrayList<>();
    private final List<View> from = new ArrayList<>();

    @Before
    public void setUp()
    {
        screen = screens.build(Activity.class).create();
        final Context context = screen.get();
        root = new FrameLayout(context)
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                sent.add(AccessibilityEvent.obtain(event));
                from.add(child);
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        column = new LinearLayout(context);
        final TextView title = new TextView(context);
        title.setText("Enter your PIN");
        column.addView(title);
        root.addView(column);
        screen.get().setContentView(root);
        screen.start().postCreate(null).resume().visible();
        screen.windowFocusChanged(true);
        // The window in sight, as the system makes a screen's on a device: Robolectric's stays gone, and from Android
        // 13 on a pane in a window not in sight changes no window.
        ReflectionHelpers.callInstanceMethod(root.getRootView().getParent(), "dispatchAppVisibility",
                                             ReflectionHelpers.ClassParameter.from(boolean.class, true));
        idle();
        assertEquals("the window in sight", View.VISIBLE, column.getWindowVisibility());
        accessibility = shadowOf((AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE));
        accessibility.setEnabled(true);
    }

    @After
    public void tearDown()
    {
        accessibility.setTouchExplorationEnabled(false);
        accessibility.setEnabled(false);
    }

    @Test
    public void a_new_title_of_a_pane_goes_out_as_a_change_of_the_window()
    {
        sent.clear();
        from.clear();

        // The first title of a pane goes out as a pane that appeared from Android 13 on, and as a title that changed
        // before: a screen reader takes either as the title of the window. From Android 13 on it goes out a moment
        // later, which the test waits for.
        ViewCompat.setAccessibilityPaneTitle(column, "Enter a new PIN");
        idle();
        final int appearedOrTitle = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED
                                    | AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE;
        assertPane(appearedOrTitle, "Enter a new PIN", column);
        ViewCompat.setAccessibilityPaneTitle(column, "Repeat the new PIN");
        idle();
        assertPane(AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE, "Repeat the new PIN", column);
        ViewCompat.setAccessibilityPaneTitle(column, "Repeat the new PIN");
        idle();
        assertTrue("a title that stays the same is not said again: " + sent, sent.isEmpty());
        assertNoAnnouncement();
    }

    @Test
    public void the_picture_moved_takes_the_focus_of_a_screen_reader()
    {
        final View small = new View(screen.get());
        small.setContentDescription("Your picture");
        small.setClickable(true);
        root.addView(small, new FrameLayout.LayoutParams(120, 160));
        idle();
        sent.clear();
        from.clear();

        accessibility.setTouchExplorationEnabled(true);
        assertTrue(small.performAccessibilityAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS, null));
        assertTrue(small.isAccessibilityFocused());
        assertEquals(sent.toString(), 1, count(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED));
        assertEquals(small, from.get(types().indexOf(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)));
        assertNoAnnouncement();
    }

    @Test
    public void a_finger_with_no_screen_reader_moves_no_focus()
    {
        final View small = new View(screen.get());
        small.setContentDescription("Your picture");
        small.setClickable(true);
        root.addView(small, new FrameLayout.LayoutParams(120, 160));
        idle();
        sent.clear();

        accessibility.setTouchExplorationEnabled(false);
        assertFalse(small.performAccessibilityAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS, null));
        assertFalse(small.isAccessibilityFocused());
        assertEquals(sent.toString(), 0, count(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED));
    }

    /**
     * The changes of the window since the last look, all the pane's and each telling its new title: one of a pane, of
     * one of the kinds {@code what}; from Android 13 on, the first title goes out once more as a change of the window
     * of no kind, with the same title.
     */
    private void assertPane(final int what, final String title, final View pane)
    {
        final int paneKinds = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED
                              | AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE
                              | AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED;
        final List<AccessibilityEvent> ofPane = new ArrayList<>();
        for (int i = 0; i < sent.size(); i++)
        {
            final AccessibilityEvent event = sent.get(i);
            if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            {
                continue;
            }
            assertEquals(pane, from.get(i));
            assertTrue("it says the title: " + event, event.getText().toString().contains(title));
            if ((event.getContentChangeTypes() & paneKinds) != 0)
            {
                ofPane.add(event);
            }
        }
        assertEquals(sent.toString(), 1, ofPane.size());
        final int changed = ofPane.get(0).getContentChangeTypes();
        assertTrue(ofPane.get(0).toString(), (changed & ~what) == 0);
        assertEquals("the title it tells", title, String.valueOf(ViewCompat.getAccessibilityPaneTitle(pane)));
        sent.clear();
        from.clear();
    }

    private List<Integer> types()
    {
        final List<Integer> types = new ArrayList<>();
        for (final AccessibilityEvent event : sent)
        {
            types.add(event.getEventType());
        }
        return types;
    }

    private int count(final int type)
    {
        int n = 0;
        for (final AccessibilityEvent event : sent)
        {
            if (event.getEventType() == type)
            {
                n++;
            }
        }
        return n;
    }

    private void assertNoAnnouncement()
    {
        assertFalse("no announcement: " + sent, types().contains(AccessibilityEvent.TYPE_ANNOUNCEMENT));
    }

    /** Past the frame a change of a pane may wait for. */
    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
    }
}
