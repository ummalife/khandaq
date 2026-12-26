package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, PRF-02): Export profile offers the encrypted backup first, and its restore was only on the
 * maintenance screen, which nothing opened and which is gone (G-32). Import profile in Settings tells a backup from a
 * profile file by its first bytes and restores it, asking for its password.
 */
public class BackupImportRouteTest
{
    @Test
    public void a_backup_is_told_by_its_first_bytes()
    {
        assertTrue(isBackup(join(BackupHelper.MAGIC, "rest of the header".getBytes(StandardCharsets.US_ASCII))));
        assertTrue(isBackup(BackupHelper.MAGIC));
    }

    @Test
    public void a_profile_file_an_empty_file_and_a_cut_head_are_not_backups()
    {
        // A Tox save starts with four zero bytes and its own magic.
        assertFalse(isBackup(new byte[]{0, 0, 0, 0, 0x1f, 0x1b, (byte) 0xed, 0x15, 1, 2, 3}));
        assertFalse(isBackup(new byte[0]));
        assertFalse(isBackup("KHQBK1".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(isBackup("KHQBK2\nxyz".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    public void a_stream_that_gives_one_byte_at_a_time_is_read_whole() throws IOException
    {
        final ByteArrayInputStream all = new ByteArrayInputStream(join(BackupHelper.MAGIC, new byte[]{9, 9}));
        final InputStream trickle = new InputStream()
        {
            @Override
            public int read()
            {
                return all.read();
            }

            @Override
            public int read(final byte[] b, final int off, final int len)
            {
                return all.read(b, off, Math.min(len, 1));
            }
        };
        assertTrue(BackupHelper.isBackup(trickle));
        assertTrue("no more than the magic was read", all.available() == 2);
    }

    @Test
    public void import_in_settings_restores_a_backup_before_it_reads_a_profile_file()
    {
        final String helper = java("ToxProfileImportHelper.java");
        final String picked = body(helper, "static void handlePickedUri(@NonNull final AppCompatActivity activity, "
                                           + "@Nullable final Uri uri, @NonNull final ImportMode mode, "
                                           + "@Nullable final Runnable onFirstLaunchSuccess, "
                                           + "@Nullable final android.view.View anchor)");
        final int route = picked.indexOf("if (isEncryptedBackup(activity, uri))");
        final int copy = picked.indexOf("copyUriToFile(activity, uri, importStaging)");
        assertTrue(route > 0 && copy > route);
        final String restore = picked.substring(route, copy);
        assertTrue(restore.contains("PasswordBackupHelper.restoreFrom(activity, uri, anchor);"));
        assertTrue(restore.contains("return;"));
        // The import was asked for already (showReplaceImportConfirmation), and the picker takes any file.
        assertTrue(java("SettingsTabFragment.java").contains(
                "ToxProfileImportHelper.showReplaceImportConfirmation(activity, () -> "
                + "importProfileLauncher.launch(ToxProfileImportHelper.TOX_IMPORT_MIME_TYPES));"));
        assertTrue(java("ToxProfileImportHelper.java").contains("\"*/*\""));
    }

    /**
     * Section 6.9: the first start's Move a profile from another device read every file as a Tox save, so a backup
     * was refused there as "not a Khandaq profile file".
     */
    @Test
    public void the_first_start_restores_a_backup_before_it_reads_a_profile_file()
    {
        final String picked = body(java("AirFirstLaunchActivity.java"),
                                   "private void onProfilePicked(@Nullable final Uri uri)");
        final int route = picked.indexOf("if (ToxProfileImportHelper.isEncryptedBackup(app, uri))");
        final int copy = picked.indexOf("ToxProfileImportHelper.copyUriToFile(app, uri, staging)");
        assertTrue(route > 0 && copy > route);
        final String restore = picked.substring(route, copy);
        assertTrue(restore.contains("PasswordBackupHelper.restoreFrom(this, uri, null);"));
        assertTrue(restore.contains("return;"));
        // Its picker takes any file, as the one of Settings does.
        assertTrue(java("AirFirstLaunchActivity.java").contains(
                "pickProfile.launch(ToxProfileImportHelper.TOX_IMPORT_MIME_TYPES);"));
    }

    private static boolean isBackup(final byte[] bytes)
    {
        try
        {
            return BackupHelper.isBackup(new ByteArrayInputStream(bytes));
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

    private static byte[] join(final byte[] a, final byte[] b)
    {
        final byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
