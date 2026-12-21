package com.zoffcc.applications.trifa;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

/**
 * KHANDAQ (10.12.2026): the permission of notifications on Android 13 and later (POST_NOTIFICATIONS), asked once on
 * this device: on the first main screen after a profile opens, as iOS asks once at its start. The main screen used to
 * ask on every creation, so after a refusal any remake of it (a theme, a language, the interface size, an imported
 * look) brought the system's dialog back, which Android shows a second time. Now a refusal stands: the app asks no
 * more by itself, and the way back is Settings > Notifications, where "Allow notifications" stands while Android
 * does not show Khandaq's notifications: a tap shows the dialog while Android still offers it, else opens the phone's
 * page of Khandaq's notifications. The device's flag (Spaces.devicePreferences), not a profile's: a new profile or the
 * second space does not ask again. Nothing here logs more than the step.
 *
 * KHANDAQ (10.12.2026, one question a visit): the system's dialog counts as the main screen's question of its visit.
 * Android brings the main screen back when the dialog closes, and that return used to ask the battery question at once
 * (AirBatteryQuestion), or show the window of a new version (UpdateFlow): two questions in a row. Each return of the
 * main screen asks holdsOthersAtReturn once; while the dialog is due at this start, asked for, or answered since the
 * last return, the others wait for the next return.
 */
final class NotificationPermission
{
    private static final String TAG = "trifa.NotifPermission";
    /** The device's flag: the app asked once, or found a refusal from before (no dialog of its own after that). */
    static final String PREF_ASKED = "kq_post_notifications_asked";
    /** The request code of the dialog; MainActivityPermissionsDispatcher passes over a code that is not its own. */
    static final int REQUEST_CODE = 7311;
    /** The runtime permission came with Android 13. */
    static final int FROM_SDK = Build.VERSION_CODES.TIRAMISU;

    /** What a tap on Allow notifications does. */
    enum Way
    {
        /** The system's dialog: Android still offers it (never asked, or refused once). */
        DIALOG,
        /** The phone's page of Khandaq's notifications: refused for good, or off by the person there. */
        SETTINGS
    }

    /** The system's dialog and the visit of the main screen it belongs to. Main thread. */
    enum Visit
    {
        /** No dialog of this visit. */
        NONE,
        /** Asked for, not answered yet: it is coming over this return, or it is up. */
        ASKED,
        /** Answered: the next return of the main screen is the one the dialog's closing brings. */
        ANSWERED
    }

    private static Visit visit = Visit.NONE;

    private NotificationPermission()
    {
    }

    /**
     * Whether the first main screen asks: Android 13 or later, not granted, never asked on this device and no refusal
     * from before (a refusal makes the system offer its rationale; asking then would bring the dialog back).
     */
    static boolean asksAtStart(final int sdk, final boolean granted, final boolean asked, final boolean refusedBefore)
    {
        return sdk >= FROM_SDK && !granted && !asked && !refusedBefore;
    }

    /**
     * The way of a tap on Allow notifications: the dialog while Android 13 or later still shows it (the permission not
     * granted, and refused once at most: the rationale, or never asked), else the phone's settings.
     */
    @NonNull
    static Way wayOfTap(final int sdk, final boolean granted, final boolean asked, final boolean refusedBefore)
    {
        return sdk >= FROM_SDK && !granted && (refusedBefore || !asked) ? Way.DIALOG : Way.SETTINGS;
    }

    /** Whether Settings > Notifications shows Allow notifications: Android does not show Khandaq's notifications. */
    static boolean rowShown(final boolean notificationsEnabled)
    {
        return !notificationsEnabled;
    }

    // ---- the phone ----

    static boolean granted(@NonNull final Context context)
    {
        return Build.VERSION.SDK_INT < FROM_SDK
               || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                  == PackageManager.PERMISSION_GRANTED;
    }

