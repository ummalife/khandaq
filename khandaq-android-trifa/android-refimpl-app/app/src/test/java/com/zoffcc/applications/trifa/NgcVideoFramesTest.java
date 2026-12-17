package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (group video frames, 17.12.2026): the group video's frames are copied by their strides into the tight
 * 640x480 I420 frame the encoder and the picture take (NgcVideoFrames), never read as if the planes were tight.
 */
public class NgcVideoFramesTest
{
    private static final int W = NgcVideoFrames.CAPTURE_WIDTH;
    private static final int H = NgcVideoFrames.CAPTURE_HEIGHT;

    /** A sample that tells its plane, its row and its column apart (the low byte of a mix of the three). */
    private static byte sample(final int plane, final int row, final int column)
    {
        return (byte) ((plane * 97) + (row * 31) + (column * 7));
    }

    /** A plane of `width` x `height` samples, rows `rowStride` apart, samples `pixelStride` apart; padding 0x55. */
    private static ByteBuffer plane(final int plane, final int width, final int height, final int rowStride,
                                    final int pixelStride)
    {
        // As a camera gives it: the last row ends at its last sample.
        final byte[] bytes = new byte[(rowStride * (height - 1)) + ((width - 1) * pixelStride) + 1];
        java.util.Arrays.fill(bytes, (byte) 0x55);
        for (int row = 0; row < height; row++)
        {
            for (int column = 0; column < width; column++)
            {
                bytes[(row * rowStride) + (column * pixelStride)] = sample(plane, row, column);
            }
        }
        return ByteBuffer.wrap(bytes);
    }

    /** The tight I420 frame of the middle 640x480 of a `width` x `height` picture. */
    private static byte[] expected(final int width, final int height)
    {
        final int left = ((width - W) / 2) & ~1;
        final int top = ((height - H) / 2) & ~1;
        final byte[] out = new byte[NgcVideoFrames.frameBytes(W, H)];
        int at = 0;
        for (int row = 0; row < H; row++)
        {
            for (int column = 0; column < W; column++)
            {
                out[at++] = sample(0, top + row, left + column);
            }
        }
        for (int plane = 1; plane <= 2; plane++)
        {
            for (int row = 0; row < H / 2; row++)
            {
                for (int column = 0; column < W / 2; column++)
                {
                    out[at++] = sample(plane, (top / 2) + row, (left / 2) + column);
                }
            }
        }
        return out;
    }

    @Test
    public void the_camera_s_640x480_is_taken_where_it_offers_it_else_the_smallest_that_holds_it()
    {
        assertEquals("640x480, though the largest stands first", 2,
                     NgcVideoFrames.captureSizeIndex(new int[]{4032, 1920, 640, 320}, new int[]{3024, 1080, 480, 240}));
        assertEquals("the smallest that holds 640x480", 1,
                     NgcVideoFrames.captureSizeIndex(new int[]{1920, 800, 1280, 352}, new int[]{1080, 600, 720, 288}));
        assertEquals("none holds it", -1,
                     NgcVideoFrames.captureSizeIndex(new int[]{352, 320}, new int[]{288, 240}));
        assertEquals("a size as wide but not as tall does not hold it", -1,
                     NgcVideoFrames.captureSizeIndex(new int[]{640}, new int[]{360}));
    }

    @Test
    public void planar_planes_with_rows_wider_than_the_picture_are_copied_row_by_row()
    {
        final byte[] out = new byte[NgcVideoFrames.frameBytes(W, H)];
        assertTrue(NgcVideoFrames.packCamera(plane(0, W, H, 704, 1), 704, 1,
                                             plane(1, W / 2, H / 2, 384, 1), 384, 1,
                                             plane(2, W / 2, H / 2, 384, 1), 384, 1, W, H, out));
        assertArrayEquals(expected(W, H), out);
    }

    @Test
    public void interleaved_chroma_is_read_every_second_byte()
    {
        // U and V of a semi-planar camera: each plane's samples two bytes apart, its rows 640 + 64 apart.
        final byte[] out = new byte[NgcVideoFrames.frameBytes(W, H)];
        assertTrue(NgcVideoFrames.packCamera(plane(0, W, H, 704, 1), 704, 1,
                                             plane(1, W / 2, H / 2, 704, 2), 704, 2,
                                             plane(2, W / 2, H / 2, 704, 2), 704, 2, W, H, out));
        assertArrayEquals(expected(W, H), out);
    }

    @Test
    public void a_larger_picture_gives_its_middle()
    {
        final int width = 1280;
        final int height = 720;
        final byte[] out = new byte[NgcVideoFrames.frameBytes(W, H)];
        assertTrue(NgcVideoFrames.packCamera(plane(0, width, height, 1280, 1), 1280, 1,
                                             plane(1, width / 2, height / 2, 1280, 2), 1280, 2,
                                             plane(2, width / 2, height / 2, 1280, 2), 1280, 2, width, height, out));
        assertArrayEquals(expected(width, height), out);
    }

