package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): a frame of the call's camera made smaller for the ladder.
 * Each plane of a 4:2:0 frame (YV12 or I420 with its two colour planes one after the other, NV21 with V and U woven)
 * is made smaller on its own: every pixel the mean of the two by two pixels of the source around its centre.
 */
public class YuvScaleTest
{
    /** A frame of three planes, each one value. */
    private static byte[] planar(final int width, final int height, final int y, final int first, final int second)
    {
        final int luma = width * height;
        final int plane = (width / 2) * (height / 2);
        final byte[] frame = new byte[luma + 2 * plane];
        Arrays.fill(frame, 0, luma, (byte) y);
        Arrays.fill(frame, luma, luma + plane, (byte) first);
        Arrays.fill(frame, luma + plane, luma + 2 * plane, (byte) second);
        return frame;
    }

    private static void assertRun(final byte[] frame, final int from, final int to, final int value)
    {
        for (int i = from; i < to; i++)
        {
            assertEquals("byte " + i, value, frame[i] & 0xff);
        }
    }

    @Test
    public void each_plane_keeps_its_own_value()
    {
        final byte[] out = new YuvScale().scale(planar(1920, 1080, 100, 50, 200), 1920, 1080, null, 1280, 720, false);
        assertEquals(1280 * 720 * 3 / 2, out.length);
        assertRun(out, 0, 1280 * 720, 100);
        assertRun(out, 1280 * 720, 1280 * 720 + 640 * 360, 50);
        assertRun(out, 1280 * 720 + 640 * 360, out.length, 200);
    }

    @Test
    public void every_pixel_is_the_mean_of_the_two_by_two_around_its_centre()
    {
        // Six by four to four by two: the columns start at 0, 1, 3, 4 and the rows at 0 and 2.
        final int width = 6;
        final int height = 4;
        final byte[] frame = planar(width, height, 0, 128, 128);
        for (int y = 0; y < height; y++)
        {
            for (int x = 0; x < width; x++)
            {
                frame[y * width + x] = (byte) (10 * x + 40 * y);
            }
        }
        final byte[] out = new YuvScale().scale(frame, width, height, null, 4, 2, false);
        final int[] wanted = {25, 35, 55, 65, 105, 115, 135, 145};
        for (int i = 0; i < wanted.length; i++)
        {
            assertEquals("pixel " + i, wanted[i], out[i] & 0xff);
        }
        // Rounded to the nearest: 0, 1, 1 and 1 make 1.
        final byte[] odd = planar(4, 4, 0, 0, 0);
        odd[1] = 1;
        odd[4] = 1;
        odd[5] = 1;
        assertEquals(1, new YuvScale().scale(odd, 4, 4, null, 2, 2, false)[0]);
    }

    @Test
    public void the_planes_do_not_mix_at_their_edges()
    {
        final byte[] out = new YuvScale().scale(planar(1280, 720, 1, 2, 3), 1280, 720, null, 848, 480, false);
        final int luma = 848 * 480;
        final int plane = 424 * 240;
        assertEquals(luma + 2 * plane, out.length);
        assertEquals(1, out[luma - 1]);
        assertEquals(2, out[luma]);
        assertEquals(2, out[luma + plane - 1]);
        assertEquals(3, out[luma + plane]);
        assertEquals(3, out[luma + 2 * plane - 1]);
    }

    @Test
    public void nv21_keeps_v_and_u_apart()
    {
        final int width = 1920;
        final int height = 1080;
        final byte[] frame = new byte[width * height * 3 / 2];
        Arrays.fill(frame, 0, width * height, (byte) 10);
        for (int i = width * height; i < frame.length; i += 2)
        {
            frame[i] = (byte) 20;
            frame[i + 1] = (byte) 230;
        }
        final byte[] out = new YuvScale().scale(frame, width, height, null, 848, 480, true);
        assertRun(out, 0, 848 * 480, 10);
        for (int i = 848 * 480; i < out.length; i += 2)
        {
            assertEquals("V at " + i, 20, out[i] & 0xff);
            assertEquals("U at " + (i + 1), 230, out[i + 1] & 0xff);
        }
    }

    @Test
    public void a_frame_standing_upright_is_made_smaller_too()
    {
        final byte[] out = new YuvScale().scale(planar(1080, 1920, 7, 8, 9), 1080, 1920, null, 480, 848, false);
        assertEquals(480 * 848 * 3 / 2, out.length);
        assertRun(out, 0, 480 * 848, 7);
        assertRun(out, 480 * 848, 480 * 848 + 240 * 424, 8);
        assertRun(out, 480 * 848 + 240 * 424, out.length, 9);
    }

    @Test
    public void an_array_large_enough_is_written_into_again()
    {
        final YuvScale scale = new YuvScale();
        final byte[] kept = new byte[1280 * 720 * 3 / 2 + 16];
        assertSame(kept, scale.scale(planar(1920, 1080, 1, 2, 3), 1920, 1080, kept, 1280, 720, false));
        // The same scale for another size: the next frame of the ladder.
        final byte[] small = scale.scale(planar(1920, 1080, 4, 5, 6), 1920, 1080, kept, 848, 480, false);
        assertSame(kept, small);
        assertRun(small, 0, 848 * 480, 4);
        final byte[] tooShort = new byte[10];
        final byte[] made = scale.scale(planar(1920, 1080, 1, 2, 3), 1920, 1080, tooShort, 1280, 720, false);
        assertNotSame(tooShort, made);
        assertEquals(1280 * 720 * 3 / 2, made.length);
    }
}
