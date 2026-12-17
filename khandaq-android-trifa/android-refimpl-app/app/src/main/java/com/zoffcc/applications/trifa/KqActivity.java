package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import java.util.Arrays;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): every activity of the app is made in the interface
 * size of the open profile (KqInterfaceSize.attach), before AppCompat makes its base context, so its first frame is
 * drawn in it. The activities that cannot extend this one (a list or preference activity, a library's) call
 * KqInterfaceSize.attach in their own attachBaseContext.
 * <p>
 * KHANDAQ (task 16, stage 2b, "Themes on the clients"): and in the palette in force (KqPalette.apply), before
 * super.onCreate; those that cannot extend this one call KqPalette.apply there themselves. One that comes back in front
 * after the palette in force changed under it (a theme applied, a preview put back while it was away) is made again in
 * the palette in force.
 * <p>
 * KHANDAQ (task 16, stage 2b, part 3, "Your colours"): it holds the person's colours of its side while they are the
 * theme (KqPalette.Holder), taken with the overlay, and is made again when they changed under it.
 * <p>
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 7.1): an activity that shows nothing of the open profile ({@link
 * #profileLook} false: the PIN screens) is made at the system's text size in the default palette instead.
 */
public class KqActivity extends AppCompatActivity implements KqPalette.Holder
{
    /** The overlay this activity was made in. */
    private int overlay = 0;
    /** The person's colours it was made in, or null. */
    @Nullable
    private int[] custom = null;

    @Override
    protected void attachBaseContext(final Context newBase)
    {
        // KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): a screen drawn dark takes the night resources
        // whatever the app's mode, so KqPalette.apply puts on the dark side of the theme in force (black with the black
        // background) and the person's dark colours. Set before AppCompat makes the base context, it applies at
        // creation and recreates nothing, as on the call screens.
        if (drawnDark())
        {
            getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        }
        // KHANDAQ (task 18, A8): the second space's preferences and folders, while this process runs it (Spaces.wrap).
        if (!profileLook())
        {
            super.attachBaseContext(Spaces.wrap(newBase));
            return;
        }
        super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));
    }

    /**
     * Whether this activity is drawn in the look of the open profile: its palette, its colours and its interface size.
     * Asked before the activity has its intent, so the answer may not depend on it.
     */
    protected boolean profileLook()
    {
        return true;
    }

    /**
     * KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): whether this activity is drawn in the dark side of the
     * theme in force whatever the app's mode, as the kit draws its media screens. Asked before the activity has its
     * intent, so the answer may not depend on it.
     */
    protected boolean drawnDark()
    {
        return false;
    }

    /**
     * KHANDAQ (task 16, stage 5): whether this activity, coming to the front, is made again in a look an import applied
     * (ProfileAppearance.takeRemake); the screen of the import itself leaves it to the one under it.
     */
    protected boolean takesRemake()
    {
        return true;
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState)
    {
        if (profileLook())
        {
            overlay = KqPalette.apply(this);
            custom = ProfileAppearance.customInForce(KqPalette.isNight(getResources().getConfiguration()));
        }
        else
        {
            overlay = KqPalette.applyDefault(this);
            custom = null;
        }
        super.onCreate(savedInstanceState);
    }

    /**
     * KHANDAQ (task 25): a change this screen takes itself (a rotation, android:configChanges) gives its resources the
     * plain locale again: its numbers keep the decided digits (AppDigits.applyNumbering).
     */
    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig)
    {
        super.onConfigurationChanged(newConfig);
        AppDigits.applyNumbering(getResources());
    }

    @Nullable
    @Override
    public int[] customPalette()
    {
        return custom;
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        final boolean night = KqPalette.isNight(getResources().getConfiguration());
        if (!profileLook())
        {
            if (overlay != KqPalette.overlayDefault(night))
            {
                recreate();
            }
            return;
        }
        // KHANDAQ (task 16, stage 5): an imported look was applied on a screen that has gone; this one, the first to
        // come to the front after it, is made again in it as Restore makes Settings: its mode, its palette, its sizes.
        // Never during a call, as no choice of the look makes a screen again then; the next one after it takes it.
        final String imported = takesRemake() && Callstate.state == 0 ? ProfileAppearance.takeRemake() : null;
        if (imported != null)
        {
            ThemeTransitionHelper.remakeInChoice(this, imported);
            return;
        }
        if (overlay != KqPalette.overlayInForce(night)
            || !Arrays.equals(custom, ProfileAppearance.customInForce(night)))
        {
            recreate();
        }
    }
}
