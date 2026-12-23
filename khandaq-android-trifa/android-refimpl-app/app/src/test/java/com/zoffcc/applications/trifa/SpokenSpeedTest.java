package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;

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
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 6): why the speed of a voice note stays an announcement. A tap on
 * its pill shows the next speed on it (VoicePlayerView and vVoicePlayerView, applyPlaybackUi): 1x, 1.25x, 1.5x, 2x and
 * 1x again, a label of another width at three steps of the four. The pill's new width moves the bar and the time beside
 * it, and the framework sends one change of a window's content in 100 ms at most, from an element around all that
 * changed in that time: the change of the pill's description goes out from an element around it, while the note waits
 * and while it plays. A screen reader on the pill, which speaks a change only of what it stands on, is not told it. A
 * label of the same width tells it from the pill itself; as the note plays, from Android 13. The row is built as the
 * note's: the bar, the time and the pill side by side.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): when and from where a change goes out is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class SpokenSpeedTest
{
    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private SeekBar bar;
    private TextView time;
    private TextView pill;
    private int at = 1000;
    /** Each change of the window's content as it went out: from the pill, or from an element around it. */
    private final List<String> sent = new ArrayList<>();

    @Before
    public void setUp() throws Exception
    {
        screen = Robolectric.buildActivity(Activity.class).setup();
        final Context context = screen.get();
        final FrameLayout root = new FrameLayout(context);
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        bar = new SeekBar(context);
        bar.setMax(10_000);
        time = new TextView(context);
        pill = new TextView(context);
        pill.setClickable(true);
        pill.setFocusable(true);
        row.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(time);
        row.addView(pill);
        root.addView(row);
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        pill.setAccessibilityDelegate(recorder("pill"));
        final View decor = screen.get().getWindow().getDecorView();
        for (View around = row; around != null; around = (around == decor) ? null : (View) around.getParent())
        {
            around.setAccessibilityDelegate(recorder("around"));
        }
        idle(0L);
        accessibility = ShadowAccessibilityManager.getInstance(context);
        shadowOf(accessibility).setEnabled(true);
        // The note as it first shows: its bar, its time and its pill with its label and its description.
        bar.setProgress(at);
        time.setText("0:10");
        pill.setText("1x");
        pill.setContentDescription("Playback speed 1");
        idle(2000L);
        sent.clear();
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
    }

    @Test
    public void a_pill_changed_alone_tells_its_description_itself()
    {
        // 2x after 1x: a label of the same width.
        pill.setText("2x");
        pill.setContentDescription("Playback speed 2");
        idle(600L);
        assertTrue(sent.toString(), sent.contains("pill description"));
    }

    /**
     * The pill's change goes out from around it when another element changes less than 100 ms after the last change
     * went out: the bar and the time its new width moves, or the time of the note that plays, set again at the tap.
     * Before Android 13 the time set again is a change even when it shows the same; the bar that moves on is none. So a
     * label of the same width, the time the same, is told from the pill itself as the note plays, from Android 13.
     */
    @Test
    public void a_label_of_the_same_width_as_the_note_plays_tells_it_itself_from_android_13()
    {
        tick(true, 400);
        idle(50L);
        tap(true, "2x", "Playback speed 2");
        idle(350L);
        tick(true, 400);
        idle(400L);
        final boolean itself = Build.VERSION.SDK_INT >= 33;
        assertEquals("from the pill: " + sent, itself, sent.contains("pill description"));
        assertEquals("from around it: " + sent, !itself, sent.contains("around description"));
    }

    @Test
    public void while_the_note_waits_the_change_of_the_pill_goes_out_from_around_it()
    {
        tap(false, "1.5x", "Playback speed 1.5");
        idle(600L);
        assertFromAround();
    }

    @Test
    public void while_the_note_plays_the_change_of_the_pill_goes_out_from_around_it()
    {
        // The note plays: a tick each 400 ms moves its bar and its time; the tap comes 50 ms after one.
        tick(true, 400);
        idle(50L);
        tap(true, "1.25x", "Playback speed 1.25");
        idle(350L);
        tick(true, 400);
        idle(400L);
        assertFromAround();
    }

    private void assertFromAround()
    {
        assertFalse("not from the pill: " + sent, sent.contains("pill description"));
        assertTrue("from around it: " + sent, sent.contains("around description"));
    }

    /** What a tick of the note shows: where it is, on the bar and in its time. */
    private void tick(final boolean playing, final int step)
    {
        at += step;
        bar.setProgress(at);
        time.setText(playing ? ("0:0" + (at / 1000)) : "0:10");
    }

    /** A tap on the pill: the note shows where it is again, and the pill its new speed (applyPlaybackUi). */
    private void tap(final boolean playing, final String label, final String description)
    {
        tick(playing, playing ? 20 : 0);
        pill.setText(label);
        pill.setContentDescription(description);
    }

    private View.AccessibilityDelegate recorder(final String name)
    {
        return new View.AccessibilityDelegate()
        {
            @Override
            public void sendAccessibilityEventUnchecked(@NonNull final View host,
                                                        @NonNull final AccessibilityEvent event)
            {
                if ((event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                    && ((event.getContentChangeTypes() & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION)
                        != 0))
                {
                    sent.add(name + " description");
                }
                super.sendAccessibilityEventUnchecked(host, event);
            }
        };
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
