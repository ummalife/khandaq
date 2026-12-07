package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.khandaq.messenger.R;

import java.text.NumberFormat;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (task 16, stage 3, design/DESIGN.md "Chat backgrounds"): what the screen of Chat wallpaper holds, apart from
 * its views: the wallpaper it opened with, the person's choice (a tile and its settings), and what the fit makes of it,
 * worked out once per choice. Nothing is written until {@link #apply}; {@link #cancel} puts back what the screen opened
 * with.
 * <p>
 * The fit runs here only (KqBackground.fitBoth, derive.fit_both): the entry keeps one brightness and one intensity for
 * both sides, so a choice is fitted on the light side and the night side in force (dark, or black) at once. What the
 * preview draws is what Apply writes: the moved value, or after Set back the person's own; a conversation draws the
 * entry as written and never fits it. Opening the screen fits nothing: the entry is shown as written, with "Messages
 * blend into the background" by side when it does (design/DESIGN.md, 05.12.2026, #886).
 * <p>
 * Part 2 ("A wallpaper for one chat, in detail"): the same screen for one chat ({@link #openChat}) opens on what the
 * chat draws, its own entry or the wallpaper of every chat; it has a Solid colour tile after the patterns (the ground
 * swatches of Your colours, a swatch for both sides, Other colour for the side in force only), Apply writes the chat's
 * entry, and Reset for this chat takes it away at once.
 * <p>
 * Part 3 ("Your photo"): the Your photo tile last; the photo the screen holds (the one its scope draws, its file on this
 * phone, or one chosen on the screen) with its samples, which the fit of its dim per side reads; a newly chosen photo
 * starts as derive.photo_entry says, at blur 0 with the dim of the photo it replaces; Dim moves the side in force, Blur
 * is set before Apply only. The pixels are the screen's (KqPhotoWork); this holds what is written.
 */
final class AirWallpapers
{
    /**
     * The tiles in their order: None, Gradient, Radial, the patterns of the set (KqBackgroundTokens.ORDER), and on a
     * chat's screen Solid colour after them (the order of the kinds; Your photo comes after it in part 3).
     */
    static final int TILE_NONE = 0;
    static final int TILE_GRADIENT = 1;
    static final int TILE_RADIAL = 2;
    static final int TILE_FIRST_PATTERN = 3;
    static final int TILE_SOLID = TILE_FIRST_PATTERN + KqBackgroundTokens.ORDER.length;

    /** The chat whose own wallpaper the screen sets (its key in upper case); null on the screen of every chat. */
    @Nullable
    final String chatKey;
    /** Whether the screen is drawn by night: the side in force, of the preview and the tiles. */
    final boolean night;
    /** The dark side of the profile: black while it asks for it, else dark. */
    @NonNull
    final String darkVariant;
    @NonNull
    private final int[] lightPalette;
    @NonNull
    private final int[] darkPalette;
    /** The seeds each palette was derived from, by side (for the Fix of a solid colour); Air's when null. */
    @Nullable
    private final Map<String, KqDerive.Seeds> seeds;
    /** Whether the chat has its own entry (Reset for this chat stands while it has). */
    private boolean own;
    /** What the screen opened with (after Apply, what was written; after Reset, the wallpaper of every chat). */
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
    /**
     * The colour the Solid colour tile shows, light and night: the chat's own solid colour or the one chosen on the
     * screen; null for the ground swatch at backgrounds.defaults.solid-hue.
     */
    @Nullable
    private String[] solid;
    /**
     * The photo the screen holds, as its tile shows it: the one the scope draws (its file on this phone) or the last one
     * chosen on the screen; null for none (the tile then holds the plus).
     */
    @Nullable
    private KqBackground.Background photo;
    /** Its samples ({darkest, lightest}); null while they are being taken. */
    @Nullable
    private int[] photoSamples;
    /** Whether its file is written: the photo the screen opened with, or one applied. */
    private boolean photoStored;
    /** The photo the screen opened with and its samples, which Cancel puts back. */
    @Nullable
    private KqBackground.Background openingPhoto;
    @Nullable
    private int[] openingSamples;
    /** What the fit makes of the choice: drawn by the preview, written by Apply. */
    @NonNull
    private KqBackground.Background written;
    @NonNull
    private List<KqBackground.Moved> moved = Collections.emptyList();
    /** The sides on which what is written blends (light, dark or black). */
    @NonNull
    private List<String> blends = Collections.emptyList();
    /** The Fix of a solid colour that blends, by side and colour, worked out once each. */
    private final Map<String, Integer> fixes = new LinkedHashMap<>();

    AirWallpapers(@NonNull final KqBackground.Background stored, @NonNull final int[] lightPalette,
                  @NonNull final int[] darkPalette, @NonNull final String darkVariant, final boolean night)
    {
        this(null, false, stored, lightPalette, darkPalette, darkVariant, night, null);
    }

    AirWallpapers(@Nullable final String chatKey, final boolean own, @NonNull final KqBackground.Background stored,
                  @NonNull final int[] lightPalette, @NonNull final int[] darkPalette,
                  @NonNull final String darkVariant, final boolean night,
                  @Nullable final Map<String, KqDerive.Seeds> seeds)
    {
        this.chatKey = chatKey == null ? null : chatKey.toUpperCase(Locale.ROOT);
        this.own = chatKey != null && own;
        this.lightPalette = lightPalette;
        this.darkPalette = darkPalette;
        this.darkVariant = darkVariant;
        this.night = night;
        this.seeds = seeds;
        opening = stored;
        chosen = stored;
        written = stored;
        solid = solidOf(stored);
        holdOpening(stored, null);
        carry(stored);
        derive();
    }

    /**
     * The photo the screen opens with (its file on this phone) and its samples: those its entry keeps
     * (derive.stored_samples), else null until they are taken again from the file (photoReady).
     */
    private void holdOpening(@NonNull final KqBackground.Background background, @Nullable final String[] samples)
    {
        openingPhoto = KqBackground.PHOTO.equals(background.kind) ? background : null;
        openingSamples = openingPhoto != null && samples != null ? parse(samples) : null;
        photo = openingPhoto;
        photoSamples = openingSamples;
        photoStored = openingPhoto != null;
    }

    @Nullable
    private static int[] parse(@Nullable final String[] samples)
    {
        if (samples == null || samples.length != 2)
        {
            return null;
        }
        return new int[]{KqDerive.parse(samples[0]), KqDerive.parse(samples[1])};
    }

    /** The screen of every chat opening on the open profile: its wallpaper of every chat and its palettes. */
    @NonNull
    static AirWallpapers open(final boolean night)
    {
        return openChat(null, night);
    }

    /**
     * The screen of one chat (its key the person's public key or the group's chat id), or of every chat for null,
     * opening on what it draws in the open profile, with the profile's palettes and their seeds on both sides.
     */
    @NonNull
    static AirWallpapers openChat(@Nullable final String chatKey, final boolean night)
    {
        final String dark = ProfileAppearance.darkVariant();
        final Map<String, KqDerive.Seeds> seeds = new LinkedHashMap<>();
        seeds.put(AppearanceDocument.VARIANT_LIGHT, ProfileAppearance.seeds(AppearanceDocument.VARIANT_LIGHT));
        seeds.put(dark, ProfileAppearance.seeds(dark));
        final KqBackground.Resolved resolved = chatKey == null
                                               ? new KqBackground.Resolved(KqBackground.SCOPE_ALL,
                                                                           ProfileAppearance.background())
                                               : ProfileAppearance.chatBackground(chatKey);
        final AirWallpapers made = new AirWallpapers(chatKey, KqBackground.SCOPE_CHAT.equals(resolved.scope),
                                                     resolved.background,
                                                     ProfileAppearance.palette(AppearanceDocument.VARIANT_LIGHT),
                                                     ProfileAppearance.palette(dark), dark, night, seeds);
        made.holdOpening(resolved.background, ProfileAppearance.storedSamples(chatKey));
        made.derive();
        return made;
    }

    /** The key of a person's own wallpaper: their public key in upper case; none for Saved messages. */
    @Nullable
    static String personChat(@Nullable final String publicKey)
    {
        if (publicKey == null || publicKey.trim().isEmpty() || FavoritesChatHelper.isFavoritesChat(publicKey))
        {
            return null;
        }
        return publicKey.trim().toUpperCase(Locale.ROOT);
    }

    /** The key of a group's own wallpaper: its chat id in upper case; none before the conversation knows it. */
    @Nullable
    static String groupChat(@Nullable final String groupId)
    {
        if (groupId == null || groupId.trim().isEmpty() || "-1".equals(groupId.trim()))
        {
            return null;
        }
        return groupId.trim().toUpperCase(Locale.ROOT);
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

    /** The side in force: light, or the night side (dark or black). */
    @NonNull
    String sideInForce()
    {
        return night ? darkVariant : AppearanceDocument.VARIANT_LIGHT;
    }

    /** The settings of a wallpaper carried to the tiles (carrySettings). */
    private void carry(@NonNull final KqBackground.Background from)
    {
        carried = carrySettings(carried, from);
    }

    /**
     * What the screen carries to the next tile (derive.carry_settings, vectors backgrounds.carry): the settings as the
     * sliders show them, the brightness of a gradient, a pattern or a solid colour, the intensity and the scale of a
     * pattern; what a kind has not is kept from before. Keys: brightness, intensity, scale.
     */
    @NonNull
    static Map<String, Double> carrySettings(@NonNull final Map<String, Double> before,
                                             @NonNull final KqBackground.Background shown)
    {
        final Map<String, Double> out = new LinkedHashMap<>(before);
        if (shown.hasBrightness())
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
     * for any not carried yet (a pattern's own default intensity). kind none, gradient (linear or radial), pattern (an
     * id of the set) or solid, whose colour is {light, dark} (the chat's own or the one chosen on the screen; the
     * ground swatch at backgrounds.defaults.solid-hue for null).
     */
    @NonNull
    static KqBackground.Background tileEntry(@NonNull final Map<String, Double> carried, @NonNull final String kind,
                                             @Nullable final String gradient, @Nullable final String pattern,
                                             @Nullable final String[] colour)
    {
        final double brightness = valueOr(carried, KqBackground.KEY_BRIGHTNESS, KqBackgroundTokens.DEFAULT_BRIGHTNESS);
        if (KqBackground.SOLID.equals(kind))
        {
            final String[] sides = colour != null ? colour : defaultSolid();
            return KqBackground.Background.solid(sides[0], sides[1], brightness);
        }
        if (KqBackground.GRADIENT.equals(kind))
        {
            return KqBackground.Background.gradient(gradient != null ? gradient : KqBackground.LINEAR, brightness);
        }
        if (KqBackground.PATTERN.equals(kind) && pattern != null)
        {
            return KqBackground.Background.pattern(
                    pattern, valueOr(carried, KqBackground.KEY_INTENSITY, KqBackground.defaultIntensity(pattern)),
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

    /** The ground swatches of Your colours: {light, dark} at each hue (derive.swatches "ground"). */
    @NonNull
    static int[][] groundSwatches()
    {
        return KqDerive.swatches(KqDerive.SEED_GROUND);
    }

    /**
     * The colour of the Solid colour tile of a chat without one: the ground swatch of Your colours at
     * backgrounds.defaults.solid-hue (a sand), light and dark.
     */
    @NonNull
    static String[] defaultSolid()
    {
        int seed = 0;
        for (int i = 0; i < KqDeriveTokens.SEEDS.length; i++)
        {
            if (KqDerive.SEED_GROUND.equals(KqDeriveTokens.SEEDS[i]))
            {
                seed = i;
            }
        }
        final double[] hues = KqDeriveTokens.SWATCH_HUES[seed];
        final int[][] swatches = groundSwatches();
        for (int i = 0; i < hues.length; i++)
        {
            if (hues[i] == KqBackgroundTokens.SOLID_HUE)
            {
                return new String[]{KqDerive.hex(swatches[i][0]), KqDerive.hex(swatches[i][1])};
            }
        }
        throw new IllegalStateException("no ground swatch at the hue " + KqBackgroundTokens.SOLID_HUE);
    }

    /** A solid colour's two colours, light and night; null for the other kinds. */
    @Nullable
    private static String[] solidOf(@NonNull final KqBackground.Background background)
    {
        return KqBackground.SOLID.equals(background.kind) && background.colourLight != null
               && background.colourDark != null ? new String[]{background.colourLight, background.colourDark} : null;
    }

    /** The settings carried now (kept while the screen is made again). */
    @NonNull
    Map<String, Double> carried()
    {
        return carried;
    }

    /** The colour the Solid colour tile shows now, light and night; null for the default swatch. */
    @Nullable
    String[] solidColours()
    {
        return solid == null ? null : solid.clone();
    }

    /** The fit of the choice, once per choice: what is drawn and written, what moved, where it blends. */
    private void derive()
    {
        if (fitted && !setBack)
        {
            final KqBackground.Fit fit = KqBackground.fitBoth(palettes(), chosen, samplesOf(chosen), seeds);
            written = fit.background;
            moved = fit.moved;
        }
        else
        {
            written = chosen;
            moved = Collections.emptyList();
        }
        blends = Collections.unmodifiableList(KqBackground.blending(palettes(), written, samplesOf(written), null));
        carry(written);
        if (solidOf(written) != null)
        {
            solid = solidOf(written);
        }
        if (photo != null && KqBackground.PHOTO.equals(written.kind) && written.photo != null
            && written.photo.equals(photo.photo))
        {
            // The tile shows the photo as the preview draws it: its dim as moved, its blur.
            photo = written;
        }
    }

    /** The samples of a photo the screen holds (none for another kind, nor while they are being taken). */
    @Nullable
    private int[] samplesOf(@NonNull final KqBackground.Background background)
    {
        return KqBackground.PHOTO.equals(background.kind) && photo != null && background.photo != null
               && background.photo.equals(photo.photo) ? photoSamples : null;
    }

    // ---- the tiles ----

    /** How many tiles the screen shows: twelve, Solid colour on a chat's screen, and Your photo last. */
    int tileCount()
    {
        return TILE_FIRST_PATTERN + KqBackgroundTokens.ORDER.length + (chatKey != null ? 1 : 0) + 1;
    }

    /** The place of the Your photo tile: the last (after Solid colour on a chat's screen). */
    int photoTile()
    {
        return tileCount() - 1;
    }

    /**
     * The wallpaper a tile chooses, with the settings carried from the tile before; the Your photo tile the photo the
     * screen holds (none while it holds none: a tap then opens the picker).
     */
    @NonNull
    KqBackground.Background tile(final int index)
    {
        if (index == photoTile())
        {
            return photo != null ? photo : KqBackground.Background.none();
        }
        if (chatKey != null && index == TILE_SOLID)
        {
            return tileEntry(carried, KqBackground.SOLID, null, null, solid);
        }
        switch (index)
        {
            case TILE_NONE:
                return tileEntry(carried, KqBackground.NONE, null, null, null);
            case TILE_GRADIENT:
                return tileEntry(carried, KqBackground.GRADIENT, KqBackground.LINEAR, null, null);
            case TILE_RADIAL:
                return tileEntry(carried, KqBackground.GRADIENT, KqBackground.RADIAL, null, null);
            default:
                return tileEntry(carried, KqBackground.PATTERN, null,
                                 KqBackgroundTokens.ORDER[index - TILE_FIRST_PATTERN], null);
        }
    }

    /**
     * The tile of a wallpaper on the screen of every chat: its kind, gradient or pattern; -1 for one no tile offers
     * there (a solid, a photo).
     */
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

    /** The tile of a wallpaper on this screen: Solid colour too on a chat's, and Your photo. */
    int tileIndex(@NonNull final KqBackground.Background background)
    {
        if (chatKey != null && KqBackground.SOLID.equals(background.kind))
        {
            return TILE_SOLID;
        }
        if (KqBackground.PHOTO.equals(background.kind))
        {
            return photoTile();
        }
        return tileOf(background);
    }

    /** The words of a tile of this screen: those of {@link #tileName}, Your photo for the last. */
    @NonNull
    String name(@NonNull final Context context, final int index)
    {
        if (index == photoTile())
        {
            return context.getString(R.string.air_wallpaper_photo);
        }
        return tileName(context, index);
    }

    /** The words of a tile: None, Gradient, Radial, the pattern's name or Solid colour. */
    @NonNull
    static String tileName(@NonNull final Context context, final int index)
    {
        if (index == TILE_SOLID)
        {
            return context.getString(R.string.air_wallpaper_solid);
        }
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
     * wallpaper; Solid colour for a solid, Your photo for a photo. A photo whose file is not on this phone is drawn as
     * none and given here as none by its callers (ProfileAppearance.background and chatBackground), so it says None.
     */
    @NonNull
    static String value(@NonNull final Context context, @NonNull final KqBackground.Background background)
    {
        if (KqBackground.SOLID.equals(background.kind))
        {
            return context.getString(R.string.air_wallpaper_solid);
        }
        if (KqBackground.PHOTO.equals(background.kind))
        {
            return context.getString(R.string.air_wallpaper_photo);
        }
        final int tile = tileOf(background);
        return tileName(context, tile < 0 ? TILE_NONE : tile);
    }

    /**
     * The value of the row Wallpaper of a chat's dossier: its own wallpaper by the names of the row of Appearance, or
     * Same as all chats when it has none.
     */
    @NonNull
    static String dossierValue(@NonNull final Context context, @NonNull final KqBackground.Resolved resolved)
    {
        return KqBackground.SCOPE_CHAT.equals(resolved.scope) ? value(context, resolved.background)
                                                               : context.getString(R.string.air_wallpaper_same_as_all);
    }

    // ---- the choices ----

    /** The tile chosen, ringed; -1 for none of them. */
    int chosenTile()
    {
        return tileIndex(written);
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

    /** Brightness of the pattern, the gradient or the solid colour chosen. */
    void pickBrightness(final double value)
    {
        choose(written.withBrightness(KqBackground.round4(value)));
    }

    /**
     * A ground swatch of Your colours under Solid colour: its light and its dark colour, written for both sides; the
     * brightness as the slider shows it.
     */
    void pickSwatch(final int index)
    {
        final int[] swatch = groundSwatches()[index];
        final double brightness = KqBackground.SOLID.equals(written.kind) ? written.brightness
                                                                          : tile(TILE_SOLID).brightness;
        choose(KqBackground.Background.solid(KqDerive.hex(swatch[0]), KqDerive.hex(swatch[1]), brightness));
    }

    /** Other colour under Solid colour: the colour of the side in force only, the other side's kept. */
    void pickOther(@ColorInt final int colour)
    {
        final KqBackground.Background base = KqBackground.SOLID.equals(written.kind) ? written : tile(TILE_SOLID);
        choose(base.withColour(sideInForce(), KqDerive.hex(colour)));
    }

    /** The colour Other colour opens on: the solid colour's of the side in force, or the tile's. */
    @ColorInt
    int otherStart()
    {
        final KqBackground.Background base = KqBackground.SOLID.equals(written.kind) ? written : tile(TILE_SOLID);
        return KqDerive.parse(base.colour(sideInForce()));
    }

    /**
     * The ground swatch ringed under Solid colour: the one whose light and dark colours are those of the solid colour
     * on both sides; -1 for none (Other colour is ringed then).
     */
    int chosenSwatch()
    {
        if (!KqBackground.SOLID.equals(written.kind))
        {
            return -1;
        }
        final int[][] swatches = groundSwatches();
        for (int i = 0; i < swatches.length; i++)
        {
            if (KqDerive.hex(swatches[i][0]).equalsIgnoreCase(written.colourLight)
                && KqDerive.hex(swatches[i][1]).equalsIgnoreCase(written.colourDark))
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * The Fix of a solid colour on a side where it blends (derive.fit_both's fix of that side): the ground seed's fix
     * over the side's seeds; null when no lightness clears it or nothing blends there.
     */
    @Nullable
    Integer fixOf(@NonNull final String side)
    {
        if (!KqBackground.SOLID.equals(written.kind) || !blends.contains(side))
        {
            return null;
        }
        final String key = side + "/" + written.colour(side);
        if (!fixes.containsKey(key))
        {
            fixes.put(key, KqBackground.solidFix(written, side, seeds != null ? seeds.get(side) : null));
        }
        return fixes.get(key);
    }

    /** Fix of a solid colour's warning on a side: that side takes the fix, the other side stays. */
    void pickFix(@NonNull final String side)
    {
        final Integer fix = fixOf(side);
        if (fix != null)
        {
            choose(written.withColour(side, KqDerive.hex(fix)));
        }
    }

    // ---- your photo ----

    /** The photo the screen holds, as its tile shows it; null for none. */
    @Nullable
    KqBackground.Background photo()
    {
        return photo;
    }

    /** Whether the screen holds a photo (its tile shows it; Choose another photo stands while it is the one chosen). */
    boolean hasPhoto()
    {
        return photo != null;
    }

    /** Its samples, {darkest, lightest}; null while they are being taken. */
    @Nullable
    int[] photoSamples()
    {
        return photoSamples == null ? null : photoSamples.clone();
    }

    /** Whether the photo held has its file written: the one the screen opened with, or one applied. */
    boolean photoStored()
    {
        return photoStored;
    }

    /** Whether the photo chosen is the one the screen holds and its blur may still change (before Apply). */
    boolean canBlur()
    {
        return KqBackground.PHOTO.equals(written.kind) && photo != null && !photoStored;
    }

    /**
     * A picture chosen through the picker, decoded and sampled: a new photo with a new id, as derive.photo_entry says
     * (the dim of the photo it replaces on this screen, else the defaults; blur 0), chosen and fitted; nothing written.
     */
    void pickPhoto(@NonNull final String id, @NonNull final int[] samples)
    {
        final KqBackground.Background replaced = photo;
        photo = KqBackground.photoEntry(id, replaced);
        photoSamples = samples.clone();
        photoStored = false;
        choose(photo);
    }

    /** A tap on the Your photo tile while it holds a photo: it is chosen, as it shows. */
    void pickHeldPhoto()
    {
        if (photo != null)
        {
            choose(photo);
        }
    }

    /** Dim of the photo chosen, on the side in force only; the other side keeps its value. */
    void pickDim(final double value)
    {
        if (KqBackground.PHOTO.equals(written.kind))
        {
            choose(written.withDim(sideInForce(), KqBackground.round4(value)));
        }
    }

    /**
     * Blur of a photo chosen and not yet applied (0 to 24): its samples are taken again from the picture blurred so
     * (photoReady), and the fit runs on them then.
     */
    void pickBlur(final int value)
    {
        if (canBlur())
        {
            choose(written.withBlur(value));
        }
    }

    /**
     * The samples of a photo taken (from the preview, again when its blur changed, or from its file when the screen
     * opens without them in its entry): the fit and the warnings read them. Passed over when the photo is no longer
     * the one held.
     */
    void photoReady(@NonNull final String id, @NonNull final int[] samples)
    {
        if (photo == null || !id.equals(photo.photo))
        {
            return;
        }
        photoSamples = samples.clone();
        if (photoStored && openingPhoto != null && id.equals(openingPhoto.photo))
        {
            openingSamples = samples.clone();
        }
        derive();
    }

    /**
     * Whether Apply writes a file first: the photo chosen is a new one, its file not written yet (the encoding runs
     * off the main thread, and the document waits for the file).
     */
    boolean needsFile()
    {
        return KqBackground.PHOTO.equals(written.kind) && photo != null && !photoStored && written.photo != null
               && written.photo.equals(photo.photo);
    }

    /** What Apply writes: the scope (a chat's key, else every chat), the wallpaper, a photo's samples. */
    static final class Pending
    {
        @Nullable
        final String chatKey;
        @NonNull
        final KqBackground.Background background;
        @Nullable
        final String[] samples;

        Pending(@Nullable final String chatKey, @NonNull final KqBackground.Background background,
                @Nullable final String[] samples)
        {
            this.chatKey = chatKey;
            this.background = background;
            this.samples = samples;
        }
    }

    /** What Apply would write now: what the preview draws, with the samples of a photo. */
    @NonNull
    Pending pending()
    {
        final int[] samples = samplesOf(written);
        return new Pending(chatKey, written, samples != null ? KqPhoto.sampleWords(samples) : null);
    }

    /**
     * Apply's write (any thread; not the main one with a file): the file of a new photo, the document, the sweep
     * (ProfileAppearance.applyPhoto). False when nothing could be written.
     */
    static boolean write(@NonNull final Pending pending, @Nullable final byte[] jpeg)
    {
        return ProfileAppearance.applyPhoto(pending.chatKey, pending.background, pending.samples, jpeg);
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

    /** Whether Reset for this chat stands: a chat's screen while the chat has its own entry. */
    boolean canReset()
    {
        return chatKey != null && own;
    }

    /** Cancel (and the app going to the background): what the screen opened with, nothing written. */
    void cancel()
    {
        chosen = opening;
        carried = Collections.emptyMap();
        solid = solidOf(opening);
        // The photo held goes back to the one the screen opened with (or none): a photo chosen since is dropped.
        photo = openingPhoto;
        photoSamples = openingSamples == null ? null : openingSamples.clone();
        photoStored = openingPhoto != null;
        carry(opening);
        fitted = false;
        setBack = false;
        derive();
    }

    /**
     * Apply: what the preview draws is written, as the chat's own wallpaper on a chat's screen or as the wallpaper of
     * every chat; the screen stays, on it. False when nothing could be written (no profile open).
     */
    boolean apply()
    {
        final Pending pending = pending();
        return applied(pending, write(pending, null));
    }

    /**
     * After Apply's write (on the main thread): what was written is what the screen opened with now, a photo's file
     * written ("To change the blur, choose the photo again"). False when nothing is stored as it was meant.
     */
    boolean applied(@NonNull final Pending pending, final boolean wrote)
    {
        final KqBackground.Background value = pending.background;
        final boolean stored;
        if (chatKey != null)
        {
            final KqBackground.Resolved now = ProfileAppearance.chatBackground(chatKey);
            stored = KqBackground.SCOPE_CHAT.equals(now.scope) && now.background.equals(value);
        }
        else
        {
            stored = ProfileAppearance.background().equals(value);
        }
        if (wrote || stored)
        {
            opening = value;
            chosen = value;
            own = chatKey != null;
            fitted = false;
            setBack = false;
            if (KqBackground.PHOTO.equals(value.kind) && photo != null && value.photo != null
                && value.photo.equals(photo.photo))
            {
                photoStored = true;
                openingPhoto = value;
                openingSamples = photoSamples == null ? null : photoSamples.clone();
            }
            else
            {
                openingPhoto = null;
                openingSamples = null;
            }
            derive();
            return true;
        }
        return false;
    }

    /**
     * Reset for this chat: at once and without a question, the chat's entry goes (every spelling of its key); the
     * screen stays and shows the wallpaper of every chat, the bar goes. False when it had none or no profile is open.
     */
    boolean reset()
    {
        if (!canReset() || !ProfileAppearance.resetChatBackground(chatKey))
        {
            return false;
        }
        final KqBackground.Resolved now = ProfileAppearance.chatBackground(chatKey);
        own = KqBackground.SCOPE_CHAT.equals(now.scope);
        opening = now.background;
        chosen = opening;
        carried = Collections.emptyMap();
        solid = solidOf(opening);
        holdOpening(opening, ProfileAppearance.storedSamples(chatKey));
        carry(opening);
        fitted = false;
        setBack = false;
        derive();
        return true;
    }

    /**
     * The choice as the screen keeps it while it is made again (a turn of the phone): the person's wallpaper, the
     * carried settings, the Solid colour tile's colour and Set back; what it opened with stays the profile's.
     */
    void restore(@NonNull final KqBackground.Background person, @NonNull final Map<String, Double> wasCarried,
                 @Nullable final String[] solidColours, final boolean wasFitted, final boolean keptBack)
    {
        restore(person, wasCarried, solidColours, wasFitted, keptBack, null, null, false);
    }

    /**
     * As {@link #restore(KqBackground.Background, Map, String[], boolean, boolean)}, with the photo the screen held
     * (its entry, its samples, whether its file was written). A photo chosen and not applied whose pixels did not
     * outlive the screen ({@code heldPhoto} null) is dropped: what the screen opened with is chosen again.
     */
    void restore(@NonNull final KqBackground.Background person, @NonNull final Map<String, Double> wasCarried,
                 @Nullable final String[] solidColours, final boolean wasFitted, final boolean keptBack,
                 @Nullable final KqBackground.Background heldPhoto, @Nullable final int[] heldSamples,
                 final boolean heldStored)
    {
        if (heldPhoto != null && KqBackground.PHOTO.equals(heldPhoto.kind))
        {
            photo = heldPhoto;
            photoSamples = heldSamples == null ? null : heldSamples.clone();
            photoStored = heldStored;
        }
        if (KqBackground.PHOTO.equals(person.kind)
            && (photo == null || person.photo == null || !person.photo.equals(photo.photo)))
        {
            cancel();
            return;
        }
        chosen = person;
        carried = Collections.unmodifiableMap(new LinkedHashMap<>(wasCarried));
        if (solidColours != null && solidColours.length == 2)
        {
            solid = solidColours.clone();
        }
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

    /** The name of a setting: Intensity, Scale, Brightness, Dim or Blur. */
    @StringRes
    static int settingName(@NonNull final String setting)
    {
        switch (setting)
        {
            case KqBackground.SETTING_INTENSITY:
                return R.string.air_wallpaper_intensity;
            case KqBackground.KEY_SCALE:
                return R.string.air_wallpaper_scale;
            case KqBackground.SETTING_DIM:
                return R.string.air_wallpaper_dim;
            case KqBackground.KEY_BLUR:
                return R.string.air_wallpaper_blur;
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
        if (KqBackground.KEY_BLUR.equals(setting))
        {
            // The blur in points, a whole number in the digits of the app's language (06.12.2026).
            return AppDigits.integerFormat(AirUi.locale(context)).format(Math.round(value));
        }
        final NumberFormat format = AppDigits.percentFormat(AirUi.locale(context));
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
        // KHANDAQ (task 25): "+4 %" keeps its order in a right-to-left sentence.
        return AirUi.isolatedString(context, oneSide(moved.sides, R.string.air_wallpaper_moved_light,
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

    /**
     * The settings of the choice on the screen: a pattern Intensity, Scale and Brightness; a gradient and a solid
     * colour Brightness (a solid colour's swatches and Other colour stand over it); a photo Dim (the side in force)
     * and, before Apply, Blur.
     */
    @NonNull
    static String[] settingsOf(@Nullable final KqBackground.Background background)
    {
        if (background == null)
        {
            return new String[0];
        }
        if (KqBackground.PHOTO.equals(background.kind))
        {
            return new String[]{KqBackground.SETTING_DIM, KqBackground.KEY_BLUR};
        }
        if (KqBackground.PATTERN.equals(background.kind))
        {
            return new String[]{KqBackground.SETTING_INTENSITY, KqBackground.KEY_SCALE,
                                KqBackground.SETTING_BRIGHTNESS};
        }
        if (KqBackground.GRADIENT.equals(background.kind) || KqBackground.SOLID.equals(background.kind))
        {
            return new String[]{KqBackground.SETTING_BRIGHTNESS};
        }
        return new String[0];
    }
}
