package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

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
 * KHANDAQ (accessibility A-11, 23.12.2026; docs/SPOKEN.md section 4): Listen and Pause of a voice note take each
 * other's place at a tap and at the note's end (VoicePlayerView and vVoicePlayerView, applyPlaybackUi), and the speed
 * pill goes as the note ends (applySpeedUi). The focus the control that goes held, TalkBack's or a keyboard's, goes to
 * the one in its place (AirFocusKeep.handOver); a control that held none moves none, and nothing is announced. The
 * players need the app's resources, which the unit tests do not load: the row here is built as theirs, Listen, Pause
 * and the pill side by side, and their wiring is read in their sources, with the name and the place the wave says
 * (A-37).
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): where a focus goes is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class VoiceFocusTest
{
    private static final String PLAYERS = "src/main/java/me/jagar/chatvoiceplayerlibrary/";

    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private ImageButton listen;
    private ImageButton pause;
    private TextView pill;
    private Button send;
    /** The controls TalkBack's focus came to, in turn, as they told it. */
    private final List<String> focused = new ArrayList<>();
    /** Every announcement of the row. */
    private final List<String> announced = new ArrayList<>();
    /** The controls a keyboard's focus came to, in turn. */
    private final List<String> keyboard = new ArrayList<>();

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
    // traversal (as AppearanceFocusTest says): where TalkBack's focus stands is read before the next one, and the
    // events tell where it went.

    @Test
    public void talkbacks_focus_on_listen_goes_to_pause_as_the_note_plays()
    {
        open(true);
        spoken();
        assertTrue(listen.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        AirFocusKeep.handOver(listen, pause);

        assertEquals(View.GONE, listen.getVisibility());
        assertEquals(View.VISIBLE, pause.getVisibility());
        assertTrue("TalkBack's focus on Pause", spokenOn(pause));
        idle(100L);
        assertEquals("Pause takes it, and no other control", List.of("Pause"), focused);
        assertEquals("nothing announced", List.of(), announced);
    }

    @Test
    public void talkbacks_focus_on_pause_goes_back_to_listen_as_the_note_stops_or_ends()
    {
        open(true);
        AirFocusKeep.handOver(listen, pause);
        spoken();
        assertTrue(pause.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        AirFocusKeep.handOver(pause, listen);

        assertEquals(View.GONE, pause.getVisibility());
        assertTrue("TalkBack's focus on Listen", spokenOn(listen));
        idle(100L);
        assertEquals(List.of("Listen"), focused);
        assertEquals("nothing announced", List.of(), announced);
    }

    @Test
    public void a_keyboards_focus_goes_the_same_way()
    {
        open(false);
        assertFalse("a keyboard's window", listen.isInTouchMode());
        assertTrue(listen.requestFocus());

        keyboard.clear();

        AirFocusKeep.handOver(listen, pause);
        idle(100L);
        assertTrue("Enter on Listen: the keyboard's focus on Pause", pause.isFocused());

        AirFocusKeep.handOver(pause, listen);
        idle(100L);
        assertTrue("and back on Listen", listen.isFocused());
        assertEquals("straight to the control in its place, through no other", List.of("Pause", "Listen"), keyboard);
        assertEquals("no TalkBack, no focus of its", List.of(), focused);
    }

    @Test
    public void the_pill_that_goes_as_the_note_ends_gives_its_focus_to_listen()
    {
        open(false);
        spoken();
        assertTrue(pill.requestFocus());
        assertTrue(pill.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        keyboard.clear();

        AirFocusKeep.handOver(pill, listen);

        assertEquals(View.GONE, pill.getVisibility());
        assertTrue("TalkBack's focus on Listen", spokenOn(listen));
        assertTrue("a keyboard's too", listen.isFocused());
        idle(100L);
        assertEquals(List.of("Listen"), focused);
        assertEquals(List.of("Listen"), keyboard);
    }

    @Test
    public void a_control_that_held_no_focus_moves_none()
    {
        open(false);
        spoken();
        assertTrue(send.requestFocus());
        assertTrue(send.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        keyboard.clear();

        AirFocusKeep.handOver(listen, pause);

        assertEquals(View.VISIBLE, pause.getVisibility());
        assertTrue("TalkBack's focus stays on Send", spokenOn(send));
        idle(100L);
        assertTrue("the keyboard's too", send.isFocused());
        assertEquals("no control takes TalkBack's focus", List.of(), focused);
        assertEquals("nor a keyboard's", List.of(), keyboard);
    }

    @Test
    public void a_fingers_tap_with_no_screen_reader_moves_nothing()
    {
        open(true);
        assertTrue("a finger's window", listen.isInTouchMode());

        AirFocusKeep.handOver(listen, pause);
        idle(100L);

        assertEquals(View.VISIBLE, pause.getVisibility());
        assertEquals(View.GONE, listen.getVisibility());
        assertNull("no control holds a keyboard's focus", screen.get().getWindow().getDecorView().findFocus());
        assertEquals(List.of(), focused);
    }

    @Test
    public void a_note_that_plays_on_does_not_pull_the_person_back()
    {
        open(false);
        spoken();
        assertTrue(listen.requestFocus());
        assertTrue(listen.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        AirFocusKeep.handOver(listen, pause);
        // The person goes on to Send while the note plays.
        assertTrue(send.requestFocus());
        assertTrue(send.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        keyboard.clear();

        // Its ticks, twice a second: the same swap, Listen gone already.
        AirFocusKeep.handOver(listen, pause);
        AirFocusKeep.handOver(listen, pause);
        assertTrue("TalkBack's focus stays on Send", spokenOn(send));
        // And its end: Pause goes, Listen comes.
        AirFocusKeep.handOver(pause, listen);

        assertEquals(View.VISIBLE, listen.getVisibility());
        assertTrue("TalkBack's focus stays on Send", spokenOn(send));
        idle(100L);
        assertTrue("a keyboard's too", send.isFocused());
        assertEquals(List.of(), focused);
        assertEquals(List.of(), keyboard);
    }

    /** Both players: the swap of Listen and Pause and the pill's end hand the focus over, as handOver does here. */
    @Test
    public void the_players_hand_the_focus_over_in_their_swaps()
    {
        for (final String player : new String[]{"VoicePlayerView.java", "vVoicePlayerView.java"})
        {
            final String source = bare(read(PLAYERS + player));
            final String apply = body(source, "privatevoidapplyPlaybackUi(");
            assertInOrder(apply,
                          "if(playing){com.zoffcc.applications.trifa.AirFocusKeep.handOver(imgPlay,imgPause);}"
                          + "else{com.zoffcc.applications.trifa.AirFocusKeep.handOver(imgPause,imgPlay);}",
                          "applySpeedUi(");
            assertFalse(player + ": Pause shown by hand", apply.contains("imgPause.setVisibility("));
            assertFalse(player + ": Listen shown by hand", apply.contains("imgPlay.setVisibility("));
            assertInOrder(body(source, "privatevoidapplySpeedUi("),
                          "if(txtSpeed.getVisibility()!=visibility){if(shown){txtSpeed.setVisibility(VISIBLE);}"
                          + "else{com.zoffcc.applications.trifa.AirFocusKeep.handOver(txtSpeed,imgPlay);}}");
        }
    }

    /** A-37: the wave's name and its place in words, the words of iOS; the place only with a length. */
    @Test
    public void the_wave_says_its_name_and_its_place_in_words()
    {
        final String wave = bare(read(PLAYERS + "PlayerVisualizerSeekbar.java"));
        // The range and the place only with a length; with none, neither, so not the framework's "0%" either.
        assertInOrder(body(wave, "publicvoidonInitializeAccessibilityNodeInfo("),
                      "info.setContentDescription(getContext().getString(R.string.air_voice_position));",
                      "if(durationMs>0){info.setRangeInfo(",
                      "AccessibilityNodeInfoCompat.wrap(info).setStateDescription(getContext()"
                      + ".getString(R.string.air_voice_position_format,"
                      + "MediaSeek.time(at),MediaSeek.time(durationMs)));}else{info.setRangeInfo(null);"
                      + "AccessibilityNodeInfoCompat.wrap(info).setStateDescription(null);}");
    }

    /**
     * The row of a voice note, Listen, Pause gone, the pill and Send, under Back as in a chat, in a window of a finger
     * or a keyboard. Back is the window's first control: where the framework puts a keyboard's focus a control took
     * with it as it went.
     */
    private void open(final boolean finger)
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(finger);
        screen = Robolectric.buildActivity(Activity.class).setup();
        final Context context = screen.get();
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        listen = button(context, "Listen");
        pause = button(context, "Pause");
        pause.setVisibility(View.GONE);
        pill = new TextView(context);
        pill.setText("1.5x");
        pill.setContentDescription("Playback speed 1.5");
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setAccessibilityDelegate(recorder("the pill"));
        pill.setTag("the pill");
        send = new Button(context);
        send.setText("Send");
        send.setAccessibilityDelegate(recorder("Send"));
        send.setTag("Send");
        row.addView(listen);
        row.addView(pause);
        row.addView(pill);
        row.addView(send);
        final Button back = new Button(context);
        back.setText("Back");
        back.setTag("Back");
        final LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(back);
        root.addView(row);
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        idle(0L);
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
            if (now != null)
            {
                keyboard.add(String.valueOf(now.getTag()));
            }
        });
    }

    private ImageButton button(final Context context, final String name)
    {
        final ImageButton button = new ImageButton(context);
        button.setContentDescription(name);
        button.setAccessibilityDelegate(recorder(name));
        button.setTag(name);
        return button;
    }

    /** Each control of the row by its name in the lists of where a focus went. */
    private View.AccessibilityDelegate recorder(final String name)
    {
        return new View.AccessibilityDelegate()
        {
            @Override
            public void sendAccessibilityEventUnchecked(@NonNull final View host,
                                                        @NonNull final AccessibilityEvent event)
            {
                if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                {
                    focused.add(name);
                }
                else if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
                {
                    announced.add(name);
                }
                super.sendAccessibilityEventUnchecked(host, event);
            }
        };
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
