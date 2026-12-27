package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-56, level 2, 27.12.2026; docs/SPOKEN.md section 4, 1): the words of a wait of the PIN
 * are heard with reduced motion too. A wrong try starts a wait from the fifth, "Too many tries. Try again in
 * 0:30.", with the tries left after them from the seventh when erasing is on, and a lock shown again during a wait
 * says it again. The line under the PIN, a field's note, is a polite live region of its own, which a wait takes
 * off so that its count is not read every second. It took it off after the words: with reduced motion the line
 * says them at once (AirUi.sayOnLine) as its own live region, and stopped being one in the same moment, so
 * TalkBack, which reads a change of a live region a moment after it comes, from the line as it is then, found none
 * there and said nothing. Now a wait takes it off before its words, and the line says them as a line that is no
 * live region of its own: polite for their 2 seconds (SpokenOnce). With motion they were heard already, at the end
 * of their fade, the line no live region by then.
 * <p>
 * PinActivity is read in its source: unit tests run without the app's resources, and the page cannot be made here in
 * full. The lines on a plain screen, with the real AirUi.sayOnLine and SpokenOnce, show why the order counts: they
 * pass before the change as after it, by design, as they hold the reason and not the place.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): when a change of a live region goes out is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class PinWaitSpeechTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String OFF = "ViewCompat.setAccessibilityLiveRegion(refusal,"
                                      + "ViewCompat.ACCESSIBILITY_LIVE_REGION_NONE);";
    private static final String ON = "ViewCompat.setAccessibilityLiveRegion(refusal,"
                                     + "ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);";
    private static final String WRONG = "Wrong PIN.";
    private static final String WAIT = PinActivity.withTriesLeft(
            "Too many tries. Try again in 5:00.", "Tries left before everything on this device is erased: 3.");
    private static final String TICK = PinActivity.withTriesLeft(
            "Too many tries. Try again in 4:59.", "Tries left before everything on this device is erased: 3.");
    /** The fade of the line's words (kq_dur_state), and a little more. */
    private static final long FADE_MS = 300L;
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;

    @Rule
    public final Screens screens = new Screens();
    private Context context;
    private AccessibilityManager accessibility;
    private FrameLayout root;
    /** Every event of a view in the window as it went out, in order. */
    private final List<Sent> sent = new ArrayList<>();
    private int seen;

    /** An event as it went out to the window. */
    private static final class Sent
    {
        final int type;
        /** What changed, for a change of the view's content. */
        final int what;
        /** Whether the view was a live region as the event went out. */
        final int live;
        final String description;

        Sent(final View from, final AccessibilityEvent event)
        {
            this.type = event.getEventType();
            this.what = event.getContentChangeTypes();
            this.live = from.getAccessibilityLiveRegion();
            this.description = (event.getContentDescription() == null) ? ""
                                                                       : event.getContentDescription().toString();
        }

        /** A change of a live region that tells its description, as it went out. */
        boolean tells()
        {
            return (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) && (live != NONE)
                   && ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0);
        }

        @Override
        public String toString()
        {
            return AccessibilityEvent.eventTypeToString(type) + " what=" + what + " live=" + live + " '"
                   + description + "'";
        }
    }

    @Before
    public void setUp() throws Exception
    {
        final ActivityController<Activity> screen = screens.build(Activity.class).setup();
        // The app's colours and times for the line (AirUi.sayOnLine), which the unit tests do not have.
        context = BubbleTokens.context(screen.get(), 1f);
        root = new FrameLayout(screen.get())
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                sent.add(new Sent(child, event));
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        idle(0L);
        accessibility = ShadowAccessibilityManager.getInstance(screen.get());
        shadowOf(accessibility).setEnabled(true);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
        BubbleRows.motion(true);
    }

    @Test
    public void a_wait_takes_the_lines_own_live_region_off_before_it_says_its_words_and_its_end_gives_it_back()
    {
        final String pin = ChatPinsTest.bare(BubbleTokens.read(JAVA + "PinActivity.java"));
        final String wait = ChatPinsTest.body(pin, "privatevoidstartWait(finallongseconds)");
        final int off = wait.indexOf(OFF);
        assertTrue("the wait takes the line's live region off", off >= 0);
        assertTrue("before its words, which the line then says as no live region of its own",
                   off < wait.indexOf("sayRefusal(waitWords(seconds));"));
        assertEquals("once", off, wait.lastIndexOf(OFF));
        assertTrue("the end of the wait gives it back",
                   ChatPinsTest.body(pin, "privatevoidendWait()").contains(ON));
    }

    @Test
    public void a_wait_whose_live_region_goes_before_its_words_is_heard_with_motion_and_without()
    {
        for (final boolean motion : new boolean[]{true, false})
        {
            final TextView line = line();
            BubbleRows.motion(motion);
            mark();
            wrongTryWithWait(line, true);
            idle(FADE_MS);
            assertTrue((motion ? "with motion: " : "with reduced motion: ") + since(), heard(line, WAIT));
            idle(SpokenOnce.SAYING_MS);
            assertEquals("no live region after the words", NONE, line.getAccessibilityLiveRegion());
            assertNull(line.getContentDescription());
            mark();
            line.setText(TICK);
            idle(FADE_MS);
            assertFalse("the count is not read every second: " + since(), toldAny());
            root.removeView(line);
        }
    }

    @Test
    public void a_wait_whose_live_region_goes_after_its_words_is_heard_with_motion_only()
    {
        BubbleRows.motion(true);
        final TextView moving = line();
        mark();
        wrongTryWithWait(moving, false);
        idle(FADE_MS);
        assertTrue("with motion the words come at the fade's end, the line no live region by then: " + since(),
                   heard(moving, WAIT));
        root.removeView(moving);

        BubbleRows.motion(false);
        final TextView still = line();
        mark();
        wrongTryWithWait(still, false);
        idle(FADE_MS);
        assertTrue("the words went out as a change of its live region: " + since(), toldAny());
        assertFalse("but the line is none as TalkBack reads it: " + since(), heard(still, WAIT));
        assertEquals(NONE, still.getAccessibilityLiveRegion());
    }

    // ---- helpers ----

    /**
     * The line under the PIN as AirStepKit.fieldNote makes it, but its type: a polite live region of its own, kept
     * quiet under a lock, in the window.
     */
    private TextView line()
    {
        final TextView note = new TextView(context);
        note.setMinLines(2);
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        SpokenOnce.quietUnderLock(note);
        root.addView(note);
        idle(0L);
        assertTrue(note.isAttachedToWindow());
        return note;
    }

    /**
     * A wrong try that starts a wait, as PinActivity says it: the refusal (refuse), then the wait's words
     * (startWait), the line's own live region taken off before them or after them.
     */
    private static void wrongTryWithWait(final TextView line, final boolean offBefore)
    {
        AirUi.sayOnLine(line, WRONG, true);
        if (offBefore)
        {
            line.setAccessibilityLiveRegion(NONE);
        }
        AirUi.sayOnLine(line, WAIT, true);
        if (!offBefore)
        {
            line.setAccessibilityLiveRegion(NONE);
        }
    }

    /**
     * What TalkBack says since the mark: a change of the line as a live region that tells the words went out, and
     * the line, as TalkBack reads it a moment after, now the main thread is done, is still a live region described
     * as them.
     */
    private boolean heard(final TextView line, final String words)
    {
        boolean told = false;
        for (final Sent one : since())
        {
            told |= one.tells() && words.equals(one.description);
        }
        return told && (line.getAccessibilityLiveRegion() != NONE)
               && words.equals(String.valueOf(line.getContentDescription()));
    }

    /** Whether any change since the mark went out as a change of a live region that tells a description. */
    private boolean toldAny()
    {
        for (final Sent one : since())
        {
            if (one.tells())
            {
                return true;
            }
        }
        return false;
    }

    private void mark()
    {
        seen = sent.size();
    }

    private List<Sent> since()
    {
        return new ArrayList<>(sent.subList(seen, sent.size()));
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
