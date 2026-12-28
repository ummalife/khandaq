package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the ladder of a call's video, the same numbers on every
 * client. The rate toxav reports picks the short side of the frames sent, 1080, 720 or 480 lines, never above the
 * camera's: below 1500 kbit/s 720, below 600 480. Down is at once and may take two rungs. Up is one rung at a time,
 * only after the rate has stayed at the next rung's threshold and a fifth more for ten seconds; every step, either
 * way, starts those ten seconds again, so a rate that wavers about a threshold does not change the size each time
 * (each change is a new size at the receiver). A mean of more than 40 ms over the last 30 encodes takes one rung down
 * for the rest of the call. Frames of one call come one after another; reset starts the next call afresh.
 */
final class CallVideoLadder
{
    /** At this rate and above, 1080 lines; below it 720. */
    static final int KBPS_FOR_1080 = 1500;
    /** At this rate and above, 720 lines; below it 480. */
    static final int KBPS_FOR_720 = 600;
    /** A step up waits for the next rung's threshold and this share more. */
    static final int UP_MARGIN_PERCENT = 20;
    /** And for that rate held this long, counted from the last step. */
    static final long UP_HOLD_MS = 10_000L;
    /** A mean encode over this, over ENCODES_MEASURED encodes, is slow. */
    static final int SLOW_ENCODE_MS = 40;
    static final int ENCODES_MEASURED = 30;

    private static final int[] RUNGS = {1080, 720, 480};

    /** The rung of the frames sent; 0 before the first frame of a call. */
    private int current;
    /** The highest rung the encode time allows. */
    private int encodeCap = Integer.MAX_VALUE;
    /** Since when the rate has been at the next rung's threshold and its margin; -1 while it is not. */
    private long aboveSince = -1L;
    private final long[] encodes = new long[ENCODES_MEASURED];
    private int encodeCount;
    private int encodeNext;
    private long encodeSum;

    /** The rung the rate alone asks for. */
    static int rungFor(final long kbps)
    {
        if (kbps < KBPS_FOR_720)
        {
            return 480;
        }
        return kbps < KBPS_FOR_1080 ? 720 : 1080;
    }

    /** The rate a step up to {@code rung} waits for: its threshold and a fifth more. */
    static long upKbps(final int rung)
    {
        final long threshold = rung >= 1080 ? KBPS_FOR_1080 : KBPS_FOR_720;
        return threshold * (100L + UP_MARGIN_PERCENT) / 100L;
    }

    /**
     * The size of a frame of {@code width} by {@code height} with {@code shortSide} lines, its proportions kept and
     * its long side on a multiple of 16; its own size when it has no more lines than that.
     */
    static int[] size(final int width, final int height, final int shortSide)
    {
        final int side = Math.min(width, height);
        if ((shortSide <= 0) || (shortSide >= side))
        {
            return new int[]{width, height};
        }
        final int longSide = Math.max(width, height);
        final int scaled = Math.max(16, Math.round((float) longSide * shortSide / side / 16f) * 16);
        return width >= height ? new int[]{scaled, shortSide} : new int[]{shortSide, scaled};
    }

    private static boolean rung(final int side)
    {
        for (final int rung : RUNGS)
        {
            if (rung == side)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * The top rung of a camera whose frames have {@code side} lines: the highest rung not above it; a camera of fewer
     * lines than the lowest rung is its own top.
     */
    private static int top(final int side)
    {
        for (final int rung : RUNGS)
        {
            if (side >= rung)
            {
                return rung;
            }
        }
        return side;
    }

    /** The rung above {@code rung}, 0 for none. */
    private static int above(final int rung)
    {
        for (int i = RUNGS.length - 1; i > 0; i--)
        {
            if (RUNGS[i] == rung)
            {
                return RUNGS[i - 1];
            }
        }
        return 0;
    }

    /** The rung below {@code rung}, 0 for none. */
    private static int below(final int rung)
    {
        for (int i = 0; i < RUNGS.length - 1; i++)
        {
            if (RUNGS[i] == rung)
            {
                return RUNGS[i + 1];
            }
        }
        return 0;
    }

    /**
     * The lines of the frame about to be sent: {@code frameShortSide} of the camera, {@code kbps} the rate toxav
     * reported last, {@code nowMs} a clock that only goes on.
     */
    synchronized int shortSide(final int frameShortSide, final long kbps, final long nowMs)
    {
        final int top = Math.min(top(frameShortSide), encodeCap);
        final int wanted = Math.min(top, rungFor(kbps));
        if ((current == 0) || (wanted < current) || (!rung(current) && (current < top)))
        {
            // The first frame of a call, down, or a camera of fewer lines than the ladder giving way to a larger one:
            // at once.
            step(wanted);
            return current;
        }
        final int next = above(current);
        if ((next == 0) || (next > top) || (kbps < upKbps(next)))
        {
            aboveSince = -1L;
            return current;
        }
        if (aboveSince < 0L)
        {
            aboveSince = nowMs;
        }
        else if (nowMs - aboveSince >= UP_HOLD_MS)
        {
            step(next);
        }
        return current;
    }

    /** How long the encode of the frame just sent took. */
    synchronized void encoded(final long ms)
    {
        if (current == 0)
        {
            return;
        }
        encodeSum += ms - encodes[encodeNext];
        encodes[encodeNext] = ms;
        encodeNext = (encodeNext + 1) % ENCODES_MEASURED;
        if (encodeCount < ENCODES_MEASURED)
        {
            encodeCount++;
        }
        if ((encodeCount == ENCODES_MEASURED) && (encodeSum > (long) SLOW_ENCODE_MS * ENCODES_MEASURED))
        {
            final int lower = below(current);
            if (lower != 0)
            {
                encodeCap = lower;
                step(lower);
            }
            else
            {
                forgetEncodes();
            }
        }
    }

    /** A new call. */
    synchronized void reset()
    {
        current = 0;
        encodeCap = Integer.MAX_VALUE;
        aboveSince = -1L;
        forgetEncodes();
    }

    private void step(final int rung)
    {
        if (rung != current)
        {
            current = rung;
            forgetEncodes();
        }
        aboveSince = -1L;
    }

    private void forgetEncodes()
    {
        java.util.Arrays.fill(encodes, 0L);
        encodeCount = 0;
        encodeNext = 0;
        encodeSum = 0L;
    }
}
