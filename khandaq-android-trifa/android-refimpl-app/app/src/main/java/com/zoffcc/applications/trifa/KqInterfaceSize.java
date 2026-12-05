package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.DisplayMetrics;
import android.util.TypedValue;

import androidx.annotation.DimenRes;
import androidx.annotation.NonNull;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the interface size on Android. Every role of the
 * interface is its default times the size times the system's text scale, at most twice its default unless the system
 * draws it larger (KqTypeScale.rolePx): as all the roles are in sp, that is the font scale of the configuration each
 * activity is made in ({@link #fontScale}), set before AppCompat makes its base context ({@link #attach}, KqActivity).
 * Glyphs and the targets of controls are in dp and keep their size. Message text and the uses of the message size are
 * drawn at the system's own scale times the message size ({@link #systemPx}), never at the interface size. Before a
 * profile opens the size is M, so the sign-in and the first launch are as the system draws them.
 */
final class KqInterfaceSize
{
    private KqInterfaceSize()
    {
    }

    /** The font scale of an activity: the system's times the interface size, at most twice, or the system's. */
    static float fontScale(final float systemScale, final float interfaceSize)
    {
        return Math.min(systemScale * interfaceSize, Math.max(KqTypeScale.INTERFACE_MAX_FACTOR, systemScale));
    }

    /**
     * The system's own text scale, which no interface size of ours changes: at M the scale of {@code res} itself (an
     * activity made at M is in the system's), otherwise the system's configuration.
     */
    static float systemScale(@NonNull final Resources res)
    {
        return ProfileAppearance.interfaceSize() == 1f ? res.getConfiguration().fontScale
                                                       : Resources.getSystem().getConfiguration().fontScale;
    }

    /**
     * The base context of an activity in the interface size of the open profile; {@code base} itself at M, so nothing
     * changes for those who never chose another size.
     */
    @NonNull
    static Context attach(@NonNull final Context base)
    {
        final float size = ProfileAppearance.interfaceSize();
        if (size == 1f)
        {
            return base;
        }
        return base.createConfigurationContext(
                override(fontScale(base.getResources().getConfiguration().fontScale, size)));
    }

    /**
     * The override of an activity's configuration: the font scale alone, every other field left undefined, so the
     * orientation, the width and the rest still follow the system when an activity takes a rotation itself
     * (android:configChanges) instead of being made again.
     */
    @NonNull
    static Configuration override(final float fontScale)
    {
        // A new Configuration is a delta with nothing defined.
        final Configuration configuration = new Configuration();
        configuration.fontScale = fontScale;
        return configuration;
    }

    /** Whether an activity was made in the interface size in force, so a profile that opens under it needs no remake. */
    static boolean inForce(@NonNull final Activity activity)
    {
        final float system = Resources.getSystem().getConfiguration().fontScale;
        final float expected = fontScale(system, ProfileAppearance.interfaceSize());
        return Math.abs(activity.getResources().getConfiguration().fontScale - expected) < 1e-3f;
    }

    /**
     * A dimension of the type in pixels at the system's own text scale, whatever the interface size: the roles of
     * message text and of the uses of the message size. At M it is as {@code res} says, the system's scale; otherwise
     * its sp at the system's scale, with the system's own curve of large text (Android 14 and later).
     */
    static float systemPx(@NonNull final Resources res, @DimenRes final int id)
    {
        if (ProfileAppearance.interfaceSize() == 1f)
        {
            return res.getDimension(id);
        }
        final TypedValue value = new TypedValue();
        res.getValue(id, value, true);
        if (value.type != TypedValue.TYPE_DIMENSION || value.getComplexUnit() != TypedValue.COMPLEX_UNIT_SP)
        {
            return res.getDimension(id);
        }
        return spPx(TypedValue.complexToFloat(value.data), Resources.getSystem().getDisplayMetrics(),
                    res.getDisplayMetrics().density);
    }

    /** sp in pixels of a density as the system's metrics draw it: its scale, and its curve from Android 14. */
    static float spPx(final float sp, @NonNull final DisplayMetrics system, final float density)
    {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, system) / system.density * density;
    }
}
