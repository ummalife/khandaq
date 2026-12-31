package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 4): a line says its words once, through its own live region, in
 * place of an announcement. On views of the framework in a window, with every event of them as it goes out to the
 * window: whether the view was a live region then (what a screen reader speaks), its description, and what changed.
 * What each place of the app gives it is SpokenWiringTest's.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): when a change of a live region goes out is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class SpokenOnceTest
{
    private static final String WORDS = "Couldn't edit photo";
    private static final String OTHER_WORDS = "Couldn't send photo";
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;
    private static final int POLITE = View.ACCESSIBILITY_LIVE_REGION_POLITE;
    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private FrameLayout root;
    private TextView line;
    /** Every event of a view in the window as it went out, in order. */
    private final List<Sent> sent = new ArrayList<>();
    private int seen;

    /** An event as it went out to the window. */
    private static final class Sent
    {
        final View from;
        final int type;
        /** What changed, for a change of the view's content. */
        final int what;
        final int live;
        final String description;

        Sent(final View from, final AccessibilityEvent event)
        {
            this.from = from;
            this.type = event.getEventType();
            this.what = event.getContentChangeTypes();
            this.live = from.getAccessibilityLiveRegion();
            this.description = (event.getContentDescription() == null) ? "" : event.getContentDescription().toString();
        }

        /** Whether a screen reader speaks it: a change of a live region that tells its description. */
        boolean tells()
        {
            return (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) && (live != NONE)
                   && ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0);
        }

        @Override
        public String toString()
        {
            return AccessibilityEvent.eventTypeToString(type) + " what=" + what + " live=" + live + " '" + description
                   + "'";
        }
    }

    @Before
    public void setUp() throws Exception
    {
        screen = Robolectric.buildActivity(Activity.class).setup();
        final Context context = screen.get();
        root = new FrameLayout(context)
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                sent.add(new Sent(child, event));
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        line = new TextView(context);
        line.setText("1 / 3");
        root.addView(line);
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        idle(0L);
        accessibility = ShadowAccessibilityManager.getInstance(context);
        shadowOf(accessibility).setEnabled(true);
        assertTrue("the line is in the window", line.isAttachedToWindow());
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
    }

    @Test
    public void the_words_go_out_once_from_the_line_as_a_live_region()
    {
        final SpokenOnce spoken = new SpokenOnce(line);
        line.setText(WORDS);
        mark();
        spoken.say(WORDS);
        final List<Sent> out = since();
        assertEquals("one change goes out: " + out, 1, out.size());
        assertTrue("a change of a polite live region that tells the words: " + out, out.get(0).tells());
        assertEquals(POLITE, out.get(0).live);
        assertEquals(WORDS, out.get(0).description);
        assertEquals(line, out.get(0).from);
        assertTrue(spoken.saying());
        assertTrue("its end waits", spoken.waiting());
        mark();
        idle(SpokenOnce.SAYING_MS);
        assertFalse(spoken.saying());
        assertFalse(spoken.waiting());
        assertEquals("no live region after it", NONE, line.getAccessibilityLiveRegion());
        assertNull("no description after it", line.getContentDescription());
        assertEquals("its end says nothing", 0, live(since()));
        assertEquals("the line shows what it showed", WORDS, line.getText().toString());
        assertNoAnnouncement();
    }

    @Test
    public void its_other_changes_in_that_time_are_held_back()
    {
        final SpokenOnce spoken = new SpokenOnce(line);
        spoken.say(WORDS);
        mark();
        line.setText("2 / 3");
        line.setText("3 / 3");
        line.setVisibility(View.INVISIBLE);
        line.setVisibility(View.VISIBLE);
        idle(SpokenOnce.SAYING_MS / 2);
        assertEquals("nothing else of it goes out while it says the words: " + since(), 0, since().size());
        idle(SpokenOnce.SAYING_MS);
        mark();
        line.setText("1 / 3");
        idle(0L);
        assertEquals("after them its changes are no live region's: " + since(), 0, live(since()));
        assertNoAnnouncement();
    }

    @Test
    public void the_same_words_again_are_said_again()
    {
        final SpokenOnce spoken = new SpokenOnce(line);
        line.setText(WORDS);
        mark();
        spoken.say(WORDS);
        spoken.say(WORDS);
        assertEquals("said again while it says them: " + since(), 2, told(since()));
        idle(SpokenOnce.SAYING_MS + 100L);
        mark();
        spoken.say(WORDS);
        assertEquals("said again after them: " + since(), 1, told(since()));
        assertNoAnnouncement();
    }

    /**
     * New words told while the line still says others go out as one change, read as a screen reader reads each change:
     * a moment after it went out, from the line as it is then. The end of the words before goes with its changes still
     * held back: told, it would be read as the new words too (GRP-38).
     */
    @Test
    public void new_words_while_others_are_said_go_out_as_one_change_read_as_the_line_is_then()
    {
        final SpokenOnce spoken = new SpokenOnce(line);
        line.setText(WORDS);
        spoken.say(WORDS);
        idle(SpokenOnce.SAYING_MS / 4);
        mark();
        spoken.say(OTHER_WORDS);
        idle(SpokenOnce.SAYING_MS / 4);
        assertEquals("the new words, once", 1, readNow(of(line, since())));
        assertEquals(OTHER_WORDS, String.valueOf(line.getContentDescription()));
        assertNoAnnouncement();
    }

    @Test
    public void a_line_out_of_sight_says_nothing()
    {
        // Each place says the words once its line shows them: a change of a view out of sight goes nowhere.
        final SpokenOnce spoken = new SpokenOnce(line);
        line.setVisibility(View.GONE);
        mark();
        spoken.say(WORDS);
        assertEquals(since().toString(), 0, since().size());
    }

    @Test
    public void leaving_the_window_ends_it()
    {
        final SpokenOnce spoken = new SpokenOnce(line);
        spoken.say(WORDS);
        root.removeView(line);
        assertFalse(spoken.saying());
        assertFalse("nothing waits", spoken.waiting());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
    }

    /**
     * The band of a message, as AirBandView builds it: one button that says the sender and the text, with a hint and
     * a dismiss of its own, and the words as an element with no text of their own. The words say it: a live region is
     * read with its role and its hint, which the band has and the words have not.
     */
    @Test
    public void the_words_of_a_band_say_it_without_the_role_and_the_hint_of_the_band()
    {
        final Context context = screen.get();
        final String spokenWords = "Ample, See you";
        // The band hands on each event of its words as it goes out, as the root does for its own children.
        final LinearLayout band = new LinearLayout(context)
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                sent.add(new Sent(child, event));
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        final LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        final TextView sender = new TextView(context);
        sender.setText("Ample");
        final TextView text = new TextView(context);
        text.setText("See you");
        words.addView(sender);
        words.addView(text);
        band.addView(words);
        final ImageButton close = new ImageButton(context);
        close.setContentDescription("Put away");
        band.addView(close);
        band.setClickable(true);
        band.setFocusable(true);
        band.setContentDescription(spokenWords);
        ViewCompat.setAccessibilityDelegate(band, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                          @NonNull final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                info.setHintText("Opens the chat");
            }
        });
        words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (int i = 0; i < words.getChildCount(); i++)
        {
            words.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        final SpokenOnce spoken = new SpokenOnce(words);
        root.addView(band);
        idle(0L);
        mark();
        spoken.say(spokenWords);
        final List<Sent> out = of(words, since());
        assertEquals(since().toString(), 1, out.size());
        assertTrue(out.toString(), out.get(0).tells());
        assertEquals(words, out.get(0).from);
        assertEquals(spokenWords, out.get(0).description);

        final AccessibilityNodeInfo node = words.createAccessibilityNodeInfo();
        assertEquals("the words alone", spokenWords, String.valueOf(node.getContentDescription()));
        assertNull("no hint", node.getHintText());
        assertEquals("no role", LinearLayout.class.getName(), String.valueOf(node.getClassName()));
        assertEquals("their lines are not read", 0, node.getChildCount());
        assertFalse(node.isClickable() || node.isFocusable());
        final AccessibilityNodeInfo button = band.createAccessibilityNodeInfo();
        assertEquals("the band has the hint the words have not", "Opens the chat",
                     String.valueOf(button.getHintText()));
        assertEquals(Button.class.getName(), String.valueOf(button.getClassName()));

        idle(SpokenOnce.SAYING_MS);
        assertNull("after them the words have nothing to read",
                   words.createAccessibilityNodeInfo().getContentDescription());
        assertNoAnnouncement();
    }

    /**
     * A line comes into sight with its words (AirUi.sayOnLine): its text, its fade from nothing and its rise are held
     * back, and the words go out once, when it says them.
     */
    @Test
    public void nothing_of_its_way_into_sight_is_told()
    {
        final SpokenOnce spoken = new SpokenOnce(line);
        mark();
        spoken.hold();
        comeIntoSight(WORDS);
        assertEquals("nothing told on its way: " + since(), 0, of(line, since()).size());
        assertTrue("its end waits", spoken.waiting());
        spoken.say(WORDS);
        idle(SpokenOnce.SAYING_MS + 100L);
        final List<Sent> out = of(line, since());
        assertEquals("the words once: " + out, 1, told(out));
        assertEquals("and nothing else said: " + out, 1, live(out));
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
        assertNoAnnouncement();
    }

    /**
     * Why a field note's words go out by its description: its text set again the same is no change of its live region
     * from Android 13, and the same refusal twice would be said once.
     */
    @Test
    public void the_same_text_again_is_no_change_from_android_13()
    {
        line.setAccessibilityLiveRegion(POLITE);
        line.setText(WORDS);
        idle(200L);
        mark();
        line.setText(WORDS);
        idle(200L);
        assertEquals(since().toString(), (Build.VERSION.SDK_INT >= 33) ? 0 : 1, live(of(line, since())));
    }

    /**
     * A field note (AirStepKit.fieldNote) is a polite live region of its own and stays one, as it is: only its
     * description tells the words. The same words shown on it again are said again, once each time.
     */
    @Test
    public void a_live_region_of_its_own_says_the_same_words_once_each_time_they_come()
    {
        line.setAccessibilityLiveRegion(POLITE);
        final SpokenOnce spoken = new SpokenOnce(line);
        for (int time = 1; time <= 2; time++)
        {
            mark();
            spoken.hold();
            comeIntoSight(WORDS);
            spoken.say(WORDS);
            assertEquals("its live region as it was", POLITE, line.getAccessibilityLiveRegion());
            idle(SpokenOnce.SAYING_MS + 100L);
            final List<Sent> out = of(line, since());
            assertEquals("said once, time " + time + ": " + out, 1, live(out));
            assertEquals(1, told(out));
        }
        assertEquals("its live region stays", POLITE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
        mark();
        line.setText("1 / 3");
        assertEquals("its own changes are told again: " + since(), 1, live(of(line, since())));
        assertNoAnnouncement();
    }

    /** A wait of the PIN takes the live region of its line off right after the words: it stays off after them. */
    @Test
    public void a_live_region_of_its_own_changed_meanwhile_is_left_as_it_is()
    {
        line.setAccessibilityLiveRegion(POLITE);
        final SpokenOnce spoken = new SpokenOnce(line);
        spoken.hold();
        line.setText(WORDS);
        spoken.say(WORDS);
        mark();
        line.setAccessibilityLiveRegion(NONE);
        line.setText("Try again in 29 s");
        idle(SpokenOnce.SAYING_MS + 100L);
        assertFalse(spoken.saying());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
        assertEquals("nothing told: " + since(), 0, live(of(line, since())));
    }

    @Test
    public void a_hold_with_no_words_ends_by_itself()
    {
        line.setAccessibilityLiveRegion(POLITE);
        final SpokenOnce spoken = new SpokenOnce(line);
        spoken.hold();
        mark();
        line.setText("2 / 3");
        idle(SpokenOnce.SAYING_MS / 2);
        assertEquals(since().toString(), 0, of(line, since()).size());
        idle(SpokenOnce.SAYING_MS);
        assertFalse(spoken.waiting());
        assertFalse(spoken.saying());
        mark();
        line.setText("3 / 3");
        assertEquals("told again: " + since(), 1, live(of(line, since())));
        assertEquals(POLITE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
    }

    /**
     * A failure's Details make a button of a field note (AirErrorDetails, AirUi.sayOnLine): its events still go out
     * through SpokenOnce, held back but the words, and after Details as before them.
     */
    @Test
    public void under_details_it_still_holds_back_and_says_the_words_once()
    {
        final String words = WORDS + "  Details";
        line.setAccessibilityLiveRegion(POLITE);
        final SpokenOnce spoken = new SpokenOnce(line);
        AirErrorDetails.attach(line, "E-104");
        assertEquals("a button", Button.class.getName(),
                     String.valueOf(line.createAccessibilityNodeInfo().getClassName()));
        for (int time = 1; time <= 2; time++)
        {
            mark();
            spoken.hold();
            comeIntoSight(words);
            spoken.say(words);
            idle(SpokenOnce.SAYING_MS + 100L);
            final List<Sent> out = of(line, since());
            assertEquals("said once, time " + time + ": " + out, 1, live(out));
            assertEquals(1, told(out));
            assertEquals(words, out.get(0).description);
        }
        AirErrorDetails.attach(line, null);
        assertEquals("no button", TextView.class.getName(),
                     String.valueOf(line.createAccessibilityNodeInfo().getClassName()));
        mark();
        spoken.hold();
        line.setText("2 / 3");
        assertEquals("held back as before Details: " + since(), 0, of(line, since()).size());
        spoken.end();
    }

    /**
     * A field note's failure with Details shown twice (AirUi.sayOnLine): a click taken off or put on is a change, which
     * a live region of its own tells at once, so the line is held from before its Details goes and comes
     * (AirUi.heldForWords). Each time the words are all it tells, once. Before, it told the click put on before the
     * words, and the second time the click taken off as well.
     */
    @Test
    public void a_field_note_tells_nothing_of_its_details_going_and_coming()
    {
        final String words = WORDS + "  Details";
        line.setAccessibilityLiveRegion(POLITE);
        for (int time = 1; time <= 2; time++)
        {
            mark();
            final SpokenOnce spoken = AirUi.heldForWords(line, "E-104");
            assertNotNull("said by the line", spoken);
            comeIntoSight(words);
            assertEquals("nothing told before the words, time " + time + ": " + since(), 0, live(of(line, since())));
            spoken.say(words);
            idle(SpokenOnce.SAYING_MS + 100L);
            final List<Sent> out = of(line, since());
            assertEquals("said once, time " + time + ": " + out, 1, live(out));
            assertEquals(1, told(out));
            // Made clickable, the line takes the focus of a window out of touch mode (the first time): no change.
            for (final Sent one : out)
            {
                assertTrue("the words: " + out, !one.tells() || words.equals(one.description));
            }
        }
        assertEquals("a button", Button.class.getName(),
                     String.valueOf(line.createAccessibilityNodeInfo().getClassName()));
        assertNoAnnouncement();
    }

    /**
     * A plain line whose failure with Details was announced (AirUi.sayOnLine) says its next words itself, held on its
     * way into sight: its SpokenOnce is made once that Details has gone, which puts back the delegate the line had
     * before it, and SpokenOnce's with it if it were made before.
     */
    @Test
    public void a_plain_line_after_announced_details_holds_its_next_words_itself()
    {
        assertNull("a plain line with Details is announced", AirUi.heldForWords(line, "E-104"));
        final SpokenOnce spoken = AirUi.heldForWords(line, null);
        assertNotNull("its next words said by the line", spoken);
        assertEquals("no button", TextView.class.getName(),
                     String.valueOf(line.createAccessibilityNodeInfo().getClassName()));
        mark();
        comeIntoSight(WORDS);
        assertEquals("nothing of its way into sight goes out: " + since(), 0, of(line, since()).size());
        spoken.say(WORDS);
        idle(SpokenOnce.SAYING_MS + 100L);
        final List<Sent> out = of(line, since());
        assertEquals("the words once: " + out, 1, told(out));
        assertEquals("and nothing else said: " + out, 1, live(out));
        assertNoAnnouncement();
    }

    /** What AirUi.sayOnLine does to the line as it shows the words: the text, then a fade from nothing with a rise. */
    private void comeIntoSight(final CharSequence words)
    {
        line.setText(words);
        line.setAlpha(0f);
        line.setTranslationY(4f);
        idle(120L);
        line.setAlpha(0.5f);
        idle(120L);
        line.setAlpha(1f);
        line.setTranslationY(0f);
    }

    private void mark()
    {
        seen = sent.size();
    }

    private List<Sent> since()
    {
        return new ArrayList<>(sent.subList(seen, sent.size()));
    }

    private static List<Sent> of(final View from, final List<Sent> out)
    {
        final List<Sent> of = new ArrayList<>();
        for (final Sent one : out)
        {
            if (one.from == from)
            {
                of.add(one);
            }
        }
        return of;
    }

    private static int live(final List<Sent> out)
    {
        int n = 0;
        for (final Sent one : out)
        {
            if ((one.type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) && (one.live != NONE))
            {
                n++;
            }
        }
        return n;
    }

    private static int told(final List<Sent> out)
    {
        int n = 0;
        for (final Sent one : out)
        {
            if (one.tells())
            {
                n++;
            }
        }
        return n;
    }

    /**
     * How many of {@code out} a screen reader says as it reads each a moment after it went out, from its view as it is
     * then: a change of a view that is a live region by then and has words to say.
     */
    private static int readNow(final List<Sent> out)
    {
        int n = 0;
        for (final Sent one : out)
        {
            final CharSequence words = one.from.getContentDescription();
            if ((one.type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                && (one.from.getAccessibilityLiveRegion() != NONE) && (words != null) && (words.length() > 0))
            {
                n++;
            }
        }
        return n;
    }

    private void assertNoAnnouncement()
    {
        for (final Sent one : sent)
        {
            assertFalse("no announcement: " + sent, one.type == AccessibilityEvent.TYPE_ANNOUNCEMENT);
        }
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
