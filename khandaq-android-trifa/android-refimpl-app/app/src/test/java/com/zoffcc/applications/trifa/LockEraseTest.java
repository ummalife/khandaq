package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 6, 11, 13.1, 13.3): Erase everything and erasing after ten wrong tries.
 * Erasing after ten is a setting of the device, off by default, and the lock reads it. The erase begins at once (the
 * settings and the keys of the database cleared with its marker in one commit, then the lock, whatever level it is at)
 * and is finished by the next start before anything of the profile is read: the profile, its files, the chat wallpaper
 * photos, the marker last. Deleting the profile takes the lock and the photos too, so key.bin of a level 2 lock never
 * outlives the profile it held the key of. Both take the folder of the database whole; the start that finishes them
 * makes it again, empty, when it asks where to go (23.12.2026). The flag of a deleted profile goes last too, as the
 * marker of an erase, so a start cut short in the middle leaves it to the next start; a wipe that fails with an
 * exception takes it all the same. With the switch of the second space on, both take that space too: its slots went
 * with the vault, so nothing reaches it any more.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockEraseTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Context context;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    @After
    public void tearDown()
    {
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    private static File touch(final File file) throws IOException
    {
        assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
        Files.write(file.toPath(), new byte[]{1, 2, 3});
        return file;
    }

    private File[] lockFiles() throws IOException
    {
        final File lock = AppLockHelper.vaultFile(context).getParentFile();
        return new File[]{touch(new File(lock, "vault.bin")), touch(new File(lock, "key.bin")),
                          touch(new File(lock, "bio.bin")), touch(new File(lock, "state")),
                          touch(new File(context.getNoBackupFilesDir(), "lock-state-copy"))};
    }

    private File wallpaper() throws IOException
    {
        return touch(new File(new File(new File(context.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS),
                                       KqPhotoFolder.MAIN), "0123456789abcdef0123456789abcdef.jpg"));
    }

    private File database() throws IOException
    {
        return touch(new File(context.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME));
    }

    private static final String SPACE = "0123456789abcdef0123456789abcdef";

    /** A second space as S2 keeps it: its database, Tox save and key.bin, a wallpaper photo, a cache, a copy. */
    private File[] secondSpace() throws IOException
    {
        final File dir = SpaceRoots.spaceDir(context.getFilesDir(), SPACE);
        return new File[]{touch(new File(SpaceRoots.dbsDir(dir), MainActivity.MAIN_DB_NAME)),
                          touch(new File(dir, "savedata.tox")), touch(SpaceRoots.keyFile(dir)),
                          touch(new File(SpaceRoots.photosDir(context.getNoBackupFilesDir(), SPACE), "photo.jpg")),
                          touch(new File(new File(context.getCacheDir(), Spaces.FOLDER), "cache")),
                          touch(new File(new File(context.getExternalFilesDir(null), Spaces.FOLDER), "copy")), dir};
    }

    @Test
    public void erasing_after_ten_is_a_setting_of_the_device_off_by_default() throws IOException
    {
        assertFalse(AppLockHelper.eraseAfterTen(context));
        prefs.edit().putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, true).commit();
        assertTrue(AppLockHelper.eraseAfterTen(context));
        final String helper = new String(Files.readAllBytes(Paths.get(JAVA + "AppLockHelper.java")),
                                         StandardCharsets.UTF_8);
        assertTrue("the lock reads it at every try",
                   helper.contains("LockStateStore.of(app, eraseAfterTen(app))"));
    }

    @Test
    public void the_erase_begins_with_the_settings_and_the_lock_at_once() throws IOException
    {
        prefs.edit().putBoolean(AppLockHelper.PREF_ENABLED, true).putString("DB_secrect_key_enc", "sealed")
             .putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, true).commit();
        final File[] lock = lockFiles();
        final File db = database();
        assertFalse(AppLockHelper.erasePending(context));

        assertTrue(AppLockHelper.beginErase(context));
        assertTrue(AppLockHelper.erasePending(context));
        assertFalse(prefs.contains(AppLockHelper.PREF_ENABLED));
        assertFalse("the key of the database goes at once", prefs.contains("DB_secrect_key_enc"));
        assertFalse(prefs.contains(AppLockHelper.PREF_ERASE_AFTER_TEN));
        for (final File file : lock)
        {
            assertFalse(file.getName(), file.exists());
        }
        assertTrue("the profile's files wait for the next start", db.exists());
    }

    @Test
    public void the_next_start_finishes_it_with_the_wallpapers_and_the_marker_last() throws IOException
    {
        assertTrue(AppLockHelper.beginErase(context));
        final File db = database();
        final File photo = wallpaper();
        final File save = touch(new File(context.getFilesDir(), "savedata.tox"));
        final File key = touch(new File(AppLockHelper.vaultFile(context).getParentFile(), "key.bin"));

        AppLockHelper.finishErase(context);
        assertFalse(db.exists());
        assertFalse(save.exists());
        assertFalse("the chat wallpaper photos go", photo.exists());
        assertFalse(new File(context.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS).exists());
        assertFalse(key.exists());
        assertFalse(AppLockHelper.erasePending(context));

        final String start = new String(Files.readAllBytes(Paths.get(JAVA + "StartMainActivityWrapper.java")),
                                        StandardCharsets.UTF_8);
        final int erase = start.indexOf("if (AppLockHelper.erasePending(this))");
        assertTrue(erase > 0);
        assertTrue("before the pending wipe, the rekey and the profile",
                   erase < start.indexOf("ProfileDetailsActivity.finishPendingWipe(this);"));
    }

    @Test
    public void deleting_the_profile_takes_the_lock_and_the_wallpapers() throws IOException
    {
        prefs.edit().putBoolean(AppLockHelper.PREF_ENABLED, true).putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, true)
             .commit();
        final File[] lock = lockFiles();
        final File photo = wallpaper();
        assertTrue(DbSecretKeyStorage.deviceCopiesForbidden(context));

        DbSecretKeyStorage.wipeUserProfile(context);
        for (final File file : lock)
        {
            assertFalse(file.getName(), file.exists());
        }
        assertFalse(photo.exists());
        assertFalse("no key.bin makes a new profile one at level 2", DbSecretKeyStorage.deviceCopiesForbidden(context));
        assertFalse(prefs.contains(AppLockHelper.PREF_ENABLED));
        assertFalse(prefs.contains(AppLockHelper.PREF_ERASE_AFTER_TEN));
    }

    @Test
    public void the_second_step_takes_the_folder_of_the_database_and_the_start_makes_it_again_empty()
            throws IOException
    {
        // The second step of Delete profile, and the one of Erase everything, which clears the settings after it.
        for (final Runnable second : new Runnable[]{() -> DbSecretKeyStorage.wipeUserProfile(context),
                                                    () -> AppLockHelper.finishErase(context)})
        {
            final File db = database();
            final File folder = db.getParentFile();
            assertEquals("app_dbs", folder.getName());
            touch(new File(folder, MainActivity.MAIN_DB_NAME + "-wal"));

            second.run();
            assertFalse("the folder goes with all it holds", folder.exists());

            // The same start then asks where to go (StartMainActivityWrapper): no profile, and Context.getDir makes the
            // folder again, as on a new install, with nothing of the profile in it.
            assertFalse(DbSecretKeyStorage.hasExistingUserDatabase(context));
            assertTrue(folder.isDirectory());
            assertArrayEquals(new String[0], folder.list());
        }
    }

    /** The process ends here, in the middle of the wipe: nothing after it runs, no catch of an exception either. */
    private static final class ProcessEnds extends Error
    {
    }

    @Test
    public void a_wipe_cut_short_is_finished_by_the_next_start() throws IOException
    {
        // Delete profile's first step is done (ProfileDetailsActivity.wipeProfile): its flag stands over a profile.
        final File db = database();
        final File store = touch(new File(context.getDir("vfs", Context.MODE_PRIVATE), "files.db"));
        final File save = touch(new File(context.getFilesDir(), "savedata.tox"));
        final File[] lock = lockFiles();
        prefs.edit().putBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, true)
             .putString("DB_secrect_key_enc", "sealed").commit();

        // The start that finishes it ends with its process at the file store, the database gone already.
        final DeleteGuard.Remover inside = DeleteGuard.remover;
        DeleteGuard.remover = entry -> {
            if (entry.getFileName().toString().equals("files.db"))
            {
                throw new ProcessEnds();
            }
            inside.remove(entry);
        };
        try
        {
            ProfileDetailsActivity.finishPendingWipe(context);
            fail("the process ends in the middle of the wipe");
        }
        catch (ProcessEnds ended)
        {
        }
        finally
        {
            DeleteGuard.remover = inside;
        }
        assertFalse(db.exists());
        assertTrue("the rest waits", store.exists() && save.exists() && prefs.contains("DB_secrect_key_enc"));
        assertTrue("and the flag with it", prefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, false));

        // The next start deletes the rest, the flag last.
        ProfileDetailsActivity.finishPendingWipe(context);
        assertFalse(store.exists());
        assertFalse(save.exists());
        for (final File file : lock)
        {
            assertFalse(file.getName(), file.exists());
        }
        assertFalse("the key of the database goes", prefs.contains("DB_secrect_key_enc"));
        assertFalse(prefs.contains(ProfileDetailsActivity.PREF__pending_profile_wipe));
        assertFalse(prefs.getBoolean("PW_SET_SCREEN_DONE", true));
    }

    @Test
    public void a_wipe_that_fails_with_an_exception_takes_its_flag_all_the_same() throws IOException
    {
        final File save = touch(new File(context.getFilesDir(), "savedata.tox"));
        prefs.edit().putBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, true).commit();
        final DeleteGuard.Remover inside = DeleteGuard.remover;
        DeleteGuard.remover = entry -> {
            if (entry.getFileName().toString().equals("savedata.tox"))
            {
                throw new IllegalStateException("this one fails");
            }
            inside.remove(entry);
        };
        try
        {
            // That start goes on to the first launch: no flag is left there to delete the profile made in it.
            ProfileDetailsActivity.finishPendingWipe(context);
        }
        finally
        {
            DeleteGuard.remover = inside;
        }
        assertTrue(save.exists());
        assertFalse(prefs.contains(ProfileDetailsActivity.PREF__pending_profile_wipe));
    }

    @Test
    public void the_second_space_goes_with_the_lock_on_both_ways() throws IOException
    {
        Spaces.spacesOn = true;
        try
        {
            for (final boolean everything : new boolean[]{false, true})
            {
                final File db = database();
                final File[] space = secondSpace();
                assertEquals(Collections.singletonList(SPACE), SpaceKeeper.ids(context.getFilesDir()));
                if (everything)
                {
                    assertTrue(AppLockHelper.beginErase(context));
                    AppLockHelper.finishErase(context);
                }
                else
                {
                    // Delete profile of the main space, and Forgot the password?, as the start finishes them.
                    prefs.edit().putBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, true).commit();
                    ProfileDetailsActivity.finishPendingWipe(context);
                }
                assertFalse(db.exists());
                for (final File file : space)
                {
                    assertFalse((everything ? "Erase everything: " : "Delete profile: ") + file.getName(),
                                file.exists());
                }
                assertEquals(Collections.emptyList(), SpaceKeeper.ids(context.getFilesDir()));
            }
        }
        finally
        {
            Spaces.spacesOn = Spaces.SPACES;
        }
    }

    /** Without the switch, as in every build, the wipe runs nothing of the second space, as the lock's own erase. */
    @Test
    public void without_the_switch_the_wipe_runs_nothing_of_the_second_space() throws IOException
    {
        assertFalse(Spaces.spacesOn);
        final File[] space = secondSpace();
        prefs.edit().putBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, true).commit();
        ProfileDetailsActivity.finishPendingWipe(context);
        assertFalse(prefs.contains(ProfileDetailsActivity.PREF__pending_profile_wipe));
        assertEquals(Collections.singletonList(SPACE), SpaceKeeper.ids(context.getFilesDir()));
        assertTrue(space[0].exists());
    }
}
