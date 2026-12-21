package com.zoffcc.applications.trifa;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.preference.PreferenceManager;

import java.lang.ref.WeakReference;

/**
 * KHANDAQ (19.12.2026): the photos and videos of the phone for the row of recent media of the attach sheet, asked for
 * by the tile "Show recent photos" at the start of that row, when the person taps it, and never before: the main
 * screen no longer asks for the phone's storage at its start (StoragePermission). Gallery's own picker needs no
 * permission and works as before.
 * <p>
 * What each Android asks for: READ_EXTERNAL_STORAGE on 8 to 12; READ_MEDIA_IMAGES and READ_MEDIA_VIDEO from 13; from 14
 * also READ_MEDIA_VISUAL_USER_SELECTED, the access to the photos the person chose, which counts as access too. Granted,
 * the row fills at once; refused, the tile stays; refused for good (the system asks no more), the tile opens the app's
 * page of the phone's settings. With the chosen photos alone, the row starts with "Select more" (20.12.2026).
 */
final class RecentMediaAccess
{
    private static final String TAG = "trifa.RecentMedia";
    /** The request code of the question of the tile (16 bits, as ActivityCompat wants it). */
    static final int REQUEST_RECENT = 0x5A72;
    /** Set once the tile asked: a refusal after it with no rationale left is a refusal for good. */
    static final String PREF_ASKED = "recent_media_asked";

    /** What a tap on the tile does. */
    enum Tap
    {
        /** The row is readable: it fills. */
        FILL,
        /** The system's question. */
        ASK,
        /** Refused for good: the app's page of the phone's settings. */
        SETTINGS
    }

    @Nullable
    private static Runnable pending = null;
    private static WeakReference<Activity> pendingIn = new WeakReference<>(null);

    private RecentMediaAccess()
    {
    }

    /** The permissions that read the phone's photos and videos on Android {@code sdk}; any one of them is access. */
    @NonNull
    @SuppressLint("InlinedApi") // sdk is the version of the phone
    static String[] readPermissions(final int sdk)
    {
        if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        {
            return new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        }
        if (sdk >= Build.VERSION_CODES.TIRAMISU)
        {
            return new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO};
        }
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    /** Whether the phone lets the app read its photos or videos (some of them on 14, as the person chose). */
    static boolean readable(@Nullable final Context context)
    {
        if (context == null)
        {
            return false;
        }
        for (final String permission : readPermissions(Build.VERSION.SDK_INT))
        {
            if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * KHANDAQ (QA 20.12.2026): whether Android {@code sdk} lets the app read only the photos and videos the person
     * chose: READ_MEDIA_VISUAL_USER_SELECTED ({@code chosen}) without READ_MEDIA_IMAGES ({@code images}) or
     * READ_MEDIA_VIDEO ({@code video}), from 14. The row then starts with "Select more", as iOS lets an app with a
     * limited library offer more photos.
     */
    static boolean partial(final int sdk, final boolean images, final boolean video, final boolean chosen)
    {
        return (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) && chosen && !images && !video;
    }

    /** {@link #partial(int, boolean, boolean, boolean)} as the phone has it now; never stored, as it may change. */
    static boolean partial(@Nullable final Context context)
    {
        return (context != null) && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
               && partial(Build.VERSION.SDK_INT, granted(context, Manifest.permission.READ_MEDIA_IMAGES),
                          granted(context, Manifest.permission.READ_MEDIA_VIDEO),
                          granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED));
    }

    private static boolean granted(@NonNull final Context context, @NonNull final String permission)
    {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * KHANDAQ (QA 20.12.2026): "Select more" was tapped: the same question again. While the app reads only the chosen
     * photos, Android 14 shows it each time and lets the person choose more of them, or let all be read; {@code
     * refill} reads the row again after the answer (KqActivity, {@link #onResult}), as the choice may have changed.
     */
    static void selectMore(@NonNull final Activity activity, @NonNull final Runnable refill)
    {
        pending = refill;
        pendingIn = new WeakReference<>(activity);
        ActivityCompat.requestPermissions(activity, readPermissions(Build.VERSION.SDK_INT), REQUEST_RECENT);
    }

    /**
     * What a tap does: fill when readable; else the question, unless the tile asked already and the system gives no
     * rationale any more (refused for good), when the settings open instead.
     */
    @NonNull
    static Tap tapFor(final boolean readable, final boolean askedBefore, final boolean rationale)
    {
        if (readable)
        {
            return Tap.FILL;
        }
        return (askedBefore && !rationale) ? Tap.SETTINGS : Tap.ASK;
    }

    /** The tile was tapped: {@code fill} runs once the row may be read, now or after the person's answer. */
    static void tap(@NonNull final Activity activity, @NonNull final Runnable fill)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        boolean rationale = false;
        for (final String permission : readPermissions(Build.VERSION.SDK_INT))
        {
            rationale |= ActivityCompat.shouldShowRequestPermissionRationale(activity, permission);
        }
        switch (tapFor(readable(activity), prefs.getBoolean(PREF_ASKED, false), rationale))
        {
            case FILL:
                fill.run();
                return;
            case SETTINGS:
                openSettings(activity);
                return;
            case ASK:
            default:
                prefs.edit().putBoolean(PREF_ASKED, true).apply();
                pending = fill;
                pendingIn = new WeakReference<>(activity);
                ActivityCompat.requestPermissions(activity, readPermissions(Build.VERSION.SDK_INT), REQUEST_RECENT);
        }
    }

    /**
     * The answer, from KqActivity.onRequestPermissionsResult: the row fills when the phone now lets it be read; a
     * refusal leaves the tile as it is. True when the answer was this question's.
     */
    static boolean onResult(@NonNull final Activity activity, final int requestCode)
    {
        if (requestCode != REQUEST_RECENT)
        {
            return false;
        }
        final Runnable fill = pending;
        final Activity asked = pendingIn.get();
        pending = null;
        pendingIn = new WeakReference<>(null);
        if (fill != null && asked == activity && readable(activity))
        {
            fill.run();
        }
        return true;
    }

    /** The app's own page of the phone's settings, where the person can let it read the photos. */
    static void openSettings(@NonNull final Activity activity)
    {
        try
        {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                              Uri.fromParts("package", activity.getPackageName(), null)));
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "openSettings:EE:" + e.getMessage());
        }
    }
}
