package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-56, level 3, 27.12.2026; docs/SPOKEN.md section 4): RunningLine, a line whose words run,
 * read once. While it runs, a change of the line goes out as a change of no kind, but the words it says itself
 * (SpokenOnce); words owed to a screen that comes are said once its window has been in front for COMING_MS, unless
 * TalkBack's focus came to the line or stands on it, and nothing is owed once it stops or leaves its window. What
 * TalkBack makes of each event is PinWaitReadOnceTest's; here, what goes out.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L), as PinWaitReadOnceTest: when a change goes out is the
// framework's.
@Config(sdk = {30, 32, 33, 34})
public class RunningLineTest
{
    private static final long CHANGE_MS = 200L;

    @Rule
    public final Screens screens = new Screens();
    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private Column column;
    private TextView line;
    private Button key;
    private RunningLine running;
    /** The changes of the line's content as they go out, by their kinds. */
    private final List<Integer> changes = new ArrayList<>();
    /** How many times the owed words were said. */
    private int said = 0;

    /** The line's parent, which notes each change of the line as it goes out, after its delegate's word. */
    private final class Column extends LinearLayout
    {
        Column(final Context context)
        {
            super(context);
            setOrientation(VERTICAL);
        }

        @Override
        public boolean onRequestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
        {
            final boolean goes = super.onRequestSendAccessibilityEvent(child, event);
            if (goes && (child == line) && (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))
            {
                changes.add(event.getContentChangeTypes());
            }
            return goes;
        }
    }

    @Before
    public void setUp() throws Exception
    {
        screen = screens.build(Activity.class).setup();
        final FrameLayout root = new FrameLayout(screen.get());
        column = new Column(screen.get());
        line = new TextView(screen.get());
        column.addView(line);
        running = RunningLine.of(column, line);
        key = new Button(screen.get());
        key.setText("1");
        column.addView(key);
        root.addView(column);
        screen.get().setContentView(root);
        screen.windowFocusChanged(false);
        idle(0L);
        accessibility = ShadowAccessibilityManager.getInstance(screen.get());
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
    }

    @Test
    public void while_it_runs_a_change_of_the_line_goes_out_as_one_of_no_kind_and_as_it_is_after()
    {
        inFront();
        running.start();
        line.setText("0:29");
        idle(CHANGE_MS);
        noKind("a change of the running line", true);

        running.stop();
        changes.clear();
        line.setText("0:28");
        idle(CHANGE_MS);
        assertEquals(1, changes.size());
        assertTrue("a change of its text again", (changes.get(0) & AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT) != 0);
    }

    @Test
    public void the_words_the_line_says_itself_go_out_as_they_are_while_it_runs()
    {
        inFront();
        running.start();
        new SpokenOnce(line).say("Too many tries.");
        idle(CHANGE_MS);
        assertEquals(1, changes.size());
        assertTrue("its description, the words",
                   (changes.get(0) & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0);

        changes.clear();
        idle(SpokenOnce.SAYING_MS);
        noKind("the words taken off", false);
    }

    @Test
    public void settled_once_its_window_has_been_in_front_for_the_time()
    {
        assertFalse("a window not in front", running.settled());
        screen.windowFocusChanged(true);
        idle(RunningLine.COMING_MS - 100L);
        assertFalse("a screen that comes", running.settled());
        idle(100L);
        assertTrue(running.settled());
        screen.windowFocusChanged(false);
        idle(0L);
        assertFalse(running.settled());
    }

    @Test
    public void owed_words_wait_for_the_window_and_are_said_once_it_has_been_in_front_for_the_time()
    {
        running.start();
        running.owe(() -> said++);
        idle(10_000L);
        assertEquals("not while the window is not in front", 0, said);

        screen.windowFocusChanged(true);
        idle(RunningLine.COMING_MS - 100L);
        assertEquals(0, said);
        idle(200L);
        assertEquals(1, said);
        idle(10_000L);
        assertEquals("once", 1, said);
    }

    @Test
    public void a_window_that_goes_before_the_time_puts_the_owed_words_off_until_it_is_back_for_as_long()
    {
        screen.windowFocusChanged(true);
        idle(0L);
        running.start();
        running.owe(() -> said++);
        idle(RunningLine.COMING_MS / 2);
        screen.windowFocusChanged(false);
        idle(10_000L);
        assertEquals(0, said);

        screen.windowFocusChanged(true);
        idle(RunningLine.COMING_MS - 100L);
        assertEquals(0, said);
        idle(200L);
        assertEquals(1, said);
    }

    @Test
    public void owed_words_go_unsaid_where_talkbacks_focus_came_to_the_line_or_stands_on_it()
    {
        running.start();
        running.owe(() -> said++);
        screen.windowFocusChanged(true);
        idle(500L);
        assertTrue(focus(line));
        idle(500L);
        assertTrue(focus(key));
        idle(RunningLine.COMING_MS);
        assertEquals("the focus came to the line and read it", 0, said);

        // A new start forgets the focus of the run before; the focus stands on the line from before it.
        assertTrue(focus(line));
        idle(100L);
        running.start();
        running.owe(() -> said++);
        idle(RunningLine.COMING_MS);
        assertEquals("the focus stands on the line", 0, said);

        assertTrue(focus(key));
        idle(100L);
        running.start();
        running.owe(() -> said++);
        idle(RunningLine.COMING_MS);
        assertEquals("the focus elsewhere: the words said", 1, said);
    }

    @Test
    public void a_line_that_stops_or_leaves_its_window_owes_nothing()
    {
        running.start();
        running.owe(() -> said++);
        running.stop();
        screen.windowFocusChanged(true);
        idle(RunningLine.COMING_MS * 2);
        assertEquals("stopped", 0, said);

        screen.windowFocusChanged(false);
        idle(0L);
        running.start();
        running.owe(() -> said++);
        column.removeView(line);
        column.addView(line, 0);
        screen.windowFocusChanged(true);
        idle(RunningLine.COMING_MS * 2);
        assertEquals("out of its window", 0, said);
    }

    @Test
    public void the_line_is_a_child_of_its_parent()
    {
        try
        {
            RunningLine.of(new LinearLayout(screen.get()), line);
            fail("a line elsewhere taken");
        }
        catch (final IllegalArgumentException expected)
        {
            // As it should be.
        }
    }

    /** Each change of the line that went out was of no kind; at least one went out, if {@code some}. */
    private void noKind(final String what, final boolean some)
    {
        assertTrue(what + ": none went out", !some || !changes.isEmpty());
        for (final int kind : changes)
        {
            assertEquals(what + " goes out as a change of no kind: " + changes,
                         AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED, kind);
        }
    }

    /** The window in front for a while: no screen that comes. */
    private void inFront()
    {
        screen.windowFocusChanged(true);
        idle(RunningLine.COMING_MS);
        changes.clear();
    }

    private static boolean focus(final View view)
    {
        return view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
