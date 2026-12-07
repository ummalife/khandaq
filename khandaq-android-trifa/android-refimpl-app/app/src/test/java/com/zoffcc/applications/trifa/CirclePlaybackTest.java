package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 26): circles playing in a conversation on screen (docs/VIDEO-MESSAGES.md section 5), with the app's
 * player: one circle autoplays at a time, the one nearest the end of the log; another one taking its place stops it
 * first (one player alive); reduced motion and Battery Saver stop it; a tap plays one with sound and no other
 * autoplays meanwhile. The files are made-up bytes: the player is only made and released here, nothing is decoded.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CirclePlaybackTest
{
    private org.robolectric.android.controller.ActivityController<Activity> screen;
    private Activity activity;
    private CircleTileView upper;
    private CircleTileView lower;

    @Before
    public void twoCirclesOnScreen() throws Exception
    {
        CirclePlayback.stopAll();
        CirclePlayback.reducedMotionForTests = false;
        CirclePlayback.powerSaverForTests = false;
        screen = Robolectric.buildActivity(Activity.class).setup();
        activity = screen.get();
        final LinearLayout log = new LinearLayout(activity);
        log.setOrientation(LinearLayout.VERTICAL);
        upper = tile(1L);
        lower = tile(2L);
        log.addView(upper, new LinearLayout.LayoutParams(200, 200));
        log.addView(lower, new LinearLayout.LayoutParams(200, 200));
        activity.setContentView(log, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                ViewGroup.LayoutParams.MATCH_PARENT));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After
    public void nothingPlays()
    {
        CirclePlayback.stopAll();
        // Its conversation goes, so its circles leave the screen as they do when a conversation is left.
        screen.pause().stop().destroy();
        CirclePlayback.reducedMotionForTests = null;
        CirclePlayback.powerSaverForTests = null;
    }

    private CircleTileView tile(final long row) throws Exception
    {
        final File file = new File(activity.getCacheDir(), "circle_test_" + row + ".mp4");
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(new byte[64]);
        }
        final CircleTileView t = new CircleTileView(activity);
        final CircleTileView.Binding b = new CircleTileView.Binding();
        b.group = true;
        b.rowId = row;
        b.here = true;
        b.durationMs = 5_000;
        // Its first picture is a drawing of Glide, which needs the app's resources: the path comes after the bind,
        // for the player alone.
        t.bind(b);
        b.path = file.getAbsolutePath();
        return t;
    }

    /** The main thread until the player of {@code tile} is made, the file being opened on a thread of its own. */
    private static void settle(final CircleTileView tile)
    {
        final long until = System.currentTimeMillis() + 5_000L;
        while (System.currentTimeMillis() < until && !CirclePlayback.isPlaying(tile))
        {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.yield();
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void one_autoplays_the_one_nearest_the_end_and_its_place_taken_stops_it_first()
    {
        CirclePlayback.update();
        settle(lower);
        assertTrue("the one nearest the end, not " + (CirclePlayback.isPlaying(upper) ? "the upper one" : "none"),
                   CirclePlayback.isPlaying(lower));
        assertFalse(CirclePlayback.isPlaying(upper));
        assertEquals("one player", 1, CirclePlayback.livePlayers);
        // The lower one goes off screen: the upper one plays, and the lower one's player went first.
        lower.setVisibility(View.GONE);
        shadowOf(Looper.getMainLooper()).idle();
        CirclePlayback.update();
        settle(upper);
        assertTrue(CirclePlayback.isPlaying(upper));
        assertEquals("never two at a time", 1, CirclePlayback.livePlayers);
    }

    @Test
    public void reduced_motion_and_battery_saver_stop_the_autoplay()
    {
        CirclePlayback.update();
        settle(lower);
        assertEquals(1, CirclePlayback.livePlayers);
        CirclePlayback.reducedMotionForTests = true;
        CirclePlayback.update();
        assertEquals(0, CirclePlayback.livePlayers);
        CirclePlayback.reducedMotionForTests = false;
        CirclePlayback.powerSaverForTests = true;
        CirclePlayback.update();
        assertEquals(0, CirclePlayback.livePlayers);
    }

    @Test
    public void a_tap_plays_one_with_sound_and_none_autoplays_meanwhile()
    {
        CirclePlayback.update();
        settle(lower);
        CirclePlayback.tap(upper);
        settle(upper);
        assertTrue(CirclePlayback.isSounding(upper));
        assertEquals("the autoplay stopped first", 1, CirclePlayback.livePlayers);
        CirclePlayback.update();
        assertTrue("it goes on while on screen", CirclePlayback.isSounding(upper));
        assertFalse(CirclePlayback.isPlaying(lower));
        assertEquals(1, CirclePlayback.livePlayers);
        // Played with sound, it grows to 280 (at once here: the test's motion is the framework's).
        assertTrue(upper.sidePx() >= 200);
    }
}
