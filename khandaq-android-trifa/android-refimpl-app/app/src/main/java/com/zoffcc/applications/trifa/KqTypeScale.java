package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the rules of the type scale Android needs, the port of
 * tools/appearance/derive.py TypeScale. KqTypeScaleTest checks them against the "type" vectors of
 * tools/appearance/theme_vectors.json and the values against tokens.json "type-scale".
 */
final class KqTypeScale
{
    /** tokens.json type-scale.interface-max-factor: a role of the interface is at most twice its default. */
    static final float INTERFACE_MAX_FACTOR = 2f;
    /** tokens.json type-scale.line-spacing: compact, normal and relaxed. */
    static final float LINE_COMPACT = 1.25f;
    static final float LINE_NORMAL = 1.375f;
    static final float LINE_RELAXED = 1.5f;

    /** tokens.json size.row-phone and size.row-phone-compact, and the two lines of a row (body, label), in dp. */
    static final float ROW_PHONE = 68f;
    static final float ROW_PHONE_COMPACT = 56f;
    static final float[][] ROW_LINES = {{16f, 22f}, {14f, 18f}};

    enum Spacing
    {
        COMPACT, NORMAL, RELAXED
    }

    private KqTypeScale()
    {
    }

    /**
     * A role of the interface: its default times the size times the system scale, at most twice its default, unless
     * the system's scale alone draws it larger: then never above that (Android's fontScale stops at 2, so twice).
     */
    static float rolePx(final float defaultPx, final float factor, final float systemScale)
    {
        final float ceiling = Math.max(defaultPx * INTERFACE_MAX_FACTOR, defaultPx * systemScale);
        return rounded(Math.min(defaultPx * factor * systemScale, ceiling));
    }

    /** The line of a role drawn at px: grown with its size and with the spacing in proportion to Normal. */
    static float linePx(final float defaultLine, final float defaultPx, final float px, final Spacing spacing)
    {
        final float ratio = spacing == Spacing.COMPACT ? LINE_COMPACT : spacing == Spacing.RELAXED ? LINE_RELAXED
                                                                                                   : LINE_NORMAL;
        return rounded(defaultLine * (px / defaultPx) * (ratio / LINE_NORMAL));
    }

    /**
     * A row of the chat list (tokens.json type-scale.rows): its height grows by what its lines, each {default px,
     * default line}, grew over their default lines; never below its height, so it never clips them.
     */
    static float rowPx(final float height, final float[][] lines, final float factor, final float systemScale,
                       final Spacing spacing)
    {
        float grown = 0f;
        float base = 0f;
        for (final float[] line : lines)
        {
            grown += linePx(line[1], line[0], rolePx(line[0], factor, systemScale), spacing);
            base += line[1];
        }
        return rounded(Math.max(height, height + grown - base));
    }

    private static float rounded(final float value)
    {
        return Math.round(value * 10000f) / 10000f;
    }
}
