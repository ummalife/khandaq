package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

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

    private static final String KEY_FORMAT = "format";
    private static final String KEY_VERSION = "version";
    private static final String KEY_MODE = "mode";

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
}
