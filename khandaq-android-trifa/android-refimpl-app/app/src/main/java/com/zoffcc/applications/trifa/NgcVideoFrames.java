package com.zoffcc.applications.trifa;

import java.nio.ByteBuffer;

/**
 * KHANDAQ (group video frames, 17.12.2026): the byte work of a group's live video, apart from the camera and the
 * screen, so a test can check it. A frame of the group's video is 640x480 from the camera and 480x640 once turned,
 * I420 and tight: its Y plane, then its U plane, then its V plane, each row as wide as the picture.
 * <p>
 * The camera's planes (YUV_420_888) have rows wider than the picture (row stride) and, on many devices, U and V
 * interleaved (pixel stride 2); the decoder's planes have the decoder's row stride. Both are copied here row by
 * row into the tight frame the encoder and the picture take, never read as if they were tight.
 */
final class NgcVideoFrames
{
    /** The frame the camera gives the group's video, before it is turned upright. */
    static final int CAPTURE_WIDTH = 640;
    static final int CAPTURE_HEIGHT = 480;

    private NgcVideoFrames()
    {
    }

    /** The bytes of a tight I420 frame of `width` x `height` (both even). */
    static int frameBytes(final int width, final int height)
    {
        return (width * height) + (2 * (width / 2) * (height / 2));
    }

    /**
     * Which of the camera's sizes to capture: 640x480 where the camera offers it; else the smallest that holds
     * 640x480 (its middle is taken); -1 where none does.
     */
    static int captureSizeIndex(final int[] widths, final int[] heights)
    {
        int best = -1;
        long bestArea = Long.MAX_VALUE;
        for (int i = 0; i < Math.min(widths.length, heights.length); i++)
        {
            if ((widths[i] == CAPTURE_WIDTH) && (heights[i] == CAPTURE_HEIGHT))
            {
                return i;
            }
            final long area = (long) widths[i] * (long) heights[i];
            if ((widths[i] >= CAPTURE_WIDTH) && (heights[i] >= CAPTURE_HEIGHT) && (area < bestArea))
            {
                best = i;
                bestArea = area;
            }
        }
        return best;
    }

    /**
     * The middle 640x480 of a camera image of `width` x `height` (YUV_420_888: three planes, each with its row
     * stride and pixel stride) into `out` as a tight I420 frame. False, and `out` not to be used, when the image
     * is smaller than 640x480, a stride is impossible, or a plane is shorter than its strides say.
     */
    static boolean packCamera(final ByteBuffer y, final int yRowStride, final int yPixelStride,
                              final ByteBuffer u, final int uRowStride, final int uPixelStride,
                              final ByteBuffer v, final int vRowStride, final int vPixelStride,
                              final int width, final int height, final byte[] out)
    {
        if ((width < CAPTURE_WIDTH) || (height < CAPTURE_HEIGHT)
            || (out == null) || (out.length < frameBytes(CAPTURE_WIDTH, CAPTURE_HEIGHT)))
        {
            return false;
        }
        // Even, so the chroma of the crop starts on its own sample.
        final int left = ((width - CAPTURE_WIDTH) / 2) & ~1;
        final int top = ((height - CAPTURE_HEIGHT) / 2) & ~1;
        final int lumaBytes = CAPTURE_WIDTH * CAPTURE_HEIGHT;
        final int chromaBytes = (CAPTURE_WIDTH / 2) * (CAPTURE_HEIGHT / 2);
        return copyPlane(y, yRowStride, yPixelStride, left, top, CAPTURE_WIDTH, CAPTURE_HEIGHT, out, 0)
               && copyPlane(u, uRowStride, uPixelStride, left / 2, top / 2, CAPTURE_WIDTH / 2, CAPTURE_HEIGHT / 2,
                            out, lumaBytes)
               && copyPlane(v, vRowStride, vPixelStride, left / 2, top / 2, CAPTURE_WIDTH / 2, CAPTURE_HEIGHT / 2,
                            out, lumaBytes + chromaBytes);
    }

    /**
     * The decoder's planes of a `width` x `height` picture, their rows `yStride` and `uvStride` apart, into `out`
     * as a tight I420 frame. False when the strides do not fit the picture or the buffers (the stride comes from a
     * frame of the network).
     */
    static boolean packDecoded(final byte[] y, final byte[] u, final byte[] v, final int yStride, final int uvStride,
                               final int width, final int height, final byte[] out)
    {
        if ((y == null) || (u == null) || (v == null) || (out == null) || (width < 2) || (height < 2)
            || (out.length < frameBytes(width, height)))
        {
            return false;
        }
        final int lumaBytes = width * height;
        final int chromaBytes = (width / 2) * (height / 2);
        return copyPlane(ByteBuffer.wrap(y), yStride, 1, 0, 0, width, height, out, 0)
               && copyPlane(ByteBuffer.wrap(u), uvStride, 1, 0, 0, width / 2, height / 2, out, lumaBytes)
               && copyPlane(ByteBuffer.wrap(v), uvStride, 1, 0, 0, width / 2, height / 2, out,
                            lumaBytes + chromaBytes);
    }

    /**
     * `width` x `height` samples of a plane from (`left`, `top`), its rows `rowStride` apart and its samples
     * `pixelStride` apart, into `out` from `offset`, tight. The plane's position is left as it was.
     */
    private static boolean copyPlane(final ByteBuffer plane, final int rowStride, final int pixelStride,
                                     final int left, final int top, final int width, final int height,
                                     final byte[] out, final int offset)
    {
        if ((plane == null) || (pixelStride < 1) || (rowStride < 1)
            || ((long) (left + width - 1) * pixelStride + 1 > rowStride))
        {
            return false;
        }
        final int base = plane.position();
        // The last sample read: its row's start, then its place in the row.
        final long last = base + (long) (top + height - 1) * rowStride + (long) (left + width - 1) * pixelStride;
        if (last >= plane.limit())
        {
            return false;
        }
        final ByteBuffer rows = plane.duplicate();
        int at = offset;
        for (int row = 0; row < height; row++)
        {
            final int start = base + ((top + row) * rowStride) + (left * pixelStride);
            if (pixelStride == 1)
            {
                rows.position(start);
                rows.get(out, at, width);
                at += width;
            }
            else
            {
                for (int column = 0; column < width; column++)
                {
                    out[at++] = rows.get(start + (column * pixelStride));
                }
            }
        }
        return true;
    }
}
