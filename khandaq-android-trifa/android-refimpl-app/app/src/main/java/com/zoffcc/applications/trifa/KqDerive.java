package com.zoffcc.applications.trifa;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (task 16, stage 2b, part 3, design/DESIGN.md "Themes on tokens" and "Your colours"): the port of the
 * reference tools/appearance/derive.py, checked against tools/appearance/theme_vectors.json (KqDeriveTest). A palette
 * is the Air palette of a side (KqDeriveTokens, written by build.py from tokens.json) with a few seeds laid over it:
 * a neutral tint, an accent, the fills of the two bubbles and the ground of a conversation, and black on the dark
 * side; the fitted colours then move in lightness only until each contrast rule holds. A person's own colours run the
 * same steps and get warnings with a fix. Colours are ARGB ints rounded to 8 bits a channel at every step, as the
 * reference rounds its #rrggbb, and every loop runs in the reference's order, so the results are the reference's.
 */
final class KqDerive
{
    static final String SEED_ACCENT = "accent";
    static final String SEED_OWN = "bubble-own";
    static final String SEED_OTHER = "bubble-other";
    static final String SEED_GROUND = "ground";

    static final String UNREADABLE = "unreadable";
    static final String HARD_TO_READ = "hard-to-read";
    static final String MARKS = "marks";

    private static final int OPAQUE = 0xff << 24;
    private static final String[] ROLES = KqPaletteTokens.ROLES;
    private static final Map<String, Integer> INDEX = new HashMap<>();

    static
    {
        for (int i = 0; i < ROLES.length; i++)
        {
            INDEX.put(ROLES[i], i);
        }
    }

    private KqDerive()
    {
    }

    /** The place of a colour role in a palette (KqPaletteTokens.ROLES); a role not known is a programming error. */
    static int index(@NonNull final String role)
    {
        final Integer found = INDEX.get(role);
        if (found == null)
        {
            throw new IllegalArgumentException("no colour role " + role);
        }
        return found;
    }

    // ---- colour math ----

    /** #rrggbb or #rrggbbaa (any case) as an ARGB int. */
    @ColorInt
    static int parse(@NonNull final String value)
    {
        final String digits = value.startsWith("#") ? value.substring(1) : value;
        final int rgb = Integer.parseInt(digits.substring(0, 6), 16);
        final int alpha = digits.length() == 8 ? Integer.parseInt(digits.substring(6, 8), 16) : 255;
        return (alpha << 24) | rgb;
    }

    /** The colour without its alpha: opaque. */
    @ColorInt
    static int opaque(@ColorInt final int color)
    {
        return color | OPAQUE;
    }

    /** #rrggbb in lower case, #rrggbbaa when the colour is not opaque. */
    @NonNull
    static String hex(@ColorInt final int color)
    {
        final int alpha = (color >>> 24) & 0xff;
        final String rgb = String.format(Locale.ROOT, "#%06x", color & 0xffffff);
        return alpha == 255 ? rgb : rgb + String.format(Locale.ROOT, "%02x", alpha);
    }

