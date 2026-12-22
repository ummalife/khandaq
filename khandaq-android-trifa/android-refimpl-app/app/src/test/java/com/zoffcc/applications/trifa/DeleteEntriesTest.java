package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.bumptech.glide.load.engine.cache.DiskCache;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.DeleteGuardTest.touch;
import static com.zoffcc.applications.trifa.DeleteGuardTest.tree;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (22.12.2026): each of the 13 ways the app deletes what a folder holds goes through DeleteGuard. With the
 * folders of the test (OwnFolders, Robolectric's application) each deletes what it deleted before, and the guard
 * refuses nothing; with the name of its folder empty, where that can happen, it touches nothing (the remover fails the
 * test if it is asked). And on a phone each folder these deletes go into lies inside the app's own folders of a real
 * Context, so the guard never refuses one there: Erase everything and Delete profile erase as much as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class DeleteEntriesTest
{
    @Rule
    public final OwnFolders own = new OwnFolders();

    private Context app;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
    }

    // 1: the cleanup of the temporary files at the start (HelperGeneric.cleanup_temp_dirs, part 2).
    @Test
    public void the_cleanup_of_the_temporary_files_empties_their_folder_and_without_its_name_touches_nothing()
            throws IOException
    {
        final File tmp = tree(new File(MainActivity.SD_CARD_TMP_DIR));
        HelperGeneric.vfs_deleteFilesAndFilesSubDirectories_real(MainActivity.SD_CARD_TMP_DIR + "/");
        assertTrue(tmp.isDirectory());
        assertArrayEquals(new String[0], tmp.list());
        assertEquals(0, refusals());

        // Before the start makes the folders: "" + "/", a root of the disk.
        MainActivity.SD_CARD_TMP_DIR = "";
        nothingAsked();
        HelperGeneric.vfs_deleteFilesAndFilesSubDirectories_real(MainActivity.SD_CARD_TMP_DIR + "/");
        assertFalse(HelperGeneric.vfs_deleteFilesAndFilesSubDirectories_real("", Collections.<String>emptySet()));
        assertEquals(2, refusals());
    }

    // 2: the same cleanup in the encrypted store, whose library a unit test does not have: only its refusals.
    @Test
    public void the_cleanup_in_the_encrypted_store_without_the_name_of_its_folder_touches_nothing()
    {
        for (final String path : new String[]{"", "/", "/datadir/files/", "/tempdir/../datadir/files/"})
        {
            assertFalse(path, HelperGeneric.vfs_deleteFilesAndFilesSubDirectories_vfs(path,
                                                                                    Collections.<String>emptySet()));
        }
        assertEquals(4, refusals());
    }

    // 3: the folder of the copies of Copy Photo.
    @Test
    public void copy_photo_empties_its_folder_and_without_its_name_writes_nothing() throws IOException
    {
        final File clipboard = new File(MainActivity.SD_CARD_TMP_DIR, AirPhotoCopy.CLIPBOARD_DIR);
        final File older = touch(new File(new File(clipboard, "1-1"), "photo.jpg"));
        final AirPhotoCopy.Source source = new AirPhotoCopy.Source(touch(new File(own.getRoot(), "a.jpg")).getPath(),
                                                                   false, "image/jpeg");
        final File copy = AirPhotoCopy.write(app, source, clipboard);
        assertTrue(copy.isFile());
        assertFalse(older.getParentFile().exists());
        assertEquals(0, refusals());

        MainActivity.SD_CARD_TMP_DIR = "";
        nothingAsked();
        final File nowhere = new File(MainActivity.SD_CARD_TMP_DIR, AirPhotoCopy.CLIPBOARD_DIR);
        try
        {
            AirPhotoCopy.write(app, source, nowhere);
            fail("written outside the app");
        }
        catch (IOException expected)
        {
            assertEquals(1, refusals());
        }
    }

    // 4: the folders of the lock and of a second space (AppLockHelper.deleteTree, SpaceKeeper).
    @Test
    public void the_lock_and_the_spaces_delete_their_folders_and_nothing_without_a_name() throws IOException
    {
        final File folder = tree(new File(own.getRoot(), "space"));
        AppLockHelper.deleteTree(app, folder);
        assertFalse(folder.exists());

        final File spaces = tree(SpaceRoots.spacesDir(app.getFilesDir()));
        final File cache = tree(new File(app.getCacheDir(), Spaces.FOLDER));
        SpaceKeeper.eraseAll(app);
        assertFalse(spaces.exists());
        assertFalse(cache.exists());
        assertEquals(0, refusals());

        nothingAsked();
        AppLockHelper.deleteTree(app, new File(""));
        AppLockHelper.deleteTree(app, null);
        assertEquals(2, refusals());
    }

    // 5 and 13: Erase everything and Delete profile (DbSecretKeyStorage.wipeUserProfile, deleteToxSaves).
    @Test
    public void deleting_the_profile_erases_every_folder_of_it_and_the_guard_refuses_none() throws IOException
    {
        final File external = app.getExternalFilesDir(null);
        final List<File> profile = Arrays.asList(
                touch(new File(app.getDir("dbs", Context.MODE_PRIVATE), "main.db")),
                touch(new File(app.getDir("vfs", Context.MODE_PRIVATE), "files.db")),
                touch(new File(app.getFilesDir(), "savedata.tox")),
                touch(new File(app.getFilesDir(), "savedata.tox.broken.1766400000000")),
                touch(AirFirstPhoto.file(app)),
                touch(new File(new File(app.getCacheDir(), "opened"), "a.pdf")),
                touch(new File(new File(external, "tmpdir"), "part.bin")),
                touch(new File(new File(external, "vfs_export"), "photo.jpg")),
                touch(new File(app.getDir("restore", Context.MODE_PRIVATE), "state")),
                touch(new File(new File(new File(app.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS), "main"),
                               "1.jpg")),
                touch(new File(AppLockHelper.vaultFile(app).getParentFile(), "key.bin")));
        final File other = touch(new File(app.getFilesDir(), "other.txt"));

        DbSecretKeyStorage.wipeUserProfile(app);
        for (final File file : profile)
        {
            assertFalse(file.getPath(), file.exists());
        }
        assertTrue("only the profile goes", other.isFile());
        assertEquals(0, refusals());
    }

    // 6: what an earlier "export all files" left (ExportActivity.sweep_full_export_dir).
    @Test
    public void the_sweep_of_the_full_export_empties_its_folder_and_never_the_external_files_folder()
            throws IOException
    {
        final File full = tree(new File(ExportActivity.full_export_dir_path(app)));
        final File beside = touch(new File(app.getExternalFilesDir(null), "beside.txt"));
        ExportActivity.sweep_full_export_dir(app);
        assertTrue(full.isDirectory());
        assertArrayEquals(new String[0], full.list());
        assertEquals(0, refusals());

        final String before = MainActivity.SD_CARD_FULL_FILES_EXPORT_DIR;
        try
        {
            MainActivity.SD_CARD_FULL_FILES_EXPORT_DIR = "";
            nothingAsked();
            ExportActivity.sweep_full_export_dir(app);
            assertTrue(beside.isFile());
            assertEquals(1, refusals());
        }
        finally
        {
            MainActivity.SD_CARD_FULL_FILES_EXPORT_DIR = before;
        }
    }

    // 7: the sweep of the chat wallpaper photos (KqPhotoFolder.sweep).
    @Test
    public void the_sweep_of_the_photos_deletes_what_no_document_names_and_nothing_without_a_folder()
            throws IOException
    {
        final File photos = new File(new File(own.getRoot(), KqPhotoFolder.WALLPAPERS), KqPhotoFolder.MAIN);
        touch(new File(photos, "1.jpg.part"));
        tree(new File(photos, "folder"));
        assertEquals(2, new KqPhotoFolder(photos).sweep(null));
        assertArrayEquals(new String[0], photos.list());

        nothingAsked();
        assertEquals(0, new KqPhotoFolder(new File("")).sweep(null));
        assertEquals(0, refusals());
    }

    // 8: the disk cache of an earlier Glide (MyGlideModule.removeOldDiskCache), a link in it going as itself.
    @Test
    public void the_old_disk_cache_goes_and_a_link_in_it_goes_as_itself() throws IOException
    {
        final File old = tree(MyGlideModule.oldDiskCacheDir(app));
        final Path outside = Files.createTempDirectory("khandaq-glide-outside");
        final File theirs = touch(new File(outside.toFile(), "theirs.txt"));
        try
        {
            boolean linked = true;
            try
            {
                Files.createSymbolicLink(new File(old, "link").toPath(), outside);
            }
            catch (IOException | UnsupportedOperationException | SecurityException e)
            {
                linked = false;
            }
            MyGlideModule.removeOldDiskCache(app);
            assertFalse(old.exists());
            assertTrue(linked ? "what the link pointed to went" : "theirs", theirs.isFile());
            assertEquals(0, refusals());
        }
        finally
        {
            Files.deleteIfExists(theirs.toPath());
            Files.delete(outside);
        }
    }

    // 9: the files of the cache of Glide (HelperGeneric.clearCache): it asks the guard for that folder first.
    @Test
    public void the_cache_of_glide_is_a_folder_the_guard_takes()
    {
        assertTrue(DeleteGuard.allows(app, new File(app.getCacheDir(), DiskCache.Factory.DEFAULT_DISK_CACHE_DIR)));
        assertEquals(0, refusals());
    }

    // 10: the files of a backup cut short (BackupSpill.sweep).
    @Test
    public void the_sweep_of_the_spilled_chats_takes_the_stale_ones_and_nothing_without_a_folder() throws IOException
    {
        final long now = System.currentTimeMillis();
        final File spill = new File(app.getCacheDir(), "backup-spill");
        final File stale = touch(new File(spill, BackupSpill.PREFIX + "1"));
        final File fresh = touch(new File(spill, BackupSpill.PREFIX + "2"));
        assertTrue(stale.setLastModified(now - BackupSpill.STALE_MS - 60_000L));
        BackupSpill.sweep(spill, now);
        assertFalse(stale.exists());
        assertTrue(fresh.isFile());
        assertEquals(0, refusals());

        BackupSpill.sweep(new File(""), now);
        assertEquals(1, refusals());
    }

    // 11: the reports sent before (CrashReportFiles.dropReports).
    @Test
    public void the_reports_sent_before_go_and_nothing_without_a_folder() throws IOException
    {
        final File folder = CrashReportFiles.dir(app);
        final File report = touch(new File(folder, CrashReportFiles.reportName("2026-12-22_10_00_00")));
        final File crash = touch(new File(folder, "crash_2026-12-22.txt"));
        CrashReportFiles.dropReports(folder);
        assertFalse(report.exists());
        assertTrue(crash.isFile());
        assertEquals(0, refusals());

        CrashReportFiles.dropReports(new File(""));
        assertEquals(1, refusals());
    }

    // 12: what a restore staged (ProfileRestore.discard).
    @Test
    public void a_restore_discarded_empties_its_folder_and_nothing_without_one() throws IOException
    {
        final ProfileRestore.Places places = PasswordBackupHelper.restorePlaces(app);
        final File state = touch(new File(places.folder, "state"));
        ProfileRestore.discard(places);
        assertFalse(state.exists());
        assertEquals(0, refusals());

        ProfileRestore.discard(new ProfileRestore.Places(places.database, places.store, places.save, null,
                                                         new File("")));
        assertEquals(1, refusals());
    }

    /**
     * On a phone: every folder the 13 deletes go into, as a real Context of the main space and of a second space gives
     * it, lies inside the app's own folders, and the guard takes it with that context and with the application's.
     */
    @Test
    public void on_a_phone_the_guard_takes_every_folder_these_deletes_go_into()
    {
        DeleteGuard.testRoots = null;
        final File external = app.getExternalFilesDir(null);
        final String space = "00112233445566778899aabbccddeeff";
        // As ToxStart.makeFoldersAudioAndChannels makes it (ToxStartTest checks that).
        MainActivity.SD_CARD_TMP_DIR = external.getAbsolutePath() + "/tmpdir/";
        final ProfileRestore.Places restore = PasswordBackupHelper.restorePlaces(app);
        final List<File> folders = new ArrayList<>(Arrays.asList(
                // Erase everything and Delete profile.
                app.getDir("dbs", Context.MODE_PRIVATE), app.getDir("vfs", Context.MODE_PRIVATE), app.getFilesDir(),
                AirFirstPhoto.file(app), app.getCacheDir(), new File(external, "tmpdir"),
                new File(external, "vfs_export"), app.getDir("restore", Context.MODE_PRIVATE),
                new File(app.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS),
                AppLockHelper.vaultFile(app).getParentFile(),
                // A second space and its end (SpaceKeeper).
                SpaceRoots.photosDir(app.getNoBackupFilesDir(), space), SpaceRoots.spacesDir(app.getFilesDir()),
                SpaceRoots.spaceDir(app.getFilesDir(), space), new File(app.getCacheDir(), Spaces.FOLDER),
                new File(external, Spaces.FOLDER), SpaceRoots.cacheDir(app.getCacheDir(), space),
                SpaceRoots.externalDir(external, space),
                // The others.
                new File(MainActivity.SD_CARD_TMP_DIR + "/"), new File(MainActivity.SD_CARD_TMP_DIR,
                                                                         AirPhotoCopy.CLIPBOARD_DIR),
                new File(ExportActivity.full_export_dir_path(app)), KqPhotoFolder.of(app).dir,
                MyGlideModule.oldDiskCacheDir(app),
                new File(app.getCacheDir(), DiskCache.Factory.DEFAULT_DISK_CACHE_DIR),
                new File(app.getCacheDir(), "backup-spill"), restore.folder, restore.save.getParentFile()));
        folders.addAll(Arrays.asList(CrashReportFiles.dirs(app)));
        for (final File folder : folders)
        {
            assertTrue(folder.getPath(), DeleteGuard.allows(app, folder));
            assertTrue(folder.getPath(), DeleteGuard.allows(null, folder));
        }
        assertTrue(DeleteGuard.allowsInStore(TRIFAGlobals.VFS_PREFIX + TRIFAGlobals.VFS_TMP_FILE_DIR + "/"));
        assertEquals(0, refusals());
    }

    private static void nothingAsked()
    {
        DeleteGuard.remover = entry -> {
            throw new AssertionError("asked to delete " + entry);
        };
    }

    private static int refusals()
    {
        return ShadowLog.getLogsForTag("trifa.DeleteGuard").size();
    }
}
