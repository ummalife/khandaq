package com.zoffcc.applications.trifa;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.lang.ref.WeakReference;

/**
 * KHANDAQ (19.12.2026, from the Huawei window): the phone's storage is asked for when the person saves something into
 * it, never at a start. The main screen asked for the storage permissions at every start below Android 13 (the
 * PermissionsDispatcher of TRIfA), so a new profile met "Allow Khandaq to access photos and media on your device?"
 * right after "Your ID is ready", with nothing it was for.
 * <p>
 * What each Android needs: a file saved into Pictures, Movies or Downloads goes through MediaStore from Android 10 on,
 * with no permission; on Android 8 and 9 it is written into the public folder, which takes WRITE_EXTERNAL_STORAGE
 * (the manifest bounds it at 28). The photos of the attachment sheet ask for READ_EXTERNAL_STORAGE or READ_MEDIA_*
 * themselves when it opens (MediaSendPreviewHelper). Here: Save asks on Android 8 and 9 only, after the person said
 * Save; refused, the save runs all the same and fails with the words it has for a failure.
 */
final class StoragePermission
{
    private static final String TAG = "trifa.StoragePerm";
    /** The request code of the question of a save (16 bits, as ActivityCompat wants it). */
    static final int REQUEST_SAVE = 0x5A71;

    /** The save waiting for the answer, and the screen that asked. Main thread only. */
    @Nullable
    private static Runnable pending = null;
    private static WeakReference<Activity> pendingIn = new WeakReference<>(null);

    private StoragePermission()
    {
    }

    /** Whether a save into public storage needs WRITE_EXTERNAL_STORAGE on Android {@code sdk}: 8 and 9. */
    static boolean savingNeedsPermission(final int sdk)
    {
        return sdk <= Build.VERSION_CODES.P;
    }

    /**
     * Runs {@code save} now, or once the person answered the question of storage, asked at this moment and only on
     * Android 8 and 9 when not granted yet. Main thread.
     */
    static void whenSaving(@Nullable final Context context, @NonNull final Runnable save)
    {
        final Activity activity = AirSheet.activityOf(context);
        if (!savingNeedsPermission(Build.VERSION.SDK_INT) || activity == null || activity.isFinishing()
            || ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE)
               == PackageManager.PERMISSION_GRANTED)
        {
            save.run();
            return;
        }
        pending = save;
        pendingIn = new WeakReference<>(activity);
        ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                                          REQUEST_SAVE);
    }

    /**
     * The answer, from KqActivity.onRequestPermissionsResult: the waiting save runs, granted or not (refused, it fails
     * with its own words). True when the answer was this question's.
     */
    static boolean onResult(@NonNull final Activity activity, final int requestCode)
    {
        if (requestCode != REQUEST_SAVE)
        {
            return false;
        }
        final Runnable save = pending;
        final Activity asked = pendingIn.get();
        pending = null;
        pendingIn = new WeakReference<>(null);
        if (save == null || asked != activity)
        {
            return true;
        }
        try
        {
            save.run();
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "onResult:EE:" + e.getMessage());
        }
        return true;
    }
}
