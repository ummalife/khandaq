package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the rules of the type scale Android needs, the port of
 * tools/appearance/derive.py TypeScale. KqTypeScaleTest checks them against the "type" vectors of
 * tools/appearance/theme_vectors.json and the values against tokens.json "type-scale".
 */
final class KqTypeScale
{
    /** tokens.json type-scale.presets, XS to XL; index 2, M, is the default. */
    static final float[] PRESETS = {0.875f, 0.9375f, 1f, 1.125f, 1.25f};
    static final int DEFAULT_PRESET = 2;
    /** tokens.json type-scale.message and type-scale.interface: the range and the step of the fine slider. */
    static final float MESSAGE_MIN = 0.8f;
    static final float MESSAGE_MAX = 2f;
    static final float MESSAGE_STEP = 0.05f;
    static final float INTERFACE_MIN = 0.85f;
    static final float INTERFACE_MAX = 1.5f;
    static final float INTERFACE_STEP = 0.05f;
    /** tokens.json type-scale.accessibility-layout-from. */
    static final float ACCESSIBILITY_LAYOUT_FROM = 1.3f;
    /** tokens.json type-scale.interface-max-factor: a role of the interface is at most twice its default. */
    static final float INTERFACE_MAX_FACTOR = 2f;
    /**
     * tokens.json type-scale.android-steps: the seven sizes of the old setting (global_font_size kept their index,
     * TRIFAGlobals.MESSAGE_TEXT_SIZE) in sp, and the message size each becomes.
     */
    static final int[] ANDROID_STEPS_SP = {11, 14, 17, 21, 26, 32, 48};
    static final float[] ANDROID_STEPS_FACTOR = {0.8f, 0.875f, 1f, 1.25f, 1.55f, 1.9f, 2f};
    /** The old setting's default index, 17 sp, which is M. */
    static final int ANDROID_STEP_DEFAULT = 2;
    /** tokens.json type-scale.line-spacing: compact, normal and relaxed. */
    static final float LINE_COMPACT = 1.25f;
    static final float LINE_NORMAL = 1.375f;
    static final float LINE_RELAXED = 1.5f;

    /**
     * tokens.json size.row-phone and size.row-phone-compact, and the two lines of a row (body, label) at their Android
     * size and line (font.role android, the redesign v2), in dp.
     */
    static final float ROW_PHONE = 77f;
    static final float ROW_PHONE_COMPACT = 56f;
    static final float[][] ROW_LINES = {{16f, 21.6f}, {15f, 20.4f}};

    enum Kind
    {
        MESSAGE, INTERFACE
    }

    enum Spacing
    {
        COMPACT, NORMAL, RELAXED
    }

    private KqTypeScale()
    {
    }

    /** A preset by its index, 0 (XS) to 4 (XL), kept inside them. */
    static float preset(final int index)
    {
        return PRESETS[Math.max(0, Math.min(index, PRESETS.length - 1))];
    }

