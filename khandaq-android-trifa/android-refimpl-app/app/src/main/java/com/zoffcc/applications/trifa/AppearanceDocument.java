package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 16, stage 2): a person's appearance as one versioned object (design/DESIGN.md, "One appearance
 * document"), kept in the profile. Keys and values this version does not know are kept as they are and read as the
 * default; a setter writes only what reads differently, so what a newer version wrote survives this one.
 */
final class AppearanceDocument
{
    static final String FORMAT = "khandaq-appearance";
    static final int VERSION = 1;

    static final String MODE_SYSTEM = "system";
    static final String MODE_LIGHT = "light";
    static final String MODE_DARK = "dark";

    /** The chat list (task 16, stage 4): Regular, row-phone, or Compact, row-phone-compact. */
    static final String DENSITY_REGULAR = "regular";
    static final String DENSITY_COMPACT = "compact";

    /** The faces of people's words per script (task 16, stage 4; tokens.json cascade). */
    static final String FACE_PLEX = "plex";
    static final String FACE_NASKH = "naskh";
    static final String FACE_SYSTEM = "system";

    private static final String KEY_FORMAT = "format";
    private static final String KEY_VERSION = "version";
    private static final String KEY_MODE = "mode";
    private static final String KEY_DENSITY = "density";
    private static final String KEY_TYPE = "type";
    private static final String KEY_FAMILIES = "families";
    private static final String KEY_LATIN = "latin";
    private static final String KEY_ARABIC = "arabic";
    /** The text settings (task 16, stage 4): the message size, Heavier and the line spacing. */
    private static final String KEY_MESSAGE = "message";
    private static final String KEY_INTERFACE = "interface";
    private static final String KEY_WEIGHT = "weight";
    private static final String KEY_SPACING = "spacing";
    static final String WEIGHT_REGULAR = "regular";
    static final String WEIGHT_HEAVIER = "heavier";
    /** The theme (task 16, stage 2b): an authored theme of the tokens, or the person's colours. */
    private static final String KEY_THEME = "theme";
    private static final String KEY_BLACK = "black";
    private static final String KEY_CUSTOM = "custom";
    private static final String KEY_BASE = "base";
    /**
     * The chat backgrounds (task 16, stage 3): `background`, the wallpaper of every chat (part 1), and `chats`, a
     * chat's own by its key (part 2), are read and written; Restore takes both away.
     */
    private static final String KEY_BACKGROUND = "background";
    private static final String KEY_CHATS = "chats";
    /**
     * Every key at the top of a document this version knows. Restore makes them a new profile's and keeps the others
     * as a newer version wrote them (design/DESIGN.md, "Themes on the clients", Restore).
     */
    private static final String[] KNOWN_KEYS = {KEY_FORMAT, KEY_VERSION, KEY_MODE, KEY_THEME, KEY_BLACK, KEY_CUSTOM,
                                                KEY_BACKGROUND, KEY_CHATS, KEY_DENSITY, KEY_TYPE};
    static final String THEME_CUSTOM = "custom";
    static final String VARIANT_LIGHT = "light";
    static final String VARIANT_DARK = "dark";
    static final String VARIANT_BLACK = "black";
    /** The colours a person may set in "Your colours" (design/DESIGN.md, "Themes on tokens"). */
    static final String[] CUSTOM_SEEDS = {"accent", "bubble-own", "bubble-other", "ground"};
    /**
     * Task 56 (design/DESIGN.md "Colours of the whole app"): every seed `custom` may hold, those of the conversation
     * and those of the whole app (bars, screens), as derive.Model.SEEDS; a look travels with all of them.
     */
    static final String[] ALL_SEEDS = allSeeds();
    private static final Pattern COLOUR = Pattern.compile("#[0-9a-fA-F]{6}");

    private final JSONObject object;

    /** A new document: the defaults, nothing written but its format and version. */
    AppearanceDocument()
    {
        object = new JSONObject();
        try
        {
            object.put(KEY_FORMAT, FORMAT);
            object.put(KEY_VERSION, VERSION);
        }
        catch (JSONException e)
        {
            throw new IllegalStateException(e);
        }
    }

    private AppearanceDocument(@NonNull final JSONObject object)
    {
        this.object = object;
    }

