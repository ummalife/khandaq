package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import static com.zoffcc.applications.trifa.HelperGeneric.import_toxsave_file_unsecure;
import static com.zoffcc.applications.trifa.HelperGeneric.io_file_copy;
import static com.zoffcc.applications.trifa.MainActivity.export_savedata_file_unsecure;

/**
 * Shared helpers for Tox profile export/import (.tox savedata) via Storage Access Framework.
 */
public final class ToxProfileImportHelper
{
    private static final String TAG = "trifa.ToxProfileImport";
    static final String EXTRA_OPEN_IMPORT_PICKER = "open_import_picker";
    static final String EXTRA_OPEN_EXPORT_PICKER = "open_export_picker";
    static final String EXPORT_SUGGESTED_FILENAME = "khandaq-profile.tox";
    // package-visible: ExportActivity applies the same "did the JNI actually write a savedata" floor
    static final long MIN_SAVEDATA_BYTES = 64L;
    static final String[] TOX_IMPORT_MIME_TYPES = new String[] {
            "application/octet-stream",
            "application/x-tox",
            "*/*",
    };

    public enum ImportMode
    {
        FIRST_LAUNCH,
        REPLACE_EXISTING
    }

    private ToxProfileImportHelper()
    {
    }

    static void ensureStoragePathsInitialized(@NonNull final Context context)
    {
        if (MainActivity.app_files_directory == null || MainActivity.app_files_directory.isEmpty())
        {
            // KHANDAQ (task 18, A8): the folder of the Tox save of the space this process runs.
            MainActivity.app_files_directory = Spaces.savedataDir(context).getAbsolutePath();
        }

        if (MainActivity.SD_CARD_FILES_EXPORT_DIR == null || MainActivity.SD_CARD_FILES_EXPORT_DIR.isEmpty())
        {
            final File exportDir = context.getApplicationContext().getExternalFilesDir(null);
            if (exportDir != null)
            {
                MainActivity.SD_CARD_FILES_EXPORT_DIR = exportDir.getAbsolutePath() + "/vfs_export/";
            }
        }
    }

    @NonNull
    static File savedataDestination(@NonNull final Context context)
    {
        ensureStoragePathsInitialized(context);
        return new File(MainActivity.app_files_directory, "savedata.tox");
    }

    /**
     * KHANDAQ (re-audit 2026-08-21, R-06): all three raw-savedata routes come through here, so the
     * gate belongs here rather than duplicated at each call site. The confirmation is now the gate's
     * own: it says what the file actually is - the private key, not "Tox ID and contacts" - then
     * requires device re-authentication, and only then authorises the write that
     * {@link #handleExportDestination} checks for.
     */
    static void promptExportSavedata(@NonNull final PlaintextExportGate gate,
                                     @NonNull final Runnable launchCreateDocument)
    {
        gate.require(R.string.plaintext_export_warning_title,
                     R.string.plaintext_export_warning_message,
                     R.string.settings_export_tox_profile_confirm_yes,
                     launchCreateDocument);
    }

    static void handleExportDestination(@NonNull final Context context, @Nullable final Uri destinationUri)
    {
        handleExportDestination(context, destinationUri, null);
    }

