package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.khandaq.messenger.R;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (task 16, stage 3, part 1, design/DESIGN.md "Chat backgrounds"): what the screen of Chat wallpaper holds,
 * apart from its views: the wallpaper of every chat it opened with, the person's choice (a tile and its settings), and
 * what the fit makes of it, worked out once per choice. Nothing is written until {@link #apply}; {@link #cancel} puts
 * back what the screen opened with.
 * <p>
 * The fit runs here only (KqBackground.fitBoth, derive.fit_both): the entry keeps one brightness and one intensity for
 * both sides, so a choice is fitted on the light side and the night side in force (dark, or black) at once. What the
 * preview draws is what Apply writes: the moved value, or after Set back the person's own; a conversation draws the
 * entry as written and never fits it. Opening the screen fits nothing: the entry is shown as written, with "Messages
 * blend into the background" by side when it does (design/DESIGN.md, 05.12.2026, #886).
 */
final class AirWallpapers
{
    /** The tiles in their order: None, Gradient, Radial, then the patterns of the set (KqBackgroundTokens.ORDER). */
    static final int TILE_NONE = 0;
    static final int TILE_GRADIENT = 1;
    static final int TILE_RADIAL = 2;
    static final int TILE_FIRST_PATTERN = 3;

    /** Whether the screen is drawn by night: the side in force, of the preview and the tiles. */
    final boolean night;
    /** The dark side of the profile: black while it asks for it, else dark. */
    @NonNull
    final String darkVariant;
    @NonNull
    private final int[] lightPalette;
    @NonNull
    private final int[] darkPalette;
    /** What the screen opened with (after Apply, what was written). */
    @NonNull
    private KqBackground.Background opening;
    /** The person's choice: the tile and the settings as they set them. */
    @NonNull
    private KqBackground.Background chosen;
    /** Whether a choice was made since the screen opened (or since Cancel or Apply): only a choice is fitted. */
    private boolean fitted;
    /** Set back: the person's value is drawn and written as it is, with the warning. */
    private boolean setBack;
    /**
     * The settings carried from tile to tile, so each tile is drawn as a tap makes it: those the sliders show, the
     * value the fit moved or after Set back the person's own (design/DESIGN.md, 05.12.2026).
     */
    @NonNull
    private Map<String, Double> carried = Collections.emptyMap();
    /** What the fit makes of the choice: drawn by the preview, written by Apply. */
    @NonNull
    private KqBackground.Background written;
    @NonNull
    private List<KqBackground.Moved> moved = Collections.emptyList();
    /** The sides on which what is written blends (light, dark or black). */
    @NonNull
    private List<String> blends = Collections.emptyList();

    AirWallpapers(@NonNull final KqBackground.Background stored, @NonNull final int[] lightPalette,
                  @NonNull final int[] darkPalette, @NonNull final String darkVariant, final boolean night)
    {
        this.lightPalette = lightPalette;
        this.darkPalette = darkPalette;
        this.darkVariant = darkVariant;
        this.night = night;
        opening = stored;
        chosen = stored;
        written = stored;
        carry(stored);
        derive();
    }

    /** The screen opening on the open profile: its wallpaper of every chat and its palettes on both sides. */
    @NonNull
    static AirWallpapers open(final boolean night)
    {
        final String dark = ProfileAppearance.darkVariant();
        return new AirWallpapers(ProfileAppearance.background(),
                                 ProfileAppearance.palette(AppearanceDocument.VARIANT_LIGHT),
                                 ProfileAppearance.palette(dark), dark, night);
    }

    /** The palettes of the sides a choice is fitted on: light, and the night side in force (dark or black). */
    @NonNull
    Map<String, int[]> palettes()
    {
        final Map<String, int[]> out = new LinkedHashMap<>();
        out.put(AppearanceDocument.VARIANT_LIGHT, lightPalette);
        out.put(darkVariant, darkPalette);
        return out;
    }

    /** The palette of the side in force, of the preview and the tiles. */
    @NonNull
    int[] paletteInForce()
    {
        return night ? darkPalette : lightPalette;
    }

    /** The settings of a wallpaper carried to the tiles (carrySettings). */
    private void carry(@NonNull final KqBackground.Background from)
    {
        carried = carrySettings(carried, from);
    }

    /**
     * What the screen carries to the next tile (derive.carry_settings, vectors backgrounds.carry): the settings as the
     * sliders show them, the brightness of a gradient or a pattern, the intensity and the scale of a pattern; what a
     * kind has not is kept from before. Keys: brightness, intensity, scale.
     */
    @NonNull
    static Map<String, Double> carrySettings(@NonNull final Map<String, Double> before,
                                             @NonNull final KqBackground.Background shown)
    {
        final Map<String, Double> out = new LinkedHashMap<>(before);
        if (KqBackground.GRADIENT.equals(shown.kind) || KqBackground.PATTERN.equals(shown.kind))
        {
            out.put(KqBackground.KEY_BRIGHTNESS, shown.brightness);
        }
        if (KqBackground.PATTERN.equals(shown.kind))
        {
            out.put(KqBackground.KEY_INTENSITY, shown.intensity);
            out.put(KqBackground.KEY_SCALE, shown.scale);
        }
        return Collections.unmodifiableMap(out);
    }

    /**
     * The entry a tile shows and a tap chooses (derive.tile_entry): its kind with the carried settings, the defaults
     * for any not carried yet. kind none, gradient (linear or radial) or pattern (an id of the set).
     */
    @NonNull
    static KqBackground.Background tileEntry(@NonNull final Map<String, Double> carried, @NonNull final String kind,
                                             @Nullable final String gradient, @Nullable final String pattern)
    {
        final double brightness = valueOr(carried, KqBackground.KEY_BRIGHTNESS, KqBackgroundTokens.DEFAULT_BRIGHTNESS);
        if (KqBackground.GRADIENT.equals(kind))
        {
            return KqBackground.Background.gradient(gradient != null ? gradient : KqBackground.LINEAR, brightness);
        }
        if (KqBackground.PATTERN.equals(kind) && pattern != null)
        {
            return KqBackground.Background.pattern(
                    pattern, valueOr(carried, KqBackground.KEY_INTENSITY, KqBackgroundTokens.DEFAULT_INTENSITY),
                    valueOr(carried, KqBackground.KEY_SCALE, KqBackgroundTokens.DEFAULT_SCALE), brightness);
        }
        return KqBackground.Background.none();
    }

    private static double valueOr(@NonNull final Map<String, Double> carried, @NonNull final String key,
                                  final double fallback)
    {
        final Double value = carried.get(key);
        return value != null ? value : fallback;
    }

    /** The settings carried now (kept while the screen is made again). */
    @NonNull
    Map<String, Double> carried()
    {
        return carried;
    }

    /** The fit of the choice, once per choice: what is drawn and written, what moved, where it blends. */
    private void derive()
    {
        if (fitted && !setBack)
        {
            final KqBackground.Fit fit = KqBackground.fitBoth(palettes(), chosen, null, null);
            written = fit.background;
            moved = fit.moved;
        }
        else
        {
            written = chosen;
            moved = Collections.emptyList();
        }
        blends = Collections.unmodifiableList(KqBackground.blending(palettes(), written, null, null));
        carry(written);
    }

    // ---- the tiles ----

    static int tileCount()
    {
        return TILE_FIRST_PATTERN + KqBackgroundTokens.ORDER.length;
    }

    /** The wallpaper a tile chooses, with the settings carried from the tile before. */
    @NonNull
    KqBackground.Background tile(final int index)
    {
        switch (index)
        {
            case TILE_NONE:
                return tileEntry(carried, KqBackground.NONE, null, null);
            case TILE_GRADIENT:
                return tileEntry(carried, KqBackground.GRADIENT, KqBackground.LINEAR, null);
            case TILE_RADIAL:
                return tileEntry(carried, KqBackground.GRADIENT, KqBackground.RADIAL, null);
            default:
                return tileEntry(carried, KqBackground.PATTERN, null,
                                 KqBackgroundTokens.ORDER[index - TILE_FIRST_PATTERN]);
        }
    }

    /** The tile of a wallpaper: its kind, gradient or pattern; -1 for one no tile offers (a solid, a photo). */
    static int tileOf(@NonNull final KqBackground.Background background)
    {
        switch (background.kind)
        {
            case KqBackground.NONE:
                return TILE_NONE;
            case KqBackground.GRADIENT:
                return KqBackground.RADIAL.equals(background.gradient) ? TILE_RADIAL : TILE_GRADIENT;
            case KqBackground.PATTERN:
                return TILE_FIRST_PATTERN + KqBackground.indexOf(background.pattern);
            default:
                return -1;
        }
    }

    /** The words of a tile: None, Gradient, Radial or the pattern's name. */
    @NonNull
    static String tileName(@NonNull final Context context, final int index)
    {
        switch (index)
        {
            case TILE_NONE:
                return context.getString(R.string.air_wallpaper_none);
            case TILE_GRADIENT:
                return context.getString(R.string.air_wallpaper_gradient);
            case TILE_RADIAL:
                return context.getString(R.string.air_wallpaper_radial);
            default:
                return context.getString(KqBackgroundTokens.NAMES[index - TILE_FIRST_PATTERN]);
        }
    }

    /**
     * The value of the Chat wallpaper row of Appearance, the same on every client: the name of the tile of the
     * wallpaper of every chat; Solid colour for a solid (a newer version wrote it), None for a photo.
     */
    @NonNull
    static String value(@NonNull final Context context, @NonNull final KqBackground.Background background)
    {
        if (KqBackground.SOLID.equals(background.kind))
        {
            return context.getString(R.string.air_wallpaper_solid);
        }
        // A photo draws as none on a phone without its file (part 1 has no photos), and is said so.
        final int tile = tileOf(background);
        return tileName(context, tile < 0 ? TILE_NONE : tile);
    }

    // ---- the choices ----

    /** The tile chosen, ringed; -1 for none of them. */
    int chosenTile()
    {
        return tileOf(written);
    }

    /** A choice: the person's wallpaper, fitted on both sides; nothing is written. */
    private void choose(@NonNull final KqBackground.Background background)
    {
        chosen = background;
        fitted = true;
        setBack = false;
        derive();
    }

    /** A tap on a tile: its wallpaper is drawn in the preview, nothing is written. */
    void pickTile(final int index)
    {
        choose(tile(index));
    }

    /**
     * Intensity of the pattern chosen, in the steps of backgrounds.steps; the other settings as the sliders show them
     * (what the fit moved stays moved).
     */
    void pickIntensity(final double value)
    {
        choose(written.withIntensity(KqBackground.round4(value)));
    }

    /** Scale of the pattern chosen. */
    void pickScale(final double value)
    {
        choose(written.withScale(KqBackground.round4(value)));
    }

    /** Brightness of the pattern or the gradient chosen. */
    void pickBrightness(final double value)
    {
        choose(written.withBrightness(KqBackground.round4(value)));
    }

    /** Set back: the person's value is drawn and will be written as it is; the warning stays. */
    void setBack()
    {
        setBack = true;
        derive();
    }

    // ---- what the screen shows ----

    /** The person's choice before the fit: what Set back puts back. */
    @NonNull
    KqBackground.Background chosen()
    {
        return chosen;
    }

    /**
     * What the preview draws, the sliders and the tiles show and Apply writes: the fit of the choice, or the choice
     * after Set back.
     */
    @NonNull
    KqBackground.Background written()
    {
        return written;
    }

    /** What the fit moved, the brightness first, then the intensity, each with the sides that forced it. */
    @NonNull
    List<KqBackground.Moved> moved()
    {
        return moved;
    }

    /** Whether Set back stands beside what moved. */
    boolean canSetBack()
    {
        return !moved.isEmpty();
    }

    /** The sides on which what is written blends: "Messages blend into the background" stands while any does. */
    @NonNull
    List<String> blends()
    {
        return blends;
    }

    /** Whether the bar stands: what would be written is not what the screen opened with. */
    boolean changed()
    {
        return !written.equals(opening);
    }

    /** Cancel (and the app going to the background): what the screen opened with, nothing written. */
    void cancel()
    {
        chosen = opening;
        carried = Collections.emptyMap();
        carry(opening);
        fitted = false;
        setBack = false;
        derive();
    }

    /**
     * Apply: what the preview draws is written as the wallpaper of every chat; the screen stays, on it. False when
     * nothing could be written (no profile open).
     */
    boolean apply()
    {
        final KqBackground.Background value = written;
        final boolean wrote = ProfileAppearance.applyBackground(value);
        if (wrote || ProfileAppearance.background().equals(value))
        {
            opening = value;
            chosen = value;
            fitted = false;
            setBack = false;
            derive();
            return true;
        }
        return false;
    }

    /**
     * The choice as the screen keeps it while it is made again (a turn of the phone): the person's wallpaper, the
     * carried settings and Set back; what it opened with stays the profile's.
     */
    void restore(@NonNull final KqBackground.Background person, @NonNull final Map<String, Double> wasCarried,
                 final boolean wasFitted, final boolean keptBack)
    {
        chosen = person;
        carried = Collections.unmodifiableMap(new LinkedHashMap<>(wasCarried));
        fitted = wasFitted;
        setBack = keptBack;
        derive();
    }

    boolean isSetBack()
    {
        return setBack;
    }

    boolean isFitted()
    {
        return fitted;
    }

    // ---- words ----

    /** The name of a setting: Intensity, Scale or Brightness. */
    @StringRes
    static int settingName(@NonNull final String setting)
    {
        switch (setting)
        {
            case KqBackground.SETTING_INTENSITY:
                return R.string.air_wallpaper_intensity;
            case KqBackground.KEY_SCALE:
                return R.string.air_wallpaper_scale;
            default:
                return R.string.air_wallpaper_brightness;
        }
    }

    /**
     * A setting's value as the sliders and the fit's line say it (backgrounds.steps): a whole percent in the digits of
     * the app's language ("35 %"), the brightness signed ("+4 %", "0 %", "-20 %").
     */
    @NonNull
    static String number(@NonNull final Context context, @NonNull final String setting, final double value)
    {
        final NumberFormat format = NumberFormat.getPercentInstance(AirUi.locale(context));
        format.setMaximumFractionDigits(0);
        final double shown = Math.abs(value) < 0.005 ? 0.0 : value;
        final String text = format.format(shown);
        return KqBackground.SETTING_BRIGHTNESS.equals(setting) && shown > 0 ? "+" + text : text;
    }

    /** Whether the sides of a line or a warning name one side only (the black side is said as the dark theme). */
    @StringRes
    private static int oneSide(@NonNull final List<String> sides, @StringRes final int light, @StringRes final int dark,
                               @StringRes final int both)
    {
        if (sides.size() != 1)
        {
            return both;
        }
        return AppearanceDocument.VARIANT_LIGHT.equals(sides.get(0)) ? light : dark;
    }

    /**
     * The line of what the fit moved: "Brightness moved to +4 % so messages stand out", "... in the dark theme" when
     * one side alone forced it.
     */
    @NonNull
    static String movedLine(@NonNull final Context context, @NonNull final KqBackground.Moved moved)
    {
        return context.getString(oneSide(moved.sides, R.string.air_wallpaper_moved_light,
                                         R.string.air_wallpaper_moved_dark, R.string.air_wallpaper_moved),
                                 context.getString(settingName(moved.setting)),
                                 number(context, moved.setting, moved.to));
    }

    /** The warning of the sides that blend: "Messages blend into the background", by side when only one does. */
    @NonNull
    static String blendsLine(@NonNull final Context context, @NonNull final List<String> sides)
    {
        return context.getString(oneSide(sides, R.string.air_wallpaper_blends_light, R.string.air_wallpaper_blends_dark,
                                         R.string.air_colours_blends));
    }

    /** The settings of the choice on the screen: a pattern Intensity, Scale and Brightness; a gradient Brightness. */
    @NonNull
    static String[] settingsOf(@Nullable final KqBackground.Background background)
    {
        if (background == null)
        {
            return new String[0];
        }
        if (KqBackground.PATTERN.equals(background.kind))
        {
            return new String[]{KqBackground.SETTING_INTENSITY, KqBackground.KEY_SCALE,
                                KqBackground.SETTING_BRIGHTNESS};
        }
        if (KqBackground.GRADIENT.equals(background.kind))
        {
            return new String[]{KqBackground.SETTING_BRIGHTNESS};
        }
        return new String[0];
    }
}
