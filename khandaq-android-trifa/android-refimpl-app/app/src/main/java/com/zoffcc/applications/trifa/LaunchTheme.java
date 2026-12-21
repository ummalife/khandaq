package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Build;
import android.preference.PreferenceManager;
import android.util.Log;

import org.khandaq.messenger.R;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.StyleRes;

/**
 * KHANDAQ (inbox #108): the launch screen in the theme chosen in the app. The system draws it before the app runs, in
 * the system's own theme: with Dark chosen in the app on a light phone a white screen came before the dark one, and with
 * Light on a dark phone the reverse. Android 12 and later keep a theme for the launch screens of an app, and the app
 * says which one. Nothing on screen changes by that, unlike with a night mode set for the whole app, which draws every
 * open screen a second time. "As in the system" gives the launch screen back to the manifest. An older Android draws
 * the manifest's theme whatever the app chose (docs/PARITY.md, SET-05).
 * <p>
 * KHANDAQ (task 16, stage 2): the theme is the profile's now, and the launch screen comes before any profile opens:
 * it follows the system, as the sign-in does, so it never tells which profile was opened last (design/DESIGN.md,
 * "Before a profile is open"). {@link #followSystem} takes back a theme the system was told before; the two launch
 * themes stay, under their names, for a system that still keeps one of them until then.
 */
final class LaunchTheme
{
    private static final String TAG = "trifa.LaunchTheme";

    /** The choice the system was told last: it is told of a change, not at each start. */
    static final String PREF_TOLD = "launch_theme_told";
    /** The choice of a launch screen in the lock's ground (task 18). */
    static final String LOCK = "lock";

    private LaunchTheme()
    {
    }

    /** The next launch screen follows the system: a theme told before is taken back, once. */
    static void followSystem(@NonNull final Activity activity)
    {
        tell(activity, "0");
    }

    /**
     * KHANDAQ (task 18; docs/DESIGN-spaces.md 3.3, 7.1): with the lock on, the next launch screen is the lock's ground,
     * whatever the system's theme, as the lock itself is: the first frame of a start is then the lock's, and the restart
     * that opens or closes the second space shows no light frame between two locks. Without the lock it follows the
     * system, as before.
     */
    static void forLock(@NonNull final Activity activity, final boolean lockOn)
    {
        if (lockOn)
        {
            tell(activity, LOCK);
            return;
        }
        followSystem(activity);
    }

    /**
     * KHANDAQ (task 18): the start screen's own window comes after the launch screen and before the lock: while the lock
     * is on it is the lock's ground too (it was the light splash_bg), so no light frame comes between them. Before
     * super.onCreate, on any Android.
     */
    static void startWindow(@NonNull final Activity activity, final boolean lockOn)
    {
        if (lockOn)
        {
            activity.setTheme(R.style.SplashTheme_Lock);
        }
    }

    /** {@code choice} (dark_mode_pref) is the theme of the app: the next launch screen comes in it. */
    static void tell(@NonNull final Activity activity, @Nullable final String choice)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || choice == null)
        {
            return;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        if (choice.equals(prefs.getString(PREF_TOLD, null)))
        {
            return;
        }
        try
        {
            Api31.keep(activity, styleOf(choice));
            prefs.edit().putString(PREF_TOLD, choice).apply();
        }
        catch (RuntimeException e)
        {
            // The launch screen stays as it was; the system is told again when the app is next opened.
            Log.i(TAG, "tell:EE:" + e.getMessage());
        }
    }

    /** The launch theme of a choice, read as MainApplication.applyDarkModeFromPref reads it; none for the system's. */
    @StyleRes
    @RequiresApi(Build.VERSION_CODES.S)
    static int styleOf(@NonNull final String choice)
    {
        switch (choice)
        {
            case "0":
                return Resources.ID_NULL;
            case "1":
                return R.style.SplashTheme_Dark;
            case LOCK:
                return R.style.SplashTheme_Lock;
            default:
                return R.style.SplashTheme_Light;
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static final class Api31
    {
        private Api31()
        {
        }

        static void keep(final Activity activity, @StyleRes final int style)
        {
            activity.getSplashScreen().setSplashScreenTheme(style);
        }
    }
}
