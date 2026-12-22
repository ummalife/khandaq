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
        final String spokenWords = "Amina, See you";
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
        sender.setText("Amina");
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
