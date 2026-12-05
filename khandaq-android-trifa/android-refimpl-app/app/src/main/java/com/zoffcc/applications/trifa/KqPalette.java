package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.TypedValue;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.khandaq.messenger.R;

import java.util.HashMap;
import java.util.Map;

/**
 * KHANDAQ (task 16, stage 2b, design/DESIGN.md "Themes on the clients"): the palette in force. Resources cannot change
 * at run time, so each colour role of the tokens is a theme attribute (kq_attrs.xml) and every authored palette an
 * overlay that sets them all (kq_palettes.xml, ThemeOverlay.KQ.&lt;Theme&gt;.&lt;Side&gt;). An activity puts the
 * overlay of the palette in force on its theme before its first view ({@link #apply}); a colour asked for in code by
 * its token resolves the role's attribute in the theme of the context ({@link #color}). Until a profile opens, the
 * palette in force is Air, whose overlays are the colour resources of the tokens; then the profile's theme, or the one
 * Appearance previews, on the side of the screen, black when the profile asks for it (part 2).
 */
final class KqPalette
{
    /** The theme attribute of each colour resource of the tokens. */
    private static final Map<Integer, Integer> ATTRIBUTES = new HashMap<>();

    static
    {
        for (int index = 0; index < KqPaletteTokens.COLORS.length; index++)
        {
            ATTRIBUTES.put(KqPaletteTokens.COLORS[index], KqPaletteTokens.ATTRS[index]);
        }
    }

    private KqPalette()
    {
    }

    /** The overlay of an authored theme on a side (light, dark or black); Air for a theme not known, light for a side. */
    static int overlay(@Nullable final String theme, @Nullable final String side)
    {
        return KqPaletteTokens.OVERLAYS[Math.max(0, indexOf(KqPaletteTokens.THEMES, theme))]
                [Math.max(0, indexOf(KqPaletteTokens.SIDES, side))];
    }

    /**
     * The overlay of the palette in force on a screen drawn by night or by day: the theme of the open profile (or the
     * one previewed on Appearance), Air before a profile opens; by night its black side when the profile asks for it.
     */
    static int overlayInForce(final boolean night)
    {
        return overlay(ProfileAppearance.paletteTheme(),
                       !night ? AppearanceDocument.VARIANT_LIGHT
                              : ProfileAppearance.black() ? AppearanceDocument.VARIANT_BLACK
                                                          : AppearanceDocument.VARIANT_DARK);
    }

    /**
     * Puts the palette in force on an activity's theme, on the side its configuration draws: before super.onCreate,
     * so its first view, and every fragment it brings back, is made in it. Returns the overlay put on.
     */
    static int apply(@NonNull final Activity activity)
    {
        final int overlay = overlayInForce(isNight(activity.getResources().getConfiguration()));
        activity.getTheme().applyStyle(overlay, true);
        return overlay;
    }

    static boolean isNight(@NonNull final Configuration configuration)
    {
        return (configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * A colour of the tokens by its resource (R.color.kq_*): the role's attribute in the theme of the context, when
     * the theme holds the overlay of the side the context draws; the resource otherwise (the application context, a
     * screen of a library, a context made dark on purpose under a light screen). Any other colour is the resource.
     */
    @ColorInt
    static int color(@NonNull final Context context, final int colorRes)
    {
        final Integer attribute = ATTRIBUTES.get(colorRes);
        return attribute == null ? ContextCompat.getColor(context, colorRes)
                                 : color(context, colorRes, attribute, R.attr.kqPaletteNight);
    }

    /** {@link #color} with the role's attribute and the attribute of the side of an overlay named. */
    @ColorInt
    static int color(@NonNull final Context context, final int colorRes, final int attribute, final int sideAttribute)
    {
        final TypedValue value = new TypedValue();
        if (themed(context.getTheme(), sideAttribute, attribute, isNight(context.getResources().getConfiguration()),
                   value))
        {
            return value.data;
        }
        return ContextCompat.getColor(context, colorRes);
    }

    /**
     * Whether a theme holds the colour of {@code attribute} for a screen of that side: {@code sideAttribute}, the side
     * of its overlay, is {@code night}, and the attribute, a reference followed, is a colour, put into {@code value}.
     */
    static boolean themed(@Nullable final Resources.Theme theme, final int sideAttribute, final int attribute,
                          final boolean night, @NonNull final TypedValue value)
    {
        if (theme == null || !theme.resolveAttribute(sideAttribute, value, true)
            || value.type != TypedValue.TYPE_INT_BOOLEAN || (value.data != 0) != night)
        {
            return false;
        }
        return theme.resolveAttribute(attribute, value, true) && value.type >= TypedValue.TYPE_FIRST_COLOR_INT
               && value.type <= TypedValue.TYPE_LAST_COLOR_INT;
    }

    private static int indexOf(@NonNull final String[] values, @Nullable final String value)
    {
        for (int index = 0; index < values.length; index++)
        {
            if (values[index].equals(value))
            {
                return index;
            }
        }
        return -1;
    }
}
