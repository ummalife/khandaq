package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail"): the port of
 * tools/appearance/exchange.py, against every vector of exchange_vectors.json. A look is what a person carries from
 * one device to another: the portable keys of the appearance document (mode, theme, black, custom, background,
 * density, type), never the per-chat map. A file holds it as readable JSON with the picture of a photo wallpaper only
 * when the person includes it; a link (and its QR code) holds it in compact JSON, base64url, as kind "a" of the link
 * envelope (docs/LINKS.md), never a picture.
 * <p>
 * A look is held as exchange.py holds it: a map in the key order of the reference, its values strings, Booleans,
 * Doubles (an Integer for the blur), maps, and null for none. Everything read is untrusted input, read in the order of
 * the reference, the first refusal deciding: a size cap before anything is decoded, a nesting cap before anything is
 * parsed, strict UTF-8 without a byte order mark, JSON as Python's json.loads reads it (the last of two equal keys
 * wins, a whole number apart from a decimal one, NaN and Infinity refused) by a reader of its own, known keys only,
 * each of its type and in its range of tokens.json, a name this version does not have "newer". Nothing derived is
 * read: the device derives the palette from the seeds.
 * <p>
 * Nothing here logs: a caller says at most the step, the code of a refusal and a size in bytes (design/DESIGN.md
 * "Privacy").
 */
final class KqExchange
{
    static final String FORMAT = "khandaq-appearance";
    static final int VERSION = 1;
    /**
     * Task 56 (design/DESIGN.md "Colours of the whole app"): a file whose custom holds seeds of the whole app only, and
     * none of the conversation's, is version 2, so that a client that knows only the conversation's seeds refuses it as
     * newer (update the app), not as damaged. A file is read up to this version; a link and a document stay at VERSION.
     */
    static final int APP_ONLY_VERSION = 2;
    static final String LINK_KIND = "a";
    static final int LINK_VERSION = 1;
    /** The name a file is saved under ends so; the content decides what it is when it is read. */
    static final String EXTENSION = ".khandaq-appearance";
    /** The MIME type of the system's "save as": never JSON's, which a provider may follow with ".json". */
    static final String MIME = "application/octet-stream";

    // ---- the limits, tokens.json "exchange" (KqExchangeTest compares them with the tokens) ----

    /** A file above this is refused before anything is decoded: the largest photo in base64 and a look. */
    static final int FILE_MAX_BYTES = 2162688;
    /** Nesting deeper than this, counted over the bytes outside strings, is refused before any parser runs. */
    static final int DEPTH_MAX = 6;
    /** The decoded payload of a link is at most this. */
    static final int LINK_PAYLOAD_MAX_BYTES = 1500;
    /** A link is shown as a QR code up to this many characters (version 20 at error correction M, byte mode). */
    static final int LINK_QR_MAX_CHARS = 660;

    // ---- the ranges of the text settings, tokens.json "type-scale" (as doubles: the floats of KqTypeScale are not) ----

    static final double MESSAGE_MIN = 0.8;
    static final double MESSAGE_MAX = 2.0;
    static final double MESSAGE_STEP = 0.05;
    static final double INTERFACE_MIN = 0.85;
    static final double INTERFACE_MAX = 1.5;
    static final double INTERFACE_STEP = 0.05;

    // ---- the codes of a refusal (a file; a link keeps the codes of docs/LINKS.md for its envelope) ----

    static final String TOO_LARGE = "too_large";
    static final String NOT_APPEARANCE = "not_appearance";
    static final String DAMAGED = "damaged";
    static final String NEWER = "newer";
    static final String PHOTO = "photo";

    static final String KEY_FORMAT = "format";
    static final String KEY_VERSION = "version";
    static final String KEY_MODE = "mode";
    static final String KEY_THEME = "theme";
    static final String KEY_BLACK = "black";
    static final String KEY_CUSTOM = "custom";
    static final String KEY_BACKGROUND = "background";
    static final String KEY_DENSITY = "density";
    static final String KEY_TYPE = "type";
    static final String KEY_PICTURE = "picture";
    static final String KEY_BASE = "base";
    static final String KEY_LIGHT = "light";
    static final String KEY_DARK = "dark";
    static final String KEY_MESSAGE = "message";
    static final String KEY_INTERFACE = "interface";
    static final String KEY_WEIGHT = "weight";
    static final String KEY_SPACING = "spacing";
    static final String KEY_FAMILIES = "families";
    static final String KEY_LATIN = "latin";
    static final String KEY_ARABIC = "arabic";

    static final List<String> MODES = Collections.unmodifiableList(
            Arrays.asList(AppearanceDocument.MODE_SYSTEM, AppearanceDocument.MODE_LIGHT, AppearanceDocument.MODE_DARK));
    static final List<String> DENSITIES = Collections.unmodifiableList(
            Arrays.asList(AppearanceDocument.DENSITY_REGULAR, AppearanceDocument.DENSITY_COMPACT));
    static final List<String> WEIGHTS = Collections.unmodifiableList(
            Arrays.asList(AppearanceDocument.WEIGHT_REGULAR, AppearanceDocument.WEIGHT_HEAVIER));
    static final List<String> SPACINGS = Collections.unmodifiableList(Arrays.asList("compact", "normal", "relaxed"));
    static final List<String> LATIN_FACES = Collections.unmodifiableList(
            Arrays.asList(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_SYSTEM));
    static final List<String> ARABIC_FACES = Collections.unmodifiableList(
            Arrays.asList(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_NASKH, AppearanceDocument.FACE_SYSTEM));
    static final List<String> GRADIENTS = Collections.unmodifiableList(
            Arrays.asList(KqBackground.LINEAR, KqBackground.RADIAL));
    /** The keys of `type` a look replaces as a whole; the others of the device's document stay. */
    private static final List<String> TEXT_KEYS = Collections.unmodifiableList(
            Arrays.asList(KEY_MESSAGE, KEY_INTERFACE, KEY_WEIGHT, KEY_SPACING, KEY_FAMILIES));

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern BASE64 = Pattern.compile("[A-Za-z0-9+/]*={0,2}");
    /** Python refuses a whole number of more digits than this (sys.int_info.default_max_str_digits). */
    private static final int MOST_INT_DIGITS = 4300;

    private KqExchange()
    {
    }

    /** A file or a link that is not imported: code is too_large, not_appearance, damaged, newer or photo. */
    static final class Refused extends Exception
    {
        @NonNull
        final String code;
        @Nullable
        final String detail;

        Refused(@NonNull final String code, @Nullable final String detail)
        {
            super(code);
            this.code = code;
            this.detail = detail;
        }

        @Override
        public synchronized Throwable fillInStackTrace()
        {
            // A refusal is an answer, not a fault: no stack to walk.
            return this;
        }
    }

    /** What reading a file or a link gives: the look and its picture, or the code of a refusal. */
    static final class Read
    {
        final boolean ok;
        @Nullable
        final String code;
        @Nullable
        final String detail;
        @Nullable
        final Map<String, Object> look;
        /** The JPEG of a photo wallpaper that came with a file, checked but not decoded yet; null without one. */
        @Nullable
        final byte[] picture;

        private Read(final boolean ok, @Nullable final String code, @Nullable final String detail,
                     @Nullable final Map<String, Object> look, @Nullable final byte[] picture)
        {
            this.ok = ok;
            this.code = code;
            this.detail = detail;
            this.look = look;
            this.picture = picture;
        }

        @NonNull
        static Read look(@NonNull final Map<String, Object> look, @Nullable final byte[] picture)
        {
            return new Read(true, null, null, look, picture);
        }

        @NonNull
        static Read refused(@Nullable final String code, @Nullable final String detail)
        {
            return new Read(false, code, detail, null, null);
        }
    }

    // ---- numbers as the link writes them ----

    /**
     * A number of a compact look (number_text): the double with four decimals, rounded half to even from its exact
     * value as printf "%.4f" is in Python, then its trailing zeros and point taken off; "-0" as "0".
     */
    @NonNull
    static String numberText(final double value)
    {
        String text = new BigDecimal(value).setScale(4, RoundingMode.HALF_EVEN).toPlainString();
        if (text.indexOf('.') >= 0)
        {
            int end = text.length();
            while (end > 0 && text.charAt(end - 1) == '0')
            {
                end--;
            }
            if (end > 0 && text.charAt(end - 1) == '.')
            {
                end--;
            }
            text = text.substring(0, end);
        }
        return text.isEmpty() || "-0".equals(text) ? "0" : text;
    }

