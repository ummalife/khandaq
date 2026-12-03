package com.zoffcc.applications.trifa;

import androidx.annotation.ColorInt;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Appearance", contrast): the contrast of two colours and the automatic ink of a
 * fill, as the reference tools/appearance/derive.py has them (luminance, contrast, composite, worst_contrast,
 * auto_ink) and tools/appearance/theme_vectors.json checks them in every client. Arithmetic on ARGB ints only, so the
 * JVM tests run what the device runs. Nothing on screen uses it yet: the colours a person chooses (APP-02) and the
 * initials of a placeholder picture will, once iOS and the desktop take the same rule.
 */
final class KqContrast
{
    private static final int OPAQUE = 0xff << 24;
    private static final int BLACK = OPAQUE;
    private static final int WHITE = OPAQUE | 0xffffff;

    private KqContrast()
    {
    }

    /** WCAG 2.x relative luminance of the colour's red, green and blue; its alpha is not looked at. */
    static double luminance(@ColorInt final int color)
    {
        return 0.2126 * channel((color >> 16) & 0xff) + 0.7152 * channel((color >> 8) & 0xff)
               + 0.0722 * channel(color & 0xff);
    }

    private static double channel(final int value)
    {
        final double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** The WCAG ratio of two colours as their red, green and blue stand, from 1 to 21. */
    static double contrast(@ColorInt final int fg, @ColorInt final int bg)
    {
        final double a = luminance(fg);
        final double b = luminance(bg);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    /** {@code top} laid over {@code bottom}, opaque; each channel rounded half to even, as derive.py rounds it. */
    @ColorInt
    static int composite(@ColorInt final int top, @ColorInt final int bottom)
    {
        final double t = alpha(top) / 255.0;
        return OPAQUE | (mix(top >> 16, bottom >> 16, t) << 16) | (mix(top >> 8, bottom >> 8, t) << 8)
               | mix(top, bottom, t);
    }

    private static int mix(final int top, final int bottom, final double t)
    {
        return (int) Math.max(0, Math.min(255, Math.rint((top & 0xff) * t + (bottom & 0xff) * (1 - t))));
    }

    private static int alpha(@ColorInt final int color)
    {
        return (color >>> 24) & 0xff;
    }

    /**
     * The lowest ratio the ink has on the ground: a translucent ground is judged over black and over white, a
     * translucent ink over its ground.
     */
    static double worstContrast(@ColorInt final int fg, @ColorInt final int bg)
    {
        if (alpha(bg) == 255)
        {
            return contrastOver(fg, bg);
        }
        return Math.min(contrastOver(fg, composite(bg, BLACK)), contrastOver(fg, composite(bg, WHITE)));
    }

    private static double contrastOver(@ColorInt final int fg, @ColorInt final int ground)
    {
        return contrast(alpha(fg) == 255 ? fg : composite(fg, ground), ground);
    }

    /** Of the two inks, the one that stands further from the fill; the dark one when both stand as far. */
    @ColorInt
    static int autoInk(@ColorInt final int fill, @ColorInt final int darkInk, @ColorInt final int lightInk)
    {
        return contrast(lightInk, fill) > contrast(darkInk, fill) ? lightInk : darkInk;
    }
}
