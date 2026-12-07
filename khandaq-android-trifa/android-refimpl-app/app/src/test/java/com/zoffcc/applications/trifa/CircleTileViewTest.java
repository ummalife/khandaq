package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 26): the round tile of a circle in the conversation (docs/VIDEO-MESSAGES.md section 5), built in code:
 * before it is here its length from the tag in the middle and Download, a tap doing what its file waits for; once here
 * the play mark and, for one of theirs not played yet, the unread dot; while it plays with sound the ring and the time
 * left; it grows to 280 from 200, at once with reduced motion. The unit tests have no app resources, so the tile is
 * drawn without its theme (CircleTileView.restyle); the emulator's screenshots are the check of the look.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "xxhdpi")
public class CircleTileViewTest
{
    private Context context;
    private CircleTileView tile;

    @Before
    public void aTile()
    {
        context = ApplicationProvider.getApplicationContext();
        tile = new CircleTileView(context);
    }

    @After
    public void motionBack()
    {
        BubbleRows.motion(true);
    }

    private static CircleTileView.Binding binding(final boolean here, final boolean unread)
    {
        final CircleTileView.Binding b = new CircleTileView.Binding();
        b.group = true;
        b.rowId = 7L;
        b.here = here;
        b.durationMs = 12_500;
        b.sizeText = "1.6 MB";
        b.unread = unread;
        return b;
    }

    @Test
    public void before_it_is_here_its_length_from_the_tag_and_download_a_tap_accepts_it()
    {
        final AtomicInteger accepted = new AtomicInteger();
        final CircleTileView.Binding b = binding(false, false);
        b.mark = CircleTileView.Mark.DOWNLOAD;
        b.act = accepted::incrementAndGet;
        tile.bind(b);
        assertEquals("0:12", tile.lengthText().toString());
        assertEquals(CircleTileView.Mark.DOWNLOAD, tile.markShown());
        assertFalse("no dot before it is here", tile.dotShown());
        tile.performClick();
        assertEquals(1, accepted.get());
    }

    @Test
    public void once_here_the_play_mark_and_the_unread_dot_of_theirs()
    {
        tile.bind(binding(true, true));
        assertEquals(CircleTileView.Mark.PLAY, tile.markShown());
        assertTrue(tile.dotShown());
        assertEquals("0:12", tile.plateText().toString());
        tile.bind(binding(true, false));
        assertFalse("played to its end: no dot", tile.dotShown());
    }

    @Test
    public void the_ring_of_a_transfer_and_of_a_play_with_sound()
    {
        final CircleTileView.Binding b = binding(false, false);
        b.transfer = 0.4f;
        tile.bind(b);
        assertEquals(0.4f, tile.ringShare(), 1e-6f);
        tile.bind(binding(true, false));
        assertEquals(0f, tile.ringShare(), 1e-6f);
        tile.setPlayed(0.5f, 6_250L);
        assertEquals(0.5f, tile.ringShare(), 1e-6f);
        assertEquals("the time left, counted down", "0:07", tile.plateText().toString());
        tile.setRest();
        assertEquals(0f, tile.ringShare(), 1e-6f);
        assertEquals("0:12", tile.plateText().toString());
    }

    @Test
    public void it_is_200_across_and_grows_to_280_at_once_with_reduced_motion()
    {
        final float dp = context.getResources().getDisplayMetrics().density;
        assertEquals(Math.round(200 * dp), tile.sidePx());
        final AtomicInteger told = new AtomicInteger();
        tile.setSideListener(px -> told.set(px));
        BubbleRows.motion(false);
        tile.setGrown(true, true);
        assertEquals(Math.round(280 * dp), tile.sidePx());
        assertEquals(Math.round(280 * dp), told.get());
        tile.setGrown(false, true);
        assertEquals(Math.round(200 * dp), tile.sidePx());
        // With motion it grows over its time, not at once.
        BubbleRows.motion(true);
        tile.setGrown(true, true);
        assertNotEquals(Math.round(280 * dp), tile.sidePx());
    }
}
