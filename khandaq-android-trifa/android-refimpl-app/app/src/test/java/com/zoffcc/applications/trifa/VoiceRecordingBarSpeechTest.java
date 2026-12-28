package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityEventCompat;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-07 and A-34, 23.12.2026; docs/SPOKEN.md sections 2 and 4): the bar of a voice note that
 * records, as both chats bind it (ChatVoiceRecordingUiHelper.bind), over the row of the field it covers. While it
 * covers the row, the row leaves what TalkBack reads and comes back with its own value; the bar is a pane that says
 * the recording, and the lock; the focus of the microphone goes to the bar's Send and comes back as the bar goes, and
 * a focus that stood elsewhere stays; Lock gives its focus to Pause; Cancel and Lock are said as buttons; the
 * microphone held keeps its touch. Layouts cannot be inflated here (no resources in the unit tests): the views are
 * built as chat_voice_recording_bar, chat_voice_recording_hints and the row of the field have them, by their ids, and
 * the app's words come from res/values (GroupRelayedHistoryTest.AppStrings). Every end of a recording comes to hide()
 * (VoiceRecordingBarWiringTest). KHANDAQ (APP-13 a3b): the timer's words run, read once, as TalkBack reads the events
 * the bar lets go on (TalkBackReads).
 */
@RunWith(RobolectricTestRunner.class)
// Android 8.1, where ViewCompat stands in for the pane title, and each Android from 11 to 14 the suite runs.
@Config(sdk = {27, 30, 32, 33, 34})
public class VoiceRecordingBarSpeechTest
{
    /** The pane's words in English (res/values), as a phone in English says them. */
    private static final String RECORDING = "Recording a voice message";
    private static final String LOCKED = "Recording locked: tap the button to send";

    @Rule
    public final Screens screens = new Screens();

    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private ChatVoiceRecordingUiHelper helper;
    private Button back;
    private LinearLayout row;
    private EditText field;
    private ImageButton mic;
    private LinearLayout bar;
    private TextView timer;
    private ImageButton pause;
    private ImageButton send;
    private TextView cancel;
    private TextView lock;
    /** The controls TalkBack's focus came to, in turn, by what they say. */
    private final List<String> focused = new ArrayList<>();
    /** Every announcement. */
    private final List<String> announced = new ArrayList<>();
    /** The changes of a pane, as "appeared", "title" or "gone" and the first of its words. */
    private final List<String> panes = new ArrayList<>();
    /** What the microphone's own listener of the touch got. */
    private final List<Integer> touches = new ArrayList<>();
    /** What TalkBack read of the bar's views, as the bar lets their events go on. */
    private final TalkBackReads reads = new TalkBackReads();

    @Before
    public void setUp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        accessibility = (AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
    }

    // A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off a window not shown at its next
    // traversal (as VoiceFocusTest says): where TalkBack's focus stands is read before the next one, and the events
    // tell where it went.

