package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.PopupWindow;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

/**
 * KHANDAQ (task 18, A12; DESIGN-spaces.md 9.7): Block screenshots (Settings > Privacy) on every screen of the app,
 * from one place. Each screen is marked when it is made, from the setting itself, so the first screen after a start
 * is covered as every other one; a change reaches the screen in front at once and the others when they come back.
 * The lock screen is always kept out of screenshots and screen recordings.
 * <p>
 * KHANDAQ (task 18, A12b): a dialog, a sheet and a popup are windows of their own, which the mark of the screen under
 * them does not cover: each is marked as the screen it opens over. The dialogs of AlertDialog.Builder are made by
 * DialogBuilder and PlatformDialogBuilder, which mark them in create(); a sheet and a plain dialog are marked where
 * they are made, a popup once it is shown.
 * <p>
 * KHANDAQ (task 18, A4; DESIGN-spaces.md 9.7): with the lock on, the recent apps never show a chat: from Android 13
 * every screen asks for no picture of it there (setRecentsScreenshotEnabled); below that the only way is FLAG_SECURE on
 * every window, which also keeps screenshots out, and the settings say so.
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
        return PinActivity.class.isAssignableFrom(screen) || wantsSecure(prefs);
    }

    /**
     * Whether every window is kept out of screenshots: Block screenshots, or a lock that can keep chats out of the
     * recent apps no other way.
     */
    static boolean wantsSecure(@NonNull final SharedPreferences prefs)
    {
        return prefs.getBoolean(PREF_KEY, false) || (lockOn(prefs) && lockHidesScreenshots());
    }

    /** Whether what opens in this context is kept out of screenshots: as the screen it opens over, else the setting. */
    static boolean wantsSecure(@NonNull final Context context)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final Activity screen = screenOf(context);
        return screen != null ? wantsSecure(screen.getClass(), prefs) : wantsSecure(prefs);
    }

    /**
     * Whether the lock is on (App lock): the recent apps then show no chat. Always in the second space (task 18, A8),
     * which exists only behind the lock and whose preferences do not hold the device's switch.
     */
    static boolean lockOn(@NonNull final SharedPreferences prefs)
    {
        return prefs.getBoolean(AppLockHelper.PREF_ENABLED, false) || Spaces.secondLive();
    }

    /**
     * Whether keeping a chat out of the recent apps also keeps screenshots out: below Android 13, where FLAG_SECURE is
     * the only way; from Android 13 a screen asks the recent apps alone (setRecentsScreenshotEnabled).
     */
    static boolean lockHidesScreenshots()
    {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU;
    }

    @Nullable
    private static Activity screenOf(@Nullable Context context)
    {
        while (context instanceof ContextWrapper)
        {
            if (context instanceof Activity)
            {
                return (Activity) context;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /** Marks or clears the window of a dialog or a sheet, before or after it is shown. */
    static void mark(@NonNull final Dialog dialog)
    {
        final Window window = dialog.getWindow();
        if (window == null)
        {
            return;
        }
        if (wantsSecure(dialog.getContext()))
        {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        else
        {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    /** Marks or clears the window of a popup; it has one only once it is shown, so this is called after that. */
    static void mark(@NonNull final PopupWindow popup)
    {
        final View content = popup.getContentView();
        if (content == null || !popup.isShowing())
        {
            return;
        }
        final View root = content.getRootView();
        if (!(root.getLayoutParams() instanceof WindowManager.LayoutParams))
        {
            return;
        }
        final WindowManager.LayoutParams params = (WindowManager.LayoutParams) root.getLayoutParams();
        final boolean secure = wantsSecure(content.getContext());
        if (secure == ((params.flags & WindowManager.LayoutParams.FLAG_SECURE) != 0))
        {
            return;
        }
        if (secure)
        {
            params.flags |= WindowManager.LayoutParams.FLAG_SECURE;
        }
        else
        {
            params.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
        }
        final WindowManager windows = (WindowManager) content.getContext().getSystemService(Context.WINDOW_SERVICE);
        if (windows != null)
        {
            windows.updateViewLayout(root, params);
        }
    }

    /** AlertDialog.Builder (AndroidX) whose dialog is marked when it is made, by create() and by show(). */
    static final class DialogBuilder extends androidx.appcompat.app.AlertDialog.Builder
    {
        DialogBuilder(@NonNull final Context context)
        {
            super(context);
        }

        @NonNull
        @Override
        public androidx.appcompat.app.AlertDialog create()
        {
            final androidx.appcompat.app.AlertDialog dialog = super.create();
            mark(dialog);
            return dialog;
        }
    }

    /** AlertDialog.Builder of the platform whose dialog is marked when it is made, by create() and by show(). */
    static final class PlatformDialogBuilder extends android.app.AlertDialog.Builder
    {
        PlatformDialogBuilder(final Context context)
        {
            super(context);
        }

        @Override
        public android.app.AlertDialog create()
        {
            final android.app.AlertDialog dialog = super.create();
            mark(dialog);
            return dialog;
        }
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        {
            // The recent apps take no picture of a screen while the lock is on (9.7).
            screen.setRecentsScreenshotEnabled(!lockOn(prefs));
        }
    }

    /** Follows the screens of the app, from MainApplication, before any screen is made. */
    static void register(@NonNull final Application app)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        // Called on the main thread. A null key is a clear() of every setting (Android 11 and later).
        changes = (changed, key) -> {
            if (key == null || PREF_KEY.equals(key) || AppLockHelper.PREF_ENABLED.equals(key))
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
