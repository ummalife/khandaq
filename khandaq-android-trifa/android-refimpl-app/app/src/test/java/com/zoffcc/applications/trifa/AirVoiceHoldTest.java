package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (UX-1, 02.12.2026): the gesture of the microphone, one in a person's chat and in a group (AirVoiceHold).
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): a recording starts once the finger has held 250 ms, and a tap
 * before that switches the button between the microphone and the camera, recording nothing; a hold sends when lifted, and drops what is shorter than 0.7 s with the hint; a slide of
 * 90 dp toward the start edge cancels, mirrored in a right-to-left interface; one of 80 dp up locks, the axis the
 * finger went further along winning. The touches run at xxhdpi, three pixels to the dp, where the pixels of before
 * (220 to cancel, 180 to lock) were 73 and 60 dp. Nothing is recorded: a fake conversation answers, and notes the
 * hints it is asked to say. The unit tests run without the resources of the app (no includeAndroidResources), so a
 * hint is checked by its string id, and the words of the hints are read from the strings themselves.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "xxhdpi")
public class AirVoiceHoldTest
{
    private static final float DP = 3f;
    private static final long DOWN_AT = 10_000L;
    private static final float X = 900f;
    private static final float Y = 2000f;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    private Context context;
    private Conversation chat;
    private AirVoiceHold hold;
    private View button;

    @Before
    public void aChatWithItsMicrophone()
    {
        context = ApplicationProvider.getApplicationContext();
        chat = new Conversation();
        hold = new AirVoiceHold(chat);
        button = new View(context);
        assertEquals(DP, button.getResources().getDisplayMetrics().density, 0f);
    }