    static boolean enabled(@NonNull final Context context)
    {
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    private static boolean refusedBefore(@NonNull final Activity activity)
    {
        return Build.VERSION.SDK_INT >= FROM_SDK
               && ActivityCompat.shouldShowRequestPermissionRationale(activity,
                                                                      Manifest.permission.POST_NOTIFICATIONS);
    }

    static boolean asked(@NonNull final Context context)
    {
        return Spaces.devicePreferences(context).getBoolean(PREF_ASKED, false);
    }

    private static void markAsked(@NonNull final Context context)
    {
        final SharedPreferences prefs = Spaces.devicePreferences(context);
        prefs.edit().putBoolean(PREF_ASKED, true).apply();
    }

    @SuppressLint("InlinedApi") // asksAtStart and wayOfTap ask for Android 13 first
    private static void request(@NonNull final Activity activity)
    {
        markAsked(activity);
        visit = Visit.ASKED;
        ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.POST_NOTIFICATIONS},
                                          REQUEST_CODE);
    }

    /**
     * Whether a return of the main screen keeps its other questions back: the dialog is due at this start (the
     * database opens after the first return of a cold start), or the dialog belongs to this visit.
     */
    static boolean holdsAtReturn(final boolean dueAtStart, @NonNull final Visit state)
    {
        return dueAtStart || state != Visit.NONE;
    }

    /**
     * What the next return finds: the dialog's own return comes after its answer; a dialog asked for over this return
     * makes the next one its own, so an answer that never came (the process went) holds one return, not every one.
     */
    @NonNull
    static Visit afterReturn(@NonNull final Visit state)
    {
        return state == Visit.ASKED ? Visit.ANSWERED : Visit.NONE;
    }

    /**
     * A return of the main screen (MainActivity.onResume, once): true when the battery question and the window of a
     * new version wait for the next return, because the system's dialog came, or comes, with this one.
     */
    static boolean holdsOthersAtReturn(@NonNull final Activity activity)
    {
        final boolean due = asksAtStart(Build.VERSION.SDK_INT, granted(activity), asked(activity),
                                        refusedBefore(activity));
        final boolean hold = holdsAtReturn(due, visit);
        visit = afterReturn(visit);
        if (hold)
        {
            Log.i(TAG, "return: the other questions wait");
        }
        return hold;
    }

    /** MainActivity.onRequestPermissionsResult: the dialog was answered (any other request code is not ours). */
    static void onResult(final int requestCode)
    {
        if (requestCode == REQUEST_CODE)
        {
            visit = Visit.ANSWERED;
        }
    }

    /** The tests: a new process. */
    static void forgetVisit()
    {
        visit = Visit.NONE;
    }

    /**
     * The first main screen: the dialog once on this device (asksAtStart); a refusal from before is taken as asked.
     * True when the dialog was asked for.
     */
    static boolean askAtStart(@NonNull final Activity activity)
    {
        final boolean granted = granted(activity);
        final boolean asked = asked(activity);
        final boolean refused = refusedBefore(activity);
        if (!asksAtStart(Build.VERSION.SDK_INT, granted, asked, refused))
        {
            if (Build.VERSION.SDK_INT >= FROM_SDK && !granted && !asked)
            {
                // Refused before this version kept the flag: asked, and the app does not ask again by itself.
                markAsked(activity);
            }
            return false;
        }
        Log.i(TAG, "start: asking once");
        request(activity);
        return true;
    }

    /**
     * A tap on Allow notifications: the dialog while Android still offers it, else the phone's page of Khandaq's
     * notifications. False when neither opened (the caller says where the page is).
     */
    static boolean allow(@NonNull final Activity activity)
    {
        if (wayOfTap(Build.VERSION.SDK_INT, granted(activity), asked(activity), refusedBefore(activity))
            == Way.DIALOG)
        {
            Log.i(TAG, "tap: the dialog");
            request(activity);
            return true;
        }
        try
        {
            activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                           .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
            Log.i(TAG, "tap: the phone's settings");
            return true;
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "tap: the phone's settings did not open");
            return false;
        }
    }
}