    /** The document of a stored text; null when the text is not an object of this format. */
    @Nullable
    static AppearanceDocument read(@Nullable final String json)
    {
        if (json == null)
        {
            return null;
        }
        try
        {
            final JSONObject object = new JSONObject(json);
            return FORMAT.equals(object.opt(KEY_FORMAT)) ? new AppearanceDocument(object) : null;
        }
        catch (JSONException e)
        {
            return null;
        }
    }

    @NonNull
    String toJson()
    {
        return object.toString();
    }

    /** system, light or dark; anything else, or nothing, reads as system. */
    @NonNull
    String mode()
    {
        final Object mode = object.opt(KEY_MODE);
        return MODE_LIGHT.equals(mode) || MODE_DARK.equals(mode) ? (String) mode : MODE_SYSTEM;
    }

    void setMode(@NonNull final String mode)
    {
        if (object.has(KEY_MODE) && mode().equals(mode))
        {
            return;
        }
        try
        {
            object.put(KEY_MODE, mode);
        }
        catch (JSONException e)
        {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The chat list: regular or compact; a document without the key reads as Regular, the row this client drew
     * before the choice, and one with a value not known here too, which stays stored.
     */
    @NonNull
    String density()
    {
        return DENSITY_COMPACT.equals(object.opt(KEY_DENSITY)) ? DENSITY_COMPACT : DENSITY_REGULAR;
    }

    void setDensity(@NonNull final String density)
    {
        if (object.has(KEY_DENSITY) && density().equals(density))
        {
            return;
        }
        put(object, KEY_DENSITY, density);
    }

    /** The face of Latin and Cyrillic in people's words, `type.families.latin`: plex or system. */
    @NonNull
    String latin()
    {
        final Object face = families().opt(KEY_LATIN);
        return FACE_SYSTEM.equals(face) ? FACE_SYSTEM : FACE_PLEX;
    }

    /** The face of Arabic in people's words, `type.families.arabic`: plex, naskh or system. */
    @NonNull
    String arabic()
    {
        final Object face = families().opt(KEY_ARABIC);
        return FACE_NASKH.equals(face) || FACE_SYSTEM.equals(face) ? (String) face : FACE_PLEX;
    }

    /** The faces per script; the other keys of `type` and of its families stay as a newer version wrote them. */
    void setFaces(@NonNull final String latin, @NonNull final String arabic)
    {
        final JSONObject kept = object.optJSONObject(KEY_TYPE);
        final JSONObject type = kept != null ? kept : new JSONObject();
        final JSONObject keptFamilies = type.optJSONObject(KEY_FAMILIES);
        final JSONObject families = keptFamilies != null ? keptFamilies : new JSONObject();
        if (!families.has(KEY_LATIN) || !latin().equals(latin))
        {
            put(families, KEY_LATIN, latin);
        }
        if (!families.has(KEY_ARABIC) || !arabic().equals(arabic))
        {
            put(families, KEY_ARABIC, arabic);
        }
        put(type, KEY_FAMILIES, families);
        put(object, KEY_TYPE, type);
    }

    /** Whether the document holds a message size, which a profile from before takes once from the phone's. */
    boolean hasMessageSize()
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        return type != null && type.opt(KEY_MESSAGE) instanceof Number;
    }

    /**
     * The message size, `type.message`: a factor kept in its range and taken to the nearest of the presets and the
     * slider's steps on reading (KqTypeScale.size); M when there is none.
     */
    float messageSize()
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        final Object message = type != null ? type.opt(KEY_MESSAGE) : null;
        return message instanceof Number ? KqTypeScale.size(((Number) message).floatValue(), KqTypeScale.Kind.MESSAGE)
                                         : 1f;
    }

    void setMessageSize(final float factor)
    {
        if (hasMessageSize() && messageSize() == factor)
        {
            return;
        }
        put(type(), KEY_MESSAGE, KqTypeScale.decimal(factor));
    }