    /**
     * As above; {@code anchor} is the row that started the export (Settings, Export profile), under which
     * its outcome stands (E21). Without one it is said from below.
     */
    static void handleExportDestination(@NonNull final Context context, @Nullable final Uri destinationUri,
                                        @Nullable final android.view.View anchor)
    {
        if (destinationUri == null)
        {
            return;
        }

        // KHANDAQ (re-audit 2026-08-21, R-06): this method is the only place a plaintext identity
        // file is actually written, which makes it the only place where the check cannot be skipped.
        // A confirmation dialog at a call site can be forgotten when someone adds a fourth entry
        // point; this cannot be - with no live authorisation from PlaintextExportGate nothing is
        // written and the destination the user picked is left untouched.
        if (!PlaintextExportGate.consumeAuthorisation())
        {
            Log.w(TAG, "refusing plaintext savedata export: not authorised by PlaintextExportGate");
            // The refusal must not be able to fail. Toast needs a prepared Looper, and this method is
            // reachable from a plain worker thread, where makeText() throws NPE - which would turn a
            // clean "no" into a crash and, worse, into something a caller might catch and retry. The
            // device test caught exactly that. Route it to the main thread and swallow whatever is
            // left: the Log line above is the part that must always happen.
            try
            {
                final Context ctx = context.getApplicationContext();
                new Handler(Looper.getMainLooper()).post(() -> ToastGate.show(
                        ctx, ctx.getText(R.string.plaintext_export_not_authorised), Toast.LENGTH_LONG,
                        ToastGate.Keep.LIFE));
            }
            catch (Throwable e)
            {
                Log.w(TAG, "could not show the refusal toast: " + e.getMessage());
            }
            return;
        }

        ensureStoragePathsInitialized(context);
        final File staging = new File(context.getCacheDir(), "export_savedata.tox");

        try
        {
            // KHANDAQ (audit #15): the JNI returns without writing when tox_global is NULL, so a staging
            // file left by an earlier run (process killed between write and delete) would be copied out
            // as if it were fresh. Same pre-delete as ExportActivity's bundle sweep.
            //noinspection ResultOfMethodCallIgnored
            staging.delete();

            export_savedata_file_unsecure("_", staging.getAbsolutePath());

            if (!staging.exists() || staging.length() < MIN_SAVEDATA_BYTES)
            {
                sayExportFailed(context, anchor);
                return;
            }

            try (InputStream in = new FileInputStream(staging);
                 OutputStream out = context.getContentResolver().openOutputStream(destinationUri))
            {
                if (out == null)
                {
                    throw new java.io.IOException("Unable to open export destination");
                }

                final byte[] buf = new byte[8192];
                int len;
                while ((len = in.read(buf)) > 0)
                {
                    out.write(buf, 0, len);
                }
            }

            final String label = resolveUriDisplayLabel(context, destinationUri);
            // E21: the file and where it is stand under the row that made it, as a note, not a failure.
            AirSheet.sayUnderOrTell(anchor, context, context.getString(R.string.settings_export_tox_profile),
                                    context.getString(R.string.settings_export_tox_profile_done_persists, label), false);
        }
        catch (Exception e)
        {
            Log.e(TAG, "export failed: " + e.getMessage(), e);
            sayExportFailed(context, anchor);
        }
        finally
        {
            // KHANDAQ (audit #15): the staging file is the Tox PRIVATE KEY in the clear. It used to be
            // deleted only on the success path, so the early return on a short/missing export and every
            // failure between the JNI write and the copy (unopenable destination, I/O error) left it
            // sitting in the app cache. Delete it on every exit instead.
            //noinspection ResultOfMethodCallIgnored
            staging.delete();
        }
    }

    /**
     * E21: the export runs as the file picker closes, so its failure is said where the person looks
     * next: under the row that started it, else from below over the screen they came back to. A toast
     * only when there is no such screen.
     */
    private static void sayExportFailed(@NonNull final Context context, @Nullable final android.view.View anchor)
    {
        if (context instanceof android.app.Activity && !((android.app.Activity) context).isFinishing())
        {
            try
            {
                AirSheet.sayUnderOrTell(anchor, context, context.getString(R.string.air_profile_export_failed_title),
                                        context.getString(R.string.air_profile_export_failed_message), true);
                return;
            }
            catch (Exception e)
            {
                Log.w(TAG, "sayExportFailed: " + e.getMessage());
            }
        }
        ToastGate.show(context, context.getText(R.string.air_profile_export_failed_message), Toast.LENGTH_LONG,
                       ToastGate.Keep.LIFE);
    }

