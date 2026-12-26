package com.zoffcc.applications.trifa;

import android.app.Activity;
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
import java.util.Map;

/**
 * KHANDAQ (#28): Android UI layer over {@link BackupHelper} — password prompt, file gathering and
 * background export of a {@code .kbk} encrypted backup (DB + VFS + identity, key wrapped under a
 * passphrase). Restore lives in the same class in a later phase.
 */
final class PasswordBackupHelper
{
    private static final String TAG = "trifa.PwBackup";
    static final String MIME_TYPE = "application/octet-stream";

    private PasswordBackupHelper()
    {
    }

    interface PassphraseConsumer
    {
        void onPassphrase(char[] passphrase);
    }

    /**
     * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 7.5): the name offered for a backup, the day it is made and nothing of
     * the person: khandaq-backup-YYYY-MM-DD.kbk. Set again each time the sheet goes on, so that a caller that reads it
     * after the sheet (SettingsTabFragment, ExportActivity) offers today's.
     */
    static String SUGGESTED_FILENAME = suggestedName(java.time.LocalDate.now());

    static String suggestedName(final java.time.LocalDate day)
    {
        return String.format(java.util.Locale.ROOT, "khandaq-backup-%04d-%02d-%02d.kbk", day.getYear(),
                             day.getMonthValue(), day.getDayOfMonth());
    }

    /** What the person chose on the last sheet (W10, W12): files on, photos off, as the sheet opens. */
    private static volatile BackupExport.Choices lastChoices = new BackupExport.Choices(true, false);

    /**
     * The "set a password (twice) + warning" sheet from below (E21; docs/PROFILE-BACKUP.md 7.2, 8): the password
     * twice, the rule of every new password under its field (B8, W8) and its refusals in the same words (W9), Include
     * files (the size of the files of every chat that are here) on, Include my photos (the size of the photos of the
     * wallpapers) off and only while such a photo is here; the verb says what comes next. On a valid, matching password
     * it calls {@code consumer}; the caller then launches the create-document picker.
     */
    static void promptForBackupPassphrase(final Activity activity, final PassphraseConsumer consumer)
    {
        // The sizes come from the profile's files: off the main thread, then the sheet.
        new Thread(() ->
        {
            long files = 0;
            long photos = 0;
            try
            {
                files = AndroidBackupSource.filesBytes(activity);
                photos = AndroidBackupSource.photosBytes(activity);
            }
            catch (Exception e)
            {
                Log.w(TAG, "backup sizes: " + e.getClass().getSimpleName());
            }
            final long fileBytes = files;
            final long photoBytes = photos;
            activity.runOnUiThread(() -> showBackupSheet(activity, consumer, fileBytes, photoBytes));
        }, "kbk-backup-sizes").start();
    }

