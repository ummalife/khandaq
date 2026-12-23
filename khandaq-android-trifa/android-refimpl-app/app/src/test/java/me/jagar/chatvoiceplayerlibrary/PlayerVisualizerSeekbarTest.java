package me.jagar.chatvoiceplayerlibrary;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.os.Looper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import com.zoffcc.applications.trifa.ReplySwipeCallback;

import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (29.11): the knob on a voice note's wave, as in WhatsApp (PlayerVisualizerSeekbar): drawn in the colour of
 * the played part on the chat of either theme, moving on by itself while the note plays, taken by a sideways finger
 * with a tick, grown under it, and keeping the row's swipe to reply and the list's scroll for touches that are theirs;
 * TalkBack hears the place and steps it 5 s. The app's resources are not in the unit tests: its colours are stubbed,
 * and the two themes' colours come from the resource files.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, qualifiers = "xhdpi")
public class PlayerVisualizerSeekbarTest
{
    private static final float DENSITY = 2f;
    private static final int WIDTH = 400;
    private static final int HEIGHT = 56;
    private static final int LENGTH_MS = 10_000;
    /** Half the grown knob: 9 dp. */
    private static final float INSET = 9f * DENSITY;
    private static final float PATH = WIDTH - 2f * INSET;
    private static final float MIDDLE = HEIGHT / 2f;
    private static final int PLAYED = 0xFF0F1218;
    private static final int NOT_PLAYED = 0xFFC3C8D1;
    private static final String RES = "src/main/res/";

    private Context context;
    private Holder holder;
    private PlayerVisualizerSeekbar bar;
    private final List<String> heard = new ArrayList<>();
    private long downAt;
    /** The list's and the row's touch slop, and the sideways move that takes the knob ahead of them. */
    private float slop;
    private float grab;

    /** A parent that remembers when a child keeps it from taking the touch. */
    static final class Holder extends FrameLayout
    {
        final List<Boolean> kept = new ArrayList<>();

        Holder(final Context context)
        {
            super(context);
        }

        @Override
        public void requestDisallowInterceptTouchEvent(final boolean disallow)
        {
            kept.add(disallow);
            super.requestDisallowInterceptTouchEvent(disallow);
        }
    }

    /** A canvas that remembers the circles, the rectangles and the round bars drawn on it. */
    static final class Drawn extends Canvas
    {
        final List<float[]> circles = new ArrayList<>();
        final List<Integer> circleColours = new ArrayList<>();
        final List<float[]> bars = new ArrayList<>();
        final List<Integer> barColours = new ArrayList<>();
        /** left, top, right, bottom, radius across, radius up */
        final List<float[]> rounds = new ArrayList<>();
        final List<Integer> roundColours = new ArrayList<>();

        @Override
        public void drawCircle(final float cx, final float cy, final float radius, @NonNull final Paint paint)
        {
            circles.add(new float[]{cx, cy, radius});
            circleColours.add(paint.getColor());
        }

        @Override
        public void drawRect(final float left, final float top, final float right, final float bottom,
                             @NonNull final Paint paint)
        {
            bars.add(new float[]{left, top, right, bottom});
            barColours.add(paint.getColor());
        }

        @Override
        public void drawRoundRect(final float left, final float top, final float right, final float bottom,
                                  final float rx, final float ry, @NonNull final Paint paint)
        {
            rounds.add(new float[]{left, top, right, bottom, rx, ry});
            roundColours.add(paint.getColor());
        }

        /** The bars of the wave: the round ones in the colours of the note. */
        List<float[]> wave()
        {
            final List<float[]> wave = new ArrayList<>();
            for (int i = 0; i < rounds.size(); i++)
            {
                final int colour = roundColours.get(i);
                if ((colour == PLAYED) || (colour == NOT_PLAYED))
                {
                    wave.add(rounds.get(i));
                }
            }
            return wave;
        }

        float[] knob()
        {
            return circles.get(circles.size() - 1);
        }

        int knobColour()
        {
            return circleColours.get(circleColours.size() - 1);
        }
    }