    /**
     * The compact JSON of a look (compact_json): keys in the order given, no spaces, numbers by {@link #numberText},
     * strings as JSON writes them in ASCII.
     */
    @NonNull
    static String compactJson(@Nullable final Object value)
    {
        final StringBuilder out = new StringBuilder();
        compact(out, value);
        return out.toString();
    }

    private static void compact(@NonNull final StringBuilder out, @Nullable final Object value)
    {
        if (value instanceof Map)
        {
            out.append('{');
            boolean first = true;
            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet())
            {
                if (!first)
                {
                    out.append(',');
                }
                first = false;
                quote(out, String.valueOf(entry.getKey()));
                out.append(':');
                compact(out, entry.getValue());
            }
            out.append('}');
        }
        else if (value instanceof Boolean)
        {
            out.append(((Boolean) value) ? "true" : "false");
        }
        else if (value == null)
        {
            out.append("null");
        }
        else if (value instanceof Number)
        {
            out.append(numberText(((Number) value).doubleValue()));
        }
        else if (value instanceof String)
        {
            quote(out, (String) value);
        }
        else
        {
            throw new IllegalArgumentException("not a value of a look");
        }
    }

    /** A JSON string as Python's json.dumps writes it with ensure_ascii: \\uXXXX in lower case beyond ASCII. */
    private static void quote(@NonNull final StringBuilder out, @NonNull final String text)
    {
        out.append('"');
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            switch (c)
            {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                default:
                    if (c < 0x20 || c > 0x7e)
                    {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    }
                    else
                    {
                        out.append(c);
                    }
            }
        }
        out.append('"');
    }

    // ---- export ----

    /**
     * The look a device exports from its stored document (look_of), read as the device reads it: the portable keys
     * only, the per-chat map never. A photo wallpaper travels as {"kind": "photo", "dim", "blur"} when the person
     * includes the photo (its picture goes beside it), else as {"kind": "photo"}: the receiver keeps its own.
     * type.interface travels only where the document holds it.
     */
    @NonNull
    static Map<String, Object> lookOf(@Nullable final JSONObject document, final boolean includePhoto)
    {
        final JSONObject doc = document != null ? document : new JSONObject();
        final Map<String, Object> out = new LinkedHashMap<>();
        final Object mode = doc.opt(KEY_MODE);
        out.put(KEY_MODE, MODES.contains(mode) ? mode : AppearanceDocument.MODE_SYSTEM);
        final Object theme = doc.opt(KEY_THEME);
        out.put(KEY_THEME, isTheme(theme) || AppearanceDocument.THEME_CUSTOM.equals(theme) ? theme
                                                                                           : KqPaletteTokens.THEMES[0]);
        out.put(KEY_BLACK, Boolean.TRUE.equals(doc.opt(KEY_BLACK)));
        out.put(KEY_CUSTOM, customOut(doc.opt(KEY_CUSTOM)));
        if (AppearanceDocument.THEME_CUSTOM.equals(out.get(KEY_THEME)) && out.get(KEY_CUSTOM) == null)
        {
            out.put(KEY_THEME, KqPaletteTokens.THEMES[0]);
        }
        final KqBackground.Background read = KqBackground.read(doc.opt(KEY_BACKGROUND));
        final Map<String, Object> background;
        if (KqBackground.PHOTO.equals(read.kind))
        {
            background = new LinkedHashMap<>();
            background.put(KqBackground.KEY_KIND, KqBackground.PHOTO);
            if (includePhoto)
            {
                background.put(KqBackground.KEY_DIM, sides(read.dimLight, read.dimDark));
                background.put(KqBackground.KEY_BLUR, read.blur);
            }
        }
        else
        {
            background = read.fields();
        }
        out.put(KEY_BACKGROUND, background);
        final Object density = doc.opt(KEY_DENSITY);
        if (DENSITIES.contains(density))
        {
            out.put(KEY_DENSITY, density);
        }
        final Object type = doc.opt(KEY_TYPE);
        out.put(KEY_TYPE, typeOut(type instanceof JSONObject ? (JSONObject) type : new JSONObject()));
        return out;
    }

    @NonNull
    private static Map<String, Object> sides(final Object light, final Object dark)
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_LIGHT, light);
        out.put(KEY_DARK, dark);
        return out;
    }

    private static boolean isTheme(@Nullable final Object value)
    {
        return value instanceof String && Arrays.asList(KqPaletteTokens.THEMES).contains(value);
    }

    /**
     * The seeds of a stored side or of the top of `custom`, #rrggbb in lower case, in the order of the seeds: those of
     * the conversation, then bars and screens (task 56).
     */
    @NonNull
    private static Map<String, Object> seedsOut(@Nullable final Object raw)
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        if (!(raw instanceof JSONObject))
        {
            return out;
        }
        for (final String seed : AppearanceDocument.ALL_SEEDS)
        {
            final Object value = ((JSONObject) raw).opt(seed);
            if (value instanceof String && HEX.matcher((String) value).matches())
            {
                out.put(seed, ((String) value).toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    /**
     * A person's colours as they travel (_custom_out): their base and seeds, one set at the top when both sides hold
     * the same, else a set per side; null when there are none.
     */
    @Nullable
    private static Map<String, Object> customOut(@Nullable final Object raw)
    {
        if (!(raw instanceof JSONObject))
        {
            return null;
        }
        final JSONObject custom = (JSONObject) raw;
        final Object storedBase = custom.opt(KEY_BASE);
        final String base = isTheme(storedBase) ? (String) storedBase : KqPaletteTokens.THEMES[0];
        final Map<String, Object> light;
        final Map<String, Object> dark;
        if (custom.opt(KEY_LIGHT) instanceof JSONObject || custom.opt(KEY_DARK) instanceof JSONObject)
        {
            light = seedsOut(custom.opt(KEY_LIGHT));
            dark = seedsOut(custom.opt(KEY_DARK));
        }
        else
        {
            light = seedsOut(custom);
            dark = light;
        }
        if (light.isEmpty() && dark.isEmpty())
        {
            return null;
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_BASE, base);
        if (light.equals(dark))
        {
            out.putAll(light);
            return out;
        }
        if (!light.isEmpty())
        {
            out.put(KEY_LIGHT, light);
        }
        if (!dark.isEmpty())
        {
            out.put(KEY_DARK, dark);
        }
        return out;
    }

    /** The text settings as they travel (_type_out): the sizes taken to their steps, the names known here. */
    @NonNull
    private static Map<String, Object> typeOut(@NonNull final JSONObject raw)
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_MESSAGE, step(raw.opt(KEY_MESSAGE), MESSAGE_MIN, MESSAGE_MAX, MESSAGE_STEP, 1.0));
        if (raw.has(KEY_INTERFACE) && raw.opt(KEY_INTERFACE) instanceof Number)
        {
            out.put(KEY_INTERFACE, step(raw.opt(KEY_INTERFACE), INTERFACE_MIN, INTERFACE_MAX, INTERFACE_STEP, 1.0));
        }
        final Object weight = raw.opt(KEY_WEIGHT);
        out.put(KEY_WEIGHT, WEIGHTS.contains(weight) ? weight : AppearanceDocument.WEIGHT_REGULAR);
        final Object spacing = raw.opt(KEY_SPACING);
        out.put(KEY_SPACING, SPACINGS.contains(spacing) ? spacing : "normal");
        final Object stored = raw.opt(KEY_FAMILIES);
        final JSONObject families = stored instanceof JSONObject ? (JSONObject) stored : new JSONObject();
        final Map<String, Object> faces = new LinkedHashMap<>();
        final Object latin = families.opt(KEY_LATIN);
        faces.put(KEY_LATIN, LATIN_FACES.contains(latin) ? latin : AppearanceDocument.FACE_PLEX);
        final Object arabic = families.opt(KEY_ARABIC);
        faces.put(KEY_ARABIC, ARABIC_FACES.contains(arabic) ? arabic : AppearanceDocument.FACE_PLEX);
        out.put(KEY_FAMILIES, faces);
        return out;
    }

    /**
     * A size of the document as it travels (_step): clamped to its range and taken to the nearest step (half to even,
     * as Python's round), rounded to four places; anything that is not a finite number is the default.
     */
    private static double step(@Nullable final Object value, final double min, final double max, final double step,
                               final double fallback)
    {
        if (!(value instanceof Number))
        {
            return fallback;
        }
        final double number = ((Number) value).doubleValue();
        if (Double.isNaN(number) || Double.isInfinite(number))
        {
            return fallback;
        }
        final double clamped = Math.max(min, Math.min(number, max));
        return KqBackground.round4(Math.rint(clamped / step) * step);
    }

    /** The default of the text settings of a look (TYPE_DEFAULTS): the message size M, Regular, Normal, Plex. */
    @NonNull
    private static Map<String, Object> typeDefaults()
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_MESSAGE, 1.0);
        out.put(KEY_WEIGHT, AppearanceDocument.WEIGHT_REGULAR);
        out.put(KEY_SPACING, "normal");
        final Map<String, Object> faces = new LinkedHashMap<>();
        faces.put(KEY_LATIN, AppearanceDocument.FACE_PLEX);
        faces.put(KEY_ARABIC, AppearanceDocument.FACE_PLEX);
        out.put(KEY_FAMILIES, faces);
        return out;
    }

    /**
     * The version of a file of this look (file_version): APP_ONLY_VERSION when its theme is custom and its custom holds
     * seeds of the whole app only (task 56), at its top or on its sides, and none of the conversation's; else VERSION.
     * With an authored theme a client that knows only the conversation's seeds reads such a file as it is, passing them
     * over.
     */
    static int fileVersion(@NonNull final Map<String, Object> look)
    {
        final Object custom = look.get(KEY_CUSTOM);
        if (!AppearanceDocument.THEME_CUSTOM.equals(look.get(KEY_THEME)) || !(custom instanceof Map))
        {
            return VERSION;
        }
        final List<Map<?, ?>> sets = new ArrayList<>();
        sets.add((Map<?, ?>) custom);
        for (final String side : new String[]{KEY_LIGHT, KEY_DARK})
        {
            final Object found = ((Map<?, ?>) custom).get(side);
            if (found instanceof Map)
            {
                sets.add((Map<?, ?>) found);
            }
        }
        boolean app = false;
        for (final Map<?, ?> set : sets)
        {
            for (final Object key : set.keySet())
            {
                if (Arrays.asList(AppearanceDocument.CUSTOM_SEEDS).contains(key))
                {
                    return VERSION;
                }
                app |= Arrays.asList(KqDeriveTokens.APP_SEEDS).contains(key);
            }
        }
        return app ? APP_ONLY_VERSION : VERSION;
    }

    /**
     * A file (file_bytes): the format, the version (fileVersion), the look and the picture (standard base64, padded)
     * when given. Readable JSON in ASCII, indented by two; any client's file reads back to the same look, byte for
     * byte or not.
     */
    @NonNull
    static byte[] fileBytes(@NonNull final Map<String, Object> look, @Nullable final byte[] picture)
    {
        final Map<String, Object> object = new LinkedHashMap<>();
        object.put(KEY_FORMAT, FORMAT);
        object.put(KEY_VERSION, fileVersion(look));
        object.putAll(look);
        if (picture != null)
        {
            object.put(KEY_PICTURE, Base64.getEncoder().encodeToString(picture));
        }
        final StringBuilder out = new StringBuilder();
        pretty(out, object, 0);
        out.append('\n');
        return out.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static void pretty(@NonNull final StringBuilder out, @Nullable final Object value, final int depth)
    {
        if (value instanceof Map && !((Map<?, ?>) value).isEmpty())
        {
            out.append("{\n");
            final Iterator<? extends Map.Entry<?, ?>> entries = ((Map<?, ?>) value).entrySet().iterator();
            while (entries.hasNext())
            {
                final Map.Entry<?, ?> entry = entries.next();
                indent(out, depth + 1);
                quote(out, String.valueOf(entry.getKey()));
                out.append(": ");
                pretty(out, entry.getValue(), depth + 1);
                out.append(entries.hasNext() ? ",\n" : "\n");
            }
            indent(out, depth);
            out.append('}');
        }
        else if (value instanceof Map)
        {
            out.append("{}");
        }
        else if (value instanceof Double || value instanceof Float)
        {
            // Every digit the double needs, never an exponent: it reads back as the same number.
            out.append(BigDecimal.valueOf(((Number) value).doubleValue()).toPlainString());
        }
        else
        {
            compact(out, value);
        }
    }

    private static void indent(@NonNull final StringBuilder out, final int depth)
    {
        for (int i = 0; i < depth; i++)
        {
            out.append("  ");
        }
    }

    /**
     * A look as a link carries it (_compact_look): a key at its default left out (density and type.interface always
     * written when the look has them), a photo wallpaper as {"kind": "photo"}.
     */
    @NonNull
    private static Map<String, Object> compactLook(@NonNull final Map<String, Object> look)
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        putUnlessDefault(out, look, KEY_MODE, AppearanceDocument.MODE_SYSTEM);
        putUnlessDefault(out, look, KEY_THEME, KqPaletteTokens.THEMES[0]);
        putUnlessDefault(out, look, KEY_BLACK, Boolean.FALSE);
        putUnlessDefault(out, look, KEY_CUSTOM, null);
        Map<?, ?> background = look.get(KEY_BACKGROUND) instanceof Map ? (Map<?, ?>) look.get(KEY_BACKGROUND) : null;
        if (background != null && KqBackground.PHOTO.equals(background.get(KqBackground.KEY_KIND)))
        {
            background = Collections.singletonMap(KqBackground.KEY_KIND, KqBackground.PHOTO);
        }
        if (background != null && !background.equals(Collections.singletonMap(KqBackground.KEY_KIND, KqBackground.NONE)))
        {
            out.put(KEY_BACKGROUND, background);
        }
        if (look.containsKey(KEY_DENSITY))
        {
            out.put(KEY_DENSITY, look.get(KEY_DENSITY));
        }
        final Map<String, Object> defaults = typeDefaults();
        final Map<String, Object> kept = new LinkedHashMap<>();
        if (look.get(KEY_TYPE) instanceof Map)
        {
            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) look.get(KEY_TYPE)).entrySet())
            {
                final String key = String.valueOf(entry.getKey());
                if (KEY_INTERFACE.equals(key) || !same(entry.getValue(), defaults.get(key)))
                {
                    kept.put(key, entry.getValue());
                }
            }
        }
        if (!kept.isEmpty())
        {
            out.put(KEY_TYPE, kept);
        }
        return out;
    }

    private static void putUnlessDefault(@NonNull final Map<String, Object> out, @NonNull final Map<String, Object> look,
                                         @NonNull final String key, @Nullable final Object fallback)
    {
        final Object value = look.get(key);
        if (!same(value, fallback))
        {
            out.put(key, value);
        }
    }

    /** Equal as Python compares the values of a look: numbers by their value (1 == 1.0), maps by their entries. */
    static boolean same(@Nullable final Object a, @Nullable final Object b)
    {
        if (a instanceof Number && b instanceof Number && !(a instanceof Boolean) && !(b instanceof Boolean))
        {
            return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        }
        if (a instanceof Map && b instanceof Map)
        {
            final Map<?, ?> left = (Map<?, ?>) a;
            final Map<?, ?> right = (Map<?, ?>) b;
            if (!left.keySet().equals(right.keySet()))
            {
                return false;
            }
            for (final Map.Entry<?, ?> entry : left.entrySet())
            {
                if (!same(entry.getValue(), right.get(entry.getKey())))
                {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof List && b instanceof List)
        {
            final List<?> left = (List<?>) a;
            final List<?> right = (List<?>) b;
            if (left.size() != right.size())
            {
                return false;
            }
            for (int i = 0; i < left.size(); i++)
            {
                if (!same(left.get(i), right.get(i)))
                {
                    return false;
                }
            }
            return true;
        }
        return Objects.equals(a, b);
    }

    /**
     * The link of a look (link_of): the web form of kind "a" version 1 (docs/LINKS.md), its one field the compact JSON
     * in unpadded base64url, then the check of the envelope.
     */
    @NonNull
    static String linkOf(@NonNull final Map<String, Object> look)
    {
        final String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                compactJson(compactLook(look)).getBytes(StandardCharsets.US_ASCII));
        final String before = LINK_VERSION + "." + payload;
        return "https://" + KhandaqLink.HOST + "/" + LINK_KIND + "#" + before + "."
               + KhandaqLink.linkCheck(LINK_KIND, before);
    }

    /** Whether a link is shown as a QR code (qr_offered): at most {@link #LINK_QR_MAX_CHARS} characters. */
    static boolean qrOffered(@NonNull final String link)
    {
        return link.length() <= LINK_QR_MAX_CHARS;
    }

    /** The name of an exported file: the date of the export, nothing of the person. */
    @NonNull
    static String fileName(@NonNull final LocalDate day)
    {
        return String.format(Locale.ROOT, "appearance-%04d-%02d-%02d", day.getYear(), day.getMonthValue(),
                             day.getDayOfMonth()) + EXTENSION;
    }

    // ---- reading JSON as json.loads reads it ----

    /**
     * The deepest nesting of [ and { outside strings (_depth), read over the bytes before any parser runs; a quote
     * after a backslash inside a string does not end it.
     */
    static int depth(@NonNull final byte[] data)
    {
        int depth = 0;
        int deepest = 0;
        boolean inString = false;
        boolean escaped = false;
        for (final byte value : data)
        {
            final int b = value & 0xff;
            if (inString)
            {
                if (escaped)
                {
                    escaped = false;
                }
                else if (b == 0x5c)
                {
                    escaped = true;
                }
                else if (b == 0x22)
                {
                    inString = false;
                }
            }
            else if (b == 0x22)
            {
                inString = true;
            }
            else if (b == 0x5b || b == 0x7b)
            {
                depth++;
                deepest = Math.max(deepest, depth);
            }
            else if (b == 0x5d || b == 0x7d)
            {
                depth--;
            }
        }
        return deepest;
    }

    /**
     * The value of untrusted bytes (_parse_json): nesting over {@link #DEPTH_MAX} refused before any parser runs,
     * then strict UTF-8 without a byte order mark, then JSON as json.loads reads it with NaN and Infinity refused.
     * Objects are LinkedHashMaps (the last of two equal keys wins, in the place of the first), arrays Lists, a whole
     * number a Long (a BigInteger past it), a number with a fraction or an exponent a Double (1e999 is Infinity, as
     * Python's float), JSON's null null.
     */
    @Nullable
    static Object parseJson(@NonNull final byte[] data) throws Refused
    {
        return parseJson(data, DEPTH_MAX);
    }

    /** As above with another ceiling of nesting (PRF-02: a backup's JSON goes 16 deep, docs/PROFILE-BACKUP.md 2.5). */
    @Nullable
    static Object parseJson(@NonNull final byte[] data, final int depthMax) throws Refused
    {
        if (depth(data) > depthMax)
        {
            throw new Refused(DAMAGED, "depth");
        }
        final String text;
        try
        {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                                         .onUnmappableCharacter(CodingErrorAction.REPORT)
                                         .decode(ByteBuffer.wrap(data)).toString();
        }
        catch (CharacterCodingException e)
        {
            throw new Refused(DAMAGED, "utf8");
        }
        if (text.startsWith("\ufeff"))
        {
            throw new Refused(DAMAGED, "bom");
        }
        return new Json(text).document();
    }

    /** A strict reader of RFC 8259 JSON that accepts and refuses what Python's json.loads does. */
    private static final class Json
    {
        private final String s;
        private int at = 0;

        Json(@NonNull final String text)
        {
            s = text;
        }

        @Nullable
        Object document() throws Refused
        {
            space();
            final Object value = value();
            space();
            if (at != s.length())
            {
                throw malformed();
            }
            return value;
        }

        @NonNull
        private static Refused malformed()
        {
            return new Refused(DAMAGED, "json");
        }

        private void space()
        {
            while (at < s.length())
            {
                final char c = s.charAt(at);
                if (c != ' ' && c != '\t' && c != '\n' && c != '\r')
                {
                    return;
                }
                at++;
            }
        }

        @Nullable
        private Object value() throws Refused
        {
            if (at >= s.length())
            {
                throw malformed();
            }
            final char c = s.charAt(at);
            switch (c)
            {
                case '{':
                    return object();
                case '[':
                    return array();
                case '"':
                    return string();
                case 't':
                    word("true");
                    return Boolean.TRUE;
                case 'f':
                    word("false");
                    return Boolean.FALSE;
                case 'n':
                    word("null");
                    return null;
                default:
                    if (c == '-' || isDigit(c))
                    {
                        return number();
                    }
                    // NaN, Infinity and anything else.
                    throw malformed();
            }
        }

        private void word(@NonNull final String word) throws Refused
        {
            if (!s.startsWith(word, at))
            {
                throw malformed();
            }
            at += word.length();
        }

        @NonNull
        private Map<String, Object> object() throws Refused
        {
            at++;
            final Map<String, Object> out = new LinkedHashMap<>();
            space();
            if (at < s.length() && s.charAt(at) == '}')
            {
                at++;
                return out;
            }
            while (true)
            {
                if (at >= s.length() || s.charAt(at) != '"')
                {
                    throw malformed();
                }
                final String key = string();
                space();
                if (at >= s.length() || s.charAt(at) != ':')
                {
                    throw malformed();
                }
                at++;
                space();
                out.put(key, value());
                space();
                if (at >= s.length())
                {
                    throw malformed();
                }
                final char c = s.charAt(at++);
                if (c == '}')
                {
                    return out;
                }
                if (c != ',')
                {
                    throw malformed();
                }
                space();
            }
        }

        @NonNull
        private List<Object> array() throws Refused
        {
            at++;
            final List<Object> out = new ArrayList<>();
            space();
            if (at < s.length() && s.charAt(at) == ']')
            {
                at++;
                return out;
            }
            while (true)
            {
                out.add(value());
                space();
                if (at >= s.length())
                {
                    throw malformed();
                }
                final char c = s.charAt(at++);
                if (c == ']')
                {
                    return out;
                }
                if (c != ',')
                {
                    throw malformed();
                }
                space();
            }
        }

        @NonNull
        private String string() throws Refused
        {
            at++;
            final StringBuilder out = new StringBuilder();
            while (true)
            {
                if (at >= s.length())
                {
                    throw malformed();
                }
                final char c = s.charAt(at++);
                if (c == '"')
                {
                    return out.toString();
                }
                if (c < 0x20)
                {
                    // json.loads is strict: a control character must be escaped.
                    throw malformed();
                }
                if (c != '\\')
                {
                    out.append(c);
                    continue;
                }
                if (at >= s.length())
                {
                    throw malformed();
                }
                final char e = s.charAt(at++);
                switch (e)
                {
                    case '"':
                    case '\\':
                    case '/':
                        out.append(e);
                        break;
                    case 'b':
                        out.append('\b');
                        break;
                    case 'f':
                        out.append('\f');
                        break;
                    case 'n':
                        out.append('\n');
                        break;
                    case 'r':
                        out.append('\r');
                        break;
                    case 't':
                        out.append('\t');
                        break;
                    case 'u':
                    {
                        if (at + 4 > s.length())
                        {
                            throw malformed();
                        }
                        int code = 0;
                        for (int i = 0; i < 4; i++)
                        {
                            final int digit = Character.digit(s.charAt(at + i), 16);
                            if (digit < 0 || s.charAt(at + i) > 0x7f)
                            {
                                throw malformed();
                            }
                            code = code * 16 + digit;
                        }
                        at += 4;
                        // A lone surrogate stays one, as in Python; a pair is the character it spells.
                        out.append((char) code);
                        break;
                    }
                    default:
                        throw malformed();
                }
            }
        }

        private static boolean isDigit(final char c)
        {
            return c >= '0' && c <= '9';
        }

        @NonNull
        private Object number() throws Refused
        {
            final int start = at;
            if (s.charAt(at) == '-')
            {
                at++;
            }
            if (at >= s.length() || !isDigit(s.charAt(at)))
            {
                throw malformed();
            }
            if (s.charAt(at) == '0')
            {
                at++;
            }
            else
            {
                while (at < s.length() && isDigit(s.charAt(at)))
                {
                    at++;
                }
            }
            final int digits = at - start - (s.charAt(start) == '-' ? 1 : 0);
            boolean decimal = false;
            if (at + 1 < s.length() && s.charAt(at) == '.' && isDigit(s.charAt(at + 1)))
            {
                at += 2;
                while (at < s.length() && isDigit(s.charAt(at)))
                {
                    at++;
                }
                decimal = true;
            }
            if (at < s.length() && (s.charAt(at) == 'e' || s.charAt(at) == 'E'))
            {
                int next = at + 1;
                if (next < s.length() && (s.charAt(next) == '+' || s.charAt(next) == '-'))
                {
                    next++;
                }
                if (next < s.length() && isDigit(s.charAt(next)))
                {
                    while (next < s.length() && isDigit(s.charAt(next)))
                    {
                        next++;
                    }
                    at = next;
                    decimal = true;
                }
            }
            final String literal = s.substring(start, at);
            if (decimal)
            {
                return Double.parseDouble(literal);
            }
            if (digits > MOST_INT_DIGITS)
            {
                throw malformed();
            }
            final BigInteger whole = new BigInteger(literal);
            return whole.bitLength() < Long.SIZE ? (Object) whole.longValue() : whole;
        }
    }

    // ---- the values of a look, read as untrusted ----

    private static boolean isWhole(@Nullable final Object value)
    {
        return value instanceof Long || value instanceof Integer || value instanceof BigInteger;
    }

    /** A number of a look (_number): of its type, finite, in its range (never clamped), rounded to four places. */
    private static double number(@Nullable final Object value, final double low, final double high,
                                 @NonNull final String what) throws Refused
    {
        if (!(isWhole(value) || value instanceof Double))
        {
            throw new Refused(DAMAGED, what);
        }
        final double number = ((Number) value).doubleValue();
        if (Double.isNaN(number) || Double.isInfinite(number))
        {
            throw new Refused(DAMAGED, what);
        }
        if (!(low - 1e-9 <= number && number <= high + 1e-9))
        {
            throw new Refused(DAMAGED, what);
        }
        return KqBackground.round4(number);
    }

    /**
     * An enumerated value (_name): not a string is damaged; a string this version does not know was written by a newer
     * one.
     */
    @NonNull
    private static String name(@Nullable final Object value, @NonNull final List<String> choices,
                               @NonNull final String what) throws Refused
    {
        if (!(value instanceof String))
        {
            throw new Refused(DAMAGED, what);
        }
        if (!choices.contains(value))
        {
            throw new Refused(NEWER, what);
        }
        return (String) value;
    }

    @NonNull
    private static String colour(@Nullable final Object value, @NonNull final String what) throws Refused
    {
        if (!(value instanceof String) || !HEX.matcher((String) value).matches())
        {
            throw new Refused(DAMAGED, what);
        }
        return ((String) value).toLowerCase(Locale.ROOT);
    }

    /** What a map holds under a key, or {@code fallback} when it has no such key (Python's dict.get). */
    @Nullable
    private static Object get(@NonNull final Map<?, ?> map, @NonNull final String key, @Nullable final Object fallback)
    {
        return map.containsKey(key) ? map.get(key) : fallback;
    }

    @NonNull
    private static List<String> themeIds()
    {
        return Arrays.asList(KqPaletteTokens.THEMES);
    }

    @NonNull
    private static Map<String, Object> seedsIn(@Nullable final Object raw, @NonNull final String what) throws Refused
    {
        if (!(raw instanceof Map))
        {
            throw new Refused(DAMAGED, what);
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        for (final String seed : AppearanceDocument.ALL_SEEDS)
        {
            final Object value = ((Map<?, ?>) raw).get(seed);
            if (value != null)
            {
                out.put(seed, colour(value, what + "." + seed));
            }
        }
        return out;
    }

    @Nullable
    private static Map<String, Object> customIn(@Nullable final Object raw) throws Refused
    {
        if (raw == null)
        {
            return null;
        }
        if (!(raw instanceof Map))
        {
            throw new Refused(DAMAGED, KEY_CUSTOM);
        }
        final Map<?, ?> custom = (Map<?, ?>) raw;
        final String base = name(get(custom, KEY_BASE, KqPaletteTokens.THEMES[0]), themeIds(), "custom.base");
        if (custom.containsKey(KEY_LIGHT) || custom.containsKey(KEY_DARK))
        {
            final Map<String, Object> light = seedsIn(get(custom, KEY_LIGHT, new LinkedHashMap<>()), "custom.light");
            final Map<String, Object> dark = seedsIn(get(custom, KEY_DARK, new LinkedHashMap<>()), "custom.dark");
            if (light.isEmpty() && dark.isEmpty())
            {
                return null;
            }
            final Map<String, Object> out = new LinkedHashMap<>();
            out.put(KEY_BASE, base);
            if (!light.isEmpty())
            {
                out.put(KEY_LIGHT, light);
            }
            if (!dark.isEmpty())
            {
                out.put(KEY_DARK, dark);
            }
            return out;
        }
        final Map<String, Object> both = seedsIn(custom, KEY_CUSTOM);
        if (both.isEmpty())
        {
            return null;
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_BASE, base);
        out.putAll(both);
        return out;
    }

    @NonNull
    private static Map<String, Object> backgroundIn(@Nullable final Object raw, final boolean hasPicture) throws Refused
    {
        if (!(raw instanceof Map))
        {
            throw new Refused(DAMAGED, KEY_BACKGROUND);
        }
        final Map<?, ?> entry = (Map<?, ?>) raw;
        final String kind = name(entry.get(KqBackground.KEY_KIND), Arrays.asList(KqBackground.KINDS), "background.kind");
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(KqBackground.KEY_KIND, kind);
        if (KqBackground.NONE.equals(kind))
        {
            return out;
        }
        final double brightness = number(get(entry, KqBackground.KEY_BRIGHTNESS, 0.0),
                                         KqBackgroundTokens.BRIGHTNESS_RANGE[0], KqBackgroundTokens.BRIGHTNESS_RANGE[1],
                                         "background.brightness");
        switch (kind)
        {
            case KqBackground.GRADIENT:
                out.put(KqBackground.KEY_GRADIENT, name(get(entry, KqBackground.KEY_GRADIENT, KqBackground.LINEAR),
                                                        GRADIENTS, "background.gradient"));
                out.put(KqBackground.KEY_BRIGHTNESS, brightness);
                return out;
            case KqBackground.PATTERN:
            {
                final String pattern = name(entry.get(KqBackground.KEY_PATTERN),
                                            Arrays.asList(KqBackgroundTokens.ORDER), "background.pattern");
                out.put(KqBackground.KEY_PATTERN, pattern);
                out.put(KqBackground.KEY_INTENSITY,
                        number(get(entry, KqBackground.KEY_INTENSITY, KqBackground.defaultIntensity(pattern)),
                               KqBackgroundTokens.INTENSITY_RANGE[0], KqBackgroundTokens.INTENSITY_RANGE[1],
                               "background.intensity"));
                out.put(KqBackground.KEY_SCALE,
                        number(get(entry, KqBackground.KEY_SCALE, KqBackgroundTokens.DEFAULT_SCALE),
                               KqBackgroundTokens.SCALE_RANGE[0], KqBackgroundTokens.SCALE_RANGE[1],
                               "background.scale"));
                out.put(KqBackground.KEY_BRIGHTNESS, brightness);
                return out;
            }
            case KqBackground.SOLID:
            {
                final Object colour = entry.get(KqBackground.KEY_COLOUR);
                if (colour instanceof Map)
                {
                    out.put(KqBackground.KEY_COLOUR,
                            sides(colour(((Map<?, ?>) colour).get(KEY_LIGHT), "background.colour.light"),
                                  colour(((Map<?, ?>) colour).get(KEY_DARK), "background.colour.dark")));
                }
                else
                {
                    final String one = colour(colour, "background.colour");
                    out.put(KqBackground.KEY_COLOUR, sides(one, one));
                }
                out.put(KqBackground.KEY_BRIGHTNESS, brightness);
                return out;
            }
            default:
                break;
        }
        // A photo: its settings travel only with its picture; without one the receiver keeps its own wallpaper.
        if (!hasPicture)
        {
            return out;
        }
        final Map<String, Object> defaultDim = sides(KqBackgroundTokens.DEFAULT_DIM_LIGHT,
                                                     KqBackgroundTokens.DEFAULT_DIM_DARK);
        final Object dim = get(entry, KqBackground.KEY_DIM, defaultDim);
        final Map<?, ?> dims = dim instanceof Map ? (Map<?, ?>) dim : sides(dim, dim);
        Object blur = get(entry, KqBackground.KEY_BLUR, (long) KqBackgroundTokens.DEFAULT_BLUR);
        if (blur instanceof Double && !((Double) blur).isInfinite() && ((Double) blur) == Math.rint((Double) blur))
        {
            // A float that is whole (6.0) is the whole number, as in the reference.
            blur = ((Double) blur).longValue();
        }
        if (!isWhole(blur))
        {
            throw new Refused(DAMAGED, "background.blur");
        }
        out.put(KqBackground.KEY_DIM,
                sides(number(get(dims, KEY_LIGHT, defaultDim.get(KEY_LIGHT)), KqBackgroundTokens.DIM_RANGE[0],
                             KqBackgroundTokens.DIM_RANGE[1], "background.dim.light"),
                      number(get(dims, KEY_DARK, defaultDim.get(KEY_DARK)), KqBackgroundTokens.DIM_RANGE[0],
                             KqBackgroundTokens.DIM_RANGE[1], "background.dim.dark")));
        out.put(KqBackground.KEY_BLUR, (int) number(blur, KqBackgroundTokens.BLUR_RANGE[0],
                                                    KqBackgroundTokens.BLUR_RANGE[1], "background.blur"));
        return out;
    }

    @NonNull
    private static Map<String, Object> typeIn(@Nullable final Object raw) throws Refused
    {
        if (!(raw instanceof Map))
        {
            throw new Refused(DAMAGED, KEY_TYPE);
        }
        final Map<?, ?> type = (Map<?, ?>) raw;
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_MESSAGE, number(get(type, KEY_MESSAGE, 1.0), MESSAGE_MIN, MESSAGE_MAX, "type.message"));
        if (type.containsKey(KEY_INTERFACE))
        {
            out.put(KEY_INTERFACE, number(type.get(KEY_INTERFACE), INTERFACE_MIN, INTERFACE_MAX, "type.interface"));
        }
        out.put(KEY_WEIGHT, name(get(type, KEY_WEIGHT, AppearanceDocument.WEIGHT_REGULAR), WEIGHTS, "type.weight"));
        out.put(KEY_SPACING, name(get(type, KEY_SPACING, "normal"), SPACINGS, "type.spacing"));
        final Object families = get(type, KEY_FAMILIES, typeDefaults().get(KEY_FAMILIES));
        if (!(families instanceof Map))
        {
            throw new Refused(DAMAGED, "type.families");
        }
        final Map<String, Object> faces = new LinkedHashMap<>();
        faces.put(KEY_LATIN, name(get((Map<?, ?>) families, KEY_LATIN, AppearanceDocument.FACE_PLEX), LATIN_FACES,
                                  "type.families.latin"));
        faces.put(KEY_ARABIC, name(get((Map<?, ?>) families, KEY_ARABIC, AppearanceDocument.FACE_PLEX), ARABIC_FACES,
                                   "type.families.arabic"));
        out.put(KEY_FAMILIES, faces);
        return out;
    }

    /**
     * A look read from what a file or a link gives, already parsed (look_in): the portable keys of their types and in
     * their ranges, in the order of the reference; every other key passed over ("chats" and any derived colour among
     * them); a key left out at its default, density and type.interface left out as they are (the device keeps its
     * own).
     */
    @NonNull
    static Map<String, Object> lookIn(@Nullable final Object parsed, final boolean hasPicture) throws Refused
    {
        if (!(parsed instanceof Map))
        {
            throw new Refused(NOT_APPEARANCE, null);
        }
        final Map<?, ?> obj = (Map<?, ?>) parsed;
        final Map<String, Object> look = new LinkedHashMap<>();
        look.put(KEY_MODE, name(get(obj, KEY_MODE, AppearanceDocument.MODE_SYSTEM), MODES, KEY_MODE));
        final List<String> themes = new ArrayList<>(themeIds());
        themes.add(AppearanceDocument.THEME_CUSTOM);
        look.put(KEY_THEME, name(get(obj, KEY_THEME, KqPaletteTokens.THEMES[0]), themes, KEY_THEME));
        final Object black = get(obj, KEY_BLACK, Boolean.FALSE);
        if (!(black instanceof Boolean))
        {
            throw new Refused(DAMAGED, KEY_BLACK);
        }
        look.put(KEY_BLACK, black);
        look.put(KEY_CUSTOM, customIn(obj.get(KEY_CUSTOM)));
        if (AppearanceDocument.THEME_CUSTOM.equals(look.get(KEY_THEME)) && look.get(KEY_CUSTOM) == null)
        {
            throw new Refused(DAMAGED, KEY_CUSTOM);
        }
        look.put(KEY_BACKGROUND, backgroundIn(get(obj, KEY_BACKGROUND,
                                                  Collections.singletonMap(KqBackground.KEY_KIND, KqBackground.NONE)),
                                              hasPicture));
        if (obj.containsKey(KEY_DENSITY))
        {
            look.put(KEY_DENSITY, name(obj.get(KEY_DENSITY), DENSITIES, KEY_DENSITY));
        }
        look.put(KEY_TYPE, typeIn(get(obj, KEY_TYPE, new LinkedHashMap<>())));
        return look;
    }

    /**
     * The picture of a file (_picture): canonical padded standard base64 of a JPEG of at most the photo's limit, its
     * size from its frame header (never refused for its size: every client decodes a JPEG at a smaller size). The
     * device decodes it and encodes it again the stage 3 way, which leaves no metadata.
     */
    @NonNull
    private static byte[] picture(@Nullable final Object raw) throws Refused
    {
        if (!(raw instanceof String) || ((String) raw).length() % 4 != 0 || !BASE64.matcher((String) raw).matches())
        {
            throw new Refused(PHOTO, "base64");
        }
        final byte[] data;
        try
        {
            data = Base64.getDecoder().decode((String) raw);
        }
        catch (IllegalArgumentException e)
        {
            throw new Refused(PHOTO, "base64");
        }
        if (!Base64.getEncoder().encodeToString(data).equals(raw))
        {
            throw new Refused(PHOTO, "base64");
        }
        if (data.length > KqBackgroundTokens.PHOTO_MOST_BYTES)
        {
            throw new Refused(PHOTO, "bytes");
        }
        final int[] size = jpegSize(data);
        if (size == null)
        {
            throw new Refused(PHOTO, "jpeg");
        }
        if (KqPhoto.photoTooLarge(size[0], size[1], true))
        {
            throw new Refused(PHOTO, "pixels");
        }
        return data;
    }

    /**
     * The width and height of a JPEG from its first frame header (SOF0 to SOF15 but DHT, JPG and DAC), or null
     * (jpeg_size).
     */
    @Nullable
    static int[] jpegSize(@NonNull final byte[] data)
    {
        if (data.length < 3 || (data[0] & 0xff) != 0xff || (data[1] & 0xff) != 0xd8 || (data[2] & 0xff) != 0xff)
        {
            return null;
        }
        int i = 2;
        while (i + 4 <= data.length)
        {
            if ((data[i] & 0xff) != 0xff)
            {
                return null;
            }
            final int marker = data[i + 1] & 0xff;
            if (marker == 0xd8 || marker == 0x01 || (marker >= 0xd0 && marker <= 0xd7))
            {
                i += 2;
                continue;
            }
            final int length = ((data[i + 2] & 0xff) << 8) | (data[i + 3] & 0xff);
            if (marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc)
            {
                if (i + 9 > data.length)
                {
                    return null;
                }
                final int height = ((data[i + 5] & 0xff) << 8) | (data[i + 6] & 0xff);
                final int width = ((data[i + 7] & 0xff) << 8) | (data[i + 8] & 0xff);
                return width != 0 && height != 0 ? new int[]{width, height} : null;
            }
            if (marker == 0xda || marker == 0xd9 || length < 2)
            {
                return null;
            }
            i += 2 + length;
        }
        return null;
    }

    /**
     * A file read for the preview (read_file): the size capped before anything is decoded, the nesting before
     * anything is parsed, then the format, the version, the picture and the look, the first refusal deciding.
     */
    @NonNull
    static Read readFile(@NonNull final byte[] data)
    {
        try
        {
            if (data.length > FILE_MAX_BYTES)
            {
                throw new Refused(TOO_LARGE, null);
            }
            final Object parsed = parseJson(data);
            if (!(parsed instanceof Map) || !FORMAT.equals(((Map<?, ?>) parsed).get(KEY_FORMAT)))
            {
                throw new Refused(NOT_APPEARANCE, null);
            }
            final Map<?, ?> obj = (Map<?, ?>) parsed;
            final Object version = obj.get(KEY_VERSION);
            if (!isWhole(version) || BigInteger.valueOf(1).compareTo(whole(version)) > 0)
            {
                throw new Refused(DAMAGED, "version");
            }
            if (whole(version).compareTo(BigInteger.valueOf(APP_ONLY_VERSION)) > 0)
            {
                throw new Refused(NEWER, "version");
            }
            byte[] picture = obj.containsKey(KEY_PICTURE) ? picture(obj.get(KEY_PICTURE)) : null;
            final Map<String, Object> look = lookIn(obj, picture != null);
            if (picture != null && !travelled(look))
            {
                // A picture beside a wallpaper that is not a photo is passed over.
                picture = null;
            }
            return Read.look(look, picture);
        }
        catch (Refused refused)
        {
            return Read.refused(refused.code, refused.detail);
        }
    }

    @NonNull
    private static BigInteger whole(@NonNull final Object value)
    {
        return value instanceof BigInteger ? (BigInteger) value : BigInteger.valueOf(((Number) value).longValue());
    }

    /**
     * The bytes of a stream, read in bounded chunks and counted as they come: past {@link #FILE_MAX_BYTES} the reading
     * stops and the file is too large, whatever the stream says of its length.
     */
    @NonNull
    static byte[] readCapped(@NonNull final InputStream in) throws IOException, Refused
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        final byte[] chunk = new byte[64 * 1024];
        int total = 0;
        while (true)
        {
            final int count = in.read(chunk, 0, Math.min(chunk.length, FILE_MAX_BYTES + 1 - total));
            if (count < 0)
            {
                return out.toByteArray();
            }
            total += count;
            if (total > FILE_MAX_BYTES)
            {
                throw new Refused(TOO_LARGE, null);
            }
            out.write(chunk, 0, count);
        }
    }

    // ---- links ----

    /** The kind letter and the body of a link docs/LINKS.md §4 took apart up to its check (_kind_and_body). */
    @NonNull
    private static String[] kindAndBody(@NonNull final String text)
    {
        final String s = KhandaqLink.trimAscii(text);
        final int colon = s.indexOf(':');
        final String scheme = s.substring(0, colon);
        final String rest = s.substring(colon + 1).substring(2);
        final int end = firstOf(rest, "/?#");
        if ("https".equals(scheme.toLowerCase(Locale.ROOT)))
        {
            final String pathAndMore = rest.substring(end);
            return new String[]{pathAndMore.substring(1, 2), pathAndMore.substring(pathAndMore.indexOf('#') + 1)};
        }
        return new String[]{rest.substring(0, end).toLowerCase(Locale.ROOT), rest.substring(end + 1)};
    }

    private static int firstOf(@NonNull final String text, @NonNull final String chars)
    {
        for (int i = 0; i < text.length(); i++)
        {
            if (chars.indexOf(text.charAt(i)) >= 0)
            {
                return i;
            }
        }
        return text.length();
    }

    /**
     * Whether a text is a link of kind "a": its envelope and check hold (docs/LINKS.md §4), and it is the kind the
     * parser of the links does not know (unsupported_kind) with the letter of a look. What it holds is not read here.
     */
    static boolean isLookLink(@Nullable final String text)
    {
        if (text == null)
        {
            return false;
        }
        final KhandaqLink.Result parsed = KhandaqLink.parseLink(text);
        return !parsed.ok && KhandaqLink.CODE_UNSUPPORTED_KIND.equals(parsed.code)
               && LINK_KIND.equals(kindAndBody(text)[0]);
    }

    /**
     * A link read for the preview (read_link): the envelope and its check by docs/LINKS.md, then kind "a" version 1:
     * one field, canonical unpadded base64url of at most {@link #LINK_PAYLOAD_MAX_BYTES}, strict UTF-8 JSON, the look.
     * A refusal of the envelope keeps the code of LINKS (damaged, unsupported_version, foreign_host, ...); a look
     * refused for its content is damaged or newer; a person's or a group's link is not_appearance.
     */
    @NonNull
    static Read readLink(@Nullable final String text)
    {
        final KhandaqLink.Result parsed = KhandaqLink.parseLink(text);
        if (parsed.ok)
        {
            return Read.refused(NOT_APPEARANCE, parsed.kind);
        }
        if (!KhandaqLink.CODE_UNSUPPORTED_KIND.equals(parsed.code))
        {
            return Read.refused(parsed.code, parsed.detail);
        }
        final String[] kindAndBody = kindAndBody(text);
        if (!LINK_KIND.equals(kindAndBody[0]))
        {
            return Read.refused(KhandaqLink.CODE_UNSUPPORTED_KIND, null);
        }
        final String[] segments = kindAndBody[1].split("\\.", -1);
        if (Integer.parseInt(segments[0]) > LINK_VERSION)
        {
            return Read.refused(KhandaqLink.CODE_UNSUPPORTED_VERSION, null);
        }
        try
        {
            if (segments.length != 3)
            {
                throw new Refused(DAMAGED, "payload");
            }
            final byte[] data = KhandaqLink.b64urlDecodeStrict(segments[1]);
            if (data == null || data.length > LINK_PAYLOAD_MAX_BYTES)
            {
                throw new Refused(DAMAGED, "payload");
            }
            final Object obj = parseJson(data);
            if (!(obj instanceof Map))
            {
                throw new Refused(DAMAGED, "payload");
            }
            return Read.look(lookIn(obj, false), null);
        }
        catch (Refused refused)
        {
            return Read.refused(refused.code, refused.detail);
        }
    }

    /**
     * The words a refused link says on the error screen of docs/LINKS.md §4.1: a look's damaged as "damaged", a look's
     * newer as "update", the codes of the envelope as LINKS says them; null for none (empty).
     */
    @Nullable
    static String linkMessage(@Nullable final String code)
    {
        if (DAMAGED.equals(code))
        {
            return KhandaqLink.MESSAGE_DAMAGED;
        }
        if (NEWER.equals(code))
        {
            return KhandaqLink.MESSAGE_UPDATE;
        }
        return KhandaqLink.ERROR_MESSAGES.get(code);
    }

    // ---- the look's parts, as the screens read them ----

    /** Whether the look's photo travelled: a photo wallpaper with its settings, its picture beside it. */
    static boolean travelled(@NonNull final Map<String, Object> look)
    {
        final Object background = look.get(KEY_BACKGROUND);
        return background instanceof Map
               && KqBackground.PHOTO.equals(((Map<?, ?>) background).get(KqBackground.KEY_KIND))
               && ((Map<?, ?>) background).containsKey(KqBackground.KEY_DIM);
    }

    /** Whether the look's photo did not travel: {"kind": "photo"}, and the device keeps its own wallpaper. */
    static boolean photoLeftBehind(@NonNull final Map<String, Object> look)
    {
        final Object background = look.get(KEY_BACKGROUND);
        return background instanceof Map
               && KqBackground.PHOTO.equals(((Map<?, ?>) background).get(KqBackground.KEY_KIND))
               && !((Map<?, ?>) background).containsKey(KqBackground.KEY_DIM);
    }

    /**
     * A copy of a look with a person's colours in place of its own (the Fix of a warning), each side as chosen. The
     * look's bars and screens (task 56), which the screen of an import does not show yet, stay on each side as they
     * held, those at the top of its custom on both sides, as Apply of Your colours keeps them
     * (AppearanceDocument.setCustom); a side chosen with its own bars or screens takes those.
     */
    @NonNull
    static Map<String, Object> withCustom(@NonNull final Map<String, Object> look, @NonNull final String base,
                                          @NonNull final Map<String, String> light,
                                          @NonNull final Map<String, String> dark)
    {
        final Map<String, Object> out = new LinkedHashMap<>(look);
        final Map<String, Object> lightSide = sideWith(light, appSeedsOf(look.get(KEY_CUSTOM), KEY_LIGHT));
        final Map<String, Object> darkSide = sideWith(dark, appSeedsOf(look.get(KEY_CUSTOM), KEY_DARK));
        final Map<String, Object> custom = new LinkedHashMap<>();
        custom.put(KEY_BASE, base);
        if (!lightSide.isEmpty())
        {
            custom.put(KEY_LIGHT, lightSide);
        }
        if (!darkSide.isEmpty())
        {
            custom.put(KEY_DARK, darkSide);
        }
        out.put(KEY_CUSTOM, lightSide.isEmpty() && darkSide.isEmpty() ? null : custom);
        return out;
    }

    /** A side of the custom withCustom writes: the seeds chosen, then the bars and screens kept it does not hold. */
    @NonNull
    private static Map<String, Object> sideWith(@NonNull final Map<String, String> chosen,
                                                @NonNull final Map<String, Object> kept)
    {
        final Map<String, Object> side = new LinkedHashMap<>(chosen);
        for (final Map.Entry<String, Object> seed : kept.entrySet())
        {
            if (!side.containsKey(seed.getKey()))
            {
                side.put(seed.getKey(), seed.getValue());
            }
        }
        return side;
    }

    /**
     * The bars and screens a look's custom holds for a side, as a document reads a side's seeds: its own object, or the
     * top of custom when it has none (a look as read holds them there only when it has no sides).
     */
    @NonNull
    private static Map<String, Object> appSeedsOf(@Nullable final Object custom, @NonNull final String side)
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        if (!(custom instanceof Map))
        {
            return out;
        }
        final Object own = ((Map<?, ?>) custom).get(side);
        final Map<?, ?> seeds = own instanceof Map ? (Map<?, ?>) own : (Map<?, ?>) custom;
        for (final String seed : KqDeriveTokens.APP_SEEDS)
        {
            final Object value = seeds.get(seed);
            if (value instanceof String)
            {
                out.put(seed, value);
            }
        }
        return out;
    }

    // ---- applying ----

    /**
     * What Apply writes (apply_look): the device's document with the look's portable keys in place of its own, the
     * look as a whole; kept as they were: "chats" (the per-chat map never travels), every key this version does not
     * know, density and type.interface where the look leaves them out, the wallpaper of every chat where the look's
     * photo did not travel. A photo that did travel is written under a new id ({@code photoId}) with its samples
     * taken again ({@code samples}); its file is the caller's to write first.
     */
    @NonNull
    static JSONObject applyLook(@Nullable final JSONObject document, @NonNull final Map<String, Object> look,
                                @Nullable final String photoId, @Nullable final String[] samples)
    {
        final JSONObject doc = copy(document);
        put(doc, KEY_FORMAT, FORMAT);
        put(doc, KEY_VERSION, VERSION);
        put(doc, KEY_MODE, look.get(KEY_MODE));
        put(doc, KEY_THEME, look.get(KEY_THEME));
        put(doc, KEY_BLACK, look.get(KEY_BLACK));
        if (look.get(KEY_CUSTOM) == null)
        {
            doc.remove(KEY_CUSTOM);
        }
        else
        {
            put(doc, KEY_CUSTOM, toJson(look.get(KEY_CUSTOM)));
        }
        final Map<?, ?> background = (Map<?, ?>) look.get(KEY_BACKGROUND);
        if (travelled(look))
        {
            if (photoId == null)
            {
                throw new IllegalArgumentException("a photo that travelled is written under a new id");
            }
            final Map<?, ?> dim = (Map<?, ?>) background.get(KqBackground.KEY_DIM);
            final JSONObject entry = KqBackground.writeEntry(
                    doc.opt(KqBackground.DOC_BACKGROUND),
                    KqBackground.Background.photo(photoId, ((Number) dim.get(KEY_LIGHT)).doubleValue(),
                                                  ((Number) dim.get(KEY_DARK)).doubleValue(),
                                                  ((Number) background.get(KqBackground.KEY_BLUR)).intValue()),
                    samples);
            if (samples == null)
            {
                put(entry, KqBackground.KEY_SAMPLES, new JSONArray());
            }
            put(doc, KqBackground.DOC_BACKGROUND, entry);
        }
        else if (!photoLeftBehind(look))
        {
            put(doc, KqBackground.DOC_BACKGROUND,
                KqBackground.writeEntry(doc.opt(KqBackground.DOC_BACKGROUND), backgroundOf(background)));
        }
        if (look.containsKey(KEY_DENSITY))
        {
            put(doc, KEY_DENSITY, look.get(KEY_DENSITY));
        }
        final Object stored = doc.opt(KEY_TYPE);
        final JSONObject storedType = stored instanceof JSONObject ? (JSONObject) stored : new JSONObject();
        final JSONObject type = new JSONObject();
        final Iterator<String> keys = storedType.keys();
        while (keys.hasNext())
        {
            final String key = keys.next();
            if (!TEXT_KEYS.contains(key))
            {
                put(type, key, storedType.opt(key));
            }
        }
        if (storedType.has(KEY_INTERFACE))
        {
            put(type, KEY_INTERFACE, storedType.opt(KEY_INTERFACE));
        }
        for (final Map.Entry<?, ?> entry : ((Map<?, ?>) look.get(KEY_TYPE)).entrySet())
        {
            put(type, String.valueOf(entry.getKey()), toJson(entry.getValue()));
        }
        put(doc, KEY_TYPE, type);
        return doc;
    }

    /** A wallpaper of a look (not a photo) as the device holds one, its fields in their order. */
    @NonNull
    static KqBackground.Background backgroundOf(@NonNull final Map<?, ?> background)
    {
        final Object kind = background.get(KqBackground.KEY_KIND);
        final double brightness = background.get(KqBackground.KEY_BRIGHTNESS) instanceof Number
                                  ? ((Number) background.get(KqBackground.KEY_BRIGHTNESS)).doubleValue() : 0.0;
        if (KqBackground.GRADIENT.equals(kind))
        {
            return KqBackground.Background.gradient((String) background.get(KqBackground.KEY_GRADIENT), brightness);
        }
        if (KqBackground.PATTERN.equals(kind))
        {
            return KqBackground.Background.pattern((String) background.get(KqBackground.KEY_PATTERN),
                                                   ((Number) background.get(KqBackground.KEY_INTENSITY)).doubleValue(),
                                                   ((Number) background.get(KqBackground.KEY_SCALE)).doubleValue(),
                                                   brightness);
        }
        if (KqBackground.SOLID.equals(kind))
        {
            final Map<?, ?> colour = (Map<?, ?>) background.get(KqBackground.KEY_COLOUR);
            return KqBackground.Background.solid((String) colour.get(KEY_LIGHT), (String) colour.get(KEY_DARK),
                                                 brightness);
        }
        return KqBackground.Background.none();
    }

    /** A value of a look as org.json holds it: maps as JSONObjects, lists as JSONArrays, null as JSONObject.NULL. */
    @NonNull
    static Object toJson(@Nullable final Object value)
    {
        if (value == null)
        {
            return JSONObject.NULL;
        }
        if (value instanceof Map)
        {
            final JSONObject out = new JSONObject();
            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet())
            {
                put(out, String.valueOf(entry.getKey()), toJson(entry.getValue()));
            }
            return out;
        }
        if (value instanceof List)
        {
            final JSONArray out = new JSONArray();
            for (final Object item : (List<?>) value)
            {
                out.put(toJson(item));
            }
            return out;
        }
        return value;
    }

    @NonNull
    private static JSONObject copy(@Nullable final JSONObject document)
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
            into.put(key, value == null ? JSONObject.NULL : value);
        }
        catch (JSONException e)
        {
            throw new IllegalStateException(e);
        }
    }
}
