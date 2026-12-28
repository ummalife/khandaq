package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md): the state line of the call screen says "Connected" once, the
 * moment the call is up, through its own live region; the timer never speaks by itself, taking it back says nothing,
 * and nothing of it outlives the line in its window. On a line of the framework in a window, with every event of the
 * line as it goes out to its parent: whether the line was a live region then (what a screen reader speaks) and its
 * description. The call screen's wiring and the words by their sources. KHANDAQ (APP-13 a3b): while the call is up
 * the timer runs on the line, read once (RunningLine), as TalkBack reads the events the parent lets go on
 * (TalkBackReads).
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): when a change of a live region goes out is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class CallStateSpeechTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String CONNECTED = "Connected";
    private static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;
    /**
     * A quiet moment: longer than the 100 ms a window keeps between two changes of its content it sends
     * (ViewConfiguration.getSendRecurringAccessibilityEventsInterval); a change in them is held till they are past.
     */
    private static final long QUIET_MS = 300L;
    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private TextView line;
    private CallStateSpeech speech;
    /** Every event of the line as it went out, in order. */
    private final List<Sent> sent = new ArrayList<>();
    /** What TalkBack read of the line's window, as its parent lets the events go on. */
    private final TalkBackReads reads = new TalkBackReads();
    private int seen;

    /** An event of the line as it went out to its parent. */
    private static final class Sent
    {
        final int type;
        /** What changed, for a change of the line's content. */
        final int what;
        final int live;
        final String description;

        Sent(final AccessibilityEvent event, final int live)
        {
            this.type = event.getEventType();
            this.what = event.getContentChangeTypes();
            this.live = live;
            this.description = (event.getContentDescription() == null) ? "" : event.getContentDescription().toString();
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
        line = new TextView(context);
        final FrameLayout root = new FrameLayout(context)
        {
            @Override
            public boolean onRequestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                if (child == line)
                {
                    sent.add(new Sent(event, line.getAccessibilityLiveRegion()));
                }
                // The line's parent: its delegate's word, whatever it makes of the event, is what TalkBack reads.
                final boolean goes = super.onRequestSendAccessibilityEvent(child, event);
                if (goes)
                {
                    reads.read(child, event);
                }
                return goes;
            }
        };
        root.addView(line);
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        idle();
        accessibility = ShadowAccessibilityManager.getInstance(context);
        shadowOf(accessibility).setEnabled(true);
        speech = new CallStateSpeech(line, CONNECTED);
        assertTrue("the line is in the window", line.isAttachedToWindow());
        // The delegate of the line's run (RunningLine) makes its parent important for accessibility: a change of the
        // window, sent now. The tests start after a quiet moment, as the call screen's first state comes later.
        idle(QUIET_MS);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
    }

    @Test
    public void the_moment_the_call_is_up_the_line_says_connected_once()
    {
        show(false, "Calling");
        mark();
        show(true, "0:00");
        assertEquals("one change goes out, described as Connected", List.of(CONNECTED), said());
        assertEquals("a polite live region", View.ACCESSIBILITY_LIVE_REGION_POLITE, line.getAccessibilityLiveRegion());
        assertEquals(CONNECTED, String.valueOf(line.getContentDescription()));
        assertTrue(speech.saying());
        assertTrue("its end waits", speech.waiting());
        assertEquals("the timer shows", "0:00", line.getText().toString());
    }

    @Test
    public void an_incoming_call_answered_says_it_too()
    {
        show(false, "Incoming call");
        mark();
        show(true, "0:00");
        assertEquals(List.of(CONNECTED), said());
    }

    @Test
    public void the_ticks_while_it_says_connected_are_held_back()
    {
        show(false, "Calling");
        show(true, "0:00");
        mark();
        tick("0:01");
        assertTrue(speech.saying());
        assertEquals("no change of the line goes out while it says Connected", List.of(), changes());
    }

    @Test
    public void the_rest_of_the_line_is_told_while_it_says_connected()
    {
        show(false, "Calling");
        show(true, "0:00");
        mark();
        line.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);
        assertEquals("a move onto the line goes out", 1, since().size());
        assertEquals(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED, since().get(0).type);
    }

    @Test
    public void after_two_seconds_the_line_reads_its_timer_again_and_the_ticks_say_nothing()
    {
        show(false, "Calling");
        show(true, "0:00");
        tick("0:01");
        tick("0:02");
        assertFalse("the time of Connected is over", speech.saying());
        assertFalse(speech.waiting());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull("the line reads its timer", line.getContentDescription());
        mark();
        tick("0:03");
        tick("0:04");
        assertEquals("no tick is said", List.of(), said());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
    }

    /** No live region first, then no description: the end goes out, as no change a screen reader speaks. */
    @Test
    public void taking_it_back_says_nothing()
    {
        show(false, "Calling");
        show(true, "0:00");
        mark();
        idle(CallStateSpeech.SAYING_MS + 500L);
        assertFalse(speech.saying());
        assertEquals("nothing the end sends is said", List.of(), said());
        boolean told = false;
        for (final Sent s : since())
        {
            told |= (s.type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) && s.description.isEmpty();
        }
        assertTrue("the line without its description goes out, as no live region: " + since(), told);
    }

    @Test
    public void a_screen_opened_with_the_call_already_up_says_nothing()
    {
        mark();
        show(true, "4:12");
        tick("4:13");
        assertEquals(List.of(), said());
        assertFalse(speech.saying());
        assertFalse(speech.waiting());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
    }

    @Test
    public void the_call_ending_while_it_says_connected_ends_that_first()
    {
        show(false, "Calling");
        show(true, "0:00");
        mark();
        speech.end();
        assertFalse(speech.saying());
        assertFalse("nothing waits", speech.waiting());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
        line.setText("Call ended");
        idle(CallStateSpeech.SAYING_MS);
        assertEquals("Call ended", line.getText().toString());
        assertEquals("the line says nothing more itself", List.of(), said());
    }

    @Test
    public void the_end_of_a_call_that_said_nothing_changes_nothing()
    {
        show(false, "Calling");
        mark();
        speech.end();
        idle(CallStateSpeech.SAYING_MS);
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
        assertEquals(List.of(), changes());
    }

    @Test
    public void up_again_after_the_words_says_it_again()
    {
        show(false, "Calling");
        show(true, "0:00");
        idle(CallStateSpeech.SAYING_MS);
        show(false, "Calling");
        mark();
        show(true, "0:00");
        assertEquals(List.of(CONNECTED), said());
    }

    @Test
    public void up_again_while_it_says_connected_says_it_once_more()
    {
        show(false, "Calling");
        show(true, "0:00");
        show(false, "Calling");
        mark();
        show(true, "0:00");
        assertEquals(List.of(CONNECTED), said());
        assertTrue(speech.saying());
        idle(CallStateSpeech.SAYING_MS);
        assertFalse(speech.saying());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
    }

    /**
     * A framework that sends the changes of the line later than the changes themselves (posted, or throttled): the
     * first that tells its description goes out whenever it comes, and every other change is held back, before it as
     * after it.
     */
    @Test
    public void connected_sent_late_still_goes_out_and_the_tick_after_it_is_held_back()
    {
        show(false, "Calling");
        unsent(() -> show(true, "0:00"));
        assertTrue(speech.saying());
        mark();
        send(AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED);
        send(AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT);
        assertEquals("nothing goes out before its description", List.of(), changes());
        send(AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION);
        assertEquals("its description goes out, late", List.of(CONNECTED), said());
        send(AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT);
        send(AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION);
        assertEquals("and nothing after it: " + since(), 1, changes().size());
        assertEquals(AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION, changes().get(0).what);
    }

    /** Its description and a tick sent as one change, as a framework that throttles them sends them: once. */
    @Test
    public void connected_and_a_tick_sent_as_one_go_out_once()
    {
        show(false, "Calling");
        unsent(() -> show(true, "0:00"));
        mark();
        final int both = AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT
                         | AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION;
        send(both);
        send(both);
        send(AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT);
        assertEquals(List.of(CONNECTED), said());
        assertEquals("once: " + since(), 1, changes().size());
        assertEquals(both, changes().get(0).what);
    }

    /** The line leaves its window while it says Connected: that ends, and nothing waits on the main thread. */
    @Test
    public void the_line_leaving_its_window_ends_it_and_nothing_waits()
    {
        show(false, "Calling");
        show(true, "0:00");
        assertTrue(speech.waiting());
        ((ViewGroup) line.getParent()).removeView(line);
        assertFalse("nothing waits", speech.waiting());
        assertFalse(speech.saying());
        assertEquals(NONE, line.getAccessibilityLiveRegion());
        assertNull(line.getContentDescription());
        mark();
        idle(CallStateSpeech.SAYING_MS);
        assertEquals(List.of(), since());
    }

    /** The screen closes while the line says Connected: nothing waits, nothing holds the screen. */
    @Test
    public void the_screen_closed_while_it_says_connected_leaves_nothing_waiting()
    {
        show(false, "Calling");
        show(true, "0:00");
        assertTrue(speech.waiting());
        screen.pause().stop().destroy();
        assertFalse("the line left its window", line.isAttachedToWindow());
        assertFalse("nothing waits", speech.waiting());
        assertFalse(speech.saying());
    }

    /**
     * KHANDAQ (APP-13 a3b; docs/SPOKEN.md section 4): while the call is up the timer runs on the line, read once
     * (RunningLine). TalkBack's focus on the line read each tick after Connected, as TalkBack reads every change of the
     * text of the element its focus stands on; it reads Connected once, then the time as its focus comes to the line.
     */
    @Test
    public void under_talkbacks_focus_the_timer_is_read_as_the_focus_comes_and_not_at_each_tick()
    {
        final Button other = otherControl();
        explored();
        show(false, "Calling");
        // The change of the line goes out before TalkBack's focus comes to it (TalkBackReads).
        idle(QUIET_MS);
        assertTrue(TalkBackReads.focus(line));
        show(true, "0:00");
        for (int second = 1; second <= 6; second++)
        {
            tick("0:0" + second);
        }
        assertTrue("TalkBack's focus goes to another control", TalkBackReads.focus(other));
        tick("0:07");
        assertTrue("and comes back to the line", TalkBackReads.focus(line));
        assertEquals("Connected once, the time as the focus comes, nothing at a tick",
                     List.of("focus 'Calling'", "live 'Connected'", "focus '0:07'"), reads.of(line));
    }

    /** A call no longer up: the line's words are read as they come, as before (APP-13 a3b). */
    @Test
    public void under_talkbacks_focus_the_words_of_a_call_no_longer_up_are_read_as_they_come()
    {
        explored();
        show(false, "Calling");
        show(true, "0:00");
        tick("0:01");
        tick("0:02");
        idle(QUIET_MS);
        assertTrue(TalkBackReads.focus(line));
        show(false, "Calling");
        idle(QUIET_MS);
        assertEquals(List.of("live 'Connected'", "focus '0:02'", "focused 'Calling'"), reads.of(line));
    }

    /** The call ends: "Call ended" on the line is read as it comes, as before (APP-13 a3b). */
    @Test
    public void under_talkbacks_focus_call_ended_is_read_as_it_comes()
    {
        explored();
        show(false, "Calling");
        show(true, "0:00");
        tick("0:01");
        tick("0:02");
        idle(QUIET_MS);
        assertTrue(TalkBackReads.focus(line));
        speech.end();
        line.setText("Call ended");
        idle(QUIET_MS);
        assertEquals(List.of("live 'Connected'", "focus '0:02'", "focused 'Call ended'"), reads.of(line));
    }

    /** The call screen tells it the state of the call before the line shows it, and ends it as the call ends. */
    @Test
    public void the_call_screen_tells_it_the_state_of_the_call()
    {
        final String activity = read(JAVA + "CallingActivity.java");
        assertInOrder(bare(body(activity, "protected void onCreate(")),
                      "right_left_text_1=(TextView)findViewById(R.id.right_left_text_1);",
                      "call_state_speech=newCallStateSpeech(right_left_text_1,"
                      + "getString(R.string.air_call_connected));");
        assertInOrder(bare(body(activity, "void show_call_state()")),
                      "finalbooleantimer=(Callstate.accepted_call==1)&&(Callstate.call_start_timestamp!=-1);",
                      "show_call_state_face(timer);",
                      "call_state_speech.state(timer);",
                      "state.setText(text);");
        assertInOrder(bare(body(activity, "private void show_call_ended()")),
                      "call_state_speech.end();",
                      "right_left_text_1.setText(ended);",
                      "right_left_text_1.announceForAccessibility(ended);");
        assertInOrder(bare(body(activity, "protected void onDestroy()")),
                      "call_state_speech.end();",
                      "super.onDestroy();");
        assertFalse("the line is no live region of its own",
                    bare(activity).contains("right_left_text_1.setAccessibilityLiveRegion("));
        // The line's parent, the line of the name and the state, has no delegate of its own: RunningLine's is its own.
        final String stage = bare(read(JAVA + "AirCallStageController.java"));
        assertFalse(stage.contains("titleLine.setAccessibilityDelegate(")
                    || stage.contains("setAccessibilityDelegate(titleLine"));
        assertFalse(read(RES + "layout/activity_calling.xml").contains("accessibilityLiveRegion"));
    }

    /** "Connected" in English and in every language of the call screen. */
    @Test
    public void connected_is_in_every_language_of_the_call_screen()
    {
        assertEquals(CONNECTED, connectedIn("values"));
        assertEquals("Подключено", connectedIn("values-ru"));
        int languages = 0;
        final File[] folders = new File(path(RES)).listFiles();
        assertTrue(folders != null);
        for (final File folder : folders)
        {
            if (!folder.getName().startsWith("values-") || !new File(folder, "strings_air_calls.xml").isFile())
            {
                continue;
            }
            assertFalse(folder.getName() + " lacks it", connectedIn(folder.getName()).isEmpty());
            languages++;
        }
        assertEquals("every language of the call screen", 36, languages);
    }

    private static String connectedIn(final String folder)
    {
        final String file = read(RES + folder + "/strings_air_calls.xml");
        final Matcher m = Pattern.compile("<string name=\"air_call_connected\">([^<]*)</string>").matcher(file);
        return m.find() ? m.group(1) : "";
    }

    private static String path(final String relative)
    {
        return new File(relative).isDirectory() ? relative : "app/" + relative;
    }

    /** What the call screen does (show_call_state): tells the speech, then sets the line's text if it changed. */
    private void show(final boolean up, final String text)
    {
        speech.state(up);
        if (!text.contentEquals(line.getText()))
        {
            line.setText(text);
        }
        idle();
    }

    /** What the line does, with the framework sending none of its changes now: send() sends them, later. */
    private void unsent(final Runnable change)
    {
        shadowOf(accessibility).setEnabled(false);
        try
        {
            change.run();
        }
        finally
        {
            shadowOf(accessibility).setEnabled(true);
        }
    }

    /** A change of the line's content, sent by the framework after the change: through the line, so its delegate. */
    private void send(final int what)
    {
        final AccessibilityEvent event = new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        event.setContentChangeTypes(what);
        line.sendAccessibilityEventUnchecked(event);
    }

    /** TalkBack on: touch exploration, which TalkBack's focus needs. Its readings are counted from now. */
    private void explored()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(true);
        reads.clear();
    }

    /** Another control in the line's window, which TalkBack's focus can go to. */
    private Button otherControl()
    {
        final Button other = new Button(screen.get());
        other.setText("Mute");
        ((ViewGroup) line.getParent()).addView(other);
        idle();
        return other;
    }

    /** A second of the timer. */
    private void tick(final String text)
    {
        idle(1000L);
        show(true, text);
    }

    private void mark()
    {
        seen = sent.size();
    }

    private List<Sent> since()
    {
        return new ArrayList<>(sent.subList(seen, sent.size()));
    }

    /** The changes of the line's content sent since mark(). */
    private List<Sent> changes()
    {
        final List<Sent> changes = new ArrayList<>();
        for (final Sent s : since())
        {
            if (s.type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            {
                changes.add(s);
            }
        }
        return changes;
    }

    /** What a screen reader speaks of them: the descriptions of those sent while the line was a live region. */
    private List<String> said()
    {
        final List<String> words = new ArrayList<>();
        for (final Sent s : changes())
        {
            if (s.live != NONE)
            {
                words.add(s.description);
            }
        }
        return words;
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