    /** The preset a factor is, or -1 when it is a size of the fine slider only. */
    static int presetIndex(final float factor)
    {
        for (int i = 0; i < PRESETS.length; i++)
        {
            if (Math.abs(PRESETS[i] - factor) < 1e-6f)
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * The factor of a number of the fine slider: kept in the range of its kind and taken to the nearest of the presets
     * and the slider's steps; at an equal distance a preset, otherwise the larger (derive.TypeScale.size).
     */
    static float size(final float value, final Kind kind)
    {
        final double low = kind == Kind.MESSAGE ? MESSAGE_MIN : INTERFACE_MIN;
        final double high = kind == Kind.MESSAGE ? MESSAGE_MAX : INTERFACE_MAX;
        final double step = kind == Kind.MESSAGE ? MESSAGE_STEP : INTERFACE_STEP;
        final double kept = Float.isNaN(value) ? 1d : Math.min(Math.max(decimal(value), low), high);
        final int steps = (int) Math.round((high - low) / step);
        double best = low;
        boolean bestPreset = false;
        double bestGap = Double.MAX_VALUE;
        for (int i = 0; i <= steps + PRESETS.length; i++)
        {
            final boolean preset = i > steps;
            final double candidate = preset ? decimal(PRESETS[i - steps - 1]) : Math.round((low + i * step) * 1e4) / 1e4;
            if (preset && (candidate < low || candidate > high))
            {
                continue;
            }
            // To nine places, so that a tie in decimals is a tie in binary too.
            final double gap = Math.round(Math.abs(candidate - kept) * 1e9) / 1e9;
            if (gap < bestGap || (gap == bestGap && preset && !bestPreset)
                || (gap == bestGap && preset == bestPreset && candidate > best))
            {
                best = candidate;
                bestPreset = preset;
                bestGap = gap;
            }
        }
        return (float) best;
    }

    /**
     * A use of the message size in pixels: its role at M times the size times the system's scale, never above the
     * clamp of tokens.json message-max-px, unless the system's scale alone draws the role larger: then never above
     * that (derive.TypeScale.message_px). The clamp is in the unit of {@code basePx} (dp times the density on
     * Android).
     */
    static float messagePx(final float basePx, final float factor, final float systemScale, final float clampPx)
    {
        final float ceiling = Math.max(clampPx, basePx * systemScale);
        return rounded(Math.min(basePx * factor * systemScale, ceiling));
    }

    /** Whether the accessibility layout of a conversation takes over (#102). */
    static boolean accessibilityLayout(final float factor, final float systemScale)
    {
        return factor * systemScale >= ACCESSIBILITY_LAYOUT_FROM - 1e-6f;
    }

    /** A weight (400, 500, 600) with Heavier on: one step heavier, 600 stays; one not in the table stays. */
    static int heavier(final int weight)
    {
        switch (weight)
        {
            case 400:
                return 500;
            case 500:
            case 600:
                return 600;
            default:
                return weight;
        }
    }

    /**
     * The message size of what global_font_size kept: the index of one of the seven old sizes, as a string. Nothing,
     * a word that is not a number or an index out of the table reads as the old default, M, as MainActivity read it.
     */
    static float fromAndroidStep(@Nullable final String stored)
    {
        int index = ANDROID_STEP_DEFAULT;
        if (stored != null)
        {
            try
            {
                final int read = Integer.parseInt(stored.trim());
                if (read >= 0 && read < ANDROID_STEPS_FACTOR.length)
                {
                    index = read;
                }
            }
            catch (NumberFormatException e)
            {
                index = ANDROID_STEP_DEFAULT;
            }
        }
        return ANDROID_STEPS_FACTOR[index];
    }

    /**
     * The old size nearest to a message size (the larger at an equal distance): the views of the older layouts still
     * size themselves by the index of the old table (MainActivity.PREF__global_font_size), which now follows the
     * profile's message size.
     */
    static int androidStep(final float factor)
    {
        int best = ANDROID_STEP_DEFAULT;
        double bestGap = Double.MAX_VALUE;
        for (int i = 0; i < ANDROID_STEPS_FACTOR.length; i++)
        {
            final double gap = Math.round(Math.abs(decimal(ANDROID_STEPS_FACTOR[i]) - decimal(factor)) * 1e9) / 1e9;
            if (gap <= bestGap)
            {
                best = i;
                bestGap = gap;
            }
        }
        return best;
    }

    /**
     * The line spacing as a multiple of the line of Normal: the line of any role grows in proportion to the chosen
     * ratio over Normal (design/DESIGN.md, "Lines").
     */
    static float lineMultiple(final Spacing spacing)
    {
        return (spacing == Spacing.COMPACT ? LINE_COMPACT : spacing == Spacing.RELAXED ? LINE_RELAXED : LINE_NORMAL)
               / LINE_NORMAL;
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

    /** A float as the decimal it was written as (1.55f is 1.55, not 1.5499999523). */
    static double decimal(final float value)
    {
        return Math.round(value * 1e6d) / 1e6d;
    }
}