    /**
     * The interface size, `type.interface`: a factor kept in its range (85 to 150 %) and taken to the nearest of the
     * presets and the slider's steps on reading; M when there is none.
     */
    float interfaceSize()
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        final Object size = type != null ? type.opt(KEY_INTERFACE) : null;
        return size instanceof Number ? KqTypeScale.size(((Number) size).floatValue(), KqTypeScale.Kind.INTERFACE)
                                      : 1f;
    }

    void setInterfaceSize(final float factor)
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        if (type != null && type.opt(KEY_INTERFACE) instanceof Number && interfaceSize() == factor)
        {
            return;
        }
        put(type(), KEY_INTERFACE, KqTypeScale.decimal(factor));
    }

    /** Heavier, `type.weight` "heavier"; anything else reads as Regular. */
    boolean heavier()
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        return type != null && WEIGHT_HEAVIER.equals(type.opt(KEY_WEIGHT));
    }

    void setHeavier(final boolean heavier)
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        if (type != null && type.has(KEY_WEIGHT) && heavier() == heavier)
        {
            return;
        }
        put(type(), KEY_WEIGHT, heavier ? WEIGHT_HEAVIER : WEIGHT_REGULAR);
    }

    /** The line spacing, `type.spacing`: compact, normal or relaxed; anything else reads as Normal. */
    @NonNull
    KqTypeScale.Spacing spacing()
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        final Object spacing = type != null ? type.opt(KEY_SPACING) : null;
        for (final KqTypeScale.Spacing known : KqTypeScale.Spacing.values())
        {
            if (spacingName(known).equals(spacing))
            {
                return known;
            }
        }
        return KqTypeScale.Spacing.NORMAL;
    }

    void setSpacing(@NonNull final KqTypeScale.Spacing spacing)
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        if (type != null && type.has(KEY_SPACING) && spacing() == spacing)
        {
            return;
        }
        put(type(), KEY_SPACING, spacingName(spacing));
    }

    @NonNull
    static String spacingName(@NonNull final KqTypeScale.Spacing spacing)
    {
        return spacing.name().toLowerCase(Locale.ROOT);
    }

    /** `type`, made and put into the document when it has none; what else a newer version wrote in it stays. */
    @NonNull
    private JSONObject type()
    {
        final JSONObject kept = object.optJSONObject(KEY_TYPE);
        if (kept != null)
        {
            return kept;
        }
        final JSONObject type = new JSONObject();
        put(object, KEY_TYPE, type);
        return type;
    }

    @NonNull
    private JSONObject families()
    {
        final JSONObject type = object.optJSONObject(KEY_TYPE);
        final JSONObject families = type != null ? type.optJSONObject(KEY_FAMILIES) : null;
        return families != null ? families : new JSONObject();
    }

    /**
     * KHANDAQ (task 16, stage 2b): what the screens of the profile are drawn in, with the system dark or not
     * (design/DESIGN.md, "Themes on the clients"; the reference is derive.resolve, its vectors "documents"). Read as
     * every stored value: a theme not known reads as Air, black only when it is true, a colour only as #rrggbb; the
     * black side takes the dark seeds, and seeds at the top of `custom` hold for both sides.
     */
    @NonNull
    Theme theme(final boolean systemDark)
    {
        final String mode = mode();
        final boolean dark = MODE_SYSTEM.equals(mode) ? systemDark : MODE_DARK.equals(mode);
        final String variant = !dark ? VARIANT_LIGHT : black() ? VARIANT_BLACK : VARIANT_DARK;
        if (!THEME_CUSTOM.equals(object.opt(KEY_THEME)))
        {
            final String base = authored(object.opt(KEY_THEME));
            return new Theme(base, base, variant, null);
        }
        final JSONObject stored = object.optJSONObject(KEY_CUSTOM);
        return new Theme(THEME_CUSTOM, authored(stored != null ? stored.opt(KEY_BASE) : null), variant,
                         customSeeds(variant));
    }

    /**
     * KHANDAQ (task 16, stage 2b, part 3): the person's colours of a side (light; dark and black take the dark ones)
     * as derive.resolve reads them, whatever `theme` is: the side's seeds, or the seeds at the top of `custom` when
     * the side is not there; each a #rrggbb, in lower case.
     */
    @NonNull
    Map<String, String> customSeeds(@NonNull final String variant)
    {
        return seedsOf(variant, CUSTOM_SEEDS);
    }

    /**
     * Task 56 (APP-15, design/DESIGN.md "Colours of the whole app"): the person's bars and screens of the side in force
     * with the system dark or not (derive.resolve_app, its vectors "app"), read from `custom` as {@link #theme} reads
     * the other seeds; null for an authored theme. Nothing draws them yet.
     */
    @Nullable
    Map<String, String> appSeeds(final boolean systemDark)
    {
        final Theme drawn = theme(systemDark);
        return THEME_CUSTOM.equals(drawn.theme) ? seedsOf(drawn.variant, KqDeriveTokens.APP_SEEDS) : null;
    }

    /**
     * Task 56 (level 4): every seed of a person's colours of a side (light; dark and black take the dark ones), those
     * of the conversation and their bars and screens ({@link #ALL_SEEDS}), read as {@link #customSeeds} reads its own:
     * what the palettes in force are derived from (ProfileAppearance).
     */
    @NonNull
    Map<String, String> everySeed(@NonNull final String variant)
    {
        return seedsOf(variant, ALL_SEEDS);
    }

    /**
     * The seeds named of a side (light; dark and black take the dark ones): the side's, or those at the top of `custom`
     * when the side is not there; each a #rrggbb, in lower case.
     */
    @NonNull
    private Map<String, String> seedsOf(@NonNull final String variant, @NonNull final String[] names)
    {
        final JSONObject stored = object.optJSONObject(KEY_CUSTOM);
        final JSONObject custom = stored != null ? stored : new JSONObject();
        final JSONObject side = custom.optJSONObject(VARIANT_LIGHT.equals(variant) ? VARIANT_LIGHT : VARIANT_DARK);
        final JSONObject seeds = side != null ? side : custom;
        final Map<String, String> colours = new LinkedHashMap<>();
        for (final String seed : names)
        {
            final Object value = seeds.opt(seed);
            if (value instanceof String && COLOUR.matcher((String) value).matches())
            {
                colours.put(seed, ((String) value).toLowerCase(Locale.ROOT));
            }
        }
        return colours;
    }

    @NonNull
    private static String[] allSeeds()
    {
        final String[] out = Arrays.copyOf(CUSTOM_SEEDS, CUSTOM_SEEDS.length + KqDeriveTokens.APP_SEEDS.length);
        System.arraycopy(KqDeriveTokens.APP_SEEDS, 0, out, CUSTOM_SEEDS.length, KqDeriveTokens.APP_SEEDS.length);
        return out;
    }

    /** The base of the person's colours: an authored id, Air for one not known; null while `custom` is no object. */
    @Nullable
    String customBase()
    {
        final JSONObject stored = object.optJSONObject(KEY_CUSTOM);
        return stored == null ? null : authored(stored.opt(KEY_BASE));
    }

    /**
     * Apply of "Your colours" (design/DESIGN.md "Your colours"): `theme` becomes custom and `custom` is {base, light,
     * dark}, both sides always present with only the seeds chosen. The keys of `custom` and of its sides that are not
     * seeds stay as a newer version wrote them; the seeds at the top of `custom` and those not chosen go. A person's
     * bars and screens (task 56), which the screen does not show yet, stay on each side as they hold: those at the top
     * of `custom`, which hold for both sides, go to both.
     */
    void setCustom(@NonNull final String base, @NonNull final Map<String, String> light,
                   @NonNull final Map<String, String> dark)
    {
        final Map<String, String> lightKept = seedsOf(VARIANT_LIGHT, KqDeriveTokens.APP_SEEDS);
        final Map<String, String> darkKept = seedsOf(VARIANT_DARK, KqDeriveTokens.APP_SEEDS);
        final JSONObject stored = object.optJSONObject(KEY_CUSTOM);
        final JSONObject custom = stored != null ? stored : new JSONObject();
        for (final String seed : ALL_SEEDS)
        {
            custom.remove(seed);
        }
        put(custom, KEY_BASE, base);
        put(custom, VARIANT_LIGHT, sideOf(custom.optJSONObject(VARIANT_LIGHT), light, lightKept));
        put(custom, VARIANT_DARK, sideOf(custom.optJSONObject(VARIANT_DARK), dark, darkKept));
        put(object, KEY_CUSTOM, custom);
        put(object, KEY_THEME, THEME_CUSTOM);
    }

    /**
     * A side of `custom`: what it held that is not a seed, the seeds chosen, and the bars and screens that held on it
     * ({@code kept}), each a #rrggbb in lower case.
     */
    @NonNull
    private static JSONObject sideOf(@Nullable final JSONObject stored, @NonNull final Map<String, String> chosen,
                                     @NonNull final Map<String, String> kept)
    {
        final JSONObject side = stored != null ? stored : new JSONObject();
        for (final String seed : CUSTOM_SEEDS)
        {
            side.remove(seed);
            final String value = chosen.get(seed);
            if (value != null && COLOUR.matcher(value).matches())
            {
                put(side, seed, value.toLowerCase(Locale.ROOT));
            }
        }
        for (final Map.Entry<String, String> seed : kept.entrySet())
        {
            put(side, seed.getKey(), seed.getValue());
        }
        return side;
    }

    /**
     * KHANDAQ (task 16, stage 2b, part 2): the theme chosen: an authored id of the tokens, or "custom" for the person's
     * colours; anything else, or nothing, reads as Air.
     */
    @NonNull
    String theme()
    {
        return THEME_CUSTOM.equals(object.opt(KEY_THEME)) ? THEME_CUSTOM : authored(object.opt(KEY_THEME));
    }

    /** Apply of a theme card: an authored id; `custom` stays as it was, so "Your colours" finds it again. */
    void setTheme(@NonNull final String theme)
    {
        if (object.has(KEY_THEME) && theme().equals(theme))
        {
            return;
        }
        put(object, KEY_THEME, theme);
    }

    /** Black background in the dark theme: only JSON's true turns it on. */
    boolean black()
    {
        return Boolean.TRUE.equals(object.opt(KEY_BLACK));
    }

    void setBlack(final boolean black)
    {
        if (object.has(KEY_BLACK) && black() == black)
        {
            return;
        }
        put(object, KEY_BLACK, black);
    }

    /**
     * KHANDAQ (task 16, stage 3, design/DESIGN.md "Chat backgrounds"): the wallpaper of every chat, `background`, as
     * derive.read_background reads it: a kind not known, a pattern not in the set and the like read as none; numbers
     * clamped to their ranges, the defaults for those missing. The stored value stays as it is.
     */
    @NonNull
    KqBackground.Background background()
    {
        return KqBackground.read(object.opt(KEY_BACKGROUND));
    }

    /**
     * Apply of Chat wallpaper (derive.write_background): `background` holds the kind and only the fields of its kind;
     * the fields this version knows of other kinds go, keys it does not know stay as a newer version wrote them, and
     * `chats` is left alone.
     */
    void setBackground(@NonNull final KqBackground.Background background)
    {
        setBackground(background, null);
    }

    /** As {@link #setBackground(KqBackground.Background)}, a photo with its samples (part 3). */
    void setBackground(@NonNull final KqBackground.Background background, @Nullable final String[] samples)
    {
        put(object, KEY_BACKGROUND, KqBackground.writeBackground(object, background, samples).opt(KEY_BACKGROUND));
    }

    /**
     * KHANDAQ (task 16, stage 3, part 3): the entry a chat draws as stored, its own or every chat's (null for none, and
     * for one that is not an object): where a photo's samples are kept. A copy.
     */
    @Nullable
    JSONObject entryOf(@Nullable final String chatKey)
    {
        final JSONObject entry = KqBackground.entryOf(object, chatKey);
        return entry == null ? null : copy(entry);
    }

    /** The document as JSON, a copy: what the sweep reads. */
    @NonNull
    JSONObject json()
    {
        return copy(object);
    }

    @NonNull
    private static JSONObject copy(@NonNull final JSONObject value)
    {
        try
        {
            return new JSONObject(value.toString());
        }
        catch (JSONException e)
        {
            throw new IllegalStateException(e);
        }
    }

    /**
     * KHANDAQ (task 16, stage 3, part 2, design/DESIGN.md "A wallpaper for one chat, in detail"): what the
     * conversation of a chat draws (derive.resolve_background): its own entry in `chats` (the person's public key or
     * the group's chat id, matched in any case), else the wallpaper of every chat.
     */
    @NonNull
    KqBackground.Resolved chatBackground(@Nullable final String chatKey)
    {
        return KqBackground.resolve(object, chatKey);
    }

    /**
     * Apply on a chat's screen (derive.write_chat_background): the chat's entry under its key in upper case, any other
     * spelling gone, the fields of its kind and the entry's keys this version does not know; the rest as it was.
     */
    void setChatBackground(@NonNull final String chatKey, @NonNull final KqBackground.Background background)
    {
        setChatBackground(chatKey, background, null);
    }

    /** As {@link #setChatBackground(String, KqBackground.Background)}, a photo with its samples (part 3). */
    void setChatBackground(@NonNull final String chatKey, @NonNull final KqBackground.Background background,
                           @Nullable final String[] samples)
    {
        put(object, KEY_CHATS, KqBackground.writeChatBackground(object, chatKey, background, samples).opt(KEY_CHATS));
    }

    /**
     * Reset for this chat, and a chat that goes (derive.reset_chat_background): every spelling of its key leaves
     * `chats`. False when it had no entry, and nothing changed.
     */
    boolean resetChatBackground(@NonNull final String chatKey)
    {
        final Object chats = KqBackground.resetChatBackground(object, chatKey).opt(KEY_CHATS);
        if (!(chats instanceof JSONObject) || ((JSONObject) chats).length() == object.optJSONObject(KEY_CHATS).length())
        {
            return false;
        }
        put(object, KEY_CHATS, chats);
        return true;
    }

    /**
     * The document a profile made on this phone starts with: as in the system, the compact chat list and the message
     * size M, written so that the phone's older keys are never read into it (ProfileAppearance.open).
     */
    @NonNull
    static AppearanceDocument newProfile()
    {
        final AppearanceDocument made = new AppearanceDocument();
        made.setMode(MODE_SYSTEM);
        made.setDensity(DENSITY_COMPACT);
        made.setMessageSize(1f);
        return made;
    }

    /**
     * Restore default appearance (design/DESIGN.md, "Themes on the clients"): the document of a new profile, with
     * every key at the top that this version does not know kept as it was. The theme, black, the person's colours,
     * the chat backgrounds and the text settings, with whatever `type` held, are the new profile's or gone.
     */
    @NonNull
    AppearanceDocument restored()
    {
        final AppearanceDocument made = newProfile();
        final Iterator<String> keys = object.keys();
        while (keys.hasNext())
        {
            final String key = keys.next();
            if (!isKnown(key))
            {
                put(made.object, key, object.opt(key));
            }
        }
        return made;
    }

    private static boolean isKnown(@NonNull final String key)
    {
        for (final String known : KNOWN_KEYS)
        {
            if (known.equals(key))
            {
                return true;
            }
        }
        return false;
    }

    /** An authored theme of the tokens, or Air for anything else. */
    @NonNull
    private static String authored(@Nullable final Object value)
    {
        for (final String theme : KqPaletteTokens.THEMES)
        {
            if (theme.equals(value))
            {
                return theme;
            }
        }
        return KqPaletteTokens.THEMES[0];
    }

    /** What a document asks to be drawn in ({@link #theme}). */
    static final class Theme
    {
        /** An authored theme, or "custom" for the person's colours. */
        @NonNull
        final String theme;
        /** The authored theme whose palette is drawn; the person's colours lie on top of it. */
        @NonNull
        final String base;
        /** light, dark or black. */
        @NonNull
        final String variant;
        /** The person's colours of that side by seed, #rrggbb in lower case; null for an authored theme. */
        @Nullable
        final Map<String, String> custom;

        Theme(@NonNull final String theme, @NonNull final String base, @NonNull final String variant,
              @Nullable final Map<String, String> custom)
        {
            this.theme = theme;
            this.base = base;
            this.variant = variant;
            this.custom = custom == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(custom));
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof Theme))
            {
                return false;
            }
            final Theme that = (Theme) other;
            return theme.equals(that.theme) && base.equals(that.base) && variant.equals(that.variant)
                   && (custom == null ? that.custom == null : custom.equals(that.custom));
        }

        @Override
        public int hashCode()
        {
            return ((theme.hashCode() * 31 + base.hashCode()) * 31 + variant.hashCode()) * 31
                   + (custom == null ? 0 : custom.hashCode());
        }

        @NonNull
        @Override
        public String toString()
        {
            return theme + "/" + base + "/" + variant + (custom == null ? "" : " " + custom);
        }
    }

    private static void put(@NonNull final JSONObject into, @NonNull final String key, @NonNull final Object value)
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
