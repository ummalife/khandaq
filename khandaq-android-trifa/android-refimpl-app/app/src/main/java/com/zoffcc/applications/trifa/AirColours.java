package com.zoffcc.applications.trifa;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (task 16, stage 2b, part 3, design/DESIGN.md "Your colours"): what the screen of a person's colours holds,
 * apart from its views: the base (the theme in force when it opened), the seeds of the light and the dark side being
 * chosen, the side edited, the warnings kept, and the palettes and warnings of both sides derived on each change
 * (KqDerive). Nothing is written until {@link #apply}. The fixes take hundreds of derivations, so the screen asks for
 * them apart ({@link #job}) and hands them back ({@link #take}); until then a warning stands without its Fix.
 * <p>
 * Task 56 (PARITY APP-15, Android level 5, design/DESIGN.md "Colours of the whole app"): two more groups, the person's
 * bars and screens, with their swatches and their warnings, named by their group after those of the conversation; a
 * warning that holds Apply ({@link KqDerive.Warning#blocks}) has Fix only, and Apply waits for it. Apply writes them as
 * it writes the other seeds.
 */
final class AirColours
{
    static final String LIGHT = AppearanceDocument.VARIANT_LIGHT;
    static final String DARK = AppearanceDocument.VARIANT_DARK;
    /**
     * The groups of the screen in their order: the four seeds of the conversation (KqDeriveTokens.SEEDS), then bars
     * and screens (KqDeriveTokens.APP_SEEDS, task 56).
     */
    static final String[] SEEDS = AppearanceDocument.ALL_SEEDS;
    /**
     * The role each group shows of the base as "Theme's": bars that of the headers of the theme, which stand on its
     * surface, as the header of the preview does.
     */
    static final String[] THEME_ROLES = {"accent", "bubble-own", "bubble-other", "chat-ground", "surface", "surface"};
    /** The ring of a group on "Theme's" (the side edited has no seed of it). */
    static final int CHOSEN_THEMES = -1;
    /** The ring of a group on "Other colour" (a seed that is none of the swatches). */
    static final int CHOSEN_OTHER = -2;

    /** The theme the colours lie on: the theme in force when the screen opened. */
    @NonNull
    final String base;
    /** The variant of the dark side: black while the document's black is on. */
    @NonNull
    final String darkVariant;
    @NonNull
    private Map<String, String> startLight;
    @NonNull
    private Map<String, String> startDark;
    @NonNull
    private Map<String, String> light;
    @NonNull
    private Map<String, String> dark;
    private boolean editingDark;
    /** The base's own palettes by variant, for "Theme's". */
    private final Map<String, KqDerive.Palette> themePalettes = new HashMap<>();
    /** The warnings kept: side, seed, code and the colour of the seed on that side. */
    private final Set<String> kept = new HashSet<>();
    private int version = 0;
    @NonNull
    private KqDerive.Custom lightDerived;
    @NonNull
    private KqDerive.Custom darkDerived;
    /** The warnings of both sides with their fixes, once a job of this version handed them back. */
    @Nullable
    private List<KqDerive.Warning> lightFixed = null;
    @Nullable
    private List<KqDerive.Warning> darkFixed = null;
    /** Task 56 (level 5): the palette of each side as the device draws it, once the preview asked for it (shown). */
    @Nullable
    private KqDerive.Palette lightShown = null;
    @Nullable
    private KqDerive.Palette darkShown = null;

    AirColours(@NonNull final ProfileAppearance.Opening opening, final boolean screenNight)
    {
        base = opening.base;
        darkVariant = opening.black ? AppearanceDocument.VARIANT_BLACK : DARK;
        startLight = clean(opening.light);
        startDark = clean(opening.dark);
        light = new LinkedHashMap<>(startLight);
        dark = new LinkedHashMap<>(startDark);
        editingDark = screenNight;
        lightDerived = KqDerive.customPalette(base, KqDerive.colours(light, SEEDS), LIGHT, false);
        darkDerived = KqDerive.customPalette(base, KqDerive.colours(dark, SEEDS), darkVariant, false);
    }

    /** The screen opening on the open profile, on the side of the screen. */
    @NonNull
    static AirColours open(final boolean screenNight)
    {
        return new AirColours(ProfileAppearance.openColours(), screenNight);
    }

    /** The seeds of a side in the order of the groups, #rrggbb in lower case, those that are not colours left out. */
    @NonNull
    private static Map<String, String> clean(@NonNull final Map<String, String> seeds)
    {
        final Map<String, String> out = new LinkedHashMap<>();
        for (final Map.Entry<String, Integer> seed : KqDerive.colours(seeds, SEEDS).entrySet())
        {
            out.put(seed.getKey(), KqDerive.hex(seed.getValue()));
        }
        return out;
    }

    // ---- what is chosen ----

    @NonNull
    Map<String, String> light()
    {
        return Collections.unmodifiableMap(light);
    }

    @NonNull
    Map<String, String> dark()
    {
        return Collections.unmodifiableMap(dark);
    }

    boolean editingDark()
    {
        return editingDark;
    }

    /** The variant of the side edited: light, dark, or black on the dark side while black is on. */
    @NonNull
    String editedVariant()
    {
        return editingDark ? darkVariant : LIGHT;
    }

    /**
     * The colours being chosen and the side edited, as the screen kept them while it was made again (a turn of the
     * phone); what it opened with stays the profile's.
     */
    void restore(@NonNull final Map<String, String> chosenLight, @NonNull final Map<String, String> chosenDark,
                 final boolean dark)
    {
        light = clean(chosenLight);
        this.dark = clean(chosenDark);
        editingDark = dark;
        derive();
    }

    /** Light or Dark of the segment: what the preview and the swatches show, not the mode. */
    void editDark(final boolean dark)
    {
        editingDark = dark;
    }

    /** Whether the colours differ from what the screen opened with: the bar of Apply and Cancel stands. */
    boolean changed()
    {
        return !light.equals(startLight) || !dark.equals(startDark);
    }

    /** Whether either side holds a colour of the person: Reset colours has something to do. */
    boolean anyColour()
    {
        return !light.isEmpty() || !dark.isEmpty();
    }

    /** The seed of a group on the side edited, or null for "Theme's". */
    @Nullable
    String seedOnEdited(@NonNull final String seed)
    {
        return (editingDark ? dark : light).get(seed);
    }

    /**
     * Where the ring of a group stands on the side edited: {@link #CHOSEN_THEMES} without a seed, the swatch whose
     * colour on that side is the seed, else {@link #CHOSEN_OTHER}.
     */
    int chosen(@NonNull final String seed)
    {
        final String value = seedOnEdited(seed);
        if (value == null)
        {
            return CHOSEN_THEMES;
        }
        final int[][] swatches = swatches(seed);
        for (int i = 0; i < swatches.length; i++)
        {
            if (KqDerive.hex(swatches[i][editingDark ? 1 : 0]).equals(value))
            {
                return i;
            }
        }
        return CHOSEN_OTHER;
    }

    /** The colour of "Theme's" of a group on the side edited: the base's own. */
    @ColorInt
    int themes(@NonNull final String seed)
    {
        KqDerive.Palette palette = themePalettes.get(editedVariant());
        if (palette == null)
        {
            palette = KqDerive.themePalette(base, editedVariant());
            themePalettes.put(editedVariant(), palette);
        }
        return palette.get(THEME_ROLES[indexOf(seed)]);
    }

    /**
     * The swatches of a group, {light, dark} each: those of the conversation (KqDerive.swatches), or of bars and
     * screens (KqDerive.appSwatches), the neutral pair first.
     */
    @NonNull
    static int[][] swatches(@NonNull final String seed)
    {
        return KqDerive.isApp(seed) ? KqDerive.appSwatches(seed) : KqDerive.swatches(seed);
    }

    static int indexOf(@NonNull final String seed)
    {
        for (int i = 0; i < SEEDS.length; i++)
        {
            if (SEEDS[i].equals(seed))
            {
                return i;
            }
        }
        throw new IllegalArgumentException(seed);
    }

    // ---- the choices ----

    /** A swatch writes both sides: its light colour into the light side, its dark one into the dark side. */
    void pickSwatch(@NonNull final String seed, final int index)
    {
        final int[] swatch = swatches(seed)[index];
        light.put(seed, KqDerive.hex(swatch[0]));
        dark.put(seed, KqDerive.hex(swatch[1]));
        derive();
    }

    /** "Theme's": the seed of that group out of both sides. */
    void pickThemes(@NonNull final String seed)
    {
        light.remove(seed);
        dark.remove(seed);
        derive();
    }

    /** "Other colour": the side edited only. */
    void pickOther(@NonNull final String seed, @ColorInt final int colour)
    {
        (editingDark ? dark : light).put(seed, KqDerive.hex(KqDerive.opaque(colour)));
        derive();
    }

    /** Reset colours: every group back to "Theme's". */
    void reset()
    {
        light.clear();
        dark.clear();
        derive();
    }

    /** Cancel: the colours the screen opened with; the screen stays. */
    void cancel()
    {
        light = new LinkedHashMap<>(startLight);
        dark = new LinkedHashMap<>(startDark);
        kept.clear();
        derive();
    }

    /**
     * Apply: `theme` custom and the colours of both sides written into the open profile. The screen goes on with them
     * as what it opened with. False when nothing was written (no profile, or Apply waits on a warning that holds it).
     */
    boolean apply()
    {
        if (applyWaits() || !ProfileAppearance.applyColours(base, light, dark))
        {
            return false;
        }
        startLight = new LinkedHashMap<>(light);
        startDark = new LinkedHashMap<>(dark);
        return true;
    }

    // ---- the derivation ----

    private void derive()
    {
        version++;
        lightDerived = KqDerive.customPalette(base, KqDerive.colours(light, SEEDS), LIGHT, false);
        darkDerived = KqDerive.customPalette(base, KqDerive.colours(dark, SEEDS), darkVariant, false);
        lightFixed = null;
        darkFixed = null;
        lightShown = null;
        darkShown = null;
    }

    /** The palette of the side edited, by KqPaletteTokens.ROLES, as its seeds derive it with their warnings. */
    @NonNull
    int[] editedPalette()
    {
        return (editingDark ? darkDerived : lightDerived).palette.colors;
    }

    /**
     * Task 56 (level 5, design/DESIGN.md "Colours of the whole app"): what the preview draws of the side edited, by
     * KqPaletteTokens.ROLES: its palette as the device draws it, so where the device draws no screens of a person
     * (Android 8 to 10, KqCustomColours.drawsScreens) the palette of the other seeds; elsewhere {@link #editedPalette}.
     */
    @NonNull
    int[] shownPalette()
    {
        return shown().colors;
    }

    /** The bars the preview draws of the side edited, by KqDeriveTokens.BAR_ROLES, or null without a person's bars. */
    @Nullable
    int[] shownBars()
    {
        return shown().bars;
    }

    @NonNull
    private KqDerive.Palette shown()
    {
        final Map<String, String> side = editingDark ? dark : light;
        if (KqCustomColours.drawsScreens() || !side.containsKey(KqDerive.SEED_SCREENS))
        {
            return (editingDark ? darkDerived : lightDerived).palette;
        }
        KqDerive.Palette shown = editingDark ? darkShown : lightShown;
        if (shown == null)
        {
            final String variant = editedVariant();
            shown = KqDerive.derivePalette(KqDerive.drawnSeeds(base, KqDerive.colours(side, SEEDS), variant, false),
                                           variant);
            if (editingDark)
            {
                darkShown = shown;
            }
            else
            {
                lightShown = shown;
            }
        }
        return shown;
    }

    /** The palette of a side (false light, true the dark side as it is drawn). */
    @NonNull
    KqDerive.Palette palette(final boolean ofDark)
    {
        return (ofDark ? darkDerived : lightDerived).palette;
    }

    /**
     * While a warning that holds Apply stands on either side, Apply is not available: `unreadable`, and for bars and
     * screens `marks` too ({@link KqDerive.Warning#blocks}).
     */
    boolean applyWaits()
    {
        for (final KqDerive.Custom side : new KqDerive.Custom[]{lightDerived, darkDerived})
        {
            for (final KqDerive.Warning warning : side.warnings)
            {
                if (warning.blocks)
                {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Task 56 (level 5, design/DESIGN.md "Export and import, in detail"): while a warning that holds Apply stands on
     * either side, the Apply of an import is not available, but for one of the screens: the look is written with
     * them, and that side keeps the theme's screens until it is fixed (ProfileAppearance.drawnOf, "In force").
     */
    boolean importWaits()
    {
        for (final KqDerive.Custom side : new KqDerive.Custom[]{lightDerived, darkDerived})
        {
            for (final KqDerive.Warning warning : side.warnings)
            {
                if (warning.blocks && !KqDerive.SEED_SCREENS.equals(warning.seed))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the fixes of the colours now chosen are known. */
    boolean fixesKnown()
    {
        return lightFixed != null && darkFixed != null;
    }

    /** The warnings with their fixes of the colours now chosen, to work out apart from the screen. */
    static final class Job implements Runnable
    {
        final int version;
        @NonNull
        private final String base;
        @NonNull
        private final String darkVariant;
        @NonNull
        private final Map<String, Integer> light;
        @NonNull
        private final Map<String, Integer> dark;
        @Nullable
        List<KqDerive.Warning> lightWarnings;
        @Nullable
        List<KqDerive.Warning> darkWarnings;

        Job(final int version, @NonNull final String base, @NonNull final String darkVariant,
            @NonNull final Map<String, Integer> light, @NonNull final Map<String, Integer> dark)
        {
            this.version = version;
            this.base = base;
            this.darkVariant = darkVariant;
            this.light = light;
            this.dark = dark;
        }

        @Override
        public void run()
        {
            lightWarnings = KqDerive.customPalette(base, light, LIGHT, true).warnings;
            darkWarnings = KqDerive.customPalette(base, dark, darkVariant, true).warnings;
        }
    }

    /** A job for the fixes of the colours now chosen; null when they are known. */
    @Nullable
    Job job()
    {
        if (fixesKnown())
        {
            return null;
        }
        return new Job(version, base, darkVariant, KqDerive.colours(light, SEEDS), KqDerive.colours(dark, SEEDS));
    }

    /** The fixes a job worked out, when the colours are still those it was given. True when taken. */
    boolean take(@NonNull final Job job)
    {
        if (job.version != version || job.lightWarnings == null || job.darkWarnings == null)
        {
            return false;
        }
        lightFixed = job.lightWarnings;
        darkFixed = job.darkWarnings;
        return true;
    }

    // ---- the warnings ----

    /** A line of the warnings: the warning of one side, or of both when the same code and seed stand on each. */
    static final class Line
    {
        @Nullable
        final KqDerive.Warning light;
        @Nullable
        final KqDerive.Warning dark;

        Line(@Nullable final KqDerive.Warning light, @Nullable final KqDerive.Warning dark)
        {
            this.light = light;
            this.dark = dark;
        }

        @NonNull
        KqDerive.Warning first()
        {
            return light != null ? light : dark;
        }

        boolean both()
        {
            return light != null && dark != null;
        }

        /** Fix gives each side its own fix; a warning without one has no Fix. */
        boolean canFix()
        {
            return (light != null && light.fix != null) || (dark != null && dark.fix != null);
        }

        /** A warning that holds Apply has Fix only: a Keep would hide a warning that still holds it. */
        boolean canKeep()
        {
            return !first().blocks;
        }

        /**
         * Task 56 (level 5): a warning of the screens that holds Apply, whose side does not draw them until it is
         * fixed (KqDerive.drawnSeeds); the same code and seed hold it on both sides of a line.
         */
        boolean holdsScreensBack()
        {
            return KqDerive.SEED_SCREENS.equals(first().seed) && first().blocks;
        }

        @NonNull
        @Override
        public String toString()
        {
            return (light != null ? "light " + light : "") + (dark != null ? " dark " + dark : "");
        }
    }

    private String keptKey(final boolean ofDark, @NonNull final KqDerive.Warning warning)
    {
        return (ofDark ? DARK : LIGHT) + " " + warning.seed + " " + warning.code + " "
               + (ofDark ? dark : light).get(warning.seed);
    }

    private List<KqDerive.Warning> shown(final boolean ofDark)
    {
        final List<KqDerive.Warning> all = ofDark ? (darkFixed != null ? darkFixed : darkDerived.warnings)
                                                  : (lightFixed != null ? lightFixed : lightDerived.warnings);
        final List<KqDerive.Warning> out = new ArrayList<>();
        for (final KqDerive.Warning warning : all)
        {
            if (!kept.contains(keptKey(ofDark, warning)))
            {
                out.add(warning);
            }
        }
        return out;
    }

    /** The warnings of both sides not kept: one line for the same code and seed on both, then those of one side. */
    @NonNull
    List<Line> lines()
    {
        final List<KqDerive.Warning> darks = shown(true);
        final List<Line> out = new ArrayList<>();
        for (final KqDerive.Warning warning : shown(false))
        {
            KqDerive.Warning pair = null;
            for (final KqDerive.Warning other : darks)
            {
                if (other.seed.equals(warning.seed) && other.code.equals(warning.code))
                {
                    pair = other;
                    break;
                }
            }
            if (pair != null)
            {
                darks.remove(pair);
            }
            out.add(new Line(warning, pair));
        }
        for (final KqDerive.Warning warning : darks)
        {
            out.add(new Line(null, warning));
        }
        return out;
    }

    /** Fix: the seed of each side on the line becomes that side's fix. */
    void fix(@NonNull final Line line)
    {
        if (line.light != null && line.light.fix != null)
        {
            light.put(line.light.seed, KqDerive.hex(line.light.fix));
        }
        if (line.dark != null && line.dark.fix != null)
        {
            dark.put(line.dark.seed, KqDerive.hex(line.dark.fix));
        }
        derive();
    }

    /** Keep: the warning goes, on each side of the line, until that colour changes. */
    void keep(@NonNull final Line line)
    {
        if (!line.canKeep())
        {
            return;
        }
        if (line.light != null)
        {
            kept.add(keptKey(false, line.light));
        }
        if (line.dark != null)
        {
            kept.add(keptKey(true, line.dark));
        }
    }

    // ---- the words ----

    /**
     * The name of a group: Accent, Your messages, Their messages, Chat background; Menu and headers, Screen background.
     */
    @StringRes
    static int groupName(@NonNull final String seed)
    {
        switch (seed)
        {
            case KqDerive.SEED_ACCENT:
                return R.string.air_colours_accent;
            case KqDerive.SEED_OWN:
                return R.string.air_colours_own;
            case KqDerive.SEED_OTHER:
                return R.string.air_colours_other;
            case KqDerive.SEED_BARS:
                return R.string.air_colours_bars;
            case KqDerive.SEED_SCREENS:
                return R.string.air_colours_screens;
            default:
                return R.string.air_colours_ground;
        }
    }

    /** The words of a warning; a meaning follows the token it stands against. */
    @StringRes
    static int words(@NonNull final KqDerive.Warning warning)
    {
        final String against = warning.against == null ? "" : warning.against;
        switch (warning.code)
        {
            case KqDerive.UNREADABLE:
                return R.string.air_colours_unreadable;
            case KqDerive.HARD_TO_READ:
                return R.string.air_colours_hard_to_read;
            case "blends":
                return R.string.air_colours_blends;
            case "sides":
                return R.string.air_colours_sides;
            case "meaning":
                if (KqDerive.SEED_SCREENS.equals(warning.seed))
                {
                    return screensMeaning(against);
                }
                if (against.startsWith("private"))
                {
                    return R.string.air_colours_meaning_private;
                }
                return against.startsWith("transit") ? R.string.air_colours_meaning_transit
                                                     : R.string.air_colours_meaning_danger;
            case "accent-meaning":
                if (against.startsWith("private"))
                {
                    return R.string.air_colours_accent_private;
                }
                if (against.startsWith("transit"))
                {
                    return R.string.air_colours_accent_transit;
                }
                if (against.startsWith("danger"))
                {
                    return R.string.air_colours_accent_danger;
                }
                return against.startsWith("focus") ? R.string.air_colours_accent_focus
                                                   : R.string.air_colours_accent_live;
            default:
                return R.string.air_colours_marks;
        }
    }

    /**
     * The line under the name of a group, read before its colours, or 0 for none: under Screen background where this
     * device does not draw a person's screens (before Android 11, KqCustomColours.drawsScreens), that they keep the
     * theme's background here.
     */
    @StringRes
    static int noteOf(@NonNull final String seed)
    {
        return KqDerive.SEED_SCREENS.equals(seed) && !KqCustomColours.drawsScreens()
               ? R.string.air_colours_screens_not_drawn : 0;
    }

    /** The words of screens near the background of a meaning: online, a message on its way, an error, private. */
    @StringRes
    private static int screensMeaning(@NonNull final String against)
    {
        if (against.startsWith("live"))
        {
            return R.string.air_colours_screens_live;
        }
        if (against.startsWith("transit"))
        {
            return R.string.air_colours_screens_transit;
        }
        return against.startsWith("private") ? R.string.air_colours_screens_private
                                             : R.string.air_colours_screens_danger;
    }
}
