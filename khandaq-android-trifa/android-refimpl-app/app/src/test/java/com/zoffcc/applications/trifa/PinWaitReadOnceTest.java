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

import androidx.core.view.ViewCompat;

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
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-56, level 3, 27.12.2026; docs/SPOKEN.md section 4): the words of a wait of the PIN are
 * read once, with the time left. A lock shown again during a wait had TalkBack read them three times in 8 seconds:
 * the line under the PIN said them through its live region (SpokenOnce), TalkBack's first focus of the screen, which
 * went to the line as the keys are off, read them again, and the wait's clock, which puts the time left on the line
 * each second, was read at each of its changes TalkBack let through: TalkBack reads every change of the text of the
 * element its focus stands on. Wherever TalkBack's focus came to the line during a wait, the clock was read so.
 * <p>
 * What TalkBack reads, by its log on Android 16: a change of a live region that tells its text or its
 * description; a change of the text, the description or the state of the element its focus stands on, by what
 * changed (a description taken off says nothing); the element its focus comes to. A change of no kind of an element
 * with no live region says nothing. Each event that leaves the views is counted so, on a plain screen with the real
 * AirUi.sayOnLine and SpokenOnce: the title of the step, the line under the PIN as AirStepKit.fieldNote makes it, and
 * a key. TalkBack's first focus of a screen that comes goes to one of them about half a second after its window (492
 * ms in its log), the line where the keys are off. The line is driven as PinActivity drives it, which the last test
 * reads in its source: the start of a wait (startWait: its words said at once on a screen in front for a while, else
 * shown and owed, RunningLine), its clock (onWaitTick), its end (endWait). Before the change the line was driven as
 * PinActivity drove it then, and the counts failed; they are the same counts.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L), as PinWaitSpeechTest: when a change goes out is the