    @Test
    public void a_smaller_picture_or_a_short_plane_is_no_frame()
    {
        final byte[] out = new byte[NgcVideoFrames.frameBytes(W, H)];
        assertFalse(NgcVideoFrames.packCamera(plane(0, 320, 240, 320, 1), 320, 1,
                                              plane(1, 160, 120, 160, 1), 160, 1,
                                              plane(2, 160, 120, 160, 1), 160, 1, 320, 240, out));
        // A row stride narrower than the picture.
        assertFalse(NgcVideoFrames.packCamera(plane(0, W, H, W, 1), 600, 1,
                                              plane(1, W / 2, H / 2, 320, 1), 320, 1,
                                              plane(2, W / 2, H / 2, 320, 1), 320, 1, W, H, out));
        // A V plane one row short.
        assertFalse(NgcVideoFrames.packCamera(plane(0, W, H, W, 1), W, 1,
                                              plane(1, W / 2, H / 2, 320, 1), 320, 1,
                                              plane(2, W / 2, (H / 2) - 1, 320, 1), 320, 1, W, H, out));
        assertFalse("too small a frame to fill", NgcVideoFrames.packCamera(
                plane(0, W, H, W, 1), W, 1, plane(1, W / 2, H / 2, 320, 1), 320, 1,
                plane(2, W / 2, H / 2, 320, 1), 320, 1, W, H, new byte[100]));
    }

    @Test
    public void the_planes_keep_their_place()
    {
        final ByteBuffer y = plane(0, W, H, W, 1);
        final ByteBuffer u = plane(1, W / 2, H / 2, W / 2, 1);
        final ByteBuffer v = plane(2, W / 2, H / 2, W / 2, 1);
        assertTrue(NgcVideoFrames.packCamera(y, W, 1, u, W / 2, 1, v, W / 2, 1, W, H,
                                             new byte[NgcVideoFrames.frameBytes(W, H)]));
        assertEquals(0, y.position());
        assertEquals(0, u.position());
        assertEquals(0, v.position());
    }

    @Test
    public void the_decoder_s_planes_are_copied_by_its_stride()
    {
        final int width = 480;
        final int height = 640;
        final int yStride = 512;
        final byte[] y = new byte[yStride * height];
        final byte[] u = new byte[(yStride / 2) * (height / 2)];
        final byte[] v = new byte[(yStride / 2) * (height / 2)];
        final byte[] want = new byte[NgcVideoFrames.frameBytes(width, height)];
        int at = 0;
        for (int row = 0; row < height; row++)
        {
            for (int column = 0; column < yStride; column++)
            {
                y[(row * yStride) + column] = (column < width) ? sample(0, row, column) : (byte) 0x55;
            }
            for (int column = 0; column < width; column++)
            {
                want[at++] = sample(0, row, column);
            }
        }
        final int uvStride = yStride / 2;
        for (int plane = 1; plane <= 2; plane++)
        {
            final byte[] bytes = (plane == 1) ? u : v;
            for (int row = 0; row < height / 2; row++)
            {
                for (int column = 0; column < uvStride; column++)
                {
                    bytes[(row * uvStride) + column] = (column < width / 2) ? sample(plane, row, column) : (byte) 0x55;
                }
                for (int column = 0; column < width / 2; column++)
                {
                    want[at++] = sample(plane, row, column);
                }
            }
        }
        final byte[] out = new byte[NgcVideoFrames.frameBytes(width, height)];
        assertTrue(NgcVideoFrames.packDecoded(y, u, v, yStride, uvStride, width, height, out));
        assertArrayEquals(want, out);
    }

    @Test
    public void a_decoder_stride_that_does_not_fit_is_a_frame_dropped()
    {
        final int width = 480;
        final int height = 640;
        final byte[] y = new byte[512 * height];
        final byte[] u = new byte[256 * (height / 2)];
        final byte[] v = new byte[256 * (height / 2)];
        final byte[] out = new byte[NgcVideoFrames.frameBytes(width, height)];
        assertFalse("narrower than the picture", NgcVideoFrames.packDecoded(y, u, v, 400, 200, width, height, out));
        assertFalse("past the buffers", NgcVideoFrames.packDecoded(y, u, v, 1024, 512, width, height, out));
        assertFalse("none", NgcVideoFrames.packDecoded(y, u, v, 0, 0, width, height, out));
        assertTrue(NgcVideoFrames.packDecoded(y, u, v, 512, 256, width, height, out));
    }
}
