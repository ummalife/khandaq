package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): a frame of the call's camera made smaller for the ladder
 * (CallVideoLadder). Each plane of a 4:2:0 frame is made smaller on its own, YV12 or I420 (the two colour planes one
 * after the other) or NV21 (V and U woven): every pixel the mean of the two by two pixels of the source around its
 * centre, which is close to the mean of all it covers at the steps of the ladder (2/3 and 4/9). The columns and the
 * rows each pixel reads are worked out once for each pair of sizes. Not for more than one thread at a time.
 */
final class YuvScale
{
    private int fromWidth;
    private int fromHeight;
    private int toWidth;
    private int toHeight;
    private int[] lumaColumns;
    private int[] lumaRows;
    private int[] chromaColumns;
    private int[] chromaRows;

    /**
     * {@code src}, {@code srcWidth} by {@code srcHeight} (even sides, 4 or more), written at {@code dstWidth} by
     * {@code dstHeight} (even, no larger) into {@code dst} when it is long enough, else into a new array; returns the
     * array written. {@code woven}: NV21.
     */
    byte[] scale(final byte[] src, final int srcWidth, final int srcHeight, @Nullable final byte[] dst,
                 final int dstWidth, final int dstHeight, final boolean woven)
    {
        tables(srcWidth, srcHeight, dstWidth, dstHeight);
        final int need = dstWidth * dstHeight * 3 / 2;
        final byte[] out = ((dst != null) && (dst.length >= need)) ? dst : new byte[need];
        plane(src, 0, srcWidth, out, 0, dstWidth, lumaColumns, lumaRows, 1, dstWidth, dstHeight);
        final int srcLuma = srcWidth * srcHeight;
        final int dstLuma = dstWidth * dstHeight;
        final int width = dstWidth / 2;
        final int height = dstHeight / 2;
        if (woven)
        {
            plane(src, srcLuma, srcWidth, out, dstLuma, dstWidth, chromaColumns, chromaRows, 2, width, height);
            plane(src, srcLuma + 1, srcWidth, out, dstLuma + 1, dstWidth, chromaColumns, chromaRows, 2, width, height);
        }
        else
        {
            final int srcPlane = (srcWidth / 2) * (srcHeight / 2);
            final int dstPlane = width * height;
            plane(src, srcLuma, srcWidth / 2, out, dstLuma, width, chromaColumns, chromaRows, 1, width, height);
            plane(src, srcLuma + srcPlane, srcWidth / 2, out, dstLuma + dstPlane, width, chromaColumns, chromaRows, 1,
                  width, height);
        }
        return out;
    }

    private void tables(final int srcWidth, final int srcHeight, final int dstWidth, final int dstHeight)
    {
        if ((lumaColumns != null) && (srcWidth == fromWidth) && (srcHeight == fromHeight) && (dstWidth == toWidth)
            && (dstHeight == toHeight))
        {
            return;
        }
        lumaColumns = starts(srcWidth, dstWidth);
        lumaRows = starts(srcHeight, dstHeight);
        chromaColumns = starts(srcWidth / 2, dstWidth / 2);
        chromaRows = starts(srcHeight / 2, dstHeight / 2);
        fromWidth = srcWidth;
        fromHeight = srcHeight;
        toWidth = dstWidth;
        toHeight = dstHeight;
    }

    /**
     * For each of {@code to} pixels, the first of the two source pixels around its centre, of {@code from}:
     * floor((i + 1/2) * from / to - 1/2), within the line.
     */
    static int[] starts(final int from, final int to)
    {
        if ((from < 2) || (to < 1) || (to > from))
        {
            throw new IllegalArgumentException("from " + from + " to " + to);
        }
        final int[] at = new int[to];
        for (int i = 0; i < to; i++)
        {
            final long twice = (2L * i + 1L) * from - to;
            at[i] = (int) Math.max(0L, Math.min(from - 2L, Math.floorDiv(twice, 2L * to)));
        }
        return at;
    }

    /**
     * One plane: {@code step} 1 for a plane of its own, 2 for a colour of NV21, whose rows hold V and U side by side
     * ({@code srcRowBytes} and {@code dstRowBytes} count bytes, the tables pixels).
     */
    private static void plane(final byte[] src, final int srcOffset, final int srcRowBytes, final byte[] dst,
                              final int dstOffset, final int dstRowBytes, final int[] columns, final int[] rows,
                              final int step, final int width, final int height)
    {
        for (int y = 0; y < height; y++)
        {
            final int top = srcOffset + rows[y] * srcRowBytes;
            final int bottom = top + srcRowBytes;
            int at = dstOffset + y * dstRowBytes;
            for (int x = 0; x < width; x++)
            {
                final int left = columns[x] * step;
                final int right = left + step;
                dst[at] = (byte) (((src[top + left] & 0xff) + (src[top + right] & 0xff) + (src[bottom + left] & 0xff)
                                   + (src[bottom + right] & 0xff) + 2) >> 2);
                at += step;
            }
        }
    }
}
