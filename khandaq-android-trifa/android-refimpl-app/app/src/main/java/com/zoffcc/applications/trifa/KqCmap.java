package com.zoffcc.applications.trifa;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.BitSet;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Appearance", the font cascade): the code points a TrueType font maps to a
 * glyph, read from its cmap table (format 4 or 12 of the Unicode or Windows platform, the larger one first), as
 * tools/appearance/script_runs_check.py reads it. Android 8 and 9 put a face on runs of text by it (KqType); the
 * tests check the vectors with it.
 */
final class KqCmap
{
    private static final int TAG_CMAP = ('c' << 24) | ('m' << 16) | ('a' << 8) | 'p';
    private static final int MAX_FONT_BYTES = 8 * 1024 * 1024;

    /** Inclusive ranges, sorted and apart: starts[i]..ends[i]. */
    private final int[] starts;
    private final int[] ends;

    private KqCmap(final int[] starts, final int[] ends)
    {
        this.starts = starts;
        this.ends = ends;
    }

    boolean has(final int codePoint)
    {
        int at = Arrays.binarySearch(starts, codePoint);
        if (at >= 0)
        {
            return true;
        }
        at = -at - 2;
        return at >= 0 && codePoint <= ends[at];
    }

    static KqCmap read(final InputStream in) throws IOException
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(256 * 1024);
        final byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0)
        {
            out.write(buffer, 0, n);
            if (out.size() > MAX_FONT_BYTES)
            {
                throw new IOException("font file over " + MAX_FONT_BYTES + " bytes");
            }
        }
        return of(out.toByteArray());
    }

    static KqCmap of(final byte[] data) throws IOException
    {
        try
        {
            return parse(ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN));
        }
        catch (IndexOutOfBoundsException e)
        {
            throw new IOException("truncated cmap", e);
        }
    }

    private static KqCmap parse(final ByteBuffer b) throws IOException
    {
        int cmap = -1;
        final int tables = u16(b, 4);
        for (int i = 0; i < tables; i++)
        {
            if (b.getInt(12 + 16 * i) == TAG_CMAP)
            {
                cmap = b.getInt(12 + 16 * i + 8);
            }
        }
        if (cmap < 0)
        {
            throw new IOException("no cmap table");
        }
        int best = -1;
        int bestRank = 0;
        final int subtables = u16(b, cmap + 2);
        for (int i = 0; i < subtables; i++)
        {
            final int platform = u16(b, cmap + 4 + 8 * i);
            final int at = cmap + b.getInt(cmap + 8 + 8 * i);
            final int format = u16(b, at);
            final int rank = format == 12 ? 2 : format == 4 ? 1 : 0;
            if ((platform == 0 || platform == 3) && rank > bestRank)
            {
                best = at;
                bestRank = rank;
            }
        }
        if (best < 0)
        {
            throw new IOException("no Unicode cmap of format 4 or 12");
        }
        return bestRank == 2 ? format12(b, best) : format4(b, best);
    }

    private static KqCmap format4(final ByteBuffer b, final int at)
    {
        final int segments = u16(b, at + 6) / 2;
        final int endsAt = at + 14;
        final int startsAt = endsAt + 2 * segments + 2;
        final int deltasAt = startsAt + 2 * segments;
        final int rangesAt = deltasAt + 2 * segments;
        final BitSet points = new BitSet(0x10000);
        for (int s = 0; s < segments; s++)
        {
            final int start = u16(b, startsAt + 2 * s);
            final int end = u16(b, endsAt + 2 * s);
            final int delta = b.getShort(deltasAt + 2 * s);
            final int rangeOffset = u16(b, rangesAt + 2 * s);
            for (int c = start; c <= end; c++)
            {
                if (c == 0xFFFF)
                {
                    continue;
                }
                int glyph;
                if (rangeOffset == 0)
                {
                    glyph = (c + delta) & 0xFFFF;
                }
                else
                {
                    glyph = u16(b, rangesAt + 2 * s + rangeOffset + 2 * (c - start));
                    glyph = glyph != 0 ? (glyph + delta) & 0xFFFF : 0;
                }
                if (glyph != 0)
                {
                    points.set(c);
                }
            }
        }
        final int count = countRuns(points);
        final int[] starts = new int[count];
        final int[] ends = new int[count];
        int run = 0;
        for (int c = points.nextSetBit(0); c >= 0; run++)
        {
            final int stop = points.nextClearBit(c);
            starts[run] = c;
            ends[run] = stop - 1;
            c = points.nextSetBit(stop);
        }
        return new KqCmap(starts, ends);
    }

    private static int countRuns(final BitSet points)
    {
        int count = 0;
        for (int c = points.nextSetBit(0); c >= 0; c = points.nextSetBit(points.nextClearBit(c)))
        {
            count++;
        }
        return count;
    }

    private static KqCmap format12(final ByteBuffer b, final int at)
    {
        final int groups = b.getInt(at + 12);
        int[] starts = new int[groups];
        int[] ends = new int[groups];
        int count = 0;
        for (int g = 0; g < groups; g++)
        {
            int start = b.getInt(at + 16 + 12 * g);
            final int end = b.getInt(at + 20 + 12 * g);
            if (b.getInt(at + 24 + 12 * g) == 0)
            {
                // Glyph 0 is .notdef: the first code point of the group has no glyph.
                start++;
            }
            if (start > end)
            {
                continue;
            }
            if (count > 0 && start <= ends[count - 1] + 1)
            {
                ends[count - 1] = Math.max(ends[count - 1], end);
                continue;
            }
            starts[count] = start;
            ends[count] = end;
            count++;
        }
        return new KqCmap(Arrays.copyOf(starts, count), Arrays.copyOf(ends, count));
    }

    private static int u16(final ByteBuffer b, final int at)
    {
        return b.getShort(at) & 0xFFFF;
    }
}
