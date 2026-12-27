package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.ViewCompat;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (APP-13 a14, 27.12.2026; docs/SPOKEN.md sections 4 and 6): what the composer refused, or what failed as it
 * sent, is said by the line under the field that shows it, once it shows the words, through its own live region
 * (AirUi.sayOnLine, SpokenOnce), and is not announced. The row under the field keeps TalkBack's focus and its own
 * words, which read the line: the panels keep the line out of a screen reader's reach (AirChatPanel.start,
 * AirGroupPanel), and a notice of plain words puts it in reach for them, until it ends. Words with Details make the
 * row a button that reads them, and stay announced: a line in reach there would be a second button.
 * <p>
 * On a row and a line as the layouts and the panels make them, with the real AirComposerNotice, AirUi.sayOnLine and
 * SpokenOnce, and every event of the row and of what is in it as it goes out to the window.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): when a change of a live region goes out is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class ComposerNoticeSpeechTest
{
    private static final String WORDS = "Not sent: no room on the phone";
    private static final String OTHER = "The file is over 4 GB";
    private static final String HINT = "Messages here disappear after 1 day";
    private static final String CODE = "E21-4096";
    /** The fade of the line's words (kq_dur_state), and a little more. */
    private static final long FADE_MS = 300L;
    /** A frame of the screen on the clock of BubbleRows.framesOnTheClock. */
    private static final long FRAME_MS = 16L;
    /**
     * A quiet moment before words: longer than the 100 ms after which a change of the tree with nothing told before it
     * goes out at once (ViewConfiguration.getSendRecurringAccessibilityEventsInterval).
     */
    private static final long QUIET_MS = 300L;
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;

    @Rule
    public final Screens screens = new Screens();
    private Context context;
    private AccessibilityManager accessibility;
    private FrameLayout root;
    private LinearLayout row;
    private TextView line;
    private AirComposerNotice notice;
    /** How many times the panel drew its own words again, once a notice was over. */
    private int restored;
    /** Every event of the row and of what is in it as it went out, in order, each once. */
    private final List<Sent> sent = new ArrayList<>();
    /** The events of what is in the row on their way from it to the window. */
    private final Set<AccessibilityEvent> kept = Collections.newSetFromMap(new IdentityHashMap<>());
    private int seen;

    /** An event as it went out. */
    private static final class Sent
    {
        final View from;
        final int type;
        /** What changed, for a change of the view's content. */
        final int what;
        /** Whether the view was a live region as the event went out. */
        final int live;
        /**
         * Whether the view is a live region as a screen reader reads the event: a moment after it went out, once the
         * task of the main thread that sent it is done (frame by frame, as {@link #idle} runs them).
         */
        int read;
        final String description;
        final String text;

        Sent(final View from, final AccessibilityEvent event)
        {
            this.from = from;
            this.type = event.getEventType();
            this.what = event.getContentChangeTypes();
            this.live = from.getAccessibilityLiveRegion();
            this.read = live;
            this.description = (event.getContentDescription() == null) ? ""
                                                                       : event.getContentDescription().toString();
            final StringBuilder words = new StringBuilder();
            for (final CharSequence part : event.getText())
            {
                words.append(part);
            }
            this.text = words.toString();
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
            return AccessibilityEvent.eventTypeToString(type) + " from=" + from.getClass().getSimpleName() + " what="
                   + what + " live=" + live + " read=" + read + " '" + description + "' '" + text + "'";
        }
    }

    @Before
    public void setUp() throws Exception
    {
        // A frame every 16 ms, as on a phone: the line's fade takes its time, and a notice can end on its way.
        BubbleRows.framesOnTheClock();
        final ActivityController<Activity> screen = screens.build(Activity.class).setup();
        // The app's colours and times for the line (AirUi.sayOnLine), and the word of Details (AirErrorDetails), which
        // the unit tests do not have.
        context = withDetails(BubbleTokens.context(screen.get(), 1f));
        root = new FrameLayout(screen.get())
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                // The row's own: what is in it the row kept on its way here.
                if (!kept.remove(event))
                {
                    sent.add(new Sent(child, event));
                }
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        screen.get().setContentView(root);
        // The window takes its views in a frame of its own, and only then its focus.
        BubbleRows.frames(2);
        screen.windowFocusChanged(true);
        idle(0L);
        accessibility = ShadowAccessibilityManager.getInstance(screen.get());
        shadowOf(accessibility).setEnabled(true);
        composer();
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
        BubbleRows.motion(true);
    }

    @Test
    public void plain_words_are_told_once_by_the_line_as_it_shows_them_and_not_announced()
    {
        for (final boolean motion : new boolean[]{true, false})
        {
            BubbleRows.motion(motion);
            final String how = motion ? "with motion: " : "with reduced motion: ";
            mark();
            sayAtComposer(WORDS, null);
            idle(FADE_MS);
            assertTrue(how + "the line says them through its own live region: " + since(), heard(WORDS));
            assertEquals(how + "once: " + since(), 1, told());
            assertEquals(how + "and nothing announces them: " + since(), 0, announced());
            idle(SpokenOnce.SAYING_MS);
            assertEquals(how + "no live region after the words", NONE, line.getAccessibilityLiveRegion());
            assertNull(how + "nor their description", line.getContentDescription());
            assertTrue(how + "TalkBack still stops on the row", ViewCompat.isScreenReaderFocusable(row));
            assertEquals(how + "which reads the panel's words", WORDS, String.valueOf(row.getContentDescription()));
            notice.end();
            idle(0L);
        }
    }

    /**
     * Plain words after a quiet moment, as the device test met them on Android 13 with animations off: the line comes
     * into reach and shows the words in one task of the main thread, and the change of its reach, the first change
     * after 100 ms with none told, goes out at once with the line as its source. A screen reader reads a change a
     * moment after it goes out, from the line as it is then: of all the line's changes, the words are its one change
     * of a live region, with reduced motion and with motion (APP-13 a14).
     */
    @Test
    public void plain_words_after_a_quiet_moment_are_one_change_of_a_live_region_as_a_screen_reader_reads_them()
    {
        // Words before, which leave the dot gone, as the panel's own words do not bring it back.
        BubbleRows.motion(true);
        sayAtComposer(OTHER, null);
        idle(FADE_MS + SpokenOnce.SAYING_MS);
        notice.end();
        for (final boolean motion : new boolean[]{false, true})
        {
            BubbleRows.motion(motion);
            final String how = motion ? "with motion: " : "with reduced motion: ";
            idle(QUIET_MS);
            mark();
            sayAtComposer(WORDS, null);
            idle(FADE_MS);
            assertEquals(how + "one change of the line read as a live region: " + since(), 1, readAsLive());
            assertTrue(how + "the words: " + since(), heard(WORDS));
            idle(SpokenOnce.SAYING_MS);
            notice.end();
        }
    }

    @Test
    public void the_line_is_in_reach_for_plain_words_and_out_of_it_again_as_the_notice_ends()
    {
        sayAtComposer(WORDS, null);
        assertTrue("in a screen reader's reach for its words", line.isImportantForAccessibility());
        idle(FADE_MS);
        notice.end();
        assertEquals("out of it again, as the row reads it", View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                     line.getImportantForAccessibility());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
        assertEquals("the panel's words are back", 1, restored);
        mark();
        idle(SpokenOnce.SAYING_MS);
        assertEquals("the end says nothing: " + since(), 0, told() + announced());
    }

    @Test
    public void a_notice_that_ends_on_its_way_into_sight_says_nothing()
    {
        BubbleRows.motion(true);
        mark();
        sayAtComposer(WORDS, null);
        idle(FADE_MS / 3);
        notice.end();
        idle(FADE_MS + SpokenOnce.SAYING_MS);
        assertEquals("nothing told: " + since(), 0, told());
        assertEquals("nothing announced: " + since(), 0, announced());
    }

    @Test
    public void words_with_details_stay_announced_and_the_line_no_button_of_its_own()
    {
        for (final boolean motion : new boolean[]{true, false})
        {
            BubbleRows.motion(motion);
            final String how = motion ? "with motion: " : "with reduced motion: ";
            mark();
            sayAtComposer(WORDS, CODE);
            idle(FADE_MS);
            assertFalse(how + "the row, a button, reads them: the line stays out of reach",
                        line.isImportantForAccessibility());
            assertEquals(how + "announced once: " + since(), 1, announced(WORDS));
            assertEquals(how + "no live region tells them: " + since(), 0, told());
            notice.end();
            idle(SpokenOnce.SAYING_MS);
        }
    }

    @Test
    public void plain_words_and_words_with_details_take_each_others_place_each_said_its_own_way()
    {
        BubbleRows.motion(true);
        sayAtComposer(OTHER, CODE);
        idle(FADE_MS);
        mark();
        sayAtComposer(WORDS, null);
        idle(FADE_MS);
        assertTrue("plain words after Details are told by the line: " + since(), heard(WORDS));
        assertEquals("once: " + since(), 1, told());
        assertEquals("not announced: " + since(), 0, announced());
        idle(SpokenOnce.SAYING_MS);
        mark();
        sayAtComposer(OTHER, CODE);
        idle(FADE_MS);
        assertFalse("Details after plain words take the line out of reach", line.isImportantForAccessibility());
        assertEquals("and are announced: " + since(), 1, announced(OTHER));
        assertEquals("not told by a live region: " + since(), 0, told());
        notice.end();
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, line.getImportantForAccessibility());
    }

    // ---- helpers ----

    /**
     * The row under the field and its line, as activity_message_list.xml and AirChatPanel make them: the notice made
     * first, then the row made one stop that reads the line (AirChatPanel.start), in the window.
     */
    private void composer()
    {
        row = new LinearLayout(context)
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                kept.add(event);
                sent.add(new Sent(child, event));
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        row.setOrientation(LinearLayout.HORIZONTAL);
        final View dot = new View(context);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line = new TextView(context);
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        row.addView(dot, new LinearLayout.LayoutParams(8, 8));
        row.addView(line, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row);
        notice = new AirComposerNotice(line, dot, () -> {
            restored++;
            line.setText(HINT);
            row.setContentDescription(HINT);
        });
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.setAccessibilityLiveRegion(NONE);
        ViewCompat.setScreenReaderFocusable(row, true);
        line.setText(HINT);
        row.setContentDescription(HINT);
        BubbleRows.frames(2);
        assertTrue(line.isAttachedToWindow());
    }

    /**
     * As AirChatPanel.sayAtComposer: the notice, then the row's words drawn from the line (updateHintRow), in one task
     * of the main thread, whose changes a screen reader reads once it is done.
     */
    private void sayAtComposer(final String text, final String code)
    {
        final int from = sent.size();
        notice.show(text, true, code);
        row.setContentDescription(line.getText().toString());
        readFrom(from);
    }

    /**
     * What TalkBack says since the mark: a change of the line as a live region that tells the words went out, and
     * the line, as TalkBack reads it a moment after, now the main thread is done, is still a live region described
     * as them.
     */
    private boolean heard(final String words)
    {
        boolean told = false;
        for (final Sent one : since())
        {
            told |= (one.from == line) && one.tells() && words.equals(one.description);
        }
        return told && (line.getAccessibilityLiveRegion() != NONE)
               && words.equals(String.valueOf(line.getContentDescription()));
    }

    /**
     * How many changes of the line since the mark a screen reader reads as changes of a live region: the line a live
     * region as it reads them, once the task that sent them is done, whatever changed.
     */
    private int readAsLive()
    {
        int n = 0;
        for (final Sent one : since())
        {
            n += ((one.from == line) && (one.type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                  && (one.read != NONE)) ? 1 : 0;
        }
        return n;
    }

    /** The events sent from {@code from} on, as a screen reader reads them: from their views as they are now. */
    private void readFrom(final int from)
    {
        for (final Sent one : sent.subList(from, sent.size()))
        {
            one.read = one.from.getAccessibilityLiveRegion();
        }
    }

    /** How many changes since the mark went out as a change of a live region that tells a description. */
    private int told()
    {
        int n = 0;
        for (final Sent one : since())
        {
            n += one.tells() ? 1 : 0;
        }
        return n;
    }

    /** How many announcements went out since the mark. */
    private int announced()
    {
        int n = 0;
        for (final Sent one : since())
        {
            n += (one.type == AccessibilityEvent.TYPE_ANNOUNCEMENT) ? 1 : 0;
        }
        return n;
    }

    /** How many announcements of {@code words} went out since the mark. */
    private int announced(final String words)
    {
        int n = 0;
        for (final Sent one : since())
        {
            n += ((one.type == AccessibilityEvent.TYPE_ANNOUNCEMENT) && words.equals(one.text)) ? 1 : 0;
        }
        return n;
    }

    private void mark()
    {
        seen = sent.size();
    }

    private List<Sent> since()
    {
        return new ArrayList<>(sent.subList(seen, sent.size()));
    }

    /**
     * {@code ms} of the clock, a frame of the screen at a time (BubbleRows.frames), as the line's fade runs; the
     * changes of each frame read as a screen reader reads them, once it is done.
     */
    private void idle(final long ms)
    {
        if (ms <= 0L)
        {
            final int from = sent.size();
            shadowOf(Looper.getMainLooper()).idle();
            readFrom(from);
            return;
        }
        for (long frame = 0L; frame < ms; frame += FRAME_MS)
        {
            final int from = sent.size();
            BubbleRows.frames(1);
            readFrom(from);
        }
    }

    /** {@code tokens} with the word of Details as well, which AirErrorDetails puts after the words of a failure. */
    @NonNull
    private static Context withDetails(@NonNull final Context tokens)
    {
        final Resources inner = tokens.getResources();
        final Resources resources = new Resources(inner.getAssets(), inner.getDisplayMetrics(),
                                                  inner.getConfiguration())
        {
            @Override
            public CharSequence getText(final int id)
            {
                return (id == R.string.error_details) ? "Details" : inner.getText(id);
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                return inner.getColor(id, theme);
            }

            @Override
            public int getInteger(final int id)
            {
                return inner.getInteger(id);
            }

            @Override
            public float getDimension(final int id)
            {
                return inner.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return inner.getDimensionPixelSize(id);
            }
        };
        return new ContextWrapper(tokens)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }
}