    @Before
    public void setUp()
    {
        context = colours(ApplicationProvider.getApplicationContext());
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        grab = slop * VoiceKnob.GRAB_SLOP_PART + 1f;
        holder = new Holder(context);
        bar = knob(context);
        holder.addView(bar, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        lay(holder);
        bar.setColors(PLAYED, NOT_PLAYED);
        bar.setKnobListener(new PlayerVisualizerSeekbar.KnobListener()
        {
            @Override
            public void onKnobGrabbed()
            {
                heard.add("grabbed");
            }

            @Override
            public void onKnobMoved(final int positionMs)
            {
                heard.add("moved " + positionMs);
            }

            @Override
            public void onKnobSet(final int positionMs)
            {
                heard.add("set " + positionMs);
            }

            @Override
            public void onKnobDropped()
            {
                heard.add("dropped");
            }
        });
        bar.setSeekable(true);
        bar.showPlayback(0, LENGTH_MS, false, 1f);
    }

    @Test
    public void the_knob_is_a_12dp_dot_in_the_played_colour_at_the_place_played()
    {
        float[] knob = draw().knob();
        assertEquals(INSET, knob[0], 0.01f);
        assertEquals(MIDDLE, knob[1], 0.01f);
        assertEquals(6f * DENSITY, knob[2], 0.01f);
        assertEquals(PLAYED, draw().knobColour());

        bar.showPlayback(LENGTH_MS / 4, LENGTH_MS, false, 1f);
        knob = draw().knob();
        assertEquals(INSET + PATH / 4f, knob[0], 0.01f);

        // paused at the end it waits there whole, not cut by the edge
        bar.showPlayback(LENGTH_MS, LENGTH_MS, false, 1f);
        knob = draw().knob();
        assertEquals(WIDTH - INSET, knob[0], 0.01f);
        assertTrue(knob[0] + knob[2] <= WIDTH);
    }

    @Test
    public void the_wave_is_played_up_to_the_knob()
    {
        bar.showPlayback(LENGTH_MS / 2, LENGTH_MS, false, 1f);
        final Drawn drawn = draw();
        final float knobX = drawn.knob()[0];
        int played = 0;
        int notPlayed = 0;
        for (int i = 0; i < drawn.rounds.size(); i++)
        {
            final float[] b = drawn.rounds.get(i);
            final int colour = drawn.roundColours.get(i);
            if ((colour != PLAYED) && (colour != NOT_PLAYED))
            {
                continue; // the seek bar's own track
            }
            if ((b[0] + b[2]) / 2f < knobX)
            {
                assertEquals("a bar whose middle is before the knob is played", PLAYED, colour);
                played++;
            }
            else
            {
                assertEquals("a bar whose middle is past the knob is not", NOT_PLAYED, colour);
                notPlayed++;
            }
        }
        assertEquals(22, played);
        assertEquals(22, notPlayed);
        // nothing is played before the note is, all of it at its end
        bar.showPlayback(0, LENGTH_MS, false, 1f);
        Drawn whole = draw();
        assertEquals(44, whole.wave().size());
        assertFalse(whole.roundColours.contains(PLAYED));
        bar.showPlayback(LENGTH_MS, LENGTH_MS, false, 1f);
        whole = draw();
        assertEquals(44, whole.wave().size());
        assertFalse(whole.roundColours.contains(NOT_PLAYED));
    }

    /**
     * KHANDAQ (inbox #134): the wave is the pseudo-wave iOS and the desktop draw, whatever the file holds: 44 round
     * bars 2 dp apart along the knob's path, 0.25 to 0.95 of the wave's height, in the middle of it. It was drawn from
     * the bytes of the file: noise, with a flat stretch where the file held zeros, over the whole width.
     */
    @Test
    public void the_wave_is_the_pseudo_wave_of_ios_and_the_desktop_along_the_knobs_path()
    {
        final List<float[]> wave = draw().wave();
        assertEquals(44, wave.size());
        // The heights every client draws (iOS VoiceWaveformView.heights, desktop barHeight), the first eight.
        final float[] shared = {0.4995f, 0.9274f, 0.6341f, 0.5552f, 0.8136f, 0.4379f, 0.4364f, 0.3058f};
        final float thick = (PATH - 2f * DENSITY * 43) / 44f;
        for (int i = 0; i < wave.size(); i++)
        {
            final float[] b = wave.get(i);
            final double a = Math.sin(i * 1.3);
            final double c = Math.sin(i * 0.7 + 1.1);
            final float part = (float) (0.25 + 0.7 * Math.abs(a * 0.6 + c * 0.4));
            if (i < shared.length)
            {
                assertEquals("bar " + i, shared[i], part, 0.0001f);
            }
            assertEquals("bar " + i + " height", part * HEIGHT, b[3] - b[1], 0.01f);
            assertEquals("bar " + i + " in the middle", HEIGHT, b[1] + b[3], 0.01f);
            assertEquals("bar " + i + " width", thick, b[2] - b[0], 0.01f);
            assertEquals("bar " + i + " round", thick / 2f, b[4], 0.01f);
            assertEquals("bar " + i + " place", INSET + i * (thick + 2f * DENSITY), b[0], 0.01f);
        }
        assertEquals(WIDTH - INSET, wave.get(43)[2], 0.01f);
    }

    @Test
    public void a_narrow_wave_shows_as_many_bars_as_fit_at_their_thinnest_from_the_first()
    {
        // 120 px at xhdpi: a path of 84, which takes 12 bars of 1.5 dp and more, 2 dp apart
        final PlayerVisualizerSeekbar narrow = knob(context);
        narrow.setColors(PLAYED, NOT_PLAYED);
        narrow.measure(View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY),
                       View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        narrow.layout(0, 0, 120, HEIGHT);
        final Drawn drawn = new Drawn();
        narrow.draw(drawn);
        final List<float[]> wave = drawn.wave();
        assertEquals(12, wave.size());
        for (int i = 0; i < wave.size(); i++)
        {
            final float[] b = wave.get(i);
            assertTrue("bar " + i + " no thinner than 1.5 dp", b[2] - b[0] >= 1.5f * DENSITY - 0.01f);
            assertEquals("bar " + i, wave.get(i)[3] - wave.get(i)[1],
                         (float) (0.25 + 0.7 * Math.abs(Math.sin(i * 1.3) * 0.6 + Math.sin(i * 0.7 + 1.1) * 0.4))
                         * HEIGHT, 0.01f);
        }
        assertEquals(INSET, wave.get(0)[0], 0.01f);
        assertEquals(120 - INSET, wave.get(11)[2], 0.01f);
    }

    @Test
    public void while_the_note_plays_the_knob_moves_on_between_ticks_at_its_speed()
    {
        bar.showPlayback(2_000, LENGTH_MS, true, 1.5f);
        assertEquals(INSET + PATH * 0.2f, draw().knob()[0], 0.01f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        // 400 ms at 1.5x is 600 ms of the note
        assertEquals(INSET + PATH * 0.26f, draw().knob()[0], 0.05f);

        // paused, it stays
        bar.showPlayback(3_000, LENGTH_MS, false, 1.5f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        assertEquals(INSET + PATH * 0.3f, draw().knob()[0], 0.01f);
    }

    @Test
    public void a_change_of_speed_keeps_the_knob_where_it_is_and_it_moves_on_at_the_new_one()
    {
        // KHANDAQ (owner, 30.11): 1x to 1.25x on a note that plays: the tap's tick says where the player is
        bar.showPlayback(4_000, LENGTH_MS, true, 1f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(300));
        assertEquals(4_300, bar.shownPlaybackMs());
        bar.showPlayback(4_300, LENGTH_MS, true, 1.25f);
        assertEquals("no jump at the change", 4_300, bar.shownPlaybackMs());
        assertEquals(x(4_300), draw().knob()[0], 0.01f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        // 400 ms at 1.25x is 500 ms of the note
        assertEquals(4_800, bar.shownPlaybackMs());

        // a player a little behind the knob at the change leaves it waiting there, not going back
        bar.showPlayback(4_700, LENGTH_MS, true, 1.5f);
        assertEquals(4_800, bar.shownPlaybackMs());
    }

    // ---- inbox #82: the knob went back and forth after a seek ----

    @Test
    public void a_tick_behind_the_knob_of_a_note_that_plays_on_leaves_it_waiting_instead_of_going_back()
    {
        bar.showPlayback(2_000, LENGTH_MS, true, 1f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        assertEquals(x(2_400), draw().knob()[0], 0.05f);

        // The player is late (it started, or sought, or its audio comes out later): it says 2.15 s.
        bar.showPlayback(2_150, LENGTH_MS, true, 1f);
        assertEquals("the knob waits where it stands", x(2_400), draw().knob()[0], 0.05f);
        assertEquals(2_400, bar.shownPlaybackMs());
        ShadowSystemClock.advanceBy(Duration.ofMillis(200));
        assertEquals("the note is at 2.35 s", x(2_400), draw().knob()[0], 0.05f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(150));
        assertEquals("and goes on with the note once it is there", x(2_500), draw().knob()[0], 0.05f);
        // TalkBack hears the player's place
        assertEquals(2_150, bar.getProgress());

        // at 2x the knob runs ahead twice as far, and waits as well
        bar.showPlayback(4_000, LENGTH_MS, true, 2f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        bar.showPlayback(3_300, LENGTH_MS, true, 2f);
        assertEquals(x(4_800), draw().knob()[0], 0.05f);
    }

    @Test
    public void a_note_that_goes_back_further_than_its_knob_runs_ahead_or_stops_shows_its_place()
    {
        bar.showPlayback(8_000, LENGTH_MS, true, 1f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        // it played from the start again, or was put back from another row
        bar.showPlayback(1_000, LENGTH_MS, true, 1f);
        assertEquals(x(1_000), draw().knob()[0], 0.05f);

        bar.showPlayback(5_000, LENGTH_MS, true, 1f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        // paused there: the knob shows where the note waits to go on
        bar.showPlayback(5_300, LENGTH_MS, false, 1f);
        assertEquals(x(5_300), draw().knob()[0], 0.05f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(400));
        assertEquals(x(5_300), draw().knob()[0], 0.05f);
    }

    @Test
    public void right_after_the_knob_puts_a_note_that_plays_further_on_the_players_old_place_is_not_shown()
    {
        bar.showPlayback(2_000, LENGTH_MS, true, 1f);
        final float to = INSET + PATH * 0.75f;
        down(to);
        up(to);
        assertEquals("set 7500", last());

        // The player still says where it was, as some phones do while it seeks.
        bar.showPlayback(2_050, LENGTH_MS, true, 1f);
        assertEquals("the knob stays where it was put", to, draw().knob()[0], 0.05f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(300));
        bar.showPlayback(2_350, LENGTH_MS, true, 1f);
        assertEquals(x(7_800), draw().knob()[0], 0.05f);
        assertEquals(7_800, bar.shownPlaybackMs());
        assertEquals(7_500, bar.getProgress());

        // Then it says the new place: behind the knob, which waits for it.
        ShadowSystemClock.advanceBy(Duration.ofMillis(100));
        bar.showPlayback(7_550, LENGTH_MS, true, 1f);
        assertEquals(x(7_900), draw().knob()[0], 0.05f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(450));
        assertEquals(x(8_000), draw().knob()[0], 0.05f);
        assertEquals(7_550, bar.getProgress());
    }

    @Test
    public void right_after_the_knob_puts_a_note_that_plays_back_the_players_old_place_is_not_shown()
    {
        bar.showPlayback(8_000, LENGTH_MS, true, 1.5f);
        final float to = INSET + PATH * 0.25f;
        down(to);
        up(to);
        assertEquals("set 2500", last());

        bar.showPlayback(8_100, LENGTH_MS, true, 1.5f);
        assertEquals(to, draw().knob()[0], 0.05f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(200));
        bar.showPlayback(2_500, LENGTH_MS, true, 1.5f);
        // the place it was put: the knob, 300 ms on at 1.5x, waits for the note there
        assertEquals(x(2_800), draw().knob()[0], 0.05f);
    }

    @Test
    public void the_old_place_is_shown_once_the_note_stops_or_the_moment_is_over()
    {
        bar.showPlayback(2_000, LENGTH_MS, true, 1f);
        final float to = INSET + PATH * 0.75f;
        down(to);
        up(to);
        // it stopped (paused, or played to its end): the knob shows where it stands
        bar.showPlayback(0, LENGTH_MS, false, 1f);
        assertEquals(INSET, draw().knob()[0], 0.05f);

        bar.showPlayback(2_000, LENGTH_MS, true, 1f);
        down(to);
        up(to);
        ShadowSystemClock.advanceBy(Duration.ofMillis(VoiceKnob.SEEK_GUARD_MS + 1));
        // the player is there after all, long after it was put elsewhere
        bar.showPlayback(3_600, LENGTH_MS, true, 1f);
        assertEquals(x(3_600), draw().knob()[0], 0.05f);

        // a note put somewhere while it waited plays from wherever its player says
        bar.showPlayback(1_000, LENGTH_MS, false, 1f);
        down(to);
        up(to);
        bar.showPlayback(0, LENGTH_MS, true, 1f);
        assertEquals(INSET, draw().knob()[0], 0.05f);
    }

    @Test
    public void the_knob_shows_on_the_chat_of_either_theme()
    {
        for (final String values : new String[]{"values", "values-night"})
        {
            final Document colours = xml(RES + values + "/kq_colors.xml");
            for (final String bubble : new String[]{"kq_bubble_own", "kq_bubble_other"})
            {
                final int ink = Color.parseColor(colour(colours, bubble + "_ink"));
                final int rest = Color.parseColor(colour(colours, bubble + "_meta"));
                bar.setColors(ink, rest);
                assertEquals(values, ink, draw().knobColour());
                // parts of the interface that must be seen: 3:1 at least (WCAG 1.4.11), also while it is selected
                for (final String fill : new String[]{bubble, bubble + "_selected"})
                {
                    final int ground = Color.parseColor(colour(colours, fill));
                    assertTrue(values + " " + fill + " " + contrast(ink, ground), contrast(ink, ground) >= 3.0);
                    assertTrue(values + " " + fill + " " + contrast(rest, ground), contrast(rest, ground) >= 3.0);
                }
            }
        }
        // both bubbles play their notes in their ink (AirFileEntry.inkPlayer gives ours its own)
        for (final String layout : new String[]{"message_list_ft_incoming", "message_list_ft_outgoing",
                                                "message_list_ft_incoming_compact", "message_list_ft_outgoing_compact",
                                                "message_group_list_ft_incoming",
                                                "message_group_list_ft_incoming_compact"})
        {
            final Element player = player(xml(RES + "layout/" + layout + ".xml"));
            assertNotNull(layout, player);
            assertEquals(layout, "?attr/kqBubbleOtherInk", player.getAttribute("app:visualizationPlayedColor"));
            assertEquals(layout, "?attr/kqBubbleOtherMeta",
                         player.getAttribute("app:visualizationNotPlayedColor"));
            assertEquals(layout, "true", player.getAttribute("app:enableVisualizer"));
        }
    }

    @Test
    public void a_finger_that_takes_the_knob_sideways_drags_it_with_a_tick()
    {
        down(INSET);
        assertTrue(heard.isEmpty());
        assertTrue("a still finger leaves the list and the row their touch", holder.kept.isEmpty());

        assertTrue("it takes the knob ahead of the list and the row", grab < slop);
        move(INSET + grab, MIDDLE);
        assertEquals("grabbed", heard.get(0));
        assertEquals("moved " + positionUnder(INSET + grab), heard.get(1));
        assertTrue(bar.isKnobHeld());
        assertTrue("the list keeps off", holder.kept.contains(Boolean.TRUE));
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, shadowOf(bar).lastHapticFeedbackPerformed());

        move(WIDTH / 2f, MIDDLE + 30f);
        assertEquals("moved " + (LENGTH_MS / 2), last());
        assertEquals("the knob follows the finger", WIDTH / 2f, draw().knob()[0], 0.01f);

        up(WIDTH / 2f);
        assertEquals("set " + (LENGTH_MS / 2), last());
        assertFalse(bar.isKnobHeld());
        assertEquals(1, count("grabbed"));
        assertEquals(1, count("set "));
    }

    @Test
    public void the_players_ticks_keep_off_a_knob_under_the_finger()
    {
        // KHANDAQ (owner, 30.11): a voice note and an audio file alike; the label follows the finger meanwhile
        // (VoiceKnobWiringTest)
        bar.showPlayback(1_000, LENGTH_MS, true, 1f);
        down(x(1_000));
        move(x(1_000) + grab, MIDDLE);
        move(WIDTH / 2f, MIDDLE);
        assertTrue(bar.isKnobHeld());

        // the note plays on under the finger: its ticks say other places
        for (final int tick : new int[]{1_400, 1_800, 2_200})
        {
            ShadowSystemClock.advanceBy(Duration.ofMillis(400));
            bar.showPlayback(tick, LENGTH_MS, true, 1f);
            assertEquals(LENGTH_MS / 2, bar.shownPlaybackMs());
            assertEquals(WIDTH / 2f, draw().knob()[0], 0.01f);
        }
        assertEquals("nothing is put anywhere before the finger lets go", 0, count("set "));

        up(WIDTH / 2f);
        assertEquals("set " + (LENGTH_MS / 2), last());
        assertFalse(bar.isKnobHeld());
    }

    @Test
    public void under_the_finger_the_knob_grows_to_18dp_and_back()
    {
        down(INSET);
        move(INSET + grab, MIDDLE);
        ShadowSystemClock.advanceBy(Duration.ofMillis(VoiceKnob.GROW_MS / 2));
        assertEquals(7.5f * DENSITY, draw().knob()[2], 0.01f);
        ShadowSystemClock.advanceBy(Duration.ofMillis(VoiceKnob.GROW_MS));
        assertEquals(9f * DENSITY, draw().knob()[2], 0.01f);
        up(INSET + grab);
        ShadowSystemClock.advanceBy(Duration.ofMillis(VoiceKnob.GROW_MS));
        assertEquals(6f * DENSITY, draw().knob()[2], 0.01f);
    }

    @Test
    public void a_tap_on_the_wave_puts_the_note_there_without_a_tick()
    {
        final float x = INSET + PATH * 0.75f;
        down(x);
        up(x);
        assertEquals(1, heard.size());
        assertEquals("set " + (LENGTH_MS * 3 / 4), heard.get(0));
        assertTrue(holder.kept.isEmpty());
        assertNotEquals(HapticFeedbackConstants.CLOCK_TICK, shadowOf(bar).lastHapticFeedbackPerformed());
        assertEquals(LENGTH_MS * 3 / 4, bar.getProgress());
        assertEquals("the knob is there at once", x, draw().knob()[0], 0.01f);
    }

    @Test
    public void a_swipe_off_the_knob_stays_the_rows_and_an_upright_move_on_it_the_lists()
    {
        final float wave = INSET + PATH * 0.75f;
        down(wave);
        move(wave - slop - 8f, MIDDLE);
        up(wave - slop - 8f);
        down(INSET);
        move(INSET + grab - 2f, MIDDLE + slop + 8f);
        up(INSET + grab - 2f);
        assertTrue(heard.toString(), heard.isEmpty());
        assertTrue(holder.kept.isEmpty());
    }

    @Test
    public void a_drag_the_touch_is_taken_from_drops_the_knob_without_a_place()
    {
        down(INSET);
        move(INSET + grab, MIDDLE);
        cancel();
        assertEquals("dropped", last());
        assertEquals(0, count("set "));
        assertFalse(bar.isKnobHeld());

        // so does a row the list gives to another note
        down(INSET);
        move(INSET + grab, MIDDLE);
        bar.dropKnob();
        assertEquals("dropped", last());
        up(WIDTH / 2f);
        assertEquals(0, count("set "));
    }

    @Test
    public void a_note_that_is_not_here_cannot_be_moved_in()
    {
        bar.setSeekable(false);
        assertFalse(touch(MotionEvent.ACTION_DOWN, INSET, MIDDLE));
        up(INSET);
        final AccessibilityNodeInfo info = bar.createAccessibilityNodeInfo();
        assertFalse(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD));
        assertFalse(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS));
        assertFalse(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));

        // nor one whose length is not known
        final PlayerVisualizerSeekbar unknown = knob(context);
        unknown.setSeekable(true);
        unknown.setKnobListener(new Silent());
        unknown.showPlayback(0, 0, false, 1f);
        holder.addView(unknown, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        lay(holder);
        assertFalse(unknown.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, INSET, MIDDLE)));
        assertTrue(heard.isEmpty());
        // A-37: it says its name.
        final AccessibilityNodeInfo named = unknown.createAccessibilityNodeInfo();
        assertEquals("Playback position", String.valueOf(named.getContentDescription()));

        // a held knob is let go of when its note turns out not to be here
        bar.setSeekable(true);
        down(INSET);
        move(INSET + grab, MIDDLE);
        bar.setSeekable(false);
        assertEquals("dropped", last());
        assertFalse(bar.isKnobHeld());
    }

    @Test
    public void a_wave_with_no_length_says_its_name_alone()
    {
        // A-37: a note whose length is not known yet has no place to say. TalkBack hears the wave's name, with no
        // range and no state: not the framework's "0%" of a range of nothing.
        final PlayerVisualizerSeekbar unknown = knob(context);
        unknown.showPlayback(0, 0, false, 1f);
        final AccessibilityNodeInfo info = unknown.createAccessibilityNodeInfo();
        assertEquals("Playback position", String.valueOf(info.getContentDescription()));
        assertNull("no range", info.getRangeInfo());
        assertNull("no place", info.getStateDescription());
        // Once its length is known, its place in words again.
        unknown.showPlayback(0, 8_000, false, 1f);
        final AccessibilityNodeInfo known = unknown.createAccessibilityNodeInfo();
        assertNotNull(known.getRangeInfo());
        assertEquals("0:00 of 0:08", String.valueOf(known.getStateDescription()));
    }

    @Test
    public void talkback_hears_the_place_in_the_length_and_steps_five_seconds()
    {
        bar.showPlayback(12_000, 60_000, false, 1f);
        AccessibilityNodeInfo info = bar.createAccessibilityNodeInfo();
        final AccessibilityNodeInfo.RangeInfo range = info.getRangeInfo();
        assertNotNull(range);
        assertEquals(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, range.getType());
        assertEquals(0f, range.getMin(), 0f);
        assertEquals(60_000f, range.getMax(), 0f);
        assertEquals(12_000f, range.getCurrent(), 0f);
        // A-37 (23.12.2026): its name and its place in words, as iOS says them, not a percentage of the range.
        assertEquals("Playback position", String.valueOf(info.getContentDescription()));
        assertEquals("0:12 of 1:00", String.valueOf(info.getStateDescription()));
        assertTrue(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD));
        assertTrue(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD));

        assertTrue(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
        assertEquals("set 17000", last());
        assertEquals(17_000, bar.getProgress());
        assertTrue(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
        assertTrue(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
        assertEquals("set 7000", last());

        // at the end there is no step on, at the start none back
        bar.showPlayback(60_000, 60_000, false, 1f);
        info = bar.createAccessibilityNodeInfo();
        assertFalse(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD));
        assertFalse(bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
        bar.showPlayback(0, 60_000, false, 1f);
        info = bar.createAccessibilityNodeInfo();
        assertFalse(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD));
    }

    @Test
    public void the_knob_holds_its_message_row_from_the_swipe_to_reply_while_it_has_the_touch()
    {
        final RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        final FrameLayout row = new FrameLayout(context);
        final PlayerVisualizerSeekbar inRow = knob(context);
        row.addView(inRow, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        list.setAdapter(new OneRow(row));
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(HEIGHT * 4, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, HEIGHT * 4);
        assertEquals(row, list.getChildAt(0));
        inRow.setKnobListener(new Silent());
        inRow.setSeekable(true);
        inRow.showPlayback(0, LENGTH_MS, false, 1f);

        inRow.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, INSET, MIDDLE));
        assertEquals("from the first event, before a quick finger passes the swipe's slop", Boolean.TRUE,
                     row.getTag(R.id.reply_swipe_row_held));
        inRow.dispatchTouchEvent(event(MotionEvent.ACTION_UP, INSET, MIDDLE));
        assertNull(row.getTag(R.id.reply_swipe_row_held));

        // a touch on the wave off the knob leaves the row its swipe
        inRow.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, INSET + PATH * 0.8f, MIDDLE));
        assertNull(row.getTag(R.id.reply_swipe_row_held));
        inRow.dispatchTouchEvent(event(MotionEvent.ACTION_CANCEL, INSET + PATH * 0.8f, MIDDLE));

        // a drag lets go of the row when it ends, taken away or not
        inRow.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, INSET, MIDDLE));
        inRow.dispatchTouchEvent(event(MotionEvent.ACTION_MOVE, INSET + grab, MIDDLE));
        assertEquals(Boolean.TRUE, row.getTag(R.id.reply_swipe_row_held));
        inRow.dispatchTouchEvent(event(MotionEvent.ACTION_CANCEL, INSET + grab, MIDDLE));
        assertNull(row.getTag(R.id.reply_swipe_row_held));
    }

    /**
     * The whole touch through a chat list with the swipe to reply on it (ReplySwipeCallback.attach, as both chats put
     * it): a quick finger that takes the knob drags it and replies to nothing; on the wave off the knob the same
     * finger swipes the row to reply as before.
     */
    @Test
    public void a_drag_on_the_knob_moves_it_and_one_on_the_wave_still_swipes_to_reply()
    {
        final RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        final FrameLayout row = new FrameLayout(context);
        final PlayerVisualizerSeekbar inRow = knob(context);
        row.addView(inRow, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        list.setAdapter(new OneRow(row));
        final List<Integer> replies = new ArrayList<>();
        ReplySwipeCallback.attach(context, list, new ReplySwipeCallback.Trigger()
        {
            @Override
            public Object messageKeyAt(final int position)
            {
                return 42L;
            }

            @Override
            public void onReply(final int position)
            {
                replies.add(position);
            }
        });
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(HEIGHT * 4, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, HEIGHT * 4);
        inRow.setKnobListener(new PlayerVisualizerSeekbar.KnobListener()
        {
            @Override
            public void onKnobGrabbed()
            {
                heard.add("grabbed");
            }

            @Override
            public void onKnobMoved(final int positionMs)
            {
                heard.add("moved " + positionMs);
            }

            @Override
            public void onKnobSet(final int positionMs)
            {
                heard.add("set " + positionMs);
            }

            @Override
            public void onKnobDropped()
            {
                heard.add("dropped");
            }
        });
        inRow.setSeekable(true);
        inRow.showPlayback(LENGTH_MS / 2, LENGTH_MS, false, 1f);

        final float knobX = WIDTH / 2f;
        swipe(list, knobX, 150f);
        assertTrue("a drag of the knob replies to nothing", replies.isEmpty());
        assertEquals("grabbed", heard.get(0));
        assertEquals("set " + positionUnder(knobX - 150f), last());
        assertEquals(0f, row.getTranslationX(), 0f);
        assertNull(row.getTag(R.id.reply_swipe_row_held));

        heard.clear();
        final float wave = INSET + PATH * 0.9f;
        assertTrue("off the knob", wave - knobX > VoiceKnob.TARGET_DP * DENSITY / 2f);
        swipe(list, wave, 150f);
        assertEquals("the wave swipes to reply as before", 1, replies.size());
        assertEquals(0, count("set "));
        assertEquals(0, count("grabbed"));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static final class OneRow extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final View row;

        OneRow(final View row)
        {
            this.row = row;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            row.setLayoutParams(new RecyclerView.LayoutParams(WIDTH, HEIGHT));
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
        }

        @Override
        public int getItemCount()
        {
            return 1;
        }
    }

    private static final class Silent implements PlayerVisualizerSeekbar.KnobListener
    {
        @Override
        public void onKnobGrabbed()
        {
        }

        @Override
        public void onKnobMoved(final int positionMs)
        {
        }

        @Override
        public void onKnobSet(final int positionMs)
        {
        }

        @Override
        public void onKnobDropped()
        {
        }
    }

    private static PlayerVisualizerSeekbar knob(final Context context)
    {
        return new PlayerVisualizerSeekbar(context);
    }

    /**
     * The app's resources are not in the unit tests: its colours (the seek bar's defaults) each read as grey, and a
     * size of a library's (ItemTouchHelper's escape velocities) as 120 dp. Its words come from res/values, as a phone
     * in English shows them: the wave says its name and its place with them (A-37, 23.12.2026).
     */
    private static Context colours(final Context base)
    {
        final Resources real = base.getResources();
        final Resources stubbed = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public int getColor(final int id, final Theme theme)
            {
                return Color.GRAY;
            }

            @Override
            public CharSequence getText(final int id)
            {
                final String words = english(id);
                return words != null ? words : super.getText(id);
            }

            @Override
            public String getString(final int id)
            {
                final String words = english(id);
                return words != null ? words : super.getString(id);
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                final String words = english(id);
                return words != null ? String.format(Locale.ROOT, words, formatArgs) : super.getString(id, formatArgs);
            }

            @Override
            public float getDimension(final int id)
            {
                try
                {
                    return super.getDimension(id);
                }
                catch (NotFoundException e)
                {
                    return 120f * getDisplayMetrics().density;
                }
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return stubbed;
            }
        };
    }

    /** The app's string with this id as res/values has it, null for an id that is no string of the app's. */
    private static String english(final int id)
    {
        for (final Field field : R.string.class.getFields())
        {
            try
            {
                if (field.getType() == int.class && field.getInt(null) == id)
                {
                    return valueOf(field.getName());
                }
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(field.getName(), e);
            }
        }
        return null;
    }

    private static String valueOf(final String name)
    {
        File values = new File(RES + "values");
        if (!values.isDirectory())
        {
            values = new File("app/" + RES + "values");
        }
        final File[] files = values.listFiles((dir, file) -> file.startsWith("strings") && file.endsWith(".xml"));
        assertNotNull(values.getPath(), files);
        for (final File file : files)
        {
            final NodeList all = xml(file.getPath()).getElementsByTagName("string");
            for (int i = 0; i < all.getLength(); i++)
            {
                final Element string = (Element) all.item(i);
                if (name.equals(string.getAttribute("name")))
                {
                    return string.getTextContent().replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n");
                }
            }
        }
        throw new AssertionError("no string " + name + " in res/values");
    }

    private static void lay(final View view)
    {
        view.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, WIDTH, HEIGHT);
    }

    /**
     * A quick finger from x to the left by dx through the list: its first move is already past the touch slop, so the
     * list's swipe sees it as soon as the knob does. The list is drawn while the finger is down (the swipe latches its
     * reply there), and the row comes back to rest before the next touch.
     */
    private void swipe(final RecyclerView list, final float x, final float dx)
    {
        final long at = android.os.SystemClock.uptimeMillis();
        final float y = MIDDLE;
        final Canvas canvas = new Canvas(Bitmap.createBitmap(WIDTH, HEIGHT * 4, Bitmap.Config.ARGB_8888));
        send(list, at, MotionEvent.ACTION_DOWN, x, y);
        ShadowSystemClock.advanceBy(Duration.ofMillis(16));
        send(list, at, MotionEvent.ACTION_MOVE, x - 3f * slop, y);
        for (int i = 1; i <= 6; i++)
        {
            ShadowSystemClock.advanceBy(Duration.ofMillis(16));
            send(list, at, MotionEvent.ACTION_MOVE, x - 3f * slop - (dx - 3f * slop) * i / 6f, y);
            list.draw(canvas);
        }
        send(list, at, MotionEvent.ACTION_UP, x - dx, y);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        list.draw(canvas);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
    }

    private static void send(final View view, final long downAt, final int action, final float x, final float y)
    {
        final MotionEvent event = MotionEvent.obtain(downAt, android.os.SystemClock.uptimeMillis(), action, x, y, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private Drawn draw()
    {
        final Drawn drawn = new Drawn();
        bar.draw(drawn);
        return drawn;
    }

    /** Where the knob's centre stands for a place in the note. */
    private static float x(final int positionMs)
    {
        return INSET + PATH * positionMs / LENGTH_MS;
    }

    private int positionUnder(final float x)
    {
        return Math.round(Math.max(0f, Math.min(1f, (x - INSET) / PATH)) * LENGTH_MS);
    }

    private void down(final float x)
    {
        downAt = android.os.SystemClock.uptimeMillis();
        assertTrue(touch(MotionEvent.ACTION_DOWN, x, MIDDLE));
    }

    private void move(final float x, final float y)
    {
        touch(MotionEvent.ACTION_MOVE, x, y);
    }

    private void up(final float x)
    {
        touch(MotionEvent.ACTION_UP, x, MIDDLE);
    }

    private void cancel()
    {
        touch(MotionEvent.ACTION_CANCEL, 0f, 0f);
    }

    private boolean touch(final int action, final float x, final float y)
    {
        final MotionEvent event = event(action, x, y);
        final boolean taken = bar.dispatchTouchEvent(event);
        event.recycle();
        return taken;
    }

    private MotionEvent event(final int action, final float x, final float y)
    {
        if (action == MotionEvent.ACTION_DOWN)
        {
            downAt = android.os.SystemClock.uptimeMillis();
        }
        return MotionEvent.obtain(downAt, android.os.SystemClock.uptimeMillis(), action, x, y, 0);
    }

    private String last()
    {
        return heard.get(heard.size() - 1);
    }

    private int count(final String prefix)
    {
        int n = 0;
        for (final String said : heard)
        {
            if (said.startsWith(prefix))
            {
                n++;
            }
        }
        return n;
    }

    private static Element player(final Document layout)
    {
        for (final String tag : new String[]{"me.jagar.chatvoiceplayerlibrary.VoicePlayerView",
                                             "me.jagar.chatvoiceplayerlibrary.vVoicePlayerView"})
        {
            final NodeList found = layout.getElementsByTagName(tag);
            if (found.getLength() > 0)
            {
                return (Element) found.item(0);
            }
        }
        return null;
    }

    private static String colour(final Document colours, final String name)
    {
        final NodeList all = colours.getElementsByTagName("color");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element colour = (Element) all.item(i);
            if (name.equals(colour.getAttribute("name")))
            {
                return colour.getTextContent().trim();
            }
        }
        throw new AssertionError("no colour " + name);
    }

    private static double contrast(final int a, final int b)
    {
        final double la = luminance(a);
        final double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(final int colour)
    {
        return 0.2126 * channel(Color.red(colour)) + 0.7152 * channel(Color.green(colour))
               + 0.0722 * channel(Color.blue(colour));
    }

    private static double channel(final int value)
    {
        final double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static Document xml(final String name)
    {
        try
        {
            File file = new File(name);
            if (!file.exists())
            {
                file = new File("app/" + name);
            }
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            return factory.newDocumentBuilder().parse(file);
        }
        catch (Exception e)
        {
            throw new AssertionError(name, e);
        }
    }
}