// framework's.
@Config(sdk = {30, 32, 33, 34})
public class PinWaitReadOnceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String TITLE = "Enter your PIN";
    private static final String KEY = "1";
    private static final String WRONG = "Wrong PIN.";
    /** The fade of the line's words (kq_dur_state), and a little more. */
    private static final long FADE_MS = 300L;
    /** TalkBack's first focus of a screen that comes, after its window: 492 ms in its log on Android 16. */
    private static final long FIRST_FOCUS_MS = 500L;
    private static final long SECOND_MS = 1000L;
    /** A screen in front for this long is no screen that comes: TalkBack gave it its first focus long ago. */
    private static final long IN_FRONT_MS = 3000L;
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;

    @Rule
    public final Screens screens = new Screens();
    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private TextView title;
    private TextView line;
    private Button key;
    /** The line's clock, as PinActivity's waitLine. */
    private RunningLine running;
    /** What a screen reader read, in order, from the moment TalkBack came on. */
    private final List<Reading> readings = new ArrayList<>();

    /** One reading of a screen reader: from which view, how, and its words. */
    private static final class Reading
    {
        final View from;
        final String how;
        final String words;

        Reading(final View from, final String how, final String words)
        {
            this.from = from;
            this.how = how;
            this.words = words;
        }

        @Override
        public String toString()
        {
            return how + " '" + words + "'";
        }
    }

    /** The column of the page, which counts what each of its views tells a screen reader, as it goes out. */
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
            // Its delegate's word first, whatever it makes of the event: what goes on is what is read.
            final boolean goes = super.onRequestSendAccessibilityEvent(child, event);
            if (goes)
            {
                read(child, event);
            }
            return goes;
        }
    }

    @Before
    public void setUp() throws Exception
    {
        screen = screens.build(Activity.class).setup();
        // The app's colours and times for the line (AirUi.sayOnLine), which the unit tests do not have.
        final Context context = BubbleTokens.context(screen.get(), 1f);
        final FrameLayout root = new FrameLayout(screen.get());
        final Column column = new Column(context);
        title = new TextView(context);
        title.setText(TITLE);
        ViewCompat.setAccessibilityHeading(title, true);
        column.addView(title);
        // The line under the PIN as AirStepKit.fieldNote makes it, but its type: a polite live region of its own,
        // kept quiet under a lock.
        line = new TextView(context);
        line.setMinLines(2);
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        SpokenOnce.quietUnderLock(line);
        column.addView(line);
        running = RunningLine.of(column, line);
        key = new Button(context);
        key.setText(KEY);
        column.addView(key);
        root.addView(column);
        screen.get().setContentView(root);
        // A screen that is not in front yet, as the lock is when it is shown again; a test brings it in front.
        screen.windowFocusChanged(false);
        idle(0L);
        assertTrue(line.isAttachedToWindow());
        accessibility = ShadowAccessibilityManager.getInstance(screen.get());
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        BubbleRows.motion(true);
    }

    @Test
    public void a_lock_shown_again_during_a_wait_reads_its_words_once_where_talkbacks_first_focus_comes_to_the_line()
    {
        spoken();
        assertFalse("the screen is not in front yet", line.hasWindowFocus());
        // The lock found the wait as it was shown again, before its window came in front.
        waitBegins(clock(30));
        idle(FADE_MS);
        screen.windowFocusChanged(true);
        idle(FIRST_FOCUS_MS);
        assertTrue(focus(line));
        idle(SECOND_MS - FADE_MS - FIRST_FOCUS_MS);
        runClock(29, 25);

        final List<Reading> heard = from(line);
        assertEquals("once, by TalkBack's focus, the time left as it stood then: " + heard, 1, heard.size());
        assertEquals("focus", heard.get(0).how);
        assertEquals(clock(30), heard.get(0).words);
    }

    @Test
    public void a_wait_found_just_after_the_window_came_is_read_once_too()
    {
        spoken();
        screen.windowFocusChanged(true);
        // The lock asks for the wait off the main thread: its answer may come after the window is in front.
        idle(FADE_MS);
        waitBegins(clock(30));
        idle(FIRST_FOCUS_MS - FADE_MS);
        assertTrue(focus(line));
        idle(SECOND_MS - FIRST_FOCUS_MS);
        runClock(29, 25);

        final List<Reading> heard = from(line);
        assertEquals("once, by TalkBack's focus: " + heard, 1, heard.size());
        assertEquals("focus", heard.get(0).how);
    }

    @Test
    public void where_talkbacks_first_focus_goes_elsewhere_the_line_says_its_words_once_after_the_screens_own()
    {
        spoken();
        waitBegins(clock(30));
        idle(FADE_MS);
        screen.windowFocusChanged(true);
        idle(FIRST_FOCUS_MS);
        // A TalkBack whose first focus goes to the title of the step.
        assertTrue(focus(title));
        idle(SECOND_MS - FADE_MS - FIRST_FOCUS_MS);
        runClock(29, 25);

        final List<Reading> heard = from(line);
        assertEquals("once: " + readings, 1, heard.size());
        assertTrue("from the line itself, after what TalkBack's focus read of the screen first: " + readings,
                   readings.indexOf(heard.get(0)) > readings.indexOf(from(title).get(0)));
    }

    @Test
    public void talkbacks_focus_on_the_line_hears_the_clock_of_a_wait_no_more()
    {
        spoken();
        screen.windowFocusChanged(true);
        // The screen has been in front for a while: no screen that comes.
        idle(IN_FRONT_MS);
        // A wrong try starts the wait, TalkBack's focus on the key it was typed on.
        assertTrue(focus(key));
        readings.clear();
        waitBegins(clock(30));
        idle(SECOND_MS);
        runClock(29, 28);
        idle(SECOND_MS / 2);
        assertTrue(focus(line));
        idle(SECOND_MS / 2);
        final int focused = from(line).size();
        runClock(27, 25);
        final int after = from(line).size();
        assertTrue(focus(key));
        idle(SECOND_MS / 2);
        line.setText(clock(24));
        idle(SECOND_MS / 2);
        assertTrue(focus(line));
        idle(100L);

        final List<Reading> heard = from(line);
        assertEquals("the wait once as it began, then the line where TalkBack's focus came to it: " + heard, 2,
                     focused);
        assertEquals("the clock under TalkBack's focus, none of its three changes: " + heard, focused, after);
        assertEquals("the line read again as TalkBack's focus came back to it, the time left then: " + heard, 3,
                     heard.size());
        assertEquals("live " + clock(30), heard.get(0).how + " " + heard.get(0).words);
        assertEquals("focus " + clock(28), heard.get(1).how + " " + heard.get(1).words);
        assertEquals("focus " + clock(24), heard.get(2).how + " " + heard.get(2).words);
    }

    @Test
    public void the_end_of_a_wait_gives_the_line_back_its_words_said_and_read_as_before()
    {
        spoken();
        screen.windowFocusChanged(true);
        // The screen has been in front for a while: no screen that comes.
        idle(IN_FRONT_MS);
        assertTrue(focus(key));
        waitBegins(clock(30));
        idle(SECOND_MS);
        runClock(29, 28);
        waitEnds();
        idle(SpokenOnce.SAYING_MS);
        readings.clear();

        AirUi.sayOnLine(line, WRONG, true);
        idle(FADE_MS);
        assertEquals("a refusal after the wait, said once as it shows: " + readings, 1, from(line).size());
        idle(SpokenOnce.SAYING_MS);
        assertTrue(focus(line));
        idle(100L);
        line.setText(TITLE);
        idle(100L);
        assertEquals("and a change of the line under TalkBack's focus read as TalkBack reads it: " + readings, 3,
                     from(line).size());
    }

    @Test
    public void the_line_is_driven_here_as_pin_activity_drives_it()
    {
        final String pin = ChatPinsTest.bare(BubbleTokens.read(JAVA + "PinActivity.java"));
        assertTrue("the clock of the line made with it",
                   pin.contains("column.addView(refusal,spaced(R.dimen.kq_space_8));"
                                + "waitLine=RunningLine.of(column,refusal);"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(pin, "privatevoidstartWait(finallongseconds)"),
                                   "ViewCompat.setAccessibilityLiveRegion(refusal,"
                                   + "ViewCompat.ACCESSIBILITY_LIVE_REGION_NONE);",
                                   "waitLine.start();if(waitLine.settled()){sayRefusal(waitWords(seconds));}"
                                   + "else{showWaitWords(waitWords(seconds));waitLine.owe(this::sayWaitLeft);}");
        assertTrue(ChatPinsTest.body(pin, "privatevoidshowWaitWords(finalCharSequencewords)")
                           .startsWith("{AirStepKit.showHint(refusal,words);"));
        assertEquals("{finalSpokenOncespoken=AirUi.heldForWords(refusal,null);if(spoken!=null){spoken.say(refusal"
                     + ".getText());}}", ChatPinsTest.body(pin, "privatevoidsayWaitLeft()"));
        assertTrue(ChatPinsTest.body(pin, "privatevoidonWaitTick()").contains("refusal.setText(waitWords(left));"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(pin, "privatevoidendWait()"), "waitLine.stop();",
                                   "ViewCompat.setAccessibilityLiveRegion(refusal,"
                                   + "ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);",
                                   "restRefusal();");
        assertTrue(ChatPinsTest.body(pin, "privatevoidsayRefusal(finalCharSequencewords)")
                           .contains("AirUi.sayOnLine(refusal,words,true);"));
    }

    // ---- the line as PinActivity drives it ----

    /**
     * startWait: the line's own live region off and its clock running; the words of the wait said on it at once on a
     * screen in front for a while (sayRefusal), else shown with nothing said (showWaitWords) and owed (sayWaitLeft).
     */
    private void waitBegins(final String words)
    {
        line.setAccessibilityLiveRegion(NONE);
        running.start();
        if (running.settled())
        {
            AirUi.sayOnLine(line, words, true);
        }
        else
        {
            AirStepKit.showHint(line, words);
            running.owe(() -> AirUi.heldForWords(line, null).say(line.getText()));
        }
    }

    /** onWaitTick, each second from {@code from} down to {@code to}: the time left on the line. */
    private void runClock(final int from, final int to)
    {
        for (int left = from; left >= to; left--)
        {
            line.setText(clock(left));
            idle(SECOND_MS);
        }
    }

    /** endWait: the clock stopped, the line's own live region back, then the line at rest, empty on a lock. */
    private void waitEnds()
    {
        running.stop();
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        AirStepKit.showHint(line, null);
    }

    // ---- what a screen reader reads ----

    /** TalkBack on: the screen reader of touch exploration. Its readings are counted from now. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
        readings.clear();
    }

    private static boolean focus(final View view)
    {
        return view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    /** The reading {@code event} of {@code from} makes, if any, as TalkBack reads (the class's comment). */
    private void read(final View from, final AccessibilityEvent event)
    {
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
        {
            add(from, "focus", shown(from));
            return;
        }
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        {
            return;
        }
        final int what = event.getContentChangeTypes();
        if ((from.getAccessibilityLiveRegion() != NONE)
            && ((what & (AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT
                         | AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION)) != 0))
        {
            add(from, "live", shown(from));
            return;
        }
        if (!from.createAccessibilityNodeInfo().isAccessibilityFocused())
        {
            return;
        }
        if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
        {
            add(from, "focused", text(from.getContentDescription()));
        }
        else if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT) != 0)
        {
            add(from, "focused", (from instanceof TextView) ? text(((TextView) from).getText()) : "");
        }
        else if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION) != 0)
        {
            add(from, "focused", text(ViewCompat.getStateDescription(from)));
        }
    }

    private void add(final View from, final String how, final String words)
    {
        if (!words.isEmpty())
        {
            readings.add(new Reading(from, how, words));
        }
    }

    /** What a view says as a screen reader reads it: its description, else its text. */
    private static String shown(final View view)
    {
        final String description = text(view.getContentDescription());
        if (!description.isEmpty() || !(view instanceof TextView))
        {
            return description;
        }
        return text(((TextView) view).getText());
    }

    private static String text(final CharSequence words)
    {
        return (words == null) ? "" : words.toString();
    }

    private List<Reading> from(final View view)
    {
        final List<Reading> found = new ArrayList<>();
        for (final Reading one : readings)
        {
            if (one.from == view)
            {
                found.add(one);
            }
        }
        return found;
    }

    /** The words of a wait with {@code seconds} left, as PinActivity.waitWords writes them in English. */
    private static String clock(final int seconds)
    {
        return String.format(Locale.ROOT, "Too many tries. Try again in %d:%02d.", seconds / 60, seconds % 60);
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
