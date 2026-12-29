package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.TypedValue;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.view.ContextThemeWrapper;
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
 * <p>
 * A person's own colours (part 3, "Your colours") cannot be an overlay: they are derived on the device
 * (ProfileAppearance.customInForce, KqDerive) and reach the roles drawn in code, the bubble fills, inks, meta, links,
 * plates, the seen mark, the accent and the ground ({@link #CUSTOM_ROLES}). The context that draws them holds them (a
 * {@link Holder}: every KqActivity, the preview of Your colours). On Android 11 and later they reach the rest of a
 * screen too (task 56, APP-15): {@link #apply} lays them over the activity's resources as a table (KqCustomColours)
 * and points every role at it (ThemeOverlay.KQ.Custom); a context drawn on a side of its own ({@link Themed}: a
 * preview, a dialog over a media screen, the tile of a call) lays its palette over its own resources the same way.
 * Before Android 11 the rest stays the base's.
 */
final class KqPalette
{
    /** The theme attribute of each colour resource of the tokens. */
    private static final Map<Integer, Integer> ATTRIBUTES = new HashMap<>();

    /** The roles a person's colours reach, drawn in code (design/DESIGN.md "Themes on the clients", Android). */
    static final String[] CUSTOM_ROLES = {"bubble-own", "bubble-own-ink", "bubble-own-meta", "bubble-own-link",
                                          "bubble-own-plate", "bubble-own-selected", "bubble-other",
                                          "bubble-other-ink", "bubble-other-meta", "bubble-other-link",
                                          "bubble-other-plate", "bubble-other-selected", "mark-seen", "accent",
                                          "chat-ground"};
    /** The place in a palette (KqPaletteTokens.ROLES) of each colour resource of CUSTOM_ROLES. */
    private static final Map<Integer, Integer> CUSTOM = new HashMap<>();

    static
    {
        for (int index = 0; index < KqPaletteTokens.COLORS.length; index++)
        {
            ATTRIBUTES.put(KqPaletteTokens.COLORS[index], KqPaletteTokens.ATTRS[index]);
            for (final String role : CUSTOM_ROLES)
            {
                if (role.equals(KqPaletteTokens.ROLES[index]))
                {
                    CUSTOM.put(KqPaletteTokens.COLORS[index], index);
                }
            }
        }
    }

    /** A context that draws a person's colours: the palette of its side, by KqPaletteTokens.ROLES, or null. */
    interface Holder
    {
        @Nullable
        int[] customPalette();

        /**
         * Task 56 (level 4): the person's bars of its side, by KqDeriveTokens.BAR_ROLES, or null: those in force for
         * a KqActivity; a context drawn on a side of its own (a dialog over a media screen, the tile of a call) draws
         * no bar, but the preview of Your colours draws those being chosen (level 5, {@link Themed#bars}).
         */
        @Nullable
        default int[] customBars()
        {
            return null;
        }
    }

    /**
     * A context drawn on a side of its own whatever the side of the screen, in an overlay with a person's colours, or
     * none: the preview of Your colours on the side being edited and of an imported look, a dialog, a sheet or a menu
     * over a media screen (AirUi.appThemed), the tile of a call (AirCallStageController.darkContext). Its palette
     * reaches the roles drawn in code. On Android 11 and later it reaches every role too (task 56, APP-15): its table
     * goes over the context's own resources, which the system makes anew for its configuration without the table of
     * the activity's ({@link #layInForce}, {@link #lay}), before its theme is made, so the theme need not be moved onto
     * them; once the overlays are on, {@link #everyRole} points every role at it.
     */
    static final class Themed extends ContextThemeWrapper implements Holder
    {
        @Nullable
        private final int[] palette;
        /** Task 56 (level 5): the bars it draws, those of a preview, or null for none. */
        @Nullable
        private int[] bars;
        /** Whether a table of its palette is laid over its resources, which its roles may then point at. */
        private boolean laid;

        Themed(@NonNull final Context base, final int overlay, final boolean night, @Nullable final int[] palette)
        {
            super(base, overlay);
            this.palette = palette;
            final Configuration configuration = new Configuration(base.getResources().getConfiguration());
            configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                                   | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
            applyOverrideConfiguration(configuration);
        }

        /**
         * Task 56 (APP-15 level 5): its theme starts as a copy of its base's (ContextThemeWrapper.initializeTheme), and
         * its resources, made for its own configuration, are of an asset manager of their own. Across asset managers
         * Android 9 copies only the platform's attributes: the app's go, and with them each of the platform's that
         * points at one of the app's (android:textColorLink at colorAccent), so a TextView made in it could not read
         * its text appearance. The app's theme fills, before the overlay, what the copy lacks and changes nothing the
         * copy holds: where the copy keeps every attribute (Android 10 and later), the theme stays as it was.
         */
        @Override
        protected void onApplyThemeResource(final Resources.Theme theme, final int resid, final boolean first)
        {
            if (first)
            {
                theme.applyStyle(R.style.AppTheme, false);
            }
            super.onApplyThemeResource(theme, resid, first);
        }

        @Nullable
        @Override
        public int[] customPalette()
        {
            return palette;
        }

        @Nullable
        @Override
        public int[] customBars()
        {
            return bars;
        }

        /**
         * Task 56 (level 5, design/DESIGN.md "Colours of the whole app"): the bars of a preview, by
         * KqDeriveTokens.BAR_ROLES, which its header then stands on (AirBars), or null for none. Returns this context.
         */
        @NonNull
        Themed bars(@Nullable final int[] shown)
        {
            bars = shown;
            return this;
        }

        /**
         * Lays the table of the person's colours in force over its resources, read on its side, before its theme is
         * made: for a palette that is the one in force on its side (a dialog over a media screen, the tile of a call).
         * Nothing without a palette, before Android 11, or when the table could not be laid. Returns this context.
         */
        @NonNull
        Themed layInForce()
        {
            laid = palette != null && KqCustomColours.lay(this);
            return this;
        }

        /**
         * The same for a palette not in force, a preview's: a table of it, the same on both sides, in the screen's own
         * loader ({@link KqCustomColours.Preview}).
         */
        @NonNull
        Themed lay(@NonNull final KqCustomColours.Preview table)
        {
            laid = palette != null && table.lay(this, palette);
            return this;
        }

        /**
         * Points every role at the table laid (ThemeOverlay.KQ.Custom), after the overlays it is drawn in; without a
         * table they stay on the overlays. Returns this context.
         */
        @NonNull
        Themed everyRole()
        {
            if (laid)
            {
                getTheme().applyStyle(KqPaletteTokens.CUSTOM_OVERLAY, true);
            }
            return this;
        }
    }

    /**
     * The person's colours a context draws: those of the nearest context that sets a theme, when it holds them. A
     * context made in another theme on purpose (a theme card) holds none, so it draws its overlay as it is; one drawn
     * on a side of its own holds the person's colours of that side ({@link Themed}).
     */
    @Nullable
    static int[] customOf(@Nullable final Context context)
    {
        Context at = context;
        while (at instanceof ContextWrapper)
        {
            if (at instanceof Holder)
            {
                return ((Holder) at).customPalette();
            }
            if (at instanceof ContextThemeWrapper || at instanceof android.view.ContextThemeWrapper)
            {
                return null;
            }
            at = ((ContextWrapper) at).getBaseContext();
        }
        return null;
    }

    /**
     * Task 56 (level 4, design/DESIGN.md "Colours of the whole app"): the person's bars a context draws, by
     * KqDeriveTokens.BAR_ROLES: those of the nearest context that holds colours ({@link Holder}), through the theme of
     * a toolbar (app:theme) or any other wrapper, since a bar is the screen's; null without them.
     */
    @Nullable
    static int[] barsOf(@Nullable final Context context)
    {
        Context at = context;
        while (at instanceof ContextWrapper)
        {
            if (at instanceof Holder)
            {
                return ((Holder) at).customBars();
            }
            at = ((ContextWrapper) at).getBaseContext();
        }
        return null;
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
     * so its first view, and every fragment it brings back, is made in it. With a person's own colours in force, on
     * Android 11 and later, their table goes over the activity's resources and then every role is pointed at it; the
     * roles stay on the overlay when the table could not be laid. Returns the overlay put on.
     */
    static int apply(@NonNull final Activity activity)
    {
        final int overlay = overlayInForce(isNight(activity.getResources().getConfiguration()));
        activity.getTheme().applyStyle(overlay, true);
        if (KqCustomColours.lay(activity))
        {
            activity.getTheme().applyStyle(KqPaletteTokens.CUSTOM_OVERLAY, true);
        }
        return overlay;
    }

    /**
     * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 7.1): the overlay of the default palette, Air on the side the system
     * draws, whatever profile is open: the lock shows nothing of the space that was open.
     */
    static int overlayDefault(final boolean night)
    {
        return overlay(KqPaletteTokens.THEMES[0],
                       night ? AppearanceDocument.VARIANT_DARK : AppearanceDocument.VARIANT_LIGHT);
    }

    /** {@link #apply} with the default palette (overlayDefault). */
    static int applyDefault(@NonNull final Activity activity)
    {
        final int overlay = overlayDefault(isNight(activity.getResources().getConfiguration()));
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
        if (attribute == null)
        {
            return ContextCompat.getColor(context, colorRes);
        }
        final Integer role = CUSTOM.get(colorRes);
        if (role != null)
        {
            final int[] custom = customOf(context);
            if (custom != null)
            {
                return custom[role];
            }
        }
        return color(context, colorRes, attribute, R.attr.kqPaletteNight);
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
