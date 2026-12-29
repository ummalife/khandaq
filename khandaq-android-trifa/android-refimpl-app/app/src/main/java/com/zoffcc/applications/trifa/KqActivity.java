package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.Log;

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
 * theme (KqPalette.Holder), taken with the overlay, and is made again when they changed under it; their bars too
 * (task 56, level 4), which its menu, its headers and the system bars beside them draw (AirBars).
 * <p>
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 7.1): an activity that shows nothing of the open profile ({@link
 * #profileLook} false: the PIN screens) is made at the system's text size in the default palette instead.
 */
public class KqActivity extends AppCompatActivity implements KqPalette.Holder
{
    private static final String TAG = "trifa.KqActivity";
    /** KHANDAQ (inbox 9639): the saved state's mark of an activity made by a recreate of the one before it. */
    static final String STATE_REMADE = "kq_remade";

    /** The overlay this activity was made in. */
    private int overlay = 0;
    /** The person's colours it was made in, or null. */
    @Nullable
    private int[] custom = null;
    /** The person's bars it was made in (task 56), or null. */
    @Nullable
    private int[] bars = null;
    /** Whether a recreate of the activity before it made this one. */
    private boolean remade = false;
    /** Whether this activity was in front once (onResume). */
    private boolean resumedOnce = false;
    /** Whether this activity asked for its own recreate: the next one is marked remade in the saved state. */
    private boolean recreating = false;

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
        remade = (savedInstanceState != null) && savedInstanceState.getBoolean(STATE_REMADE, false);
        if (profileLook())
        {
            overlay = KqPalette.apply(this);
            custom = ProfileAppearance.customInForce(KqPalette.isNight(getResources().getConfiguration()));
            bars = ProfileAppearance.barsInForce(KqPalette.isNight(getResources().getConfiguration()));
        }
        else
        {
            overlay = KqPalette.applyDefault(this);
            custom = null;
            bars = null;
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

    @Nullable
    @Override
    public int[] customBars()
    {
        return bars;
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
            || !Arrays.equals(bars, ProfileAppearance.barsInForce(night))
            || !Arrays.equals(custom, ProfileAppearance.customInForce(night)))
        {
            recreate();
        }
    }

    /**
     * KHANDAQ (inbox 9639, 19.12.2026): an activity a recreate made is not made again before it was once in front. A
     * remake for a change of look or of language comes from the person, on a screen in front; a second one asked for
     * before the first remake was even in front is a loop. On Android 12 and earlier AppCompat made every screen again
     * in its onStart, without end, because the languages of the screen's configuration never matched those it kept
     * (AppLocaleHelper.setAppCompatLocales): the start screen flickered and took no touch. That cause is gone; this
     * keeps any other such loop to one remake, on a slow phone too. AppCompat's own remake (ActivityCompat.recreate, on
     * Android 9 and later) comes here as well.
     */
    @Override
    public void recreate()
    {
        if (refusesRecreate(remade, resumedOnce))
        {
            Log.w(TAG, getClass().getSimpleName() + ": made by a recreate and not yet in front, another is refused");
            return;
        }
        recreating = true;
        super.recreate();
    }

    /** Whether an activity refuses a recreate: one a recreate made ({@code remade}) that was never in front yet. */
    static boolean refusesRecreate(final boolean remade, final boolean resumedOnce)
    {
        return remade && !resumedOnce;
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        resumedOnce = true;
    }

    /** KHANDAQ (19.12.2026): the answer to the question of storage a save asked (StoragePermission). */
    @Override
    public void onRequestPermissionsResult(final int requestCode, @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults)
    {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        StoragePermission.onResult(this, requestCode);
        // KHANDAQ (19.12.2026): and to the question of the tile "Show recent photos" (RecentMediaAccess).
        RecentMediaAccess.onResult(this, requestCode);
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_REMADE, recreating);
    }
}