    private static double toLinear(final int channel)
    {
        final double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double fromLinear(final double value)
    {
        final double c = value <= 0.0031308 ? 12.92 * value : 1.055 * Math.pow(value, 1 / 2.4) - 0.055;
        return c * 255;
    }

    private static double cubeRoot(final double value)
    {
        return Math.copySign(Math.pow(Math.abs(value), 1.0 / 3), value);
    }

    /** Björn Ottosson's OKLab of an sRGB colour (D65): L, a, b; the alpha is ignored. */
    @NonNull
    static double[] oklab(@ColorInt final int color)
    {
        final double r = toLinear((color >> 16) & 0xff);
        final double g = toLinear((color >> 8) & 0xff);
        final double b = toLinear(color & 0xff);
        final double l = cubeRoot(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
        final double m = cubeRoot(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
        final double s = cubeRoot(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
        return new double[]{0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s};
    }

    /** OKLCH: lightness, chroma, hue in degrees from 0 to 360. */
    @NonNull
    static double[] oklch(@ColorInt final int color)
    {
        final double[] lab = oklab(color);
        return new double[]{lab[0], Math.hypot(lab[1], lab[2]), floorMod(Math.toDegrees(Math.atan2(lab[2], lab[1])),
                                                                         360)};
    }

    /** Python's float modulo: the result takes the sign of the divisor. */
    static double floorMod(final double value, final double divisor)
    {
        double mod = value % divisor;
        if (mod != 0)
        {
            if ((divisor < 0) != (mod < 0))
            {
                mod += divisor;
            }
        }
        else
        {
            mod = Math.copySign(0.0, divisor);
        }
        return mod;
    }

    private static double[] lchToLinear(final double lightness, final double chroma, final double hue)
    {
        final double a = chroma * Math.cos(Math.toRadians(hue));
        final double b = chroma * Math.sin(Math.toRadians(hue));
        final double l = Math.pow(lightness + 0.3963377774 * a + 0.2158037573 * b, 3);
        final double m = Math.pow(lightness - 0.1055613458 * a - 0.0638541728 * b, 3);
        final double s = Math.pow(lightness - 0.0894841775 * a - 1.2914855480 * b, 3);
        return new double[]{4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s};
    }

    private static boolean inGamut(final double[] rgb)
    {
        for (final double c : rgb)
        {
            if (c < -1e-6 || c > 1 + 1e-6)
            {
                return false;
            }
        }
        return true;
    }

    /**
     * OKLCH to an opaque colour. Out of the sRGB gamut the chroma halves its way in (24 steps): hue and lightness are
     * kept, which is what a person chose.
     */
    @ColorInt
    static int fromOklch(final double lightness, final double chroma, final double hue)
    {
        final double l = Math.max(0.0, Math.min(1.0, lightness));
        double high = Math.max(0.0, chroma);
        double[] rgb = lchToLinear(l, high, hue);
        if (!inGamut(rgb))
        {
            double low = 0.0;
            for (int i = 0; i < 24; i++)
            {
                final double mid = (low + high) / 2;
                if (inGamut(lchToLinear(l, mid, hue)))
                {
                    low = mid;
                }
                else
                {
                    high = mid;
                }
            }
            rgb = lchToLinear(l, low, hue);
        }
        return OPAQUE | (channel(rgb[0]) << 16) | (channel(rgb[1]) << 8) | channel(rgb[2]);
    }

    /** A linear channel as 0 to 255, rounded half to even and kept in range, as to_hex does. */
    private static int channel(final double linear)
    {
        final double value = Math.rint(fromLinear(Math.max(0.0, Math.min(1.0, linear))));
        return (int) Math.max(0, Math.min(255, value));
    }

    /** How far two colours stand apart for the eye: the OKLab distance. */
    static double distance(@ColorInt final int a, @ColorInt final int b)
    {
        final double[] x = oklab(a);
        final double[] y = oklab(b);
        return Math.sqrt((x[0] - y[0]) * (x[0] - y[0]) + (x[1] - y[1]) * (x[1] - y[1]) + (x[2] - y[2]) * (x[2] - y[2]));
    }

    /** How far two colours stand apart in colour alone (the a, b plane of OKLab, lightness left out). */
    static double hueDistance(@ColorInt final int a, @ColorInt final int b)
    {
        final double[] x = oklab(a);
        final double[] y = oklab(b);
        return Math.hypot(x[1] - y[1], x[2] - y[2]);
    }

    @ColorInt
    static int shift(@ColorInt final int value, final double dl, final double cScale, final double cAdd)
    {
        final double[] lch = oklch(value);
        return fromOklch(lch[0] + dl, Math.max(0.0, lch[1] * cScale + cAdd), lch[2]);
    }

    @ColorInt
    private static int tint(@ColorInt final int value, final double chroma, final double hue)
    {
        final double[] lch = oklch(value);
        return fromOklch(lch[0], Math.max(0.0, lch[1] * 0.0 + chroma), hue);
    }

    @ColorInt
    static int withLightness(@ColorInt final int value, final double lightness)
    {
        final double[] lch = oklch(value);
        return fromOklch(lightness, lch[1], lch[2]);
    }

    private static double clamp(final double value, final double low, final double high)
    {
        return Math.max(low, Math.min(value, high));
    }

    // ---- fitting ----

    /** A colour moved to its rules, and whether it holds them all. */
    static final class Fitted
    {
        @ColorInt
        final int color;
        final boolean ok;

        Fitted(@ColorInt final int color, final boolean ok)
        {
            this.color = color;
            this.ok = ok;
        }
    }

    private static boolean holds(@ColorInt final int fg, final int[] grounds, final double[] minimums)
    {
        for (int i = 0; i < grounds.length; i++)
        {
            if (KqContrast.worstContrast(fg, grounds[i]) < minimums[i])
            {
                return false;
            }
        }
        return true;
    }

    /**
     * Moves fg in lightness only, the least, until it stands at its ratio on every ground. Grounds lighter on average
     * than a luminance of 0.18 push it darker, darker ones lighter; a demand that cannot be met gives the extreme
     * reached, not ok.
     */
    @NonNull
    static Fitted fit(@ColorInt final int fg, @NonNull final int[] grounds, @NonNull final double[] minimums,
                      final double step)
    {
        if (holds(fg, grounds, minimums))
        {
            return new Fitted(fg, true);
        }
        double sum = 0;
        for (final int ground : grounds)
        {
            sum += KqContrast.luminance(ground);
        }
        final boolean darker = sum / grounds.length > 0.18;
        final double[] lch = oklch(fg);
        double lightness = lch[0];
        while (lightness >= 0.0 && lightness <= 1.0)
        {
            lightness += darker ? -step : step;
            final int candidate = fromOklch(lightness, lch[1], lch[2]);
            if (holds(candidate, grounds, minimums))
            {
                return new Fitted(candidate, true);
            }
        }
        return new Fitted(fromOklch(clamp(lightness, 0.0, 1.0), lch[1], lch[2]), false);
    }

    private static Fitted fit(@ColorInt final int fg, @NonNull final int[] grounds, final double minimum)
    {
        final double[] minimums = new double[grounds.length];
        java.util.Arrays.fill(minimums, minimum);
        return fit(fg, grounds, minimums, KqDeriveTokens.STEP);
    }

    /** A test of a colour. */
    interface ColorTest
    {
        boolean passes(@ColorInt int color);
    }

    /**
     * The colour of the same hue and chroma whose lightness is nearest and passes: darker first at each distance;
     * null when no lightness passes.
     */
    @Nullable
    static Integer nearestLightness(@ColorInt final int value, @NonNull final ColorTest ok, final double step,
                                    final int steps)
    {
        if (ok.passes(value))
        {
            return value;
        }
        final double[] lch = oklch(value);
        for (int k = 1; k <= steps; k++)
        {
            for (final double candidateL : new double[]{lch[0] - k * step, lch[0] + k * step})
            {
                if (candidateL >= 0.0 && candidateL <= 1.0)
                {
                    final int candidate = fromOklch(candidateL, lch[1], lch[2]);
                    if (ok.passes(candidate))
                    {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    // ---- seeds ----

    /** The seeds of one side: a neutral tint, and colours by seed (SEED_*), each optional. */
    static final class Seeds
    {
        /** The tint's hue and chroma, or null. */
        @Nullable
        final double[] neutral;
        @NonNull
        final Map<String, Integer> colors;

        Seeds(@Nullable final double[] neutral, @NonNull final Map<String, Integer> colors)
        {
            this.neutral = neutral;
            this.colors = colors;
        }

        /** The seeds of an authored theme on a side (light, dark or black; black takes the dark seeds). */
        @NonNull
        static Seeds of(@NonNull final String theme, @NonNull final String variant)
        {
            int t = 0;
            for (int i = 0; i < KqPaletteTokens.THEMES.length; i++)
            {
                if (KqPaletteTokens.THEMES[i].equals(theme))
                {
                    t = i;
                }
            }
            final int side = AppearanceDocument.VARIANT_LIGHT.equals(variant) ? 0 : 1;
            final Map<String, Integer> colors = new LinkedHashMap<>();
            for (int s = 0; s < KqDeriveTokens.SEEDS.length; s++)
            {
                final String value = KqDeriveTokens.THEME_SEEDS[t][side][s];
                if (value != null)
                {
                    colors.put(KqDeriveTokens.SEEDS[s], parse(value));
                }
            }
            return new Seeds(KqDeriveTokens.THEME_NEUTRAL[t][side], colors);
        }

        /** These seeds with a person's colours laid over them. */
        @NonNull
        Seeds with(@NonNull final Map<String, Integer> person)
        {
            final Map<String, Integer> merged = new LinkedHashMap<>(colors);
            merged.putAll(person);
            return new Seeds(neutral, merged);
        }

        @Nullable
        Integer get(@NonNull final String seed)
        {
            return colors.get(seed);
        }
    }

    // ---- the derivation ----

    /** A palette of one side by role, and the contrast rules it breaks. */
    static final class Palette
    {
        @NonNull
        final int[] colors;
        /** Each broken rule: {rule, ground index in the rule}. */
        @NonNull
        final List<int[]> failures;

        Palette(@NonNull final int[] colors, @NonNull final List<int[]> failures)
        {
            this.colors = colors;
            this.failures = failures;
        }

        @ColorInt
        int get(@NonNull final String role)
        {
            return colors[index(role)];
        }

        /** Every role as #rrggbb (or #rrggbbaa), as derive.py writes a palette. */
        @NonNull
        Map<String, String> hexes()
        {
            final Map<String, String> out = new LinkedHashMap<>();
            for (int i = 0; i < ROLES.length; i++)
            {
                out.put(ROLES[i], hex(colors[i]));
            }
            return out;
        }
    }

    private static boolean isDark(@NonNull final String variant)
    {
        return !AppearanceDocument.VARIANT_LIGHT.equals(variant);
    }

    private static int variantIndex(@NonNull final String variant)
    {
        return AppearanceDocument.VARIANT_BLACK.equals(variant) ? 2 : isDark(variant) ? 1 : 0;
    }

    /** The palette of one side (light, dark or black) from its seeds. */
    @NonNull
    static Palette derivePalette(@NonNull final Seeds seeds, @NonNull final String variant)
    {
        final boolean dark = isDark(variant);
        final boolean black = AppearanceDocument.VARIANT_BLACK.equals(variant);
        final int[] base = dark ? KqDeriveTokens.BASE_DARK : KqDeriveTokens.BASE_LIGHT;
        final int[] p = base.clone();
        if (seeds.neutral != null)
        {
            for (int i = 0; i < KqDeriveTokens.NEUTRAL_ROLES.length; i++)
            {
                final int role = index(KqDeriveTokens.NEUTRAL_ROLES[i]);
                p[role] = tint(base[role], seeds.neutral[1] * KqDeriveTokens.NEUTRAL_WEIGHTS[i], seeds.neutral[0]);
            }
        }
        if (black)
        {
            for (int i = 0; i < KqDeriveTokens.BLACK_ROLES.length; i++)
            {
                final int role = index(KqDeriveTokens.BLACK_ROLES[i]);
                p[role] = withLightness(p[role], KqDeriveTokens.BLACK_LIGHTNESS[i]);
            }
        }
        final Integer accent = seeds.get(SEED_ACCENT);
        if (accent != null)
        {
            final double[] lch = oklch(accent);
            if (seeds.get(SEED_OWN) == null)
            {
                final double[] own = KqDeriveTokens.OWN_BUBBLE[variantIndex(variant)];
                p[index("bubble-own")] = fromOklch(own[0], clamp(lch[1] * own[1], own[2], own[3]), lch[2]);
            }
            p[index("mark-seen")] = fromOklch(KqDeriveTokens.SEEN_LIGHTNESS[dark ? 1 : 0],
                                              clamp(lch[1], KqDeriveTokens.SEEN_CHROMA[0],
                                                    KqDeriveTokens.SEEN_CHROMA[1]), lch[2]);
            p[index("accent")] = accent;
        }
        for (final String side : new String[]{SEED_OWN, SEED_OTHER})
        {
            final Integer fill = seeds.get(side);
            if (fill != null)
            {
                p[index(side)] = fill;
            }
        }
        final Integer ground = seeds.get(SEED_GROUND);
        p[index("chat-ground")] = ground != null ? ground : p[index("bg")];

        final boolean changed = accent != null || seeds.neutral != null || black;
        // Plates and selected fills are steps of their bubble: a plate towards the ground, selected away.
        for (final String side : new String[]{SEED_OWN, SEED_OTHER})
        {
            if (!(changed || seeds.get(side) != null))
            {
                continue;
            }
            final int fill = p[index(side)];
            final double fl = oklch(fill)[0];
            double plateDl = fl < 0.5 ? KqDeriveTokens.PLATE[1] : KqDeriveTokens.PLATE[0];
            double selectedDl = fl < 0.5 ? KqDeriveTokens.SELECTED_FILL[1] : KqDeriveTokens.SELECTED_FILL[0];
            if (SEED_OTHER.equals(side) && seeds.get(SEED_OTHER) == null)
            {
                plateDl = oklch(p[index("bubble-other-plate")])[0] - fl;
                selectedDl = oklch(p[index("bubble-other-selected")])[0] - fl;
            }
            p[index(side + "-plate")] = shift(fill, plateDl, KqDeriveTokens.PLATE[2], 0.0);
            p[index(side + "-selected")] = shift(fill, selectedDl, KqDeriveTokens.SELECTED_FILL[2], 0.0);
        }

        // The inks of a bubble: the theme's dark or light ink, whichever reads, at the ink rule; meta as faint as its
        // rule allows, in the hue of its bubble; links in the accent at the ink rule. Air keeps tokens.json.
        for (final String side : new String[]{SEED_OWN, SEED_OTHER})
        {
            if (!(changed || seeds.get(side) != null))
            {
                continue;
            }
            final int[] fills = bubbleFills(p, side);
            final int darkInk = dark ? p[index("on-ink")] : p[index("ink")];
            final int lightInk = dark ? p[index("ink")] : p[index("on-ink")];
            final int ink = fit(KqContrast.autoInk(fills[0], darkInk, lightInk), fills, KqDeriveTokens.BUBBLE_INK).color;
            p[index(side + "-ink")] = ink;
            final double[] lch = oklch(fills[0]);
            final double[] chroma = KqDeriveTokens.META_CHROMA;
            p[index(side + "-meta")] = fit(fromOklch(lch[0], clamp(lch[1] * chroma[0], chroma[1], chroma[2]), lch[2]),
                                           fills, KqDeriveTokens.META_TARGET).color;
            p[index(side + "-link")] = accent != null ? fit(accent, fills, KqDeriveTokens.BUBBLE_LINK).color : ink;
        }

        // Without an accent seed the accent is Air's own, a colour of tokens.json since the redesign v2 (16.12.2026),
        // fitted by its rules like any other; before, it was the ink (derive.py derive_palette).
        applyRules(p);
        if (accent != null)
        {
            p[index("switch-on")] = switchTrack(p, accent);
        }
        return new Palette(p, ruleFailures(p));
    }

    private static int[] bubbleFills(@NonNull final int[] p, @NonNull final String side)
    {
        if (SEED_OTHER.equals(side))
        {
            return new int[]{p[index(side)], p[index(side + "-plate")], p[index(side + "-selected")],
                             p[index("selected")], p[index("private-soft")]};
        }
        return new int[]{p[index(side)], p[index(side + "-plate")], p[index(side + "-selected")]};
    }

    /**
     * The track of a switch that is on: the accent at the lightness nearest its own that stands on the grounds at 3:1
     * and under the white knob at 4.5:1; the palette's own track when none does.
     */
    @ColorInt
    private static int switchTrack(@NonNull final int[] p, @ColorInt final int accent)
    {
        final int[] grounds = new int[KqDeriveTokens.SWITCH_GROUNDS.length];
        for (int i = 0; i < grounds.length; i++)
        {
            grounds[i] = p[index(KqDeriveTokens.SWITCH_GROUNDS[i])];
        }
        final int knob = p[index(KqDeriveTokens.SWITCH_KNOB)];
        final Integer found = nearestLightness(accent, color -> {
            for (final int ground : grounds)
            {
                if (KqContrast.worstContrast(color, ground) < KqDeriveTokens.SWITCH_MIN)
                {
                    return false;
                }
            }
            return KqContrast.worstContrast(knob, color) >= KqDeriveTokens.SWITCH_KNOB_MIN;
        }, KqDeriveTokens.STEP, KqDeriveTokens.FIX_LIGHTNESS_STEPS);
        return found != null ? found : p[index("switch-on")];
    }

    /** Fits every colour of derive.fitted to all its rules at once, a few rounds, since one ground is another's ink. */
    private static void applyRules(@NonNull final int[] p)
    {
        for (int round = 0; round < KqDeriveTokens.ROUNDS; round++)
        {
            for (final String name : KqDeriveTokens.FITTED)
            {
                final List<Integer> grounds = new ArrayList<>();
                final List<Double> minimums = new ArrayList<>();
                for (int r = 0; r < KqDeriveTokens.RULE_FG.length; r++)
                {
                    if (KqDeriveTokens.RULE_FG[r].equals(name))
                    {
                        for (final String ground : KqDeriveTokens.RULE_ON[r])
                        {
                            grounds.add(p[index(ground)]);
                            minimums.add(KqDeriveTokens.RULE_MIN[r]);
                        }
                    }
                }
                if (!grounds.isEmpty())
                {
                    final int[] g = new int[grounds.size()];
                    final double[] m = new double[minimums.size()];
                    for (int i = 0; i < g.length; i++)
                    {
                        g[i] = grounds.get(i);
                        m[i] = minimums.get(i);
                    }
                    final int role = index(name);
                    p[role] = fit(p[role], g, m, KqDeriveTokens.STEP).color;
                }
            }
        }
    }

    /** Every contrast rule the palette breaks: {rule, the index of its ground}. */
    private static List<int[]> ruleFailures(@NonNull final int[] p)
    {
        final List<int[]> failures = new ArrayList<>();
        for (int r = 0; r < KqDeriveTokens.RULE_FG.length; r++)
        {
            for (int g = 0; g < KqDeriveTokens.RULE_ON[r].length; g++)
            {
                final double ratio = KqContrast.worstContrast(p[index(KqDeriveTokens.RULE_FG[r])],
                                                              p[index(KqDeriveTokens.RULE_ON[r][g])]);
                if (ratio < KqDeriveTokens.RULE_MIN[r] - 1e-9)
                {
                    failures.add(new int[]{r, g});
                }
            }
        }
        return failures;
    }

    /** A separation rule that does not hold. */
    static final class Apart
    {
        @NonNull
        final String code;
        @NonNull
        final String fill;
        @NonNull
        final String other;
        final double gap;
        final double minimum;

        Apart(@NonNull final String code, @NonNull final String fill, @NonNull final String other, final double gap,
              final double minimum)
        {
            this.code = code;
            this.fill = fill;
            this.other = other;
            this.gap = gap;
            this.minimum = minimum;
        }
    }

    /** Every separation rule that does not hold, in the order of the rules. */
    @NonNull
    static List<Apart> separationFailures(@NonNull final int[] p)
    {
        final List<Apart> out = new ArrayList<>();
        for (int r = 0; r < KqDeriveTokens.SEPARATION_FILL.length; r++)
        {
            final boolean colour = "colour".equals(KqDeriveTokens.SEPARATION_MEASURE[r]);
            final String fill = KqDeriveTokens.SEPARATION_FILL[r];
            for (final String other : KqDeriveTokens.SEPARATION_FROM[r])
            {
                final double gap = colour ? hueDistance(p[index(fill)], p[index(other)])
                                          : distance(p[index(fill)], p[index(other)]);
                if (gap < KqDeriveTokens.SEPARATION_MIN[r] - 1e-9)
                {
                    out.add(new Apart(KqDeriveTokens.SEPARATION_WARNING[r], fill, other, gap,
                                      KqDeriveTokens.SEPARATION_MIN[r]));
                }
            }
        }
        return out;
    }

    /** The palette of an authored theme on a side. */
    @NonNull
    static Palette themePalette(@NonNull final String theme, @NonNull final String variant)
    {
        return derivePalette(Seeds.of(theme, variant), variant);
    }

    // ---- a person's own colours ----

    /** A warning of a person's colours (design/DESIGN.md, "A person's own colours"). */
    static final class Warning
    {
        @NonNull
        final String code;
        /** The person's colour that causes it: accent, bubble-own, bubble-other or ground. */
        @NonNull
        final String seed;
        @NonNull
        final String token;
        /** What it stands against; null for the ink of a bubble. */
        @Nullable
        final String against;
        final double value;
        final double minimum;
        /** The nearest colour that clears every warning of the seed, or null when there is none. */
        @Nullable
        final Integer fix;

        Warning(@NonNull final String code, @NonNull final String seed, @NonNull final String token,
                @Nullable final String against, final double value, final double minimum, @Nullable final Integer fix)
        {
            this.code = code;
            this.seed = seed;
            this.token = token;
            this.against = against;
            this.value = value;
            this.minimum = minimum;
            this.fix = fix;
        }

        @NonNull
        @Override
        public String toString()
        {
            return code + " " + seed + " " + token + "/" + against + " " + value + " fix "
                   + (fix == null ? "none" : hex(fix));
        }
    }

    /** A person's colours derived over a theme on a side: the palette and its warnings. */
    static final class Custom
    {
        @NonNull
        final Palette palette;
        @NonNull
        final List<Warning> warnings;

        Custom(@NonNull final Palette palette, @NonNull final List<Warning> warnings)
        {
            this.palette = palette;
            this.warnings = Collections.unmodifiableList(warnings);
        }
    }

    /** A person's colours by seed from #rrggbb, those that are not colours left out. */
    @NonNull
    static Map<String, Integer> colours(@Nullable final Map<String, String> person)
    {
        final Map<String, Integer> out = new LinkedHashMap<>();
        if (person != null)
        {
            for (final String seed : KqDeriveTokens.SEEDS)
            {
                final String value = person.get(seed);
                if (value != null && value.matches("#[0-9a-fA-F]{6}"))
                {
                    out.put(seed, parse(value));
                }
            }
        }
        return out;
    }

    /**
     * A person's colours over an authored theme: the theme's seeds with theirs on top. A warning per seed and code, in
     * the order unreadable or hard-to-read, the separation rules, marks; each with the fix of its seed when
     * {@code withFixes}, else none (the fixes take hundreds of derivations: the screen asks for them apart).
     */
    @NonNull
    static Custom customPalette(@NonNull final String baseTheme, @NonNull final Map<String, Integer> custom,
                                @NonNull final String variant, final boolean withFixes)
    {
        final Seeds seeds = Seeds.of(baseTheme, variant).with(custom);
        final Palette palette = derivePalette(seeds, variant);
        final List<Object[]> found = new ArrayList<>();
        for (final String role : new String[]{SEED_OWN, SEED_OTHER})
        {
            if (custom.containsKey(role))
            {
                final double best = bestInk(palette.colors, role);
                if (best < KqDeriveTokens.BUBBLE_INK)
                {
                    found.add(new Object[]{best < 4.5 ? UNREADABLE : HARD_TO_READ, role, role, null, best,
                                           KqDeriveTokens.BUBBLE_INK});
                }
            }
        }
        for (final Apart apart : separationFailures(palette.colors))
        {
            final String seed = seedOf(custom.keySet(), apart.fill, apart.other);
            if (seed != null)
            {
                found.add(new Object[]{apart.code, seed, apart.fill, apart.other, apart.gap, apart.minimum});
            }
        }
        for (final int[] failure : palette.failures)
        {
            final String fg = KqDeriveTokens.RULE_FG[failure[0]];
            final String ground = KqDeriveTokens.RULE_ON[failure[0]][failure[1]];
            final String seed = seedOf(custom.keySet(), fg, ground);
            boolean already = false;
            for (final Object[] f : found)
            {
                already |= f[1].equals(seed);
            }
            if (seed != null && !already)
            {
                found.add(new Object[]{MARKS, seed, fg, ground,
                                       KqContrast.worstContrast(palette.colors[index(fg)], palette.colors[index(ground)]),
                                       KqDeriveTokens.RULE_MIN[failure[0]]});
            }
        }
        final List<Warning> warnings = new ArrayList<>();
        final List<String> seen = new ArrayList<>();
        final Map<String, Integer> fixes = new HashMap<>();
        for (final Object[] f : found)
        {
            final String code = (String) f[0];
            final String seed = (String) f[1];
            if (seen.contains(seed + " " + code))
            {
                continue;
            }
            seen.add(seed + " " + code);
            if (withFixes && !fixes.containsKey(seed))
            {
                fixes.put(seed, fix(seeds, variant, seed));
            }
            warnings.add(new Warning(code, seed, (String) f[2], (String) f[3], Math.round((double) f[4] * 1000) / 1000.0,
                                     (double) f[5], fixes.get(seed)));
        }
        return new Custom(palette, warnings);
    }

    /** The better ratio of the theme's two inks on a fill. */
    static double bestInk(@NonNull final int[] palette, @NonNull final String role)
    {
        final int fill = palette[index(role)];
        return Math.max(KqContrast.contrast(palette[index("ink")], fill),
                        KqContrast.contrast(palette[index("on-ink")], fill));
    }

    private static boolean madeOf(@NonNull final String seed, @NonNull final String token)
    {
        switch (seed)
        {
            case SEED_OWN:
            case SEED_OTHER:
                return token.startsWith(seed) && !token.equals(seed + "-link");
            case SEED_ACCENT:
                return token.equals("accent") || token.equals("mark-seen") || token.equals("switch-on")
                       || token.equals("bubble-own-link") || token.equals("bubble-other-link");
            default:
                return token.equals("chat-ground");
        }
    }

    /**
     * Which of a person's colours a failing pair comes from: a fill and what is made of it, the accent and what is
     * made of it, the ground. A bubble the person set wins over the ground.
     */
    @Nullable
    static String seedOf(@NonNull final java.util.Set<String> custom, @NonNull final String token,
                         @Nullable final String other)
    {
        for (final String seed : new String[]{SEED_OWN, SEED_OTHER, SEED_ACCENT, SEED_GROUND})
        {
            if (custom.contains(seed) && (madeOf(seed, token) || (other != null && madeOf(seed, other))))
            {
                return seed;
            }
        }
        return null;
    }

    /** Whether a colour for this seed leaves no warning that the seed causes. */
    static boolean clean(@NonNull final Seeds seeds, @NonNull final String variant, @NonNull final String seed,
                         @ColorInt final int colour)
    {
        final Map<String, Integer> trial = new LinkedHashMap<>(seeds.colors);
        trial.put(seed, colour);
        final Palette palette = derivePalette(new Seeds(seeds.neutral, trial), variant);
        final java.util.Set<String> mine = Collections.singleton(seed);
        if (seed.startsWith("bubble-") && bestInk(palette.colors, seed) < KqDeriveTokens.BUBBLE_INK)
        {
            return false;
        }
        for (final Apart apart : separationFailures(palette.colors))
        {
            if (seedOf(mine, apart.fill, apart.other) != null)
            {
                return false;
            }
        }
        for (final int[] failure : palette.failures)
        {
            if (seedOf(mine, KqDeriveTokens.RULE_FG[failure[0]], KqDeriveTokens.RULE_ON[failure[0]][failure[1]]) != null)
            {
                return false;
            }
        }
        return true;
    }

    /**
     * The nearest colour that clears every warning of a seed: in hue for the accent (a degree at a time), in
     * lightness for a fill (darker first at each step); null when there is none.
     */
    @Nullable
    static Integer fix(@NonNull final Seeds seeds, @NonNull final String variant, @NonNull final String seed)
    {
        final Integer colour = seeds.get(seed);
        if (colour == null)
        {
            return null;
        }
        if (SEED_ACCENT.equals(seed))
        {
            final double[] lch = oklch(colour);
            for (int k = 1; k <= KqDeriveTokens.FIX_HUE_STEPS; k++)
            {
                for (final double hue : new double[]{floorMod(lch[2] + k, 360), floorMod(lch[2] - k, 360)})
                {
                    final int candidate = fromOklch(lch[0], lch[1], hue);
                    if (clean(seeds, variant, seed, candidate))
                    {
                        return candidate;
                    }
                }
            }
            return null;
        }
        return nearestLightness(colour, c -> clean(seeds, variant, seed, c), KqDeriveTokens.STEP,
                                KqDeriveTokens.FIX_LIGHTNESS_STEPS);
    }

    // ---- the swatches of Your colours ----

    /** The swatches of a seed (derive.swatches): {light, dark} at each hue, the accent the same on both sides. */
    @NonNull
    static int[][] swatches(@NonNull final String seed)
    {
        int s = 0;
        for (int i = 0; i < KqDeriveTokens.SEEDS.length; i++)
        {
            if (KqDeriveTokens.SEEDS[i].equals(seed))
            {
                s = i;
            }
        }
        final double[] sides = KqDeriveTokens.SWATCH_SIDES[s];
        final double[] hues = KqDeriveTokens.SWATCH_HUES[s];
        final int[][] out = new int[hues.length][];
        for (int h = 0; h < hues.length; h++)
        {
            out[h] = new int[]{fromOklch(sides[0], sides[1], hues[h]), fromOklch(sides[2], sides[3], hues[h])};
        }
        return out;
    }
}
