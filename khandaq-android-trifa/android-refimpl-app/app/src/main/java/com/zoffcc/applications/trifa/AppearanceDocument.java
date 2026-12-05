package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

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
