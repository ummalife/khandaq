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
    /** Section 2: the shapes, width over height, a picture is held between. */
    static final float NARROWEST_SHAPE = 3f / 4f;
    static final float WIDEST_SHAPE = 16f / 9f;

    private MediaBox()
    {
    }

    /**
     * Sections 2 and 3: the box of a picture of that shape, width over height as it shows, upright: {width, height} in
     * dp, rounded half up. A picture smaller than the box takes the box all the same.
     */
    static int[] box(final float shape)
    {
        final float held = Math.max(NARROWEST_SHAPE, Math.min(WIDEST_SHAPE, shape));
        final int height = Math.round(WIDEST_DP / held);
        if (height > HIGHEST_DP)
        {
            // Not reached with the shapes held between 3:4 and 16:9 (300 by 3:4 is 400): as the rule says it.
            return new int[]{Math.round(HIGHEST_DP * held), HIGHEST_DP};
        }
        return new int[]{WIDEST_DP, height};
    }
}
