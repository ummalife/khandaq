package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 6 and 10.1): the faults of Android's restore of a version 1 backup in
 * 0.2.108, closed where the app wires the restore: the tables were wiped before the copy and every failed copy was
 * followed by "Profile imported"; a restored identity of another profile was never re-anchored, so the session was
 * blocked and the restored save stayed plain on disk; the wait for toxcore went on after 10 s as if it had stopped;
 * the pins of the old row ids stayed.
 */
public class BackupRestoreWiringTest
{
    @Test
    public void nothing_is_wiped_or_copied_over_the_open_profile_and_nothing_says_imported_before_the_swap()
    {
        final String generic = java("HelperGeneric.java");
        assertFalse("the in-place restore is gone", generic.contains("applyRestoredProfileFromBackup"));
        final String helper = java("PasswordBackupHelper.java");
        final String restore = body(helper, "static void performRestore(");
        assertTrue(restore.contains("ProfileRestore.stageV1(in, passphrase, versionCode, places, STAGING_SEAL, "
                                    + "PROFILE_PROBE, listener);"));
        assertFalse(restore.contains("orma."));
        assertFalse(restore.contains("import_toxsave_ok"));
        assertFalse(restore.contains("io_file_copy"));
        // A failure says so and leaves the profile; only a whole staging restarts into the swap.
        final int failed = restore.indexOf("if (finalFailed || finalManifest == null)");
        final int restart = restore.indexOf("restartIntoRestore(activity);");
        assertTrue(failed > 0 && restart > failed);
        assertTrue(restore.substring(failed, restart).contains("R.string.restore_failed"));
        assertTrue(restore.substring(failed, restart).contains("return;"));
        // Redesign v2: the wait and the refusal are the kit's sheets, as the backup's are; no platform dialog.
        assertTrue(restore.contains("AirSheet.create(activity, activity.getString(R.string.restore_password_title),"));
        assertTrue(restore.contains("progress.holdOpen().show();"));
        assertTrue(restore.contains("activity.runOnUiThread(() -> bar.set(pct));"));
        assertTrue(restore.substring(failed, restart).contains("AirSheet.sayUnderOrTell(null, activity,"));
        assertFalse(restore.contains("ProgressDialog"));
        assertFalse(restore.contains("DialogBuilder"));
    }

    @Test
    public void the_swap_runs_at_the_start_before_the_profile_opens()
    {
        final String start = java("StartMainActivityWrapper.java");
        final String open = body(start, "private void openProfile()");
        final int wipe = open.indexOf("ProfileDetailsActivity.finishPendingWipe(this);");
        final int restore = open.indexOf("PasswordBackupHelper.finishPendingRestore(this)");
        final int rekey = open.indexOf("DbRekeyHelper.hasPendingRekey(this)");
        assertTrue(wipe > 0 && restore > wipe && rekey > restore);
        // Never in a process that has the profile open.
        final String finish = body(java("PasswordBackupHelper.java"), "static ProfileRestore.Result finishPendingRestore(");
        assertTrue(finish.contains("if (TrifaToxService.orma != null || (TrifaToxService.vfs != null "
                                   + "&& TrifaToxService.vfs.isMounted()))"));
        // Restored is said only from the result of the swap, and a failure says the profile here stayed.
        final String cont = body(start, "private void continueStartup()");
        assertTrue(cont.contains("title.setText(R.string.restore_done);"));
        assertTrue(cont.contains("note.setText(getString(R.string.restore_failed) + \" \" + restored.step);"));
        assertTrue(cont.contains("restoreNotes(restored.outcome == ProfileRestore.Outcome.RESTORED_LEVEL_ONE)"));
        assertTrue(body(start, "private String restoreNotes(").contains("getString(R.string.restore_lock_level_one)"));
    }

    @Test
    public void a_restored_identity_is_the_one_the_device_expects_and_its_save_is_written_encrypted()
    {
        final String mark = body(java("PasswordBackupHelper.java"), "static boolean markProfileReplaced(");
        assertTrue(mark.contains(".putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true)"));
        assertTrue(mark.contains(".putInt(\"kq_identity_block_count\", 0)"));
        assertTrue("written at once, before the profile opens", mark.contains("if (!edit.commit())"));
        // The password salt of the replaced profile would derive a key that opens nothing.
        assertTrue(mark.contains("if (!sameKey) { edit.remove(\"DB_secret_salt\"); }"));
        assertTrue(mark.contains("MessagePins.everythingGone(pins);"));
        assertTrue(mark.contains("ChatResumeStore.everythingGone(pins);"));
        assertTrue(mark.contains("CircleRows.everythingGone(context);"));
        // The first start of the accepted identity writes the save encrypted (TrifaToxService, at tox start).
        assertTrue(java("TrifaToxService.java").contains("MainActivity.init_tox_callbacks(); "
                                                         + "HelperGeneric.update_savedata_file_wrapper();"));
    }

    @Test
    public void no_wait_for_toxcore_goes_on_as_if_it_had_stopped()
    {
        final String generic = java("HelperGeneric.java");
        assertFalse(generic.contains("if ((stop_tox_fg_done) && (!is_tox_started)) { break; }"));
        // The restart waits a while for a clean stop, and touches no file of the profile whatever comes of it.
        final String restart = body(java("PasswordBackupHelper.java"), "private static void restartIntoRestore(");
        assertTrue(restart.contains("TrifaToxService.is_tox_started"));
        assertTrue(restart.contains("System.exit(0);"));
        for (final String touch : new String[]{"orma.", "renameTo", "delete(", "io_file_copy", "FileOutputStream"})
        {
            assertFalse(touch, restart.contains(touch));
        }
    }

    @Test
    public void the_import_of_a_tox_file_forgets_the_pins_of_old_rows_too()
    {
        final String imported = body(java("HelperGeneric.java"), "static void import_toxsave_file_unsecure(");
        assertTrue(imported.contains("MessagePins.everythingGone(MessagePins.prefs(context));"));
        assertTrue(imported.contains("CircleRows.everythingGone(context);"));
    }

    @Test
    public void a_deleted_profile_takes_a_waiting_restore_along()
    {
        assertTrue(body(java("DbSecretKeyStorage.java"), "static void wipeUserProfile(")
                           .contains("deleteRecursive(context, context.getDir(\"restore\", Context.MODE_PRIVATE));"));
    }

    @Test
    public void the_words_of_the_end_of_a_restore_are_in_every_language_of_the_four()
    {
        assertEquals("Profile restored.", string("values", "restore_done"));
        assertEquals("Open the profile only with the PIN is off after the restore. Turn it on again in Settings, "
                     + "Privacy, Lock.", string("values", "restore_lock_level_one"));
        for (final String folder : LANGUAGES)
        {
            assertNotNull(folder, string(folder, "restore_done"));
            assertNotNull(folder, string(folder, "restore_lock_level_one"));
        }
    }
}