    @NonNull
    private static String resolveUriDisplayLabel(@NonNull final Context context, @NonNull final Uri uri)
    {
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null))
        {
            if (cursor != null && cursor.moveToFirst())
            {
                final String name = cursor.getString(0);
                if (name != null && !name.isEmpty())
                {
                    return name;
                }
            }
        }
        catch (Exception ignored)
        {
        }

        return uri.toString();
    }

    static boolean copyUriToFile(@NonNull final Context context, @NonNull final Uri uri, @NonNull final File dst)
            throws java.io.IOException
    {
        try (InputStream in = context.getContentResolver().openInputStream(uri))
        {
            if (in == null)
            {
                throw new java.io.IOException("Unable to open selected file");
            }

            final File parent = dst.getParentFile();
            if (parent != null)
            {
                parent.mkdirs();
            }

            try (FileOutputStream out = new FileOutputStream(dst))
            {
                final byte[] buf = new byte[8192];
                int len;
                while ((len = in.read(buf)) > 0)
                {
                    out.write(buf, 0, len);
                }
            }
        }

        return dst.exists() && dst.length() >= MIN_SAVEDATA_BYTES;
    }

    static final int TOXSAVE_OK = 0;
    static final int TOXSAVE_ENCRYPTED = 1;
    static final int TOXSAVE_INVALID = 2;

    // KHANDAQ #153: an encrypted or non-.tox file used to be imported blindly; on restart the
    // native tox_new() then failed and the app crash-looped on a NULL tox handle.
    // A plain tox save starts with 00 00 00 00 1F 1B ED 15 (STATE_COOKIE_GLOBAL, little-endian),
    // a toxencryptsave file starts with the magic "toxEsave".
    static int validateToxSaveFile(@NonNull final File f)
    {
        try (FileInputStream in = new FileInputStream(f))
        {
            final byte[] head = new byte[8];
            if (in.read(head) != 8)
            {
                return TOXSAVE_INVALID;
            }

            if ((head[0] == 't') && (head[1] == 'o') && (head[2] == 'x') && (head[3] == 'E') &&
                (head[4] == 's') && (head[5] == 'a') && (head[6] == 'v') && (head[7] == 'e'))
            {
                return TOXSAVE_ENCRYPTED;
            }

            if ((head[0] == 0) && (head[1] == 0) && (head[2] == 0) && (head[3] == 0) &&
                ((head[4] & 0xff) == 0x1f) && ((head[5] & 0xff) == 0x1b) &&
                ((head[6] & 0xff) == 0xed) && ((head[7] & 0xff) == 0x15))
            {
                return TOXSAVE_OK;
            }

            return TOXSAVE_INVALID;
        }
        catch (Exception e)
        {
            return TOXSAVE_INVALID;
        }
    }

    static void showImportError(@NonNull final Context context, @NonNull final String message)
    {
        showImportError(context, message, null);
    }

    /** As above; the refusal stands under {@code anchor}, the row that started the import, when there is one (E21). */
    static void showImportError(@NonNull final Context context, @NonNull final String message,
                                @Nullable final android.view.View anchor)
    {
        // KHANDAQ (#249 QA): every refusal here — encrypted file, bad magic, failed copy — used to
        // reach the user as a dialog and NOTHING else, so a rejected import is indistinguishable in
        // logcat from a picker whose result never came back. That cost a QA round: the staged .tox
        // had been copied straight out of app storage, where savedata is always "toxEsave"-encrypted,
        // instead of being produced by Settings → Export profile (which writes it in the clear).
        Log.i(TAG, "import refused: " + message);
        AirSheet.sayUnderOrTell(anchor, context, context.getString(R.string.settings_import_tox_profile), message, true);
    }

    static void handlePickedUri(@NonNull final AppCompatActivity activity,
                                @Nullable final Uri uri,
                                @NonNull final ImportMode mode,
                                @Nullable final Runnable onFirstLaunchSuccess)
    {
        handlePickedUri(activity, uri, mode, onFirstLaunchSuccess, null);
    }

    /** As above; a refusal stands under {@code anchor}, the row that started the import, when there is one. */
    static void handlePickedUri(@NonNull final AppCompatActivity activity,
                                @Nullable final Uri uri,
                                @NonNull final ImportMode mode,
                                @Nullable final Runnable onFirstLaunchSuccess,
                                @Nullable final android.view.View anchor)
    {
        // KHANDAQ (task 18, A9): replacing the profile is the main space's only.
        if (uri == null || Spaces.secondLive())
        {
            return;
        }

        ensureStoragePathsInitialized(activity);

        // KHANDAQ (task 19C, PRF-02): Export profile makes an encrypted backup first, and its restore was only on the
        // maintenance screen, which nothing opens. Import profile in Settings takes the backup as well: it asks for
        // the backup's password and restores the whole profile, as that screen did. The import was confirmed already.
        // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.1, 6, 6.9): the version byte decides (1 Android's, 2 every client's,
        // a later one refused before the password), then the password sheet, then what the backup holds; at the first
        // start too, where the restored profile is the first one.
        if (isEncryptedBackup(activity, uri))
        {
            PasswordBackupHelper.restoreFrom(activity, uri, anchor);
            return;
        }

        final File importStaging = new File(activity.getCacheDir(), "import_savedata.tox");
        // KHANDAQ (audit #15): true once import_toxsave_file_unsecure() has taken ownership of the
        // staging file — it copies and then deletes it on its own background thread, so deleting it
        // here would pull the profile out from under the import. Every other exit must delete it.
        boolean handedOver = false;

        try
        {
            if (!copyUriToFile(activity, uri, importStaging))
            {
                showImportError(activity, activity.getString(R.string.settings_import_tox_profile_invalid_file), anchor);
                return;
            }

            final int validity = validateToxSaveFile(importStaging);
            if (validity != TOXSAVE_OK)
            {
                showImportError(activity, activity.getString(
                        (validity == TOXSAVE_ENCRYPTED) ? R.string.settings_import_tox_profile_encrypted_file
                                                        : R.string.settings_import_tox_profile_invalid_file), anchor);
                return;
            }

            switch (mode)
            {
                case FIRST_LAUNCH:
                    io_file_copy(importStaging, savedataDestination(activity));
                    // deleted here as well as in the finally: onFirstLaunchSuccess may never return
                    // (it can restart the process), and then no finally would run.
                    //noinspection ResultOfMethodCallIgnored
                    importStaging.delete();
                    if (onFirstLaunchSuccess != null)
                    {
                        onFirstLaunchSuccess.run();
                    }
                    break;

                case REPLACE_EXISTING:
                    import_toxsave_file_unsecure(activity, importStaging);
                    handedOver = true;
                    break;
            }
        }
        catch (Exception e)
        {
            Log.e(TAG, "import failed: " + e.getMessage(), e);
            showImportError(activity, activity.getString(R.string.settings_import_tox_profile_failed), anchor);
        }
        finally
        {
            if (!handedOver)
            {
                // plaintext private key: gone on the invalid/encrypted early returns and on any throw
                //noinspection ResultOfMethodCallIgnored
                importStaging.delete();
            }
        }
    }

    /** Whether the picked file is an encrypted backup (BackupHelper.MAGIC); one that cannot be read is not. */
    static boolean isEncryptedBackup(@NonNull final Context context, @NonNull final Uri uri)
    {
        try (InputStream in = context.getContentResolver().openInputStream(uri))
        {
            return (in != null) && BackupHelper.isBackup(in);
        }
        catch (Exception e)
        {
            Log.i(TAG, "isEncryptedBackup:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * E21: moving a profile in over this one asks from below, with what it replaces; the verb opens the
     * file picker, in the danger colour, since the profile here goes once a file is picked.
     */
    static void showReplaceImportConfirmation(@NonNull final AppCompatActivity activity,
                                              @NonNull final Runnable onPickFile)
    {
        AirQuestion.ask(activity, activity.getString(R.string.air_transfer_import_question),
                        buildImportDialogMessage(activity, false),
                        activity.getString(R.string.settings_import_tox_profile_pick_file), true, onPickFile);
    }

    static void showFirstLaunchImportInfo(@NonNull final AppCompatActivity activity,
                                          @NonNull final Runnable onPickFile)
    {
        AirQuestion.ask(activity, activity.getString(R.string.settings_import_tox_profile),
                        buildImportDialogMessage(activity, true),
                        activity.getString(R.string.settings_import_tox_profile_pick_file), false, onPickFile);
    }

    @NonNull
    private static String buildImportDialogMessage(@NonNull final AppCompatActivity activity, final boolean firstLaunch)
    {
        final String base = firstLaunch
                ? activity.getString(R.string.layout___first_launch_import_profile_hint)
                : activity.getString(R.string.settings_import_tox_profile_replace_warning);

        return base + "\n\n" + activity.getString(R.string.settings_import_tox_profile_picker_hint);
    }
}
