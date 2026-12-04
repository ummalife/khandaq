package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

/**
 * KHANDAQ (task 18, A12; DESIGN-spaces.md 9.7): Block screenshots (Settings > Privacy) on every screen of the app,
 * from one place. Each screen is marked when it is made, from the setting itself, so the first screen after a start
 * is covered as every other one; a change reaches the screen in front at once and the others when they come back.
 * The lock screen is always kept out of screenshots and screen recordings.
 */
final class ScreenshotGuard
{
    /** The switch of Block screenshots (pref_general.xml). */
    static final String PREF_KEY = "window_security";

    private static WeakReference<Activity> front = new WeakReference<>(null);
    /** SharedPreferences holds its listeners weakly; this one lives as long as the process. */
    @Nullable
    private static SharedPreferences.OnSharedPreferenceChangeListener changes;

    private ScreenshotGuard()
    {
    }

    /** Whether a screen of this kind is kept out of screenshots with these settings. */
    static boolean wantsSecure(@NonNull final Class<?> screen, @NonNull final SharedPreferences prefs)
    {
        return PinActivity.class.isAssignableFrom(screen) || prefs.getBoolean(PREF_KEY, false);
    }

    /** Marks or clears the window of a screen by wantsSecure. */
    static void apply(@NonNull final Activity screen, @NonNull final SharedPreferences prefs)
    {
        final Window window = screen.getWindow();
        if (window == null)
        {
            return;
        }
        if (wantsSecure(screen.getClass(), prefs))
        {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        else
        {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    /** Follows the screens of the app, from MainApplication, before any screen is made. */
    static void register(@NonNull final Application app)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        // Called on the main thread. A null key is a clear() of every setting (Android 11 and later).
        changes = (changed, key) -> {
            if (key == null || PREF_KEY.equals(key))
            {
                final Activity shown = front.get();
                if (shown != null)
                {
                    apply(shown, changed);
                }
            }
        };
        prefs.registerOnSharedPreferenceChangeListener(changes);
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityCreated(@NonNull final Activity a, @Nullable final Bundle savedInstanceState)
            {
                apply(a, prefs);
            }

            @Override
            public void onActivityStarted(@NonNull final Activity a)
            {
            }

            @Override
            public void onActivityResumed(@NonNull final Activity a)
            {
                front = new WeakReference<>(a);
                apply(a, prefs);
            }

            @Override
            public void onActivityPaused(@NonNull final Activity a)
            {
                if (front.get() == a)
                {
                    front = new WeakReference<>(null);
                }
            }

            @Override
            public void onActivityStopped(@NonNull final Activity a)
            {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull final Activity a, @NonNull final Bundle outState)
            {
            }

            @Override
            public void onActivityDestroyed(@NonNull final Activity a)
            {
            }
        });
    }
}
