package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (01.12.2026, #102): the design tokens for the tests of the bubbles. The app's own resources are not loaded in
 * the unit tests, so the generated files are read as they are, and a context of them answers a dimension, a colour or a
 * time by its token, at 1dp to 1px.
 */
final class BubbleTokens
{
    private static final Pattern VALUE = Pattern.compile("<(?:dimen|color|integer) name=\"([^\"]+)\">([^<]+)</");
    /** A ratio of the tokens (tokens.json ratio): a float dimension, as build.py writes it. */
    private static final Pattern FLOAT = Pattern.compile(
            "<item name=\"([^\"]+)\" format=\"float\" type=\"dimen\">([^<]+)</item>");

    private BubbleTokens()
    {
    }

    // ---- the files ----

    /** The values of a file under res/ by their names, as they are written. */
    static Map<String, String> values(final String name)
    {
        final Map<String, String> values = new HashMap<>();
        final Matcher matcher = VALUE.matcher(read("src/main/res/" + name));
        while (matcher.find())
        {
            values.put(matcher.group(1), matcher.group(2).trim());
        }
        return values;
    }

    /** The ratios of the tokens (kq_dimens.xml, float dimensions), by name. */
    static Map<String, String> ratios()
    {
        final Map<String, String> values = new HashMap<>();
        final Matcher matcher = FLOAT.matcher(read("src/main/res/values/kq_dimens.xml"));
        while (matcher.find())
        {
            values.put(matcher.group(1), matcher.group(2).trim());
        }
        return values;
    }

    /** A dimension of the tokens, or of the app's own that takes one, in dp or sp. */
    static float dimension(final String name)
    {
        final String value = values("values/kq_dimens.xml").containsKey(name)
                             ? values("values/kq_dimens.xml").get(name) : values("values/air_dimens.xml").get(name);
        if (value == null)
        {
            throw new AssertionError("no dimension " + name);
        }
        return value.startsWith("@dimen/") ? dimension(value.substring("@dimen/".length()))
                                           : Float.parseFloat(value.replaceAll("[a-z]+$", ""));
    }

    /** A colour of the tokens, of the light theme or the dark one. */
    static int color(final String name, final boolean dark)
    {
        final String value = values(dark ? "values-night/kq_colors.xml" : "values/kq_colors.xml").get(name);
        if (value == null)
        {
            throw new AssertionError("no colour " + name);
        }
        final long hex = Long.parseLong(value.substring(1), 16);
        return (int) (value.length() == 7 ? 0xFF000000L | hex : hex);
    }

    // ---- the names of the resources ----

    /** The name of a resource by its id among those of {@code type} (R.dimen, R.color, R.integer). */
    static String name(final Class<?> type, final int id)
    {
        try
        {
            for (final Field field : type.getFields())
            {
                if (field.getType() == int.class && field.getInt(null) == id)
                {
                    return field.getName();
                }
            }
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
        return null;
    }

    static String colorName(final int id)
    {
        return name(R.color.class, id);
    }

    // ---- a context of them ----

    /** The app's light theme at a font scale; the platform's own resources stay as they are. */
    static Context context(final Context base, final float fontScale)
    {
        return context(base, fontScale, null);
    }

    /**
     * {@link #context(Context, float)} with stand-ins for drawables of the app, which the unit tests do not have
     * either: {@code standIns} gives one by its id, or null for none.
     */
    static Context context(final Context base, final float fontScale,
                           @Nullable final IntFunction<Drawable> standIns)
    {
        final Resources real = base.getResources();
        final Configuration configuration = new Configuration(real.getConfiguration());
        configuration.fontScale = fontScale;
        final Map<Integer, Float> known = new HashMap<>();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), configuration)
        {
            @Override
            public float getDimension(final int id)
            {
                final Float kept = known.get(id);
                if (kept != null)
                {
                    return kept;
                }
                final String name = name(R.dimen.class, id);
                if (name == null)
                {
                    return super.getDimension(id);
                }
                final float value = dimension(name) * (name.startsWith("kq_text_") || name.startsWith("kq_line_")
                                                       ? fontScale : 1f);
                known.put(id, value);
                return value;
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return name(R.dimen.class, id) == null ? super.getDimensionPixelSize(id) : Math.round(getDimension(id));
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                final String name = colorName(id);
                return name == null ? super.getColor(id, theme) : BubbleTokens.color(name, false);
            }

            @Override
            public void getValue(final int id, final TypedValue outValue, final boolean resolveRefs)
            {
                final String name = name(R.dimen.class, id);
                final String ratio = name == null ? null : ratios().get(name);
                if (ratio == null)
                {
                    super.getValue(id, outValue, resolveRefs);
                    return;
                }
                // A ratio (AirTileView's corners): read by ResourcesCompat.getFloat.
                outValue.type = TypedValue.TYPE_FLOAT;
                outValue.data = Float.floatToIntBits(Float.parseFloat(ratio));
            }

            @Override
            public float getFloat(final int id)
            {
                // Android 10 and later: ResourcesCompat.getFloat reads here, not through getValue.
                final String name = name(R.dimen.class, id);
                final String ratio = name == null ? null : ratios().get(name);
                return ratio == null ? super.getFloat(id) : Float.parseFloat(ratio);
            }

            @Override
            public int getInteger(final int id)
            {
                final String name = name(R.integer.class, id);
                return name == null ? super.getInteger(id)
                                    : Integer.parseInt(values("values/kq_dimens.xml").get(name));
            }

            @Override
            public XmlResourceParser getAnimation(final int id)
            {
                // One of the platform's curves stands for the app's.
                return super.getAnimation(name(R.interpolator.class, id) == null
                                          ? id : android.R.interpolator.decelerate_cubic);
            }

            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                final Drawable standIn = standIns == null ? null : standIns.apply(id);
                return standIn != null ? standIn : super.getDrawable(id, theme);
            }

            @Override
            public Configuration getConfiguration()
            {
                return configuration;
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File file = new File(root + name);
            if (file.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