    @Test
    public void a_tap_switches_the_button_and_records_nothing()
    {
        assertTrue(touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f));
        assertTrue(touch(MotionEvent.ACTION_UP, 120L, 0f, 0f));
        assertEquals("tap", chat.calls());
        assertNoHint();
        // Its start at 250 ms was called off with the lift.
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS);
        assertEquals("tap", chat.calls());
    }

    @Test
    public void a_press_that_moves_before_250_ms_is_no_tap()
    {
        assertTrue(touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f));
        assertTrue(touch(MotionEvent.ACTION_MOVE, 100L, -30f * DP, 0f));
        assertTrue(touch(MotionEvent.ACTION_UP, 200L, -30f * DP, 0f));
        assertEquals("", chat.calls());
    }

    @Test
    public void the_recording_starts_once_the_finger_has_held_250_ms()
    {
        assertTrue(touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f));
        ShadowLooper.idleMainLooper(249, TimeUnit.MILLISECONDS);
        assertEquals("", chat.calls());
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS);
        assertEquals("start", chat.calls());
        // The events after it do not start it again.
        touch(MotionEvent.ACTION_MOVE, 600L, 0f, 0f);
        touch(MotionEvent.ACTION_UP, 1_200L, 0f, 0f);
        assertEquals("start send", chat.calls());
    }

    @Test
    public void a_hold_lifted_sends_it()
    {
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        // A finger never holds still: 30 dp aside and 20 up change nothing.
        touch(MotionEvent.ACTION_MOVE, 300L, -30f * DP, -20f * DP);
        touch(MotionEvent.ACTION_UP, 1_200L, -30f * DP, -20f * DP);
        assertEquals("start send", chat.calls());
        assertNoHint();
    }

    @Test
    public void a_hold_shorter_than_0_7_s_is_dropped_with_the_hint()
    {
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_UP, 400L, 0f, 0f);
        assertEquals("start drop", chat.calls());
        assertHint(R.string.voice_recording_too_short);
    }

    @Test
    public void the_lift_is_a_tap_before_250_ms_and_a_send_from_700_ms()
    {
        assertEquals(AirVoiceHold.Step.TAP, AirVoiceHold.lift(0L));
        assertEquals(AirVoiceHold.Step.TAP, AirVoiceHold.lift(249L));
        assertEquals(AirVoiceHold.Step.TOO_SHORT, AirVoiceHold.lift(250L));
        assertEquals(AirVoiceHold.Step.TOO_SHORT, AirVoiceHold.lift(699L));
        assertEquals(AirVoiceHold.Step.SEND, AirVoiceHold.lift(700L));
        assertEquals(AirVoiceHold.Step.SEND, AirVoiceHold.lift(60_000L));
    }

    @Test
    public void a_slide_of_90_dp_toward_the_left_cancels_left_to_right()
    {
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_MOVE, 300L, -89f * DP, 0f);
        assertEquals("start", chat.calls());
        touch(MotionEvent.ACTION_MOVE, 350L, -91f * DP, 0f);
        assertEquals("start drop", chat.calls());
        assertHint(R.string.voice_recording_cancel);
        // Once cancelled, the rest of the press does nothing more: no second drop, no send, no lock.
        touch(MotionEvent.ACTION_MOVE, 400L, -200f * DP, -200f * DP);
        touch(MotionEvent.ACTION_UP, 1_500L, -200f * DP, -200f * DP);
        assertEquals("start drop", chat.calls());
    }

    @Test
    public void the_pixels_of_before_are_not_enough_on_a_dense_screen()
    {
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        // 230 pixels to the left cancelled before (220); here they are 77 dp.
        touch(MotionEvent.ACTION_MOVE, 300L, -230f, 0f);
        // 190 pixels up locked before (180); here they are 63 dp.
        touch(MotionEvent.ACTION_MOVE, 400L, 0f, -190f);
        touch(MotionEvent.ACTION_UP, 1_000L, 0f, -190f);
        assertEquals("start send", chat.calls());
        assertNoHint();
    }

    @Test
    public void right_to_left_the_start_edge_is_the_right_one()
    {
        // Laid out right to left, as an Arabic interface lays it out: without the manifest of the app, the unit
        // tests have no support of right to left to resolve a direction set on a view from.
        button = new View(context)
        {
            @Override
            public int getLayoutDirection()
            {
                return View.LAYOUT_DIRECTION_RTL;
            }
        };
        assertTrue(AirVoiceHold.rightToLeft(button));

        // Toward the left is toward the end: nothing.
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_MOVE, 300L, -120f * DP, 0f);
        touch(MotionEvent.ACTION_UP, 1_000L, -120f * DP, 0f);
        assertEquals("start send", chat.calls());

        // Toward the right is toward the start: cancelled.
        chat.calls.setLength(0);
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_MOVE, 300L, 91f * DP, 0f);
        assertEquals("start drop", chat.calls());
    }

    @Test
    public void left_to_right_a_slide_to_the_right_cancels_nothing()
    {
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_MOVE, 300L, 120f * DP, 0f);
        touch(MotionEvent.ACTION_UP, 1_000L, 120f * DP, 0f);
        assertEquals("start send", chat.calls());
    }

    @Test
    public void a_slide_of_80_dp_up_locks_and_the_lift_after_it_keeps_recording()
    {
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_MOVE, 300L, 0f, -79f * DP);
        assertEquals("start", chat.calls());
        touch(MotionEvent.ACTION_MOVE, 350L, 0f, -81f * DP);
        assertEquals("start lock", chat.calls());
        assertHint(R.string.voice_recording_locked);
        // Locked, the lift and a slide to the start edge after it end nothing: the buttons of the bar do.
        touch(MotionEvent.ACTION_MOVE, 400L, -150f * DP, -81f * DP);
        touch(MotionEvent.ACTION_UP, 1_500L, -150f * DP, -81f * DP);
        assertEquals("start lock", chat.calls());
        assertHint(R.string.voice_recording_locked);
    }

    @Test
    public void the_bars_lock_does_what_the_slide_up_does_and_only_while_held()
    {
        // KHANDAQ (redesign v2, C04): nothing held, nothing locked.
        hold.lock(button);
        assertEquals("", chat.calls());
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_MOVE, 300L, 0f, 0f);
        hold.lock(button);
        assertEquals("start lock", chat.calls());
        assertHint(R.string.voice_recording_locked);
        // The lift after it sends nothing, and a second Lock does nothing more.
        hold.lock(button);
        touch(MotionEvent.ACTION_UP, 1_500L, 0f, 0f);
        assertEquals("start lock", chat.calls());
    }

    @Test
    public void the_axis_the_finger_went_further_along_wins()
    {
        for (final boolean rightToLeft : new boolean[]{false, true})
        {
            final float start = rightToLeft ? 1f : -1f;
            // Up 84 dp, toward the start 93: further toward the start, so cancelled.
            assertEquals(AirVoiceHold.Step.CANCEL, AirVoiceHold.slide(start * 93f * DP, -84f * DP, DP, rightToLeft));
            // Up 100 dp, toward the start 93: further up, so locked.
            assertEquals(AirVoiceHold.Step.LOCK, AirVoiceHold.slide(start * 93f * DP, -100f * DP, DP, rightToLeft));
            // Up 100 dp, toward the end 120: further aside, but toward the end cancels nothing.
            assertEquals(AirVoiceHold.Step.HOLD, AirVoiceHold.slide(-start * 120f * DP, -100f * DP, DP, rightToLeft));
        }
        // Down, however far, is nothing.
        assertEquals(AirVoiceHold.Step.HOLD, AirVoiceHold.slide(0f, 500f * DP, DP, false));
    }

    @Test
    public void the_thresholds_are_dp_at_every_density()
    {
        for (final float density : new float[]{1f, 1.5f, 2f, 2.625f, 3f, 3.5f, 4f})
        {
            final String at = "density " + density;
            assertTrue(at, AirVoiceHold.cancels(-(90f * density + 1f), density, false));
            assertFalse(at, AirVoiceHold.cancels(-(90f * density - 1f), density, false));
            assertTrue(at, AirVoiceHold.cancels(90f * density + 1f, density, true));
            assertFalse(at, AirVoiceHold.cancels(90f * density - 1f, density, true));
            assertFalse(at, AirVoiceHold.cancels(90f * density + 1f, density, false));
            assertFalse(at, AirVoiceHold.cancels(-(90f * density + 1f), density, true));
            assertEquals(at, AirVoiceHold.Step.LOCK, AirVoiceHold.slide(0f, -(80f * density + 1f), density, false));
            assertEquals(at, AirVoiceHold.Step.HOLD, AirVoiceHold.slide(0f, -(80f * density - 1f), density, false));
        }
    }

    @Test
    public void the_system_back_gesture_stays_off_the_button_wherever_it_is_laid_out()
    {
        AirVoiceHold.attach(button, chat);
        button.layout(0, 0, 48 * 3, 48 * 3);
        assertEquals(Collections.singletonList(new Rect(0, 0, 144, 144)), button.getSystemGestureExclusionRects());
        // Laid out again, larger: the rect follows.
        button.layout(10, 20, 10 + 56 * 3, 20 + 56 * 3);
        assertEquals(Collections.singletonList(new Rect(0, 0, 168, 168)), button.getSystemGestureExclusionRects());
        // And the gesture is the button's: a tap switches it.
        final MotionEvent down = MotionEvent.obtain(DOWN_AT, DOWN_AT, MotionEvent.ACTION_DOWN, X, Y, 0);
        final MotionEvent up = MotionEvent.obtain(DOWN_AT, DOWN_AT + 100L, MotionEvent.ACTION_UP, X, Y, 0);
        try
        {
            assertTrue(button.dispatchTouchEvent(down));
            assertTrue(button.dispatchTouchEvent(up));
        }
        finally
        {
            down.recycle();
            up.recycle();
        }
        assertEquals("tap", chat.calls());
    }

    @Test
    public void with_words_in_the_field_the_press_is_the_click_that_sends_them()
    {
        chat.words = true;
        assertFalse(touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f));
        assertFalse(touch(MotionEvent.ACTION_MOVE, 300L, -100f * DP, 0f));
        assertFalse(touch(MotionEvent.ACTION_UP, 1_000L, -100f * DP, 0f));
        assertEquals("", chat.calls());
        assertNoHint();
    }

    @Test
    public void while_a_recording_runs_the_press_is_the_click_that_sends_it()
    {
        chat.busy = true;
        assertFalse(touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f));
        assertFalse(touch(MotionEvent.ACTION_UP, 100L, 0f, 0f));
        assertEquals("", chat.calls());
    }

    @Test
    public void without_the_microphone_nothing_follows_the_press()
    {
        chat.microphone = false;
        assertTrue(touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f));
        touch(MotionEvent.ACTION_MOVE, 300L, 0f, -100f * DP);
        assertTrue(touch(MotionEvent.ACTION_UP, 320L, 0f, -100f * DP));
        assertEquals("start", chat.calls());
        assertNoHint();
    }

    @Test
    public void a_press_the_system_takes_drops_the_recording()
    {
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS);
        assertTrue(touch(MotionEvent.ACTION_CANCEL, 900L, 0f, 0f));
        assertEquals("start drop", chat.calls());
        // The next press is a gesture of its own.
        touch(MotionEvent.ACTION_DOWN, 0L, 0f, 0f);
        touch(MotionEvent.ACTION_UP, 100L, 0f, 0f);
        assertEquals("start drop tap", chat.calls());
    }

    @Test
    public void the_hints_are_said_in_every_language_the_app_ships()
    {
        final String english = string("values", "voice_recording_too_short");
        assertEquals("Too short. Hold longer, or slide up to record hands-free.", english);
        for (final String locale : LOCALES)
        {
            for (final String name : new String[]{"voice_recording_too_short", "voice_recording_locked",
                                                  "voice_recording_cancel"})
            {
                assertFalse(locale + " " + name, string(locale, name).trim().isEmpty());
            }
            if (!"values".equals(locale))
            {
                assertNotEquals(locale, english, string(locale, "voice_recording_too_short"));
            }
        }
    }

    @Test
    public void a_screen_reader_hears_what_the_button_records_and_how_to_switch_it()
    {
        // KHANDAQ (task 26): TalkBack's double tap is the click, a recording locked at once; the name of the button says
        // what it records, and a custom action switches it (CircleButton).
        assertEquals("Record a voice message", string("values", "strings_circles.xml", "circle_record_voice"));
        assertEquals("Record a video message", string("values", "strings_circles.xml", "circle_record_video"));
        for (final String locale : LOCALES)
        {
            for (final String name : new String[]{"circle_record_voice", "circle_record_video",
                                                  "circle_switch_to_video", "circle_switch_to_voice"})
            {
                assertFalse(locale + " " + name, string(locale, "strings_circles.xml", name).trim().isEmpty());
            }
            assertNotEquals(locale, string(locale, "strings_circles.xml", "circle_record_voice"),
                            string(locale, "strings_air.xml", "air_compose_send"));
        }
        assertTrue(read(JAVA + "ChatInputBarHelper.java").contains("CircleButton.label(button.getContext())"));
        assertTrue(read(JAVA + "CircleButton.java").contains("ViewCompat.addAccessibilityAction("));
    }

    @Test
    public void both_chats_and_the_bar_take_the_one_gesture()
    {
        final String direct = read(JAVA + "MessageListActivity.java");
        final String group = read(JAVA + "GroupMessageListActivity.java");
        for (final String source : new String[]{direct, group})
        {
            assertTrue(source.contains("AirVoiceHold.attach(ml_button_recaudio, CircleChat.recorder(this, "
                                       + "ml_button_recaudio, mic_icon, new AirVoiceHold.Recorder()"));
            assertFalse(source.contains("ml_button_recaudio.setOnTouchListener("));
            assertFalse(source.contains("VOICE_REC_SLIDE_CANCEL_PX"));
            assertFalse(source.contains("VOICE_REC_SLIDE_LOCK_PX"));
            assertFalse(source.contains("setPauseWhileRecording"));
            // A recording that ends before its thread begins does not begin.
            assertTrue(source.contains("while (ml_is_recording && !voice_rec_abort)"));
        }
        // A click that is no touch, the double tap of TalkBack, records hands-free in both.
        assertTrue(direct.indexOf("lock_voice_recording();", direct.indexOf("if (v.performLongClick())")) > 0);
        assertTrue(group.indexOf("lock_group_voice_recording();",
                                 group.indexOf("if (start_group_voice_message_recording(v))")) > 0);
        assertTrue(read(JAVA + "ChatVoiceRecordingUiHelper.java").contains("AirVoiceHold.cancels("));
    }

    private boolean touch(final int action, final long afterMs, final float dx, final float dy)
    {
        final MotionEvent ev = MotionEvent.obtain(DOWN_AT, DOWN_AT + afterMs, action, X + dx, Y + dy, 0);
        try
        {
            return hold.onTouch(button, ev);
        }
        finally
        {
            ev.recycle();
        }
    }

    /** The one hint the gesture said so far. */
    private void assertHint(final int text)
    {
        assertEquals(Collections.singletonList(text), chat.hints);
    }

    private void assertNoHint()
    {
        assertTrue(chat.hints.toString(), chat.hints.isEmpty());
    }

    /** A conversation that records nothing and writes down what the gesture asked of it. */
    private static final class Conversation implements AirVoiceHold.Recorder
    {
        boolean words = false;
        boolean busy = false;
        boolean microphone = true;
        final StringBuilder calls = new StringBuilder();
        final List<Integer> hints = new ArrayList<>();

        @Override
        public boolean sendsWords()
        {
            return words;
        }

        @Override
        public boolean busy()
        {
            return busy;
        }

        @Override
        public boolean start()
        {
            calls.append(" start");
            return microphone;
        }

        @Override
        public void lock()
        {
            calls.append(" lock");
        }

        @Override
        public void send()
        {
            calls.append(" send");
        }

        @Override
        public void drop()
        {
            calls.append(" drop");
        }

        @Override
        public void tap(final View v)
        {
            calls.append(" tap");
        }

        @Override
        public void hint(final View v, final int text)
        {
            hints.add(text);
        }

        String calls()
        {
            return calls.toString().trim();
        }
    }

    private static String read(final String path)
    {
        try
        {
            return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
        }
        catch (final Exception e)
        {
            throw new AssertionError(path, e);
        }
    }

    private static String string(final String locale, final String name)
    {
        return string(locale, "strings.xml", name);
    }

    private static String string(final String locale, final String file, final String name)
    {
        try
        {
            final Document strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    new File("src/main/res/" + locale + "/" + file));
            final NodeList all = strings.getElementsByTagName("string");
            for (int i = 0; i < all.getLength(); i++)
            {
                final Element one = (Element) all.item(i);
                if (name.equals(one.getAttribute("name")))
                {
                    return one.getTextContent();
                }
            }
        }
        catch (final Exception e)
        {
            throw new AssertionError(locale, e);
        }
        throw new AssertionError(locale + " has no " + name);
    }
}
