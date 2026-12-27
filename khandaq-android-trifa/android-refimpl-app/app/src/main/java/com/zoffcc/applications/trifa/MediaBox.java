package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md): the box of a photo or a video alone in its bubble, the same on
 * every client: 300 wide in the shape of the picture held between 3:4 and 16:9 (the picture fills it, CENTER_CROP, so
 * one beyond those shapes shows its middle; the viewer shows all of it), a caption under it as wide as the box between
 * the bubble's paddings (AirFileEntry.captionMargins); a narrower bubble takes it down in proportion
 * (AirEntryMetaLayout). In dp; tools/media-box holds the vectors, which MediaBoxTest runs. No Android here, so that the
 * JVM tests take it as it is.
 */
final class MediaBox
{
    /** Section 2: the box at most this wide and this high. */
    static final int WIDEST_DP = 300;
    static final int HIGHEST_DP = 400;
    /** Section 2: the shapes, width by height, a picture is held between. */
    static final int[] NARROWEST_SHAPE = {3, 4};
    static final int[] WIDEST_SHAPE = {16, 9};

    private MediaBox()
    {
    }

    /**
     * Sections 2 and 3: the box of a picture {@code width} by {@code height} as it shows, upright (its size, or any
     * multiple of it; both over 0): {width, height} in dp, rounded half up from those numbers, so that a box on a half
     * takes it up. KHANDAQ (27.12.2026): it rounded the shape as a float, which missed the half of some shapes (1200 by
     * 894 stood 223 high, not 224). A picture smaller than the box takes the box all the same.
     */
    static int[] box(final int width, final int height)
    {
        long wide = width;
        long high = height;
        // Held between the two shapes, compared in whole numbers.
        if (wide * NARROWEST_SHAPE[1] < high * NARROWEST_SHAPE[0])
        {
            wide = NARROWEST_SHAPE[0];
            high = NARROWEST_SHAPE[1];
        }
        else if (wide * WIDEST_SHAPE[1] > high * WIDEST_SHAPE[0])
        {
            wide = WIDEST_SHAPE[0];
            high = WIDEST_SHAPE[1];
        }
        final int boxHeight = halfUp(WIDEST_DP * high, wide);
        if (boxHeight > HIGHEST_DP)
        {
            // Not reached with the shapes held between 3:4 and 16:9 (300 by 3:4 is 400): as the rule says it.
            return new int[]{halfUp(HIGHEST_DP * wide, high), HIGHEST_DP};
        }
        return new int[]{WIDEST_DP, boxHeight};
    }

    /** {@code a} over {@code b} rounded half up, in whole numbers: a not negative, b over 0. */
    static int halfUp(final long a, final long b)
    {
        return (int) ((2 * a + b) / (2 * b));
    }
}
