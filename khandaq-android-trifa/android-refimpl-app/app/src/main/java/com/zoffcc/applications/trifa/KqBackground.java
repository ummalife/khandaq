package com.zoffcc.applications.trifa;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 16, stage 3, design/DESIGN.md "Chat backgrounds"): the chat wallpapers as the reference
 * tools/appearance/derive.py has them (read_background with a solid colour per side, default_intensity,
 * resolve_background, pattern_alpha, with_alpha, ground_of, gradient_stops, background_samples, tile_coverage,
 * fit_background, fit_both, write_entry, write_background, write_chat_background, reset_chat_background; task 16,
 * stage 3, parts 1 and 2; part 3: stored_samples, drawn_background, named_photos, photos_to_delete, photo_entry and a
 * photo's samples written at Apply), checked against the vectors
 * "backgrounds" of tools/appearance/theme_vectors.json (KqBackgroundTest, KqPhotoTest). A palette is an int[] by role in the order of
 * KqPaletteTokens.ROLES; colours are ARGB ints rounded to 8 bits a channel at every step, as the reference rounds its
 * #rrggbb. The constants are KqBackgroundTokens, written by build.py from tokens.json and patterns.json.
 */
final class KqBackground
{
    static final String NONE = "none";
    static final String SOLID = "solid";
    static final String GRADIENT = "gradient";
    static final String PATTERN = "pattern";
    static final String PHOTO = "photo";
    /** The kinds a client knows, as derive.BACKGROUND_KINDS. */
    static final String[] KINDS = {NONE, SOLID, GRADIENT, PATTERN, PHOTO};
    static final String LINEAR = "linear";
    static final String RADIAL = "radial";

    /** The kinds of a pattern's geometry (KqBackgroundTokens.KIND). */
    static final String TILE = "tile";
    static final String BLOBS = "blobs";
    static final String BANDS = "bands";

    /** The scopes of a wallpaper drawn: a chat's own entry, or the wallpaper of every chat. */
    static final String SCOPE_CHAT = "chat";
    static final String SCOPE_ALL = "all";

    /** The settings the fit moves, by their names in the vectors. */
    static final String SETTING_BRIGHTNESS = "brightness";
    static final String SETTING_INTENSITY = "intensity";
    static final String SETTING_DIM = "dim";

    /** The warning of the fit when nothing more can move: the bubbles blend into the wallpaper. */
    static final String BLENDS = "blends";

    static final String KEY_KIND = "kind";
    static final String KEY_GRADIENT = "gradient";
    static final String KEY_PATTERN = "pattern";
    static final String KEY_INTENSITY = "intensity";
    static final String KEY_SCALE = "scale";
    static final String KEY_BRIGHTNESS = "brightness";
    static final String KEY_COLOUR = "colour";
    static final String KEY_PHOTO = "photo";
    static final String KEY_DIM = "dim";
    static final String KEY_BLUR = "blur";
    static final String KEY_SAMPLES = "samples";
    /** Every field of an entry this version knows: Apply writes those of the kind and keeps the others. */
    static final String[] FIELDS = {KEY_KIND, KEY_GRADIENT, KEY_PATTERN, KEY_INTENSITY, KEY_SCALE, KEY_BRIGHTNESS,
                                    KEY_COLOUR, KEY_PHOTO, KEY_DIM, KEY_BLUR, KEY_SAMPLES};

    private static final Pattern COLOUR = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern PHOTO_ID = Pattern.compile("[0-9a-f]{16}");

    private KqBackground()
    {
    }

    /** A wallpaper as a client draws it: the kind and only the fields of the kind, read and clamped. */
    static final class Background
    {
        @NonNull
        final String kind;
        /** linear or radial (a gradient); null for the other kinds. */
        @Nullable
        final String gradient;
        /** An id of the set (a pattern); null for the other kinds. */
        @Nullable
        final String pattern;
        final double intensity;
        final double scale;
        /** The ground's OKLCH lightness moved by this (a solid, a gradient, a pattern). */
        final double brightness;
        /** A solid's colour on the light side and on the night side, #rrggbb in lower case; null for other kinds. */
        @Nullable
        final String colourLight;
        @Nullable
        final String colourDark;
        /** 16 lower case hex digits (a photo); null for the other kinds. */
        @Nullable
        final String photo;
        final double dimLight;
        final double dimDark;
        final int blur;

        private Background(@NonNull final String kind, @Nullable final String gradient, @Nullable final String pattern,
                           final double intensity, final double scale, final double brightness,
                           @Nullable final String colourLight, @Nullable final String colourDark,
                           @Nullable final String photo, final double dimLight, final double dimDark, final int blur)
        {
            this.kind = kind;
            this.gradient = gradient;
            this.pattern = pattern;
            this.intensity = intensity;
            this.scale = scale;
            this.brightness = brightness;
            this.colourLight = colourLight;
            this.colourDark = colourDark;
            this.photo = photo;
            this.dimLight = dimLight;
            this.dimDark = dimDark;
            this.blur = blur;
        }

        @NonNull
        static Background none()
        {
            return new Background(NONE, null, null, 0, 0, 0, null, null, null, 0, 0, 0);
        }

        @NonNull
        static Background gradient(@NonNull final String gradient, final double brightness)
        {
            return new Background(GRADIENT, gradient, null, 0, 0, brightness, null, null, null, 0, 0, 0);
        }

        @NonNull
        static Background pattern(@NonNull final String pattern, final double intensity, final double scale,
                                  final double brightness)
        {
            return new Background(PATTERN, null, pattern, intensity, scale, brightness, null, null, null, 0, 0, 0);
        }

        /** A solid colour with one colour per side: light, and the night side's (dark and black). */
        @NonNull
        static Background solid(@NonNull final String light, @NonNull final String dark, final double brightness)
        {
            return new Background(SOLID, null, null, 0, 0, brightness, light.toLowerCase(Locale.ROOT),
                                  dark.toLowerCase(Locale.ROOT), null, 0, 0, 0);
        }

        /** A solid colour with one colour for both sides. */
        @NonNull
        static Background solid(@NonNull final String colour, final double brightness)
        {
            return solid(colour, colour, brightness);
        }

        @NonNull
        static Background photo(@NonNull final String photo, final double dimLight, final double dimDark,
                                final int blur)
        {
            return new Background(PHOTO, null, null, 0, 0, 0, null, null, photo, dimLight, dimDark, blur);
        }

        /** This wallpaper with another brightness (a solid, a gradient, a pattern). */
        @NonNull
        Background withBrightness(final double value)
        {
            return new Background(kind, gradient, pattern, intensity, scale, value, colourLight, colourDark, photo,
                                  dimLight, dimDark, blur);
        }

        /** This pattern with another intensity. */
        @NonNull
        Background withIntensity(final double value)
        {
            return new Background(kind, gradient, pattern, value, scale, brightness, colourLight, colourDark, photo,
                                  dimLight, dimDark, blur);
        }

        /** This pattern with another scale. */
        @NonNull
        Background withScale(final double value)
        {
            return new Background(kind, gradient, pattern, intensity, value, brightness, colourLight, colourDark,
                                  photo, dimLight, dimDark, blur);
        }

        /** This photo with another blur (set before Apply only). */
        @NonNull
        Background withBlur(final int value)
        {
            return new Background(kind, gradient, pattern, intensity, scale, brightness, colourLight, colourDark,
                                  photo, dimLight, dimDark, value);
        }

        /** This photo with the dim of a side (light, or dark for the dark and the black side) moved. */
        @NonNull
        Background withDim(@NonNull final String side, final double value)
        {
            final boolean light = AppearanceDocument.VARIANT_LIGHT.equals(side);
            return new Background(kind, gradient, pattern, intensity, scale, brightness, colourLight, colourDark,
                                  photo, light ? value : dimLight, light ? dimDark : value, blur);
        }

        /**
         * This solid with the colour of a side (light, or dark for the dark and the black side) replaced, the other
         * side's kept: Other colour writes the side in force only.
         */
        @NonNull
        Background withColour(@NonNull final String side, @NonNull final String value)
        {
            final boolean light = AppearanceDocument.VARIANT_LIGHT.equals(side);
            final String colour = value.toLowerCase(Locale.ROOT);
            return new Background(kind, gradient, pattern, intensity, scale, brightness, light ? colour : colourLight,
                                  light ? colourDark : colour, photo, dimLight, dimDark, blur);
        }

        /** A solid's colour on a side: light, or the night side's for dark and black; null for the other kinds. */
        @Nullable
        String colour(@NonNull final String side)
        {
            return AppearanceDocument.VARIANT_LIGHT.equals(side) ? colourLight : colourDark;
        }

        /** The dim of a side: light, or dark for the dark and the black side. */
        double dim(@NonNull final String side)
        {
            return AppearanceDocument.VARIANT_LIGHT.equals(side) ? dimLight : dimDark;
        }

        boolean hasBrightness()
        {
            return SOLID.equals(kind) || GRADIENT.equals(kind) || PATTERN.equals(kind);
        }

        /**
         * The fields of the kind in the order read_background returns them: what Apply writes, and what the vectors
         * compare. Numbers are Doubles (the blur an Integer), the dim of a photo a map of light and dark.
         */
        @NonNull
        Map<String, Object> fields()
        {
            final Map<String, Object> out = new LinkedHashMap<>();
            out.put(KEY_KIND, kind);
            switch (kind)
            {
                case SOLID:
                {
                    // Always one colour per side (design/DESIGN.md "A wallpaper for one chat, in detail").
                    final Map<String, Object> colour = new LinkedHashMap<>();
                    colour.put(AppearanceDocument.VARIANT_LIGHT, colourLight);
                    colour.put(AppearanceDocument.VARIANT_DARK, colourDark);
                    out.put(KEY_COLOUR, colour);
                    out.put(KEY_BRIGHTNESS, brightness);
                    break;
                }
                case GRADIENT:
                    out.put(KEY_GRADIENT, gradient);
                    out.put(KEY_BRIGHTNESS, brightness);
                    break;
                case PATTERN:
                    out.put(KEY_PATTERN, pattern);
                    out.put(KEY_INTENSITY, intensity);
                    out.put(KEY_SCALE, scale);
                    out.put(KEY_BRIGHTNESS, brightness);
                    break;
                case PHOTO:
                    out.put(KEY_PHOTO, photo);
                    final Map<String, Object> dim = new LinkedHashMap<>();
                    dim.put(AppearanceDocument.VARIANT_LIGHT, dimLight);
                    dim.put(AppearanceDocument.VARIANT_DARK, dimDark);
                    out.put(KEY_DIM, dim);
                    out.put(KEY_BLUR, blur);
                    break;
                default:
                    break;
            }
            return out;
        }

        @Override
        public boolean equals(final Object other)
        {
            return other instanceof Background && fields().equals(((Background) other).fields());
        }

        @Override
        public int hashCode()
        {
            return fields().hashCode();
        }

        @NonNull
        @Override
        public String toString()
        {
            return fields().toString();
        }
    }

    /** What a conversation draws (resolve_background): the scope of the entry and the wallpaper. */
    static final class Resolved
    {
        @NonNull
        final String scope;
        @NonNull
        final Background background;

        Resolved(@NonNull final String scope, @NonNull final Background background)
        {
            this.scope = scope;
            this.background = background;
        }
    }

    /** A number of a setting rounded to 4 places, half to even from its exact value, as Python's round(x, 4). */
    static double round4(final double value)
    {
        return new BigDecimal(value).setScale(4, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** A number of the document clamped to its range; anything that is not a number reads as the default. */
    private static double number(@Nullable final Object value, @NonNull final double[] range, final double fallback)
    {
        if (!(value instanceof Number))
        {
            return fallback;
        }
        final double number = ((Number) value).doubleValue();
        if (Double.isNaN(number))
        {
            return fallback;
        }
        return Math.max(range[0], Math.min(number, range[1]));
    }

    /** Whether a pattern id is one of the set. */
    static boolean known(@Nullable final Object pattern)
    {
        return indexOf(pattern) >= 0;
    }

    /** The place of a pattern in the set (KqBackgroundTokens.ORDER), or -1. */
    static int indexOf(@Nullable final Object pattern)
    {
        for (int i = 0; i < KqBackgroundTokens.ORDER.length; i++)
        {
            if (KqBackgroundTokens.ORDER[i].equals(pattern))
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * A wallpaper as a client draws it (read_background), read as every stored value: a kind not known, a solid
     * without its colour, a pattern not in the set or a photo without a well formed id read as none; numbers are
     * clamped to their ranges, the rest takes the defaults.
     */
    @NonNull
    static Background read(@Nullable final Object stored)
    {
        final JSONObject entry = stored instanceof JSONObject ? (JSONObject) stored : new JSONObject();
        final Object kindValue = entry.opt(KEY_KIND);
        String kind = NONE;
        for (final String known : KINDS)
        {
            if (known.equals(kindValue))
            {
                kind = known;
            }
        }
        final double brightness = round4(number(entry.opt(KEY_BRIGHTNESS), KqBackgroundTokens.BRIGHTNESS_RANGE,
                                                KqBackgroundTokens.DEFAULT_BRIGHTNESS));
        switch (kind)
        {
            case SOLID:
            {
                // One colour for both sides, or one per side; a side without a well formed colour takes the other's.
                final Object colour = entry.opt(KEY_COLOUR);
                final JSONObject sides = colour instanceof JSONObject ? (JSONObject) colour : null;
                final String light = wellFormed(sides != null ? sides.opt(AppearanceDocument.VARIANT_LIGHT) : colour);
                final String dark = wellFormed(sides != null ? sides.opt(AppearanceDocument.VARIANT_DARK) : colour);
                if (light == null && dark == null)
                {
                    return Background.none();
                }
                return Background.solid(light != null ? light : dark, dark != null ? dark : light, brightness);
            }
            case GRADIENT:
            {
                final Object gradient = entry.opt(KEY_GRADIENT);
                return Background.gradient(RADIAL.equals(gradient) ? RADIAL : LINEAR, brightness);
            }
            case PATTERN:
            {
                final Object pattern = entry.opt(KEY_PATTERN);
                if (!known(pattern))
                {
                    return Background.none();
                }
                return Background.pattern((String) pattern,
                                          round4(number(entry.opt(KEY_INTENSITY), KqBackgroundTokens.INTENSITY_RANGE,
                                                        defaultIntensity((String) pattern))),
                                          round4(number(entry.opt(KEY_SCALE), KqBackgroundTokens.SCALE_RANGE,
                                                        KqBackgroundTokens.DEFAULT_SCALE)), brightness);
            }
            case PHOTO:
            {
                final Object photo = entry.opt(KEY_PHOTO);
                if (!(photo instanceof String) || !PHOTO_ID.matcher((String) photo).matches())
                {
                    return Background.none();
                }
                final Object dim = entry.opt(KEY_DIM);
                final JSONObject sides = dim instanceof JSONObject ? (JSONObject) dim : null;
                final Object light = sides != null ? sides.opt(AppearanceDocument.VARIANT_LIGHT) : dim;
                final Object dark = sides != null ? sides.opt(AppearanceDocument.VARIANT_DARK) : dim;
                return Background.photo((String) photo,
                                        round4(number(light, KqBackgroundTokens.DIM_RANGE,
                                                      KqBackgroundTokens.DEFAULT_DIM_LIGHT)),
                                        round4(number(dark, KqBackgroundTokens.DIM_RANGE,
                                                      KqBackgroundTokens.DEFAULT_DIM_DARK)),
                                        (int) Math.rint(number(entry.opt(KEY_BLUR), KqBackgroundTokens.BLUR_RANGE,
                                                               KqBackgroundTokens.DEFAULT_BLUR)));
            }
            default:
                return Background.none();
        }
    }

    /** A stored colour as #rrggbb in lower case, or null when it is not one. */
    @Nullable
    private static String wellFormed(@Nullable final Object colour)
    {
        return colour instanceof String && COLOUR.matcher((String) colour).matches()
               ? ((String) colour).toLowerCase(Locale.ROOT) : null;
    }

    /**
     * A pattern's intensity when none is set (default_intensity): its own (backgrounds.defaults.pattern-intensity:
     * aurora's shapes cover the view, so they start fainter), else the default of every pattern.
     */
    static double defaultIntensity(@Nullable final String pattern)
    {
        final int at = indexOf(pattern);
        return at >= 0 ? KqBackgroundTokens.DEFAULT_PATTERN_INTENSITY[at] : KqBackgroundTokens.DEFAULT_INTENSITY;
    }

    /**
     * The wallpaper under a conversation (resolve_background): the chat's own entry in `chats` (its key the person's
     * public key or the group's chat id, upper case hex; a stored key matches in any case), else `background`, the
     * wallpaper of every chat, else none.
     */
    @NonNull
    static Resolved resolve(@Nullable final JSONObject document, @Nullable final String chatKey)
    {
        final JSONObject own = chatEntry(document, chatKey);
        if (own != null)
        {
            return new Resolved(SCOPE_CHAT, read(own));
        }
        return new Resolved(SCOPE_ALL, read(document != null ? document.opt(DOC_BACKGROUND) : null));
    }

    /** The chat's own entry as stored (the first spelling of its key whose entry is an object), or null. */
    @Nullable
    private static JSONObject chatEntry(@Nullable final JSONObject document, @Nullable final String chatKey)
    {
        final JSONObject chats = document != null ? document.optJSONObject(DOC_CHATS) : null;
        if (chats != null && chatKey != null && !chatKey.isEmpty())
        {
            final String key = chatKey.toUpperCase(Locale.ROOT);
            final Iterator<String> stored = chats.keys();
            while (stored.hasNext())
            {
                final String name = stored.next();
                final Object entry = chats.opt(name);
                if (name.toUpperCase(Locale.ROOT).equals(key) && entry instanceof JSONObject)
                {
                    return (JSONObject) entry;
                }
            }
        }
        return null;
    }

    /** The entry a conversation draws as stored: the chat's own, else `background`; null when it is not an object. */
    @Nullable
    static JSONObject entryOf(@Nullable final JSONObject document, @Nullable final String chatKey)
    {
        final JSONObject own = chatEntry(document, chatKey);
        if (own != null)
        {
            return own;
        }
        final Object every = document != null ? document.opt(DOC_BACKGROUND) : null;
        return every instanceof JSONObject ? (JSONObject) every : null;
    }

    // ---- your photo (part 3, design/DESIGN.md "Your photo") ----

    /** A file of the folder that holds a photo: its id and ".jpg". */
    static final String PHOTO_SUFFIX = ".jpg";

    /** Whether a text is a photo's id: 16 lower case hex digits. */
    static boolean isPhotoId(@Nullable final String id)
    {
        return id != null && PHOTO_ID.matcher(id).matches();
    }

    /**
     * The samples a photo entry keeps (stored_samples): exactly two well formed #rrggbb, lower cased; anything else is
     * null, and the screen takes them again from the file.
     */
    @Nullable
    static String[] storedSamples(@Nullable final Object entry)
    {
        final Object samples = entry instanceof JSONObject ? ((JSONObject) entry).opt(KEY_SAMPLES) : null;
        if (!(samples instanceof JSONArray) || ((JSONArray) samples).length() != 2)
        {
            return null;
        }
        final String[] out = new String[2];
        for (int i = 0; i < 2; i++)
        {
            final String colour = wellFormed(((JSONArray) samples).opt(i));
            if (colour == null)
            {
                return null;
            }
            out[i] = colour;
        }
        return out;
    }

    /**
     * What a conversation draws (drawn_background): {@link #resolve}, with a photo whose file is not among
     * {@code photos} (the ids of the files in the profile's folder) drawn as none in the same scope; its entry stays.
     */
    @NonNull
    static Resolved drawn(@Nullable final JSONObject document, @Nullable final String chatKey,
                          @NonNull final Collection<String> photos)
    {
        final Resolved out = resolve(document, chatKey);
        if (PHOTO.equals(out.background.kind) && !photos.contains(out.background.photo))
        {
            return new Resolved(out.scope, Background.none());
        }
        return out;
    }

    /** The ids of the photos a document's entries name (named_photos): `background` and every entry of `chats`. */
    @NonNull
    static Set<String> namedPhotos(@Nullable final JSONObject document)
    {
        final Set<String> out = new TreeSet<>();
        if (document == null)
        {
            return out;
        }
        final List<Object> entries = new ArrayList<>();
        entries.add(document.opt(DOC_BACKGROUND));
        final JSONObject chats = document.optJSONObject(DOC_CHATS);
        if (chats != null)
        {
            final Iterator<String> names = chats.keys();
            while (names.hasNext())
            {
                entries.add(chats.opt(names.next()));
            }
        }
        for (final Object entry : entries)
        {
            if (entry instanceof JSONObject)
            {
                final Background read = read(entry);
                if (PHOTO.equals(read.kind))
                {
                    out.add(read.photo);
                }
            }
        }
        return out;
    }

    /**
     * The sweep (photos_to_delete): of the names in the profile's folder, every one that is not "<id>.jpg" for an id
     * the document names, sorted: a replaced or reset photo, a deleted chat's, every one after Restore default
     * appearance, a partial write, anything else.
     */
    @NonNull
    static List<String> photosToDelete(@Nullable final JSONObject document, @NonNull final Collection<String> names)
    {
        final Set<String> keep = new HashSet<>();
        for (final String photo : namedPhotos(document))
        {
            keep.add(photo + PHOTO_SUFFIX);
        }
        final List<String> out = new ArrayList<>();
        for (final String name : names)
        {
            if (!keep.contains(name))
            {
                out.add(name);
            }
        }
        Collections.sort(out);
        return out;
    }

    /**
     * The entry a newly chosen photo starts as (photo_entry): its id, the dim of the photo it replaces on the same
     * screen (else the defaults), blur 0. Its samples go beside it (Apply writes them).
     */
    @NonNull
    static Background photoEntry(@NonNull final String photo, @Nullable final Background replaced)
    {
        double light = KqBackgroundTokens.DEFAULT_DIM_LIGHT;
        double dark = KqBackgroundTokens.DEFAULT_DIM_DARK;
        if (replaced != null && PHOTO.equals(replaced.kind))
        {
            light = replaced.dimLight;
            dark = replaced.dimDark;
        }
        return Background.photo(photo, light, dark, (int) KqBackgroundTokens.DEFAULT_BLUR);
    }

    // ---- the colours of a wallpaper ----

    /** The alpha of a pattern's ink at an intensity (pattern_alpha). */
    static double patternAlpha(final double intensity)
    {
        return KqBackgroundTokens.INK_BASE + KqBackgroundTokens.INK_PER_INTENSITY * intensity;
    }

    /** A colour at an alpha (with_alpha): its alpha replaced by the alpha rounded to 8 bits. */
    @ColorInt
    static int withAlpha(@ColorInt final int colour, final double alpha)
    {
        final int a = (int) Math.max(0, Math.min(255, Math.rint(alpha * 255)));
        return (a << 24) | (colour & 0xffffff);
    }

    /** The ground a wallpaper stands on (ground_of): chat-ground, its OKLCH lightness moved by the brightness. */
    @ColorInt
    static int groundOf(@ColorInt final int chatGround, final double brightness)
    {
        if (brightness == 0)
        {
            return chatGround;
        }
        final double[] lch = KqDerive.oklch(chatGround);
        return KqDerive.fromOklch(lch[0] + brightness, lch[1], lch[2]);
    }

    /** The ground of a palette (groundOf its chat-ground). */
    @ColorInt
    static int groundOf(@NonNull final int[] palette, final double brightness)
    {
        return groundOf(palette[KqDerive.index("chat-ground")], brightness);
    }

    /** The separation of the warning "blends": what both bubbles keep from every colour of a wallpaper. */
    static double blendsGap()
    {
        for (int r = 0; r < KqDeriveTokens.SEPARATION_WARNING.length; r++)
        {
            if (BLENDS.equals(KqDeriveTokens.SEPARATION_WARNING[r]))
            {
                return KqDeriveTokens.SEPARATION_MIN[r];
            }
        }
        throw new IllegalStateException("no separation rule " + BLENDS);
    }

    /** Whether both bubbles stand at least the separation of "blends" from every colour (_apart). */
    static boolean apart(@NonNull final int[] palette, @NonNull final int[] colours)
    {
        final double least = blendsGap();
        for (final String bubble : new String[]{"bubble-own", "bubble-other"})
        {
            final int fill = palette[KqDerive.index(bubble)];
            for (final int colour : colours)
            {
                if (KqDerive.distance(fill, colour) < least - 1e-9)
                {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The two stops of a gradient (gradient_stops): the ground, and the ground in the hue of our bubble (of the
     * accent when our bubble has next to no colour) at its own lightness, with the chroma GRADIENT_CHROMA less
     * GRADIENT_CHROMA_STEP at a time until both bubbles stand apart from it; the ground twice when none does. A ground
     * of lightness 0 (the black side) gives black twice.
     */
    @NonNull
    static int[] gradientStops(@NonNull final int[] palette, final double brightness)
    {
        final int ground = groundOf(palette, brightness);
        final double lightness = KqDerive.oklch(ground)[0];
        final double[] own = KqDerive.oklch(palette[KqDerive.index("bubble-own")]);
        final double hue = own[1] >= 0.01 ? own[2] : KqDerive.oklch(palette[KqDerive.index("accent")])[2];
        double chroma = KqBackgroundTokens.GRADIENT_CHROMA;
        while (chroma > 1e-9)
        {
            final int stop = KqDerive.fromOklch(lightness, chroma, hue);
            if (apart(palette, new int[]{stop}))
            {
                return new int[]{ground, stop};
            }
            chroma = round4(chroma - KqBackgroundTokens.GRADIENT_CHROMA_STEP);
        }
        return new int[]{ground, ground};
    }

    /**
     * The share of a tile its strokes and dots cover at a scale (tile_coverage): the strokes keep their width, so they
     * cover their share at scale 1 over the scale; the dots grow with the tile. At most 1.
     */
    static double tileCoverage(final int pattern, final double scale)
    {
        final double[] coverage = KqBackgroundTokens.COVERAGE[pattern];
        return Math.min(1.0, coverage[0] / scale + coverage[1]);
    }

    /**
     * The colours a wallpaper shows under the log (background_samples), which the bubbles must stand apart from: the
     * ground of none and of a solid; the stops of a gradient; a pattern's ground and its ink laid over it (a tile's
     * mean, the ink at its alpha times the share of the tile it covers; a third of a blob's soft middle; the bands
     * where all of them stack); a photo's two samples under chat-ground at the dim of the side.
     */
    @NonNull
    static int[] samples(@NonNull final int[] palette, @NonNull final Background background,
                         @NonNull final String side, @Nullable final int[] photoSamples)
    {
        switch (background.kind)
        {
            case SOLID:
                return new int[]{groundOf(KqDerive.parse(background.colour(side)), background.brightness)};
            case GRADIENT:
                return gradientStops(palette, background.brightness);
            case PATTERN:
            {
                final int ground = groundOf(palette, background.brightness);
                final int at = indexOf(background.pattern);
                final String kind = KqBackgroundTokens.KIND[at];
                double alpha = patternAlpha(background.intensity);
                if (TILE.equals(kind))
                {
                    // A stroke is thinner than any text: a bubble stands on the tile's mean, not on one stroke.
                    alpha *= tileCoverage(at, background.scale);
                }
                else if (BLOBS.equals(kind))
                {
                    // A shape takes the soft share of the alpha, as the waves do, and fades linearly from its middle
                    // to its edge: its mean is a third of the middle.
                    alpha *= KqBackgroundTokens.INK_SOFT * KqBackgroundTokens.BLOB_MEAN;
                }
                else
                {
                    final double soft = alpha * KqBackgroundTokens.INK_SOFT;
                    alpha = 1 - Math.pow(1 - soft, KqBackgroundTokens.BANDS[at].length);
                }
                final String[] inks = BLOBS.equals(kind) ? new String[]{"bubble-own", "mark-seen"}
                                                         : new String[]{"ink-3"};
                final int[] out = new int[inks.length + 1];
                out[0] = ground;
                for (int i = 0; i < inks.length; i++)
                {
                    out[i + 1] = KqContrast.composite(withAlpha(palette[KqDerive.index(inks[i])], alpha), ground);
                }
                return out;
            }
            case PHOTO:
            {
                final int veil = withAlpha(palette[KqDerive.index("chat-ground")], background.dim(side));
                final int[] given = photoSamples != null ? photoSamples : new int[0];
                final int[] out = new int[given.length];
                for (int i = 0; i < given.length; i++)
                {
                    out[i] = KqContrast.composite(veil, given[i]);
                }
                return out;
            }
            default:
                return new int[]{palette[KqDerive.index("chat-ground")]};
        }
    }

    // ---- the fit ----

    /**
     * A setting the fit moved, from the person's value to the one drawn; for the fit of both sides, the sides that
     * blended when it began to move (light, dark or black), in that order.
     */
    static final class Moved
    {
        @NonNull
        final String setting;
        final double from;
        final double to;
        @NonNull
        final List<String> sides;

        Moved(@NonNull final String setting, final double from, final double to, @NonNull final List<String> sides)
        {
            this.setting = setting;
            this.from = from;
            this.to = to;
            this.sides = Collections.unmodifiableList(new ArrayList<>(sides));
        }

        @NonNull
        @Override
        public String toString()
        {
            return setting + " " + from + " -> " + to + " " + sides;
        }
    }

    /**
     * A warning of the fit: "blends"; for the fit of both sides, the sides that still blend. A solid colour's carries
     * the fix of the ground seed (or none): {@link #fix} for one side, {@link #fixes} by side for both.
     */
    static final class Warning
    {
        @NonNull
        final String code;
        @Nullable
        final Integer fix;
        @NonNull
        final List<String> sides;
        @Nullable
        final Map<String, Integer> fixes;

        Warning(@NonNull final String code, @Nullable final Integer fix, @NonNull final List<String> sides,
                @Nullable final Map<String, Integer> fixes)
        {
            this.code = code;
            this.fix = fix;
            this.sides = Collections.unmodifiableList(new ArrayList<>(sides));
            this.fixes = fixes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(fixes));
        }
    }

    /** What the fit draws, what it moved in that order, and its warnings. */
    static final class Fit
    {
        @NonNull
        final Background background;
        @NonNull
        final List<Moved> moved;
        @NonNull
        final List<Warning> warnings;

        Fit(@NonNull final Background background, @NonNull final List<Moved> moved,
            @NonNull final List<Warning> warnings)
        {
            this.background = background;
            this.moved = Collections.unmodifiableList(moved);
            this.warnings = Collections.unmodifiableList(warnings);
        }
    }

    /** One step of a setting towards {@code until}, rounded to 4 places and never past it (fit_background's move). */
    private static double step(final double value, final double step, final double until, final double start)
    {
        final double next = round4(until > value ? value + step : value - step);
        return until > start ? Math.min(next, until) : Math.max(next, until);
    }

    /**
     * Keeps both bubbles apart from a wallpaper (fit_background): when they blend, a ground's brightness goes back
     * towards 0 first (BRIGHTNESS_STEP at a time), then a pattern loses intensity (INTENSITY_STEP) or a photo gains dim
     * on the side drawn (DIM_STEP, up to the top of its range). {@code side} is light, dark or black; the warning
     * "blends" stays when nothing more can move, a solid colour's with the fix of the ground seed over {@code seeds}
     * (the seeds of the side the palette was derived from; Air's when null).
     */
    @NonNull
    static Fit fit(@NonNull final int[] palette, @NonNull final Background background, @NonNull final String side,
                   @Nullable final int[] photoSamples, @Nullable final KqDerive.Seeds seeds)
    {
        Background drawn = background;
        final List<Moved> moved = new ArrayList<>();
        if (drawn.hasBrightness() && drawn.brightness != 0)
        {
            final double start = drawn.brightness;
            double value = start;
            while (!apart(palette, samples(palette, drawn, side, photoSamples)) && value != 0.0)
            {
                value = step(value, KqBackgroundTokens.BRIGHTNESS_STEP, 0.0, start);
                drawn = drawn.withBrightness(value);
            }
            if (value != start)
            {
                moved.add(new Moved(SETTING_BRIGHTNESS, start, value, Collections.emptyList()));
            }
        }
        if (PATTERN.equals(drawn.kind))
        {
            final double start = drawn.intensity;
            double value = start;
            while (!apart(palette, samples(palette, drawn, side, photoSamples)) && value != 0.0)
            {
                value = step(value, KqBackgroundTokens.INTENSITY_STEP, 0.0, start);
                drawn = drawn.withIntensity(value);
            }
            if (value != start)
            {
                moved.add(new Moved(SETTING_INTENSITY, start, value, Collections.emptyList()));
            }
        }
        else if (PHOTO.equals(drawn.kind))
        {
            final double top = KqBackgroundTokens.DIM_RANGE[1];
            final double start = drawn.dim(side);
            double value = start;
            while (!apart(palette, samples(palette, drawn, side, photoSamples)) && value != top)
            {
                value = step(value, KqBackgroundTokens.DIM_STEP, top, start);
                drawn = drawn.withDim(side, value);
            }
            if (value != start)
            {
                moved.add(new Moved(SETTING_DIM, start, value, Collections.emptyList()));
            }
        }
        final List<Warning> warnings = new ArrayList<>();
        if (!apart(palette, samples(palette, drawn, side, photoSamples)))
        {
            final Integer fix = SOLID.equals(drawn.kind) ? solidFix(drawn, side, seeds) : null;
            warnings.add(new Warning(BLENDS, fix, Collections.emptyList(), null));
        }
        return new Fit(drawn, moved, warnings);
    }

    /** The sides of {@code palettes} that blend with a wallpaper, in the order light, dark, black. */
    @NonNull
    static List<String> blending(@NonNull final Map<String, int[]> palettes, @NonNull final Background background,
                                 @Nullable final int[] photoSamples, @Nullable final List<String> only)
    {
        final List<String> out = new ArrayList<>();
        for (final String side : only != null ? only : sidesOf(palettes))
        {
            final int[] palette = palettes.get(side);
            if (palette != null && !apart(palette, samples(palette, background, side, photoSamples)))
            {
                out.add(side);
            }
        }
        return out;
    }

    /** The sides of a map of palettes in the order of the variants: light, dark, black. */
    @NonNull
    static List<String> sidesOf(@NonNull final Map<String, int[]> palettes)
    {
        final List<String> out = new ArrayList<>();
        for (final String side : new String[]{AppearanceDocument.VARIANT_LIGHT, AppearanceDocument.VARIANT_DARK,
                                              AppearanceDocument.VARIANT_BLACK})
        {
            if (palettes.containsKey(side))
            {
                out.add(side);
            }
        }
        return out;
    }

    /** How fitBoth reads and moves one setting of the wallpaper drawn. */
    private interface Setting
    {
        double get(@NonNull Background drawn);

        @NonNull
        Background put(@NonNull Background drawn, double value);
    }

    /**
     * What Apply writes (fit_both): the entry keeps one brightness and one intensity for both sides, so the fit runs
     * on the light side and the night side in force (dark, or black) at once: a shared setting moves until the bubbles
     * stand apart on every side, the brightness first, then the intensity; a photo's dim moves on each side by itself.
     * {@code palettes} by side ("light" and "dark" or "black"); {@code seeds} the same keys, the seeds each palette was
     * derived from (for the fix of a solid colour; Air's of the side when missing). Each move carries the sides that
     * blended when it began; the warning "blends" the sides that still blend.
     */
    @NonNull
    static Fit fitBoth(@NonNull final Map<String, int[]> palettes, @NonNull final Background background,
                       @Nullable final int[] photoSamples, @Nullable final Map<String, KqDerive.Seeds> seeds)
    {
        final Background[] drawn = {background};
        final List<Moved> moved = new ArrayList<>();
        final List<String> variants = sidesOf(palettes);
        if (drawn[0].hasBrightness() && drawn[0].brightness != 0)
        {
            shift(palettes, drawn, photoSamples, moved, SETTING_BRIGHTNESS, KqBackgroundTokens.BRIGHTNESS_STEP, 0.0,
                  null, new Setting()
                    {
                        @Override
                        public double get(@NonNull final Background at)
                        {
                            return at.brightness;
                        }

                        @NonNull
                        @Override
                        public Background put(@NonNull final Background at, final double value)
                        {
                            return at.withBrightness(value);
                        }
                    });
        }
        if (PATTERN.equals(drawn[0].kind))
        {
            shift(palettes, drawn, photoSamples, moved, SETTING_INTENSITY, KqBackgroundTokens.INTENSITY_STEP, 0.0,
                  null, new Setting()
                    {
                        @Override
                        public double get(@NonNull final Background at)
                        {
                            return at.intensity;
                        }

                        @NonNull
                        @Override
                        public Background put(@NonNull final Background at, final double value)
                        {
                            return at.withIntensity(value);
                        }
                    });
        }
        else if (PHOTO.equals(drawn[0].kind))
        {
            for (final String variant : variants)
            {
                shift(palettes, drawn, photoSamples, moved, SETTING_DIM, KqBackgroundTokens.DIM_STEP,
                      KqBackgroundTokens.DIM_RANGE[1], Collections.singletonList(variant), new Setting()
                        {
                            @Override
                            public double get(@NonNull final Background at)
                            {
                                return at.dim(variant);
                            }

                            @NonNull
                            @Override
                            public Background put(@NonNull final Background at, final double value)
                            {
                                return at.withDim(variant, value);
                            }
                        });
            }
        }
        final List<Warning> warnings = new ArrayList<>();
        final List<String> left = blending(palettes, drawn[0], photoSamples, null);
        if (!left.isEmpty())
        {
            Map<String, Integer> fixes = null;
            if (SOLID.equals(drawn[0].kind))
            {
                fixes = new LinkedHashMap<>();
                for (final String variant : left)
                {
                    fixes.put(variant, solidFix(drawn[0], variant, seeds != null ? seeds.get(variant) : null));
                }
            }
            warnings.add(new Warning(BLENDS, null, left, fixes));
        }
        return new Fit(drawn[0], moved, warnings);
    }

    /**
     * The Fix of a solid colour on a side that blends (fit_background, fit_both): the fix of the ground seed of Your
     * colours with the solid's colour of that side as the ground, over {@code seeds} (the seeds the side's palette was
     * derived from; Air's of the side when null). Null when no lightness clears it.
     */
    @Nullable
    static Integer solidFix(@NonNull final Background solid, @NonNull final String side,
                            @Nullable final KqDerive.Seeds seeds)
    {
        final String colour = solid.colour(side);
        if (colour == null)
        {
            return null;
        }
        final KqDerive.Seeds base = seeds != null ? seeds : KqDerive.Seeds.of(KqPaletteTokens.THEMES[0], side);
        final Map<String, Integer> ground = new LinkedHashMap<>();
        ground.put(KqDerive.SEED_GROUND, KqDerive.parse(colour));
        return KqDerive.fix(base.with(ground), side, KqDerive.SEED_GROUND);
    }

    /** One shared setting moved towards {@code until} while a side of {@code only} (all when null) blends. */
    private static void shift(@NonNull final Map<String, int[]> palettes, @NonNull final Background[] drawn,
                              @Nullable final int[] photoSamples, @NonNull final List<Moved> moved,
                              @NonNull final String name, final double step, final double until,
                              @Nullable final List<String> only, @NonNull final Setting setting)
    {
        final double start = setting.get(drawn[0]);
        final List<String> sides = blending(palettes, drawn[0], photoSamples, only);
        double value = start;
        while (!blending(palettes, drawn[0], photoSamples, only).isEmpty() && value != until)
        {
            value = step(value, step, until, start);
            drawn[0] = setting.put(drawn[0], value);
        }
        if (value != start)
        {
            moved.add(new Moved(name, start, value, sides));
        }
    }

    // ---- what Apply and Reset for this chat write ----

    /** The key of the wallpaper of every chat in the document, and of the map of the chats' own. */
    static final String DOC_BACKGROUND = "background";
    static final String DOC_CHATS = "chats";

    /** Whether a key of an entry is one this version knows (derive.KNOWN_ENTRY_KEYS). */
    static boolean isField(@NonNull final String key)
    {
        for (final String field : FIELDS)
        {
            if (field.equals(key))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * What Apply writes for a wallpaper (write_entry): the fields of the chosen kind, and every key of the stored entry
     * this version does not know, as it was; the known fields of another kind go. A colour per side and a photo's dim
     * are objects of light and dark.
     */
    @NonNull
    static JSONObject writeEntry(@Nullable final Object stored, @NonNull final Background chosen)
    {
        return writeEntry(stored, chosen, null);
    }

    /**
     * As {@link #writeEntry(Object, Background)}, a photo with its samples (two #rrggbb, kept in the entry at Apply;
     * none for the other kinds, nor when null).
     */
    @NonNull
    static JSONObject writeEntry(@Nullable final Object stored, @NonNull final Background chosen,
                                 @Nullable final String[] samples)
    {
        final JSONObject out = new JSONObject();
        if (stored instanceof JSONObject)
        {
            final JSONObject entry = (JSONObject) stored;
            final Iterator<String> keys = entry.keys();
            while (keys.hasNext())
            {
                final String key = keys.next();
                if (!isField(key))
                {
                    put(out, key, entry.opt(key));
                }
            }
        }
        for (final Map.Entry<String, Object> field : chosen.fields().entrySet())
        {
            final Object value = field.getValue();
            put(out, field.getKey(), value instanceof Map ? new JSONObject((Map<?, ?>) value) : value);
        }
        if (PHOTO.equals(chosen.kind) && samples != null && samples.length == 2)
        {
            final JSONArray kept = new JSONArray();
            kept.put(samples[0].toLowerCase(Locale.ROOT));
            kept.put(samples[1].toLowerCase(Locale.ROOT));
            put(out, KEY_SAMPLES, kept);
        }
        return out;
    }

    /** The screen of every chat applies (write_background): `background` as writeEntry says, the rest as it was. */
    @NonNull
    static JSONObject writeBackground(@Nullable final JSONObject document, @NonNull final Background chosen)
    {
        return writeBackground(document, chosen, null);
    }

    /** As {@link #writeBackground(JSONObject, Background)}, a photo with its samples. */
    @NonNull
    static JSONObject writeBackground(@Nullable final JSONObject document, @NonNull final Background chosen,
                                      @Nullable final String[] samples)
    {
        final JSONObject doc = copyOf(document);
        put(doc, DOC_BACKGROUND, writeEntry(doc.opt(DOC_BACKGROUND), chosen, samples));
        return doc;
    }

    /**
     * A chat's screen applies (write_chat_background): its entry in `chats` under the key in upper case, any other
     * spelling of the key gone (the entry under the upper case spelling, else the first, gives the keys kept), the rest
     * of the document as it was. A `chats` that is not an object becomes one.
     */
    @NonNull
    static JSONObject writeChatBackground(@Nullable final JSONObject document, @NonNull final String chatKey,
                                          @NonNull final Background chosen)
    {
        return writeChatBackground(document, chatKey, chosen, null);
    }

    /** As {@link #writeChatBackground(JSONObject, String, Background)}, a photo with its samples. */
    @NonNull
    static JSONObject writeChatBackground(@Nullable final JSONObject document, @NonNull final String chatKey,
                                          @NonNull final Background chosen, @Nullable final String[] samples)
    {
        final JSONObject doc = copyOf(document);
        final Object kept = doc.opt(DOC_CHATS);
        final JSONObject chats = kept instanceof JSONObject ? (JSONObject) kept : new JSONObject();
        final String key = chatKey.toUpperCase(Locale.ROOT);
        Object stored = null;
        for (final String name : spellings(chats, key))
        {
            final Object entry = chats.remove(name);
            if (entry instanceof JSONObject && (stored == null || name.equals(key)))
            {
                stored = entry;
            }
        }
        put(chats, key, writeEntry(stored, chosen, samples));
        put(doc, DOC_CHATS, chats);
        return doc;
    }

    /**
     * Reset for this chat (reset_chat_background): every spelling of the chat's key leaves `chats`; an empty `chats`
     * stays an empty object, a document without one gets none.
     */
    @NonNull
    static JSONObject resetChatBackground(@Nullable final JSONObject document, @NonNull final String chatKey)
    {
        final JSONObject doc = copyOf(document);
        final Object kept = doc.opt(DOC_CHATS);
        if (kept instanceof JSONObject)
        {
            final JSONObject chats = (JSONObject) kept;
            for (final String name : spellings(chats, chatKey.toUpperCase(Locale.ROOT)))
            {
                chats.remove(name);
            }
        }
        return doc;
    }

    /** The names of `chats` that are a spelling of a key in upper case, in their order. */
    @NonNull
    private static List<String> spellings(@NonNull final JSONObject chats, @NonNull final String key)
    {
        final List<String> out = new ArrayList<>();
        final Iterator<String> names = chats.keys();
        while (names.hasNext())
        {
            final String name = names.next();
            if (name.toUpperCase(Locale.ROOT).equals(key))
            {
                out.add(name);
            }
        }
        return out;
    }

    /** A deep copy of a document; an empty one for none. */
    @NonNull
    private static JSONObject copyOf(@Nullable final JSONObject document)
    {
        if (document == null)
        {
            return new JSONObject();
        }
        try
        {
            return new JSONObject(document.toString());
        }
        catch (JSONException e)
        {
            throw new IllegalStateException(e);
        }
    }

    private static void put(@NonNull final JSONObject into, @NonNull final String key, @Nullable final Object value)
    {
        try
        {
            into.put(key, value);
        }
        catch (JSONException e)
        {
            throw new IllegalStateException(e);
        }
    }
}
