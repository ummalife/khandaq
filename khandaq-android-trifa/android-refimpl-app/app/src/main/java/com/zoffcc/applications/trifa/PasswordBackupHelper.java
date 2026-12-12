package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.zoffcc.applications.sorm.OrmaDatabase;

import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * KHANDAQ (#28): Android UI layer over {@link BackupHelper} — password prompt, file gathering and
 * background export of a {@code .kbk} encrypted backup (DB + VFS + identity, key wrapped under a
 * passphrase). Restore lives in the same class in a later phase.
 */
final class PasswordBackupHelper
{
    private static final String TAG = "trifa.PwBackup";
    static final String SUGGESTED_FILENAME = "khandaq-backup.kbk";
    static final String MIME_TYPE = "application/octet-stream";
    private static final int MIN_PASSPHRASE_LEN = 8;

    private PasswordBackupHelper()
    {
    }

    interface PassphraseConsumer
    {
        void onPassphrase(char[] passphrase);
    }

    /**
     * The "set a password (twice) + warning" sheet from below (E21). On the verb with a valid, matching
     * passphrase it calls {@code consumer}; the caller then launches the SAF create-document picker.
     */
    static void promptForBackupPassphrase(final Activity activity, final PassphraseConsumer consumer)
    {
        final AirSheet sheet = AirSheet.create(activity, activity.getString(R.string.backup_password_title),
                                               activity.getString(R.string.backup_password_warning));
        if (sheet == null)
        {
            return;
        }
        final AirStepKit.LineField pass1 = new AirStepKit.LineField(
                sheet.context, activity.getString(R.string.backup_password_enter), true);
        final AirStepKit.LineField pass2 = new AirStepKit.LineField(
                sheet.context, activity.getString(R.string.backup_password_confirm), true);
        sheet.add(pass1, R.dimen.kq_space_16);
        sheet.add(pass2, R.dimen.kq_space_12);

        // E21: a refusal stands under the field it is about, and goes once that field changes.
        final TextWatcher endRefusals = new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                AirUi.endUnder(pass1);
                AirUi.endUnder(pass2);
            }
        };
        pass1.edit.addTextChangedListener(endRefusals);
        pass2.edit.addTextChangedListener(endRefusals);

        // The verb says what comes next; a refusal keeps the sheet open with what was typed.
        sheet.verb(activity.getString(R.string.air_backup_choose_place), false, v ->
        {
            final String p1 = pass1.text();
            final String p2 = pass2.text();
            if (p1.length() < MIN_PASSPHRASE_LEN)
            {
                AirUi.sayUnder(pass1, activity.getString(R.string.backup_password_too_short), false);
                return;
            }
            if (!p1.equals(p2))
            {
                AirUi.sayUnder(pass2, activity.getString(R.string.backup_password_mismatch), false);
                return;
            }
            final char[] passphrase = p1.toCharArray();
            sheet.dismissThen(() -> consumer.onPassphrase(passphrase));
        });
        sheet.cancel(null);
        sheet.withKeyboard().show();
        AirStepKit.showKeyboard(pass1.edit);
    }

    /**
     * Background write of the backup container to {@code uri}. Reads the live identity, the resolved
     * DB key and the on-disk SQLCipher DB + IOCipher VFS (consistent at commit boundaries — the DB is
     * in DELETE journal mode), and streams them through {@link BackupHelper}.
     */
    static void performBackup(final Activity activity, final android.net.Uri uri, final char[] passphrase)
    {
        performBackup(activity, uri, passphrase, null);
    }

    /**
     * As above; {@code anchor} is the row that started it (Settings, Export profile): what came of the
     * backup stands under it (E21), and without one it is said from below.
     */
    static void performBackup(final Activity activity, final android.net.Uri uri, final char[] passphrase,
                              @Nullable final View anchor)
    {
        // KHANDAQ (task 18, A9): the main space's only (MaintenanceActivity shows no row for it in the second).
        if (uri == null || Spaces.secondLive())
        {
            scrub(passphrase);
            return;
        }

        // E21: a sheet that waits on the work, with a still bar that moves only as the work does.
        final AirSheet progress = AirSheet.create(activity, activity.getString(R.string.backup_password_title),
                                                  activity.getString(R.string.backup_in_progress));
        final AirSheet.Progress bar = progress == null ? null
                                                       : progress.add(new AirSheet.Progress(progress.context),
                                                                      R.dimen.kq_space_24);
        if (progress != null)
        {
            progress.holdOpen().show();
        }

        new Thread(() ->
        {
            File tmpTox = null;
            String error = null;
            boolean failed = false;
            try
            {
                final String dbKey = MainActivity.PREF__DB_secrect_key;
                if (dbKey == null || dbKey.isEmpty())
                {
                    throw new BackupHelper.BackupException("database key unavailable");
                }

                // live Tox identity
                tmpTox = new File(activity.getCacheDir(), "backup_savedata.tox");
                MainActivity.export_savedata_file_unsecure("_", tmpTox.getAbsolutePath());
                final byte[] toxBytes = readAll(tmpTox);

                final File dbFile = new File(activity.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME);
                final File vfsFile = new File(activity.getDir("vfs", Context.MODE_PRIVATE), MainActivity.MAIN_VFS_NAME);
                if (!dbFile.isFile() || !vfsFile.isFile())
                {
                    throw new BackupHelper.BackupException("profile files missing");
                }

                int versionCode = 0;
                try
                {
                    versionCode = activity.getPackageManager()
                            .getPackageInfo(activity.getPackageName(), 0).versionCode;
                }
                catch (Exception ignored)
                {
                }

                final int[] shown = {-1};
                final BackupHelper.ProgressListener listener = (done, total) ->
                {
                    final int pct = total > 0 ? (int) (done * 100L / total) : 0;
                    // Once per percent, not once per 8 KiB block.
                    if (bar != null && pct != shown[0])
                    {
                        shown[0] = pct;
                        activity.runOnUiThread(() -> bar.set(pct));
                    }
                    return true;
                };

                try (OutputStream out = activity.getContentResolver().openOutputStream(uri))
                {
                    if (out == null)
                    {
                        throw new BackupHelper.BackupException("cannot open destination");
                    }
                    BackupHelper.writeBackup(out, passphrase, System.currentTimeMillis(), versionCode,
                            dbKey, toxBytes, dbFile, vfsFile, listener);
                }
            }
            catch (Exception e)
            {
                // Failure is the catch itself, not a message: an EOFException has none, and a backup
                // that did not finish must never be reported as made.
                failed = true;
                error = describe(e);
                Log.w(TAG, "performBackup failed: " + error);
            }
            finally
            {
                if (tmpTox != null) { try { tmpTox.delete(); } catch (Exception ignored) {} }
                scrub(passphrase);
            }

            final boolean ok = !failed;
            final String finalError = error;
            activity.runOnUiThread(() ->
            {
                if (progress != null)
                {
                    progress.dismiss();
                }
                final String title = activity.getString(R.string.backup_password_title);
                if (ok)
                {
                    AirSheet.sayUnderOrTell(anchor, activity, title, activity.getString(R.string.backup_done), false);
                }
                else
                {
                    AirSheet.sayUnderOrTell(anchor, activity, title,
                                            activity.getString(R.string.backup_failed) + "\n" + finalError, true);
                }
            });
        }, "kbk-backup").start();
    }

    /** The reason of a failure for its line: the exception's message, or its kind when it has none. */
    private static String describe(final Exception e)
    {
        final String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }

    private static EditText passwordField(final Context context, final String hint)
    {
        final EditText e = new EditText(context);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    /** Single-field passphrase prompt for restore (the maintenance screen; it keeps its old dialogs). */
    static void promptPassphraseForRestore(final Activity activity, final PassphraseConsumer consumer)
    {
        final LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        final int pad = (int) (activity.getResources().getDisplayMetrics().density * 20);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText pass = passwordField(activity, activity.getString(R.string.restore_password_enter));
        box.addView(pass);
        new ScreenshotGuard.DialogBuilder(activity)
                .setTitle(R.string.restore_password_title)
                .setView(box)
                .setPositiveButton(R.string.error_ok_button, (d, w) ->
                        consumer.onPassphrase(pass.getText().toString().toCharArray()))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 6): the backup is read to its end, checked and staged on a
     * background thread while the profile here goes on as it is (ProfileRestore.stageV1); a refusal or a failure says
     * so and leaves this profile untouched. Once everything is staged, Khandaq starts again, and the start puts the
     * staged profile in place of this one before anything of the profile opens (finishPendingRestore).
     */
    static void performRestore(final Activity activity, final android.net.Uri uri, final char[] passphrase)
    {
        // KHANDAQ (task 18, A9): the main space's only.
        if (uri == null || Spaces.secondLive())
        {
            scrub(passphrase);
            return;
        }

        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setTitle(R.string.restore_password_title);
        progress.setMessage(activity.getString(R.string.restore_in_progress));
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setCancelable(false);
        progress.setMax(100);
        try { progress.show(); } catch (Exception ignored) {}

        new Thread(() ->
        {
            String error = null;
            boolean failed = false;
            BackupHelper.Manifest manifest = null;
            final ProfileRestore.Places places = restorePlaces(activity);
            try (InputStream in = activity.getContentResolver().openInputStream(uri))
            {
                if (in == null)
                {
                    throw new BackupHelper.BackupException("cannot open backup file");
                }
                requireSpaceFor(activity, uri, places);

                int versionCode = 0;
                try
                {
                    versionCode = activity.getPackageManager()
                            .getPackageInfo(activity.getPackageName(), 0).versionCode;
                }
                catch (Exception ignored)
                {
                }

                final ProgressDialog p = progress;
                final int[] shown = {-1};
                final BackupHelper.ProgressListener listener = (done, total) ->
                {
                    final int pct = total > 0 ? (int) (done * 100L / total) : 0;
                    if (pct != shown[0])
                    {
                        shown[0] = pct;
                        activity.runOnUiThread(() ->
                        {
                            try { p.setProgress(pct); } catch (Exception ignored) {}
                        });
                    }
                    return true;
                };
                manifest = ProfileRestore.stageV1(in, passphrase, versionCode, places, STAGING_SEAL, PROFILE_PROBE,
                                                  listener);
            }
            catch (Exception e)
            {
                // KHANDAQ (stage 5): the catch decides, not the message. readLong() at the end of a backup
                // cut right after its database throws an EOFException with no message, and a null message
                // used to read as success. ProfileRestore removed whatever it staged.
                failed = true;
                error = (e instanceof ProfileRestore.Refusal && ProfileRestore.Refusal.NEWER.equals(
                        ((ProfileRestore.Refusal) e).code)) ? activity.getString(R.string.restore_too_new) : describe(e);
                Log.w(TAG, "performRestore staging failed: " + e.getClass().getSimpleName());
            }
            finally
            {
                scrub(passphrase);
            }

            final String finalError = error;
            final boolean finalFailed = failed;
            final BackupHelper.Manifest finalManifest = manifest;
            activity.runOnUiThread(() ->
            {
                if (finalFailed || finalManifest == null)
                {
                    try { if (progress.isShowing()) { progress.dismiss(); } } catch (Exception ignored) {}
                    // Nothing of the profile here was touched: it goes on as it was.
                    new ScreenshotGuard.DialogBuilder(activity)
                            .setTitle(R.string.restore_password_title)
                            .setMessage(activity.getString(R.string.restore_failed) + "\n"
                                    + (finalError != null ? finalError : ""))
                            .setPositiveButton(R.string.error_ok_button, null)
                            .show();
                    return;
                }
                // Everything is staged: the start that comes next puts it in place.
                restartIntoRestore(activity);
            });
        }, "kbk-restore-stage").start();
    }

    /** The files of the main space's profile, the lock's key.bin and the folder of a restore (ProfileRestore). */
    static ProfileRestore.Places restorePlaces(final Context context)
    {
        final Context app = context.getApplicationContext();
        return new ProfileRestore.Places(
                new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME),
                new File(app.getDir("vfs", Context.MODE_PRIVATE), MainActivity.MAIN_VFS_NAME),
                new File(app.getFilesDir(), "savedata.tox"),
                AppLockHelper.vaultOn ? AppLockHelper.lockSession(app).keyFile() : null,
                app.getDir("restore", Context.MODE_PRIVATE));
    }

    /** The staged key and identity sealed under a Keystore key of their own (DbSecretKeyStorage). */
    static final ProfileRestore.Seal STAGING_SEAL = new ProfileRestore.Seal()
    {
        @Override
        public byte[] seal(final byte[] plain) throws java.io.IOException
        {
            return DbSecretKeyStorage.sealForRestore(plain);
        }

        @Override
        public byte[] open(final byte[] sealed) throws java.io.IOException
        {
            return DbSecretKeyStorage.openForRestore(sealed);
        }
    };

    /** SQLCipher for the database, with IOCipher's page size for the media store (DbRekeyHelper). */
    static final ProfileRestore.Probe PROFILE_PROBE = new ProfileRestore.Probe()
    {
        @Override
        public boolean database(final File file, final String key)
        {
            return OrmaDatabase.probeEncryptedDatabase(file.getAbsolutePath(), key);
        }

        @Override
        public boolean store(final File file, final String key)
        {
            return OrmaDatabase.probeEncryptedDatabaseWithPageSize(file.getAbsolutePath(), key,
                                                                    DbRekeyHelper.IOCIPHER_PAGE_SIZE);
        }
    };

    /** The staged copies take about the size of the backup; the swap itself only renames. */
    private static void requireSpaceFor(final Context context, final android.net.Uri uri,
                                        final ProfileRestore.Places places) throws BackupHelper.BackupException
    {
        long size = -1;
        try (Cursor c = context.getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null))
        {
            if (c != null && c.moveToFirst() && !c.isNull(0))
            {
                size = c.getLong(0);
            }
        }
        catch (Exception ignored)
        {
            // an unknown size: the copy itself says when the space ends
        }
        final long free = places.database.getParentFile().getUsableSpace();
        final long margin = 16L * 1024 * 1024;
        if (size > 0 && free < size + margin)
        {
            throw new BackupHelper.BackupException("not enough free space: the backup needs "
                                                   + ((size + margin) >> 20) + " MB, " + (free >> 20) + " MB free");
        }
    }

    /**
     * Khandaq ends and starts again into the staged restore: toxcore is asked to stop and given a while to save the
     * profile here as it was (a restore that does not finish puts it back), then the start screen is asked for and
     * the process ends. Nothing of the profile is touched in this process, so a toxcore that does not stop in time
     * ends with it.
     */
    private static void restartIntoRestore(final Activity activity)
    {
        final Context app = activity.getApplicationContext();
        try
        {
            MainActivity.manually_log_out();
        }
        catch (Exception ignored)
        {
        }
        new Thread(() ->
        {
            try
            {
                for (int waited = 0; waited < 200 && TrifaToxService.is_tox_started; waited++) // ~10 s
                {
                    //noinspection BusyWait
                    Thread.sleep(50);
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            if (TrifaToxService.is_tox_started)
            {
                Log.w(TAG, "restore: toxcore did not stop in time; it ends with the process");
            }
            activity.runOnUiThread(() ->
            {
                try
                {
                    final Intent restart = new Intent(app, StartMainActivityWrapper.class);
                    restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    activity.startActivity(restart);
                }
                catch (Exception e)
                {
                    Log.w(TAG, "restore: the start screen was not asked for: " + e.getClass().getSimpleName());
                }
                try
                {
                    activity.finishAffinity();
                }
                catch (Exception ignored)
                {
                }
                System.exit(0);
            });
        }, "kbk-restore-restart").start();
    }

    /** Whether a restore waits for this start: one file in the restore folder, read on the main thread. */
    static boolean restorePending(final Context context)
    {
        return new File(context.getApplicationContext().getDir("restore", Context.MODE_PRIVATE),
                        ProfileRestore.STATE).isFile();
    }

    /**
     * The second half of a restore, at the start (StartMainActivityWrapper.openProfile), off the main thread: the
     * staged profile in place of this one, or this one back. Deferred while this process has the database or the
     * media store open (a warm start that came through the start screen again), as the rekey is.
     */
    static ProfileRestore.Result finishPendingRestore(final Context context)
    {
        final Context app = context.getApplicationContext();
        if (TrifaToxService.orma != null || (TrifaToxService.vfs != null && TrifaToxService.vfs.isMounted()))
        {
            Log.w(TAG, "restore: the profile is open in this process; deferred to a cold start");
            return new ProfileRestore.Result(ProfileRestore.Outcome.NONE, null);
        }
        final ProfileRestore.Result result = ProfileRestore.finish(restorePlaces(app), STAGING_SEAL, PROFILE_PROBE,
                                                                    new ProfileRestore.Device()
        {
            @Override
            public boolean installKey(final String key)
            {
                if (DbSecretKeyStorage.deviceCopiesForbidden(app))
                {
                    // Level 2 kept: key.bin stays only for a restore of the very key it holds (ProfileRestore.swap).
                    return true;
                }
                DbSecretKeyStorage.persistRestoredDbSecretKey(app, key);
                return DbSecretKeyStorage.holdsCopy(app, key);
            }

            @Override
            public boolean holdsKey(final String key)
            {
                return DbSecretKeyStorage.holdsCopy(app, key);
            }

            @Override
            public boolean profileReplaced(final boolean sameKey, final boolean lockLevelOne)
            {
                return markProfileReplaced(app, sameKey, lockLevelOne);
            }
        });
        Log.i(TAG, "restore: " + result.outcome + (result.step != null ? " at " + result.step : ""));
        return result;
    }

    /**
     * What a restored profile needs beside its files: the identity it brings is the one this device expects from now
     * on (the next load re-anchors to it once, as after Import profile of a .tox file, so the session is not blocked
     * and the save is written encrypted at once), it opens without the sign-in, the password of the replaced profile
     * stays only when the key did not change (its salt would derive a key that opens nothing), and what this device
     * kept by the row ids of the replaced profile goes.
     */
    static boolean markProfileReplaced(final Context context, final boolean sameKey, final boolean lockLevelOne)
    {
        final android.content.SharedPreferences prefs =
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(context);
        final android.content.SharedPreferences.Editor edit = prefs.edit()
                .putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true)
                .putInt("kq_identity_block_count", 0)
                .putBoolean(DbSecretKeyStorage.PREFS_SESSION_LOGGED_IN, true)
                .remove(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED)
                .remove(DbSecretKeyStorage.PREFS_PROFILE_NAME);
        if (!sameKey)
        {
            edit.remove("DB_secret_salt");
        }
        if (lockLevelOne)
        {
            edit.remove(DbSecretKeyStorage.PREFS_LEVEL2_AUTO_KEY);
        }
        if (!edit.commit())
        {
            return false;
        }
        final android.content.SharedPreferences pins = MessagePins.prefs(context);
        MessagePins.everythingGone(pins);
        ChatResumeStore.everythingGone(pins);
        CircleRows.everythingGone(context);
        return true;
    }

    private static byte[] readAll(final File f) throws java.io.IOException
    {
        final java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        final byte[] buf = new byte[8192];
        try (InputStream in = new FileInputStream(f))
        {
            int n;
            while ((n = in.read(buf)) > 0)
            {
                bos.write(buf, 0, n);
            }
        }
        return bos.toByteArray();
    }

    private static void scrub(final char[] passphrase)
    {
        if (passphrase != null)
        {
            java.util.Arrays.fill(passphrase, '\0');
        }
    }
}