    private static void showBackupSheet(final Activity activity, final PassphraseConsumer consumer,
                                        final long fileBytes, final long photoBytes)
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
        for (final AirStepKit.LineField field : new AirStepKit.LineField[]{pass1, pass2})
        {
            field.edit.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
            field.edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        sheet.add(pass1, R.dimen.kq_space_16);
        sheet.add(pass2, R.dimen.kq_space_12);
        // W8: the rule stands under the fields until a refusal takes its place.
        final android.widget.TextView rule = AirStepKit.fieldNote(sheet.context,
                                                                  activity.getString(R.string.air_first_password_rule));
        sheet.add(rule, R.dimen.kq_space_6);

        final boolean[] include = {true, false};
        final AirSettingRow filesRow = new AirSettingRow(sheet.context, activity.getString(
                R.string.backup_include_files, AirByteSize.text(activity, fileBytes)), false);
        filesRow.withSwitch(true, (button, checked) -> include[0] = checked);
        sheet.add(filesRow, R.dimen.kq_space_16);
        sheet.add(AirStepKit.fieldNote(sheet.context, activity.getString(R.string.backup_include_files_line)),
                  R.dimen.kq_space_4);
        if (photoBytes > 0)
        {
            final AirSettingRow photosRow = new AirSettingRow(sheet.context, activity.getString(
                    R.string.backup_include_photos, AirByteSize.text(activity, photoBytes)), false);
            photosRow.withSwitch(false, (button, checked) -> include[1] = checked);
            sheet.add(photosRow, R.dimen.kq_space_12);
        }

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
                AirUi.endUnder(pass2);
                AirStepKit.showHint(rule, activity.getString(R.string.air_first_password_rule));
            }
        };
        pass1.edit.addTextChangedListener(endRefusals);
        pass2.edit.addTextChangedListener(endRefusals);

        // The verb says what comes next; a refusal keeps the sheet open with what was typed.
        sheet.verb(activity.getString(R.string.air_backup_choose_place), false, v ->
        {
            final String p1 = pass1.text();
            final String p2 = pass2.text();
            final String problem = LockVault.passwordProblem(p1);
            if (problem != null)
            {
                AirUi.sayOnLine(rule, activity.getString("weak".equals(problem) ? R.string.air_first_password_weak
                                                                                : R.string.air_first_password_short),
                                true);
                return;
            }
            if (!p1.equals(p2))
            {
                AirUi.sayUnder(pass2, activity.getString(R.string.air_first_password_mismatch), true);
                return;
            }
            final char[] passphrase = p1.toCharArray();
            lastChoices = new BackupExport.Choices(include[0], include[1]);
            SUGGESTED_FILENAME = suggestedName(java.time.LocalDate.now());
            sheet.dismissThen(() -> consumer.onPassphrase(passphrase));
        });
        sheet.cancel(null);
        sheet.withKeyboard().show();
        AirStepKit.showKeyboard(pass1.edit);
    }

    /**
     * Background write of a version 2 backup to {@code uri} (docs/PROFILE-BACKUP.md 7): the content laid out by
     * BackupExport from the profile as it is now (AndroidBackupSource) and sealed chunk by chunk as it is written,
     * with what the person chose on the sheet. A backup that did not finish is removed and never reported as made.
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
        final BackupExport.Choices choices = lastChoices;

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
            boolean failed = false;
            boolean noSpace = false;
            final String password = new String(passphrase);
            scrub(passphrase);
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri, "wt"))
            {
                if (out == null)
                {
                    throw new BackupHelper.BackupException("cannot open destination");
                }
                final int[] shown = {-1};
                final BackupExport.Progress listener = (done, total) ->
                {
                    final int pct = total > 0 ? (int) Math.min(100, done * 100L / total) : 0;
                    // Once per percent, not once per file.
                    if (bar != null && pct != shown[0])
                    {
                        shown[0] = pct;
                        activity.runOnUiThread(() -> bar.set(pct));
                    }
                    return true;
                };
                final BackupV2.Writer writer = BackupV2.Writer.create(out, LockVault.NATIVE, password);
                try
                {
                    BackupExport.write(new AndroidBackupSource(activity), choices, writer, listener);
                }
                catch (Exception e)
                {
                    writer.abandon();
                    throw e;
                }
                writer.close();
            }
            catch (Exception e)
            {
                // Failure is the catch itself, not a message: an EOFException has none, and a backup
                // that did not finish must never be reported as made.
                failed = true;
                noSpace = String.valueOf(e.getMessage()).contains("ENOSPC")
                          || String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT).contains("no space");
                Log.w(TAG, "performBackup failed: " + e.getClass().getSimpleName());
                removePartial(activity, uri);
            }

            final boolean ok = !failed;
            final boolean space = noSpace;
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
                    AirSheet.sayUnderOrTell(anchor, activity, title, activity.getString(
                            space ? R.string.backup_failed_space : R.string.backup_failed_write), true);
                }
            });
        }, "kbk-backup").start();
    }

    /** A backup that did not finish goes where the platform lets the app remove what it wrote (7.6). */
    private static void removePartial(final Context context, final android.net.Uri uri)
    {
        try
        {
            if (!android.provider.DocumentsContract.deleteDocument(context.getContentResolver(), uri))
            {
                Log.w(TAG, "the unfinished backup was not removed");
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "the unfinished backup was not removed: " + e.getClass().getSimpleName());
        }
    }

    /**
     * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 9, 26.12.2026): the words of a staging of version 1 that did not
     * finish, one line as a refusal's (sayRefusal); a lack of space says its own (NoSpace). A file that is no whole
     * backup is damaged; a failure of the device to read or write it says so; never the text of an exception, which
     * the log has with the code.
     */
    static int stagingWords(final Exception e)
    {
        final String code = ProfileRestore.codeOf(e);
        if (BackupV2.Refused.NEWER.equals(code))
        {
            return R.string.restore_newer;
        }
        if (BackupV2.Refused.WRONG_PASSWORD.equals(code))
        {
            return R.string.air_signin_wrong_password;
        }
        return e instanceof BackupHelper.BackupException || e instanceof java.io.EOFException
               ? R.string.restore_damaged : R.string.settings_import_tox_profile_failed;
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

        // Redesign v2 (E21), as the backup's: a sheet that waits on the work, with a still bar that moves only as the
        // work does; it cannot be dismissed while the backup is read.
        final AirSheet progress = AirSheet.create(activity, activity.getString(R.string.restore_password_title),
                                                  activity.getString(R.string.restore_in_progress));
        final AirSheet.Progress bar = progress == null ? null
                                                       : progress.add(new AirSheet.Progress(progress.context),
                                                                      R.dimen.kq_space_24);
        if (progress != null)
        {
            progress.holdOpen().show();
        }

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
                    // No fault of the file (stagingWords).
                    throw new java.io.IOException("cannot open backup file");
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

                final int[] shown = {-1};
                final BackupHelper.ProgressListener listener = (done, total) ->
                {
                    final int pct = total > 0 ? (int) Math.min(100, done * 100L / total) : 0;
                    if (bar != null && pct != shown[0])
                    {
                        shown[0] = pct;
                        activity.runOnUiThread(() -> bar.set(pct));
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
                // KHANDAQ (PRF-02, 26.12.2026): one line in the words of its refusal, never the text of the exception
                // ("media (VFS) integrity check failed" was read so); the log has the code and the step.
                failed = true;
                error = e instanceof NoSpace ? ((NoSpace) e).words(activity) : activity.getString(stagingWords(e));
                Log.w(TAG, "performRestore staging failed: " + ProfileRestore.codeOf(e) + " ("
                           + (e instanceof BackupHelper.BackupException ? e.getMessage() : e.getClass().getSimpleName())
                           + ")");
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
                    if (progress != null)
                    {
                        progress.dismiss();
                    }
                    // Nothing of the profile here was touched: it goes on as it was. Said in a sheet, as the
                    // backup's outcome is.
                    AirSheet.sayUnderOrTell(null, activity, activity.getString(R.string.restore_password_title),
                                            finalError != null ? finalError
                                            : activity.getString(R.string.settings_import_tox_profile_failed), true);
                    return;
                }
                // Everything is staged: the start that comes next puts it in place.
                restartIntoRestore(activity);
            });
        }, "kbk-restore-stage").start();
    }

    // ---------------------------------------------------------------------------------------------
    // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 6 and 8): Import profile with a backup of either version
    // ---------------------------------------------------------------------------------------------

    /**
     * A backup picked under Import profile: the version byte decides before any password (2.1), a version from the
     * future is refused as newer; then the password, in a sheet whose field keeps what was typed and says a wrong
     * password under it (W18 to W20); version 1 is then staged as before, version 2 first says what it holds and what
     * it replaces (W21 to W23).
     */
    static void restoreFrom(final Activity activity, final android.net.Uri uri, @Nullable final View anchor)
    {
        if (uri == null || Spaces.secondLive())
        {
            return;
        }
        new Thread(() ->
        {
            int scheme = -1;
            try (InputStream in = activity.getContentResolver().openInputStream(uri))
            {
                if (in != null)
                {
                    final byte[] head = new byte[BackupHelper.MAGIC.length + 1];
                    scheme = BackupV2.schemeOf(java.util.Arrays.copyOf(head, BackupV2.readUpTo(in, head)));
                }
            }
            catch (Exception e)
            {
                Log.w(TAG, "restoreFrom: head not read: " + e.getClass().getSimpleName());
            }
            final int found = scheme;
            activity.runOnUiThread(() ->
            {
                if (found == BackupV2.SCHEME_V1 || found == BackupV2.SCHEME_V2)
                {
                    askRestorePassword(activity, uri, found, anchor);
                }
                else
                {
                    sayRefusal(activity, anchor, found > BackupV2.SCHEME_V2 ? BackupV2.Refused.NEWER
                                                                           : BackupV2.Refused.DAMAGED, null);
                }
            });
        }, "kbk-restore-head").start();
    }

    private static void askRestorePassword(final Activity activity, final android.net.Uri uri, final int scheme,
                                           @Nullable final View anchor)
    {
        final AirSheet sheet = AirSheet.create(activity, activity.getString(R.string.restore_password_title), null);
        if (sheet == null)
        {
            return;
        }
        final AirStepKit.LineField field = new AirStepKit.LineField(
                sheet.context, activity.getString(R.string.restore_password_enter), true);
        sheet.add(field, R.dimen.kq_space_16);
        field.edit.addTextChangedListener(new TextWatcher()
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
                AirUi.endUnder(field);
            }
        });
        sheet.verb(activity.getString(R.string.restore_open), false, verb ->
        {
            final String typed = field.text();
            verb.setEnabled(false);
            new Thread(() ->
            {
                String code = null;
                String step = null;
                Map<String, Object> meta = null;
                try (InputStream in = activity.getContentResolver().openInputStream(uri))
                {
                    if (in == null)
                    {
                        throw new java.io.IOException("cannot open backup file");
                    }
                    if (scheme == BackupV2.SCHEME_V1)
                    {
                        final BackupHelper.Manifest m = BackupHelper.readHeader(in, typed.toCharArray());
                        java.util.Arrays.fill(m.toxSavedata, (byte) 0);
                    }
                    else
                    {
                        try (BackupV2.Reader reader = new BackupV2.Reader(in, LockVault.NATIVE, typed))
                        {
                            meta = BackupContent.readMeta(reader);
                        }
                    }
                }
                catch (Exception e)
                {
                    code = e instanceof BackupV2.Refused ? ((BackupV2.Refused) e).code : ProfileRestore.codeOf(e);
                    step = e instanceof BackupV2.Refused ? ((BackupV2.Refused) e).detail : null;
                    Log.w(TAG, "restore password: " + code);
                }
                final String refused = code;
                final String detail = step;
                final Map<String, Object> holds = meta;
                activity.runOnUiThread(() ->
                {
                    verb.setEnabled(true);
                    if (BackupV2.Refused.WRONG_PASSWORD.equals(refused))
                    {
                        // W20: the field keeps what was typed, nothing else happens.
                        AirUi.sayUnder(field, activity.getString(R.string.air_signin_wrong_password), true);
                        return;
                    }
                    if (refused != null)
                    {
                        sheet.dismissThen(() -> sayRefusal(activity, anchor, refused, detail));
                        return;
                    }
                    if (scheme == BackupV2.SCHEME_V1)
                    {
                        sheet.dismissThen(() -> performRestore(activity, uri, typed.toCharArray()));
                        return;
                    }
                    sheet.dismissThen(() -> confirmRestore(activity, uri, typed, holds, anchor));
                });
            }, "kbk-restore-open").start();
        });
        sheet.cancel(null);
        sheet.withKeyboard().show();
        AirStepKit.showKeyboard(field.edit);
    }

    /** W21 to W23: what the backup holds and what it replaces; Restore in the danger colour. */
    private static void confirmRestore(final Activity activity, final android.net.Uri uri, final String password,
                                       final Map<String, Object> meta, @Nullable final View anchor)
    {
        AirQuestion.ask(activity, activity.getString(R.string.restore_question_title), holdsWords(activity, meta),
                        activity.getString(R.string.restore_verb), true,
                        () -> performRestoreV2(activity, uri, password, anchor));
    }

    /** W22: the day it was made, on which kind of device, its chats and files and their size. */
    static String holdsWords(final Context context, final Map<String, Object> meta)
    {
        final Map<?, ?> counts = (Map<?, ?>) meta.get("counts");
        final int chats = (int) Math.min(Integer.MAX_VALUE, BackupContent.whole(counts.get("chats")));
        final int files = (int) Math.min(Integer.MAX_VALUE, BackupContent.whole(counts.get("files")));
        final long made = BackupContent.whole(meta.get("made"));
        final String day = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, AirUi.locale(context))
                                               .format(new java.util.Date(made));
        final Object client = meta.get("client");
        final String where = context.getString("ios".equals(client) ? R.string.restore_made_on_iphone
                                                                     : "desktop".equals(client)
                                                                       ? R.string.restore_made_on_computer
                                                                       : R.string.restore_made_on_android);
        return context.getString(R.string.restore_question_line, day, where,
                                 context.getResources().getQuantityString(R.plurals.restore_chats_count, chats, chats),
                                 context.getResources().getQuantityString(R.plurals.restore_files_count, files, files),
                                 AirByteSize.text(context, BackupContent.whole(counts.get("fileBytes"))));
    }

    /** A refusal of section 9 in its words, under the row that started the import (or from below). */
    static void sayRefusal(final Activity activity, @Nullable final View anchor, final String code,
                           @Nullable final String detail)
    {
        final String words;
        if (BackupV2.Refused.NEWER.equals(code))
        {
            words = activity.getString(R.string.restore_newer);
        }
        else if (BackupV2.Refused.NOT_BACKUP.equals(code))
        {
            words = activity.getString(R.string.settings_import_tox_profile_invalid_file);
        }
        else
        {
            words = activity.getString(R.string.restore_damaged);
        }
        final String title = activity.getString(R.string.restore_password_title);
        if (anchor != null && AirUi.sayUnder(anchor, words, true, detail == null ? code : code + ": " + detail))
        {
            return;
        }
        AirSheet.tell(activity, title, words);
    }

    /**
     * Version 2 read, checked and staged as a whole (ProfileRestore.stageV2) behind a bar that moves with the bytes
     * read, while the profile here goes on; then the start builds the profile from it and swaps it in.
     */
    static void performRestoreV2(final Activity activity, final android.net.Uri uri, final String password,
                                 @Nullable final View anchor)
    {
        if (uri == null || Spaces.secondLive())
        {
            return;
        }
        final AirSheet progress = AirSheet.create(activity, activity.getString(R.string.restore_password_title),
                                                  activity.getString(R.string.restore_in_progress));
        final AirSheet.Progress bar = progress == null ? null
                                                       : progress.add(new AirSheet.Progress(progress.context),
                                                                      R.dimen.kq_space_24);
        if (progress != null)
        {
            progress.holdOpen().show();
        }
        new Thread(() ->
        {
            String code = null;
            String step = null;
            final ProfileRestore.Places places = restorePlaces(activity);
            try (InputStream raw = activity.getContentResolver().openInputStream(uri))
            {
                if (raw == null)
                {
                    throw new java.io.IOException("cannot open backup file");
                }
                final long size = requireSpaceFor(activity, uri, places);
                final int[] shown = {-1};
                final InputStream counted = new java.io.FilterInputStream(raw)
                {
                    private long read = 0;

                    @Override
                    public int read(final byte[] b, final int off, final int len) throws java.io.IOException
                    {
                        final int n = super.read(b, off, len);
                        if (n > 0 && size > 0 && bar != null)
                        {
                            read += n;
                            final int pct = (int) Math.min(100, read * 100L / size);
                            if (pct != shown[0])
                            {
                                shown[0] = pct;
                                activity.runOnUiThread(() -> bar.set(pct));
                            }
                        }
                        return n;
                    }
                };
                ProfileRestore.stageV2(counted, LockVault.NATIVE, password, places, STAGING_SEAL, null);
            }
            catch (Exception e)
            {
                code = e instanceof BackupV2.Refused ? ((BackupV2.Refused) e).code : e instanceof NoSpace ? "space" : "io";
                // KHANDAQ (PRF-02, 26.12.2026): never the text of an exception in a person's line; the log has it.
                step = e instanceof BackupV2.Refused ? ((BackupV2.Refused) e).detail
                        : e instanceof NoSpace ? ((NoSpace) e).words(activity) : null;
                Log.w(TAG, "performRestoreV2 staging failed: " + code + " (" + e.getClass().getSimpleName() + ")");
            }
            final String refused = code;
            final String detail = step;
            activity.runOnUiThread(() ->
            {
                if (refused == null)
                {
                    restartIntoRestore(activity);
                    return;
                }
                if (progress != null)
                {
                    progress.dismiss();
                }
                if ("space".equals(refused) || "io".equals(refused))
                {
                    AirSheet.sayUnderOrTell(anchor, activity, activity.getString(R.string.restore_password_title),
                                            "space".equals(refused) ? detail
                                            : activity.getString(R.string.settings_import_tox_profile_failed), true);
                }
                else
                {
                    sayRefusal(activity, anchor, refused, detail);
                }
            });
        }, "kbk-restore-stage-v2").start();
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

        @Override
        public boolean storeWhole(final File file, final String key)
        {
            return OrmaDatabase.checkEncryptedDatabaseWithPageSize(file.getAbsolutePath(), key,
                                                                    DbRekeyHelper.IOCIPHER_PAGE_SIZE);
        }
    };

    /** The staged copies take about the size of the backup; the swap itself only renames. */
    private static long requireSpaceFor(final Context context, final android.net.Uri uri,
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
            throw new NoSpace(size + margin, free);
        }
        return size;
    }

    /** Not enough free space for a restore (section 9): said before anything is read, with both sizes. */
    static final class NoSpace extends BackupHelper.BackupException
    {
        final long needed;
        final long free;

        NoSpace(final long needed, final long free)
        {
            super("not enough free space");
            this.needed = needed;
            this.free = free;
        }

        String words(final Context context)
        {
            return context.getString(R.string.restore_no_space, AirByteSize.text(context, needed),
                                     AirByteSize.text(context, free));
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
            public boolean profileReplaced(final boolean sameKey, final boolean lockLevelOne, final byte[] after)
            {
                return markProfileReplaced(app, sameKey, lockLevelOne, after);
            }
        }, new AndroidBackupImport(app), LockVault.NATIVE);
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
    static boolean markProfileReplaced(final Context context, final boolean sameKey, final boolean lockLevelOne,
                                       @Nullable final byte[] after)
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
        if (after != null)
        {
            applyAfter(context, after);
        }
        return true;
    }

    /**
     * What a version 2 build left for the end of the swap, written where Android keeps it outside the database: the
     * pins of messages by their new row ids, the pinned chats and the favourites (replacing the old profile's), the
     * choice about new members' history, and the notes the end of the restore says (W27). A version 1 restore leaves
     * only notes ("notesOnly", ProfileRestore.stageV1): the pinned chats and the favourites stay as it left them.
     */
    private static void applyAfter(final Context context, final byte[] after)
    {
        try
        {
            final org.json.JSONObject payload = new org.json.JSONObject(
                    new String(after, java.nio.charset.StandardCharsets.UTF_8));
            final android.content.SharedPreferences pinsPrefs = MessagePins.prefs(context);
            final org.json.JSONObject pins = payload.optJSONObject("pins");
            if (pins != null)
            {
                for (final java.util.Iterator<String> it = pins.keys(); it.hasNext(); )
                {
                    final String chat = it.next();
                    final org.json.JSONArray ids = pins.getJSONArray(chat);
                    for (int i = 0; i < ids.length(); i++)
                    {
                        MessagePins.pin(pinsPrefs, chat, ids.getLong(i));
                    }
                }
            }
            final android.content.SharedPreferences chats =
                    context.getSharedPreferences(ChatPins.PREFS_NAME, Context.MODE_PRIVATE);
            final org.json.JSONArray chatPins = payload.optJSONArray("chatPins");
            final StringBuilder pinned = new StringBuilder();
            for (int i = 0; chatPins != null && i < chatPins.length() && i < ChatPins.LIMIT; i++)
            {
                pinned.append(pinned.length() > 0 ? "\n" : "").append(chatPins.getString(i));
            }
            final java.util.Set<String> favourites = new java.util.HashSet<>();
            final org.json.JSONArray favs = payload.optJSONArray("favourites");
            for (int i = 0; favs != null && i < favs.length(); i++)
            {
                favourites.add(favs.getString(i));
            }
            // KHANDAQ (PRF-02, 26.12.2026): notes alone (a version 1 restore) leave the pinned chats and favourites.
            if (!payload.optBoolean("notesOnly", false))
            {
                chats.edit().putString(ChatPins.PINNED, pinned.toString())
                     .putBoolean(ChatPins.SAVED_UNPINNED, !payload.optBoolean("savedPinned", true))
                     .putStringSet("favorite_keys", favourites).apply();
            }
            final org.json.JSONObject history = payload.optJSONObject("newMemberHistory");
            if (history != null)
            {
                final android.content.SharedPreferences.Editor edit = NewMemberHistoryStore.prefs(context).edit();
                for (final java.util.Iterator<String> it = history.keys(); it.hasNext(); )
                {
                    final String gid = it.next();
                    edit.putInt("own:" + gid, history.getInt(gid));
                }
                edit.apply();
            }
            final org.json.JSONObject notes = payload.optJSONObject("notes");
            if (notes != null)
            {
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit()
                        .putString(RESTORE_NOTES, notes.toString()).apply();
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "restore: the payload was not written: " + e.getClass().getSimpleName());
        }
    }

    /** What the end of the restore says beside "Profile restored." (W27): read once by the start screen. */
    static final String RESTORE_NOTES = "kq_restore_notes";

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