    @Test
    public void the_row_leaves_what_talkback_reads_while_covered_and_comes_back_with_its_own_value()
    {
        open(true);
        for (final int own : new int[]{View.IMPORTANT_FOR_ACCESSIBILITY_YES, View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO})
        {
            row.setImportantForAccessibility(own);
            helper.show();
            assertEquals("covered: out of the reading, with all in it",
                         View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, row.getImportantForAccessibility());
            // A second show keeps the row's own value, not the covered one.
            helper.show();
            helper.hide();
            assertEquals("its own value back, not AUTO", own, row.getImportantForAccessibility());
            // An end that comes twice (the bar's Send, then the thread's end) changes nothing.
            helper.hide();
            assertEquals(own, row.getImportantForAccessibility());
            // Locked, then the end.
            helper.show();
            helper.setLockedUi(true);
            helper.hide();
            assertEquals(own, row.getImportantForAccessibility());
        }
        // A chat's pause with no recording (hide alone) leaves the row as it is.
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        helper.hide();
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, row.getImportantForAccessibility());
    }

    @Test
    public void the_bar_says_the_recording_then_the_lock_and_again_at_the_next_show()
    {
        open(true);
        // The window in sight, as the system makes a chat's on a device: Robolectric's stays gone, and a pane in a
        // window not in sight changes no window (as SpokenChangesTest says).
        ReflectionHelpers.callInstanceMethod(back.getRootView().getParent(), "dispatchAppVisibility",
                                             ReflectionHelpers.ClassParameter.from(boolean.class, true));
        idle(100L);
        assertEquals("the window in sight", View.VISIBLE, bar.getWindowVisibility());
        spoken();
        helper.show();
        assertEquals(RECORDING, title());
        idle(100L);
        assertTrue("the pane said as it comes: " + panes, panes.contains("appeared: " + RECORDING));

        panes.clear();
        helper.setLockedUi(true);
        assertEquals(LOCKED, title());
        idle(100L);
        assertEquals("the new words of the pane, once", List.of("title: " + LOCKED), titles());

        helper.hide();
        assertNull("the words go with the bar", title());
        idle(100L);

        panes.clear();
        helper.show();
        assertEquals("the next show says the recording again, not the lock", RECORDING, title());
        idle(100L);
        assertTrue("said again: " + panes, panes.contains("appeared: " + RECORDING));
        helper.hide();

        // A tap of TalkBack or Enter locks the recording before the bar comes (lock_voice_recording): the pane says so.
        helper.setLockedUi(true);
        assertNull("no words while the bar is away", title());
        panes.clear();
        helper.show();
        assertEquals(LOCKED, title());
        idle(100L);
        assertTrue("said: " + panes, panes.contains("appeared: " + LOCKED));
        helper.hide();
        assertNull(title());
        assertEquals("nothing announced", List.of(), announced);
    }

    @Test
    public void as_the_bar_comes_the_microphones_focus_goes_to_send()
    {
        // TalkBack's focus on the microphone: a double tap of TalkBack started the recording.
        open(true);
        spoken();
        assertTrue(mic.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        helper.show();
        assertTrue("TalkBack's focus on Send", spokenOn(send));
        idle(100L);
        assertEquals("Send takes it, and no other control", List.of(name(send)), focused);
        assertEquals("nothing announced", List.of(), announced);
        helper.hide();
        screen.pause().stop().destroy();
        tearDown();

        // A keyboard's focus on the microphone: Enter started it.
        open(false);
        assertFalse("a keyboard's window", mic.isInTouchMode());
        assertTrue(mic.requestFocus());
        helper.show();
        idle(100L);
        assertTrue("the keyboard's focus on Send", send.isFocused());
    }

    @Test
    public void as_the_bar_goes_a_focus_in_it_comes_back_to_the_microphone()
    {
        open(true);
        spoken();
        for (final String on : new String[]{"Send", "Pause", "Cancel", "Lock"})
        {
            final View control = cover(on);
            control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            assertTrue("TalkBack's focus on " + on, spokenOn(control));
            focused.clear();
            helper.hide();
            assertTrue("TalkBack's focus from " + on + " on the microphone", spokenOn(mic));
            assertEquals(on, List.of(name(mic)), focused);
        }
        idle(100L);
        assertEquals("nothing announced", List.of(), announced);
        screen.pause().stop().destroy();
        tearDown();

        open(false);
        for (final String on : new String[]{"Send", "Pause", "Cancel", "Lock"})
        {
            final View control = cover(on);
            assertTrue(on, control.requestFocus());
            helper.hide();
            idle(100L);
            assertTrue("the keyboard's focus from " + on + " on the microphone", mic.isFocused());
        }
    }

    @Test
    public void a_focus_that_stood_elsewhere_stays_there()
    {
        // TalkBack's focus outside the row: on the chat's Back.
        open(true);
        spoken();
        assertTrue(back.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        helper.show();
        assertTrue("TalkBack's focus stays on Back", spokenOn(back));
        helper.setLockedUi(true);
        helper.hide();
        assertTrue("and stays there as the bar goes", spokenOn(back));
        idle(100L);
        assertEquals("no control took it", List.of(), focused);
        screen.pause().stop().destroy();
        tearDown();

        // A keyboard's focus in the field.
        open(false);
        assertTrue(field.requestFocus());
        helper.show();
        idle(100L);
        assertTrue("the keyboard's focus stays in the field", field.isFocused());
        helper.hide();
        idle(100L);
        assertTrue(field.isFocused());
    }

    @Test
    public void lock_gives_its_focus_to_pause()
    {
        open(true);
        spoken();
        helper.show();
        assertTrue(lock.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        helper.setLockedUi(true);
        assertEquals(View.GONE, lock.getVisibility());
        assertTrue("TalkBack's focus on Pause", spokenOn(pause));
        idle(100L);
        assertEquals(List.of(name(pause)), focused);
        assertEquals("nothing announced", List.of(), announced);
        screen.pause().stop().destroy();
        tearDown();

        open(false);
        helper.show();
        assertTrue(lock.requestFocus());
        helper.setLockedUi(true);
        idle(100L);
        assertTrue("the keyboard's focus on Pause", pause.isFocused());
    }

    @Test
    public void cancel_and_lock_are_said_as_buttons()
    {
        open(true);
        helper.show();
        for (final TextView word : new TextView[]{cancel, lock})
        {
            final AccessibilityNodeInfo node = word.createAccessibilityNodeInfo();
            assertEquals(word.getText().toString(), Button.class.getName(), String.valueOf(node.getClassName()));
            assertTrue(node.isClickable());
        }
    }

    @Test
    public void the_microphone_held_gets_its_move_and_lift_once_the_bar_covers_it()
    {
        open(true);
        mic.setOnTouchListener((v, event) -> {
            touches.add(event.getActionMasked());
            return true;
        });
        final View root = (View) back.getParent();
        final int[] at = new int[2];
        final int[] from = new int[2];
        mic.getLocationInWindow(at);
        root.getLocationInWindow(from);
        final float x = at[0] - from[0] + mic.getWidth() / 2f;
        final float y = at[1] - from[1] + mic.getHeight() / 2f;
        assertTrue("the microphone has its room", mic.getWidth() > 0 && mic.getHeight() > 0);
        final long down = SystemClock.uptimeMillis();
        touch(root, down, MotionEvent.ACTION_DOWN, x, y);
        assertEquals("the hold begins on the microphone", List.of(MotionEvent.ACTION_DOWN), touches);

        helper.show();
        idle(0L);
        assertEquals(View.VISIBLE, bar.getVisibility());
        touch(root, down, MotionEvent.ACTION_MOVE, x - 30f, y - 40f);
        touch(root, down, MotionEvent.ACTION_UP, x - 30f, y - 40f);
        assertEquals("the slide and the lift reach the microphone under the bar",
                     List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP), touches);
    }

    /** The bar shown, with {@code on} in sight: Pause once locked, Lock until then. */
    /**
     * KHANDAQ (APP-13 a3b; docs/SPOKEN.md section 4): the timer's words run, read once (RunningLine). TalkBack's focus
     * on the timer read each of its seconds, as TalkBack reads every change of the text of the element its focus
     * stands on, and before Android 13 the time set again each 200 ms too. It reads the time as its focus comes to it.
     */
    @Test
    public void the_timer_under_talkbacks_focus_is_read_as_the_focus_comes_and_not_at_each_second()
    {
        open(true);
        spoken();
        helper.show();
        idle(100L);
        assertTrue(TalkBackReads.focus(timer));
        record(1, 5);
        assertTrue("TalkBack's focus goes to Send", TalkBackReads.focus(send));
        record(6, 6);
        assertTrue("and comes back to the timer", TalkBackReads.focus(timer));
        assertEquals("the time as TalkBack's focus comes to the timer, and nothing at a second",
                     List.of("focus '0:00'", "focus '0:06'"), reads.of(timer));
        helper.hide();
    }

    /** The chats' feed of the timer (their thread of the recording): its time each 200 ms, from {@code first}. */
    private void record(final int first, final int last)
    {
        for (int second = first; second <= last; second++)
        {
            for (int step = 0; step < 5; step++)
            {
                idle(200L);
                helper.setTimerText(String.format(Locale.ROOT, "%d:%02d", second / 60, second % 60));
            }
        }
    }

    private View cover(final String on)
    {
        helper.show();
        switch (on)
        {
            case "Send":
                return send;
            case "Pause":
                helper.setLockedUi(true);
                assertEquals(View.VISIBLE, pause.getVisibility());
                return pause;
            case "Cancel":
                return cancel;
            default:
                assertEquals(View.VISIBLE, lock.getVisibility());
                return lock;
        }
    }

    /**
     * The chat's views as its layouts have them: the row of the field with the microphone, the bar over it in the
     * emoji bar, and the row of Cancel and Lock above.
     */
    private void open(final boolean finger)
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(finger);
        screen = screens.build(Activity.class).setup();
        final Context context = new GroupRelayedHistoryTest.AppStrings(screen.get());
        final LinearLayout root = new LinearLayout(context)
        {
            @Override
            public boolean onRequestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                heard(event);
                return super.onRequestSendAccessibilityEvent(child, event);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        back = new Button(context);
        back.setText("Back");
        final LinearLayout hints = new LinearLayout(context);
        hints.setId(R.id.voice_recording_hints);
        hints.setVisibility(View.GONE);
        cancel = new TextView(context);
        cancel.setId(R.id.voice_recording_cancel);
        cancel.setText(GroupRelayedHistoryTest.AppStrings.value("voice_recording_cancel"));
        lock = new TextView(context);
        lock.setId(R.id.voice_recording_lock);
        lock.setText(GroupRelayedHistoryTest.AppStrings.value("voice_recording_lock"));
        lock.setContentDescription(GroupRelayedHistoryTest.AppStrings.value("voice_recording_lock"));
        hints.addView(cancel, new LinearLayout.LayoutParams(0, 96, 1f));
        hints.addView(lock, new LinearLayout.LayoutParams(0, 96, 1f));

        final FrameLayout emojiBar = new FrameLayout(context);
        emojiBar.setId(R.id.emoji_bar);
        row = new LinearLayout(context);
        row.setId(R.id.emoji_bar_input);
        field = new EditText(context);
        field.setHint("Message");
        mic = new ImageButton(context);
        mic.setId(R.id.ml_button_recaudio);
        mic.setContentDescription(GroupRelayedHistoryTest.AppStrings.value("circle_record_voice"));
        row.addView(field, new LinearLayout.LayoutParams(0, 120, 1f));
        row.addView(mic, new LinearLayout.LayoutParams(120, 120));
        bar = new LinearLayout(context)
        {
            @Override
            public boolean onRequestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                // Its delegate's word first, whatever it makes of the event: what goes on is what is read.
                final boolean goes = super.onRequestSendAccessibilityEvent(child, event);
                if (goes)
                {
                    reads.read(child, event);
                }
                return goes;
            }
        };
        bar.setId(R.id.voice_recording_bar);
        bar.setVisibility(View.GONE);
        timer = new TextView(context);
        timer.setId(R.id.voice_recording_timer);
        pause = new ImageButton(context);
        pause.setId(R.id.voice_recording_pause);
        pause.setContentDescription(GroupRelayedHistoryTest.AppStrings.value("voice_recording_pause"));
        pause.setVisibility(View.GONE);
        final FrameLayout plate = new FrameLayout(context);
        send = new ImageButton(context);
        send.setId(R.id.voice_recording_send);
        send.setContentDescription(GroupRelayedHistoryTest.AppStrings.value("voice_recording_send"));
        plate.addView(send, new FrameLayout.LayoutParams(120, 120));
        bar.addView(timer, new LinearLayout.LayoutParams(0, 120, 1f));
        bar.addView(pause, new LinearLayout.LayoutParams(120, 120));
        bar.addView(plate, new LinearLayout.LayoutParams(120, 120));
        emojiBar.addView(row, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 120));
        emojiBar.addView(bar, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 120));

        root.addView(back);
        root.addView(hints);
        root.addView(emojiBar);
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        idle(0L);
        helper = ChatVoiceRecordingUiHelper.bind(emojiBar, new ChatVoiceRecordingUiHelper.RecordingActionListener()
        {
            @Override
            public void onSend()
            {
            }

            @Override
            public void onCancel()
            {
            }
        });
        assertNotNull("the chat's bar binds", helper);
        focused.clear();
        announced.clear();
        panes.clear();
        touches.clear();
        reads.clear();
    }

    private void heard(final AccessibilityEvent event)
    {
        switch (event.getEventType())
        {
            case AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED:
                focused.add(event.getContentDescription() != null ? event.getContentDescription().toString()
                                                                  : TextUtils.join(" ", event.getText()));
                break;
            case AccessibilityEvent.TYPE_ANNOUNCEMENT:
                announced.add(TextUtils.join(" ", event.getText()));
                break;
            case AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED:
                final int change = event.getContentChangeTypes();
                final String first = event.getText().isEmpty() ? "" : String.valueOf(event.getText().get(0));
                if ((change & AccessibilityEventCompat.CONTENT_CHANGE_TYPE_PANE_APPEARED) != 0)
                {
                    panes.add("appeared: " + first);
                }
                else if ((change & AccessibilityEventCompat.CONTENT_CHANGE_TYPE_PANE_TITLE) != 0)
                {
                    panes.add("title: " + first);
                }
                else if ((change & AccessibilityEventCompat.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED) != 0)
                {
                    panes.add("gone");
                }
                break;
            default:
                break;
        }
    }

    /** The changes of the pane's words, without its comings and goings. */
    private List<String> titles()
    {
        final List<String> titles = new ArrayList<>();
        for (final String pane : panes)
        {
            if (pane.startsWith("title: "))
            {
                titles.add(pane);
            }
        }
        return titles;
    }

    private String title()
    {
        final CharSequence title = ViewCompat.getAccessibilityPaneTitle(bar);
        return title == null ? null : title.toString();
    }

    private static String name(final View view)
    {
        return String.valueOf(view.getContentDescription());
    }

    private static void touch(final View root, final long down, final int action, final float x, final float y)
    {
        final MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        root.dispatchTouchEvent(event);
        event.recycle();
    }

    /** TalkBack on: touch exploration, as a screen reader asks it. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    private static boolean spokenOn(final View view)
    {
        return view.createAccessibilityNodeInfo().isAccessibilityFocused();
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
