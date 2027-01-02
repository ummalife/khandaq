package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
        // Since 26.12.2026: one line in the words of its refusal (section 9), never the text of an exception.
        assertTrue(restore.contains("error = e instanceof NoSpace ? ((NoSpace) e).words(activity) "
                                    + ": activity.getString(stagingWords(e));"));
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
        // Since 26.12.2026 (W29): the step is the log's (finishPendingRestore). A restore that still waits finishes at
        // the next start (ProfileRestoreTest: a last step that fails); any other failure put the profile here back.
        assertTrue(cont.contains("note.setText(PasswordBackupHelper.restorePending(this) "
                                 + "? R.string.restore_finishes_next_start : R.string.restore_profile_unchanged);"));
        assertFalse(cont.contains("restored.step"));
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
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): at the start after it, with the tables (ImportSwap).
        final String imported = body(java("ImportSwap.java"), "static void storesGone(");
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
    public void no_restore_says_the_text_of_an_exception()
    {
        // A restore of a version 1 file said "Restore failed:" and "media (VFS) integrity check failed" (26.12.2026).
        final String helper = java("PasswordBackupHelper.java");
        assertFalse(helper.contains("describe("));
        assertFalse(helper.contains("R.string.restore_failed"));
        assertFalse(java("StartMainActivityWrapper.java").contains("R.string.restore_failed"));
        final String v2 = body(helper, "static void performRestoreV2(");
        assertTrue(v2.contains("\"space\".equals(refused) ? detail "
                               + ": activity.getString(R.string.settings_import_tox_profile_failed)"));
        // A file that does not open is no fault of the file (stagingWords).
        assertFalse(helper.contains("BackupException(\"cannot open backup file\")"));
    }

    @Test
    public void a_staging_that_did_not_finish_says_the_words_of_its_refusal() throws Exception
    {
        // Since 26.12.2026 (docs/PROFILE-BACKUP.md section 9): a file that is no whole backup is damaged, one the
        // device could not read or write is said so; the code goes to the log.
        assertEquals(R.string.restore_newer,
                     words(new ProfileRestore.Refusal(ProfileRestore.Refusal.NEWER, "made by a newer app")));
        assertEquals(R.string.air_signin_wrong_password,
                     words(new BackupHelper.BackupException(BackupHelper.WRONG_PASSWORD)));
        assertEquals(R.string.restore_damaged,
                     words(new ProfileRestore.Refusal(ProfileRestore.Refusal.DAMAGED, "database")));
        assertEquals(R.string.restore_damaged, words(new BackupHelper.BackupException("backup truncated")));
        assertEquals(R.string.restore_damaged, words(new BackupHelper.BackupException("bad db length")));
        // A file cut in its header: DataInputStream.readFully.
        assertEquals(R.string.restore_damaged, words(new java.io.EOFException()));
        // DbSecretKeyStorage.sealForRestore when the key store does not answer; a file the system does not give.
        assertEquals(R.string.settings_import_tox_profile_failed,
                     words(new java.io.IOException("seal: KeyStoreException")));
        assertEquals(R.string.settings_import_tox_profile_failed, words(new java.io.FileNotFoundException()));
        assertEquals(R.string.settings_import_tox_profile_failed, words(new SecurityException()));
    }

    /** PasswordBackupHelper.stagingWords (26.12.2026): the words of a staging of version 1 that did not finish. */
    static int words(final Exception e) throws Exception
    {
        final java.lang.reflect.Method method = PasswordBackupHelper.class.getDeclaredMethod("stagingWords",
                                                                                             Exception.class);
        method.setAccessible(true);
        return (Integer) method.invoke(null, e);
    }

    @Test
    public void the_end_of_a_restore_of_version_1_says_its_files_did_not_come_and_touches_nothing_else()
    {
        // ProfileRestore.stageV1 leaves {"notesOnly":true,"notes":{"filesDamaged":true}} for the end of the swap
        // (ProfileRestoreTest); the pinned chats and the favourites here stay as a restore of version 1 left them.
        assertTrue(body(java("StartMainActivityWrapper.java"), "private String restoreNotes(")
                           .contains("if (notes.optBoolean(\"filesDamaged\")) { "
                                     + "out.append(getString(R.string.restore_files_damaged)).append('\\n'); }"));
        assertTrue(body(java("PasswordBackupHelper.java"), "private static void applyAfter(")
                           .contains("if (!payload.optBoolean(\"notesOnly\", false)) { "
                                     + "chats.edit().putString(ChatPins.PINNED, pinned.toString())"));
    }

    @Test
    public void the_words_of_a_restore_since_26_12_2026_are_in_every_language_of_the_app()
    {
        final String[] names = {"restore_files_damaged", "restore_profile_unchanged", "restore_finishes_next_start"};
        int folders = 0;
        for (final String root : new String[]{"", "app/"})
        {
            final java.io.File[] all = new java.io.File(root + SettingsParitySource.RES).listFiles();
            if (all == null)
            {
                continue;
            }
            for (final java.io.File folder : all)
            {
                if (!folder.getName().startsWith("values"))
                {
                    continue;
                }
                assertNull(folder.getName() + " restore_failed", string(folder.getName(), "restore_failed"));
                if (!new java.io.File(folder, "strings_backup.xml").isFile())
                {
                    continue;
                }
                folders++;
                for (final String name : names)
                {
                    final String word = string(folder.getName(), name);
                    assertTrue(folder.getName() + " " + name, word != null && !word.trim().isEmpty());
                }
            }
            break;
        }
        assertEquals(37, folders);
        assertEquals("The files in the backup were damaged and were not restored; they show as not on this device.",
                     string("values", "restore_files_damaged"));
        assertEquals("The backup was not restored; the profile on this device is as it was.",
                     string("values", "restore_profile_unchanged"));
        assertEquals("The restore finishes the next time Khandaq starts.",
                     string("values", "restore_finishes_next_start"));
        assertEquals("\u0412\u043e\u0441\u0441\u0442\u0430\u043d\u043e\u0432\u043b\u0435\u043d\u0438\u0435 "
                     + "\u0437\u0430\u0432\u0435\u0440\u0448\u0438\u0442\u0441\u044f \u043f\u0440\u0438 "
                     + "\u0441\u043b\u0435\u0434\u0443\u044e\u0449\u0435\u043c "
                     + "\u0437\u0430\u043f\u0443\u0441\u043a\u0435 Khandaq.",
                     string("values-ru", "restore_finishes_next_start"));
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
