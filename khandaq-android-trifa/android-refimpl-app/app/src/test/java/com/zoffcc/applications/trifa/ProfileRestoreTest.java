package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md sections 6 and 10.1): a restore of Android's version 1 backup reads and
 * checks the whole file into staging before the profile here is touched, and puts the staged profile in place in one
 * swap at the next start, which puts this profile back on any failure, a start cut short included. On the "v1" vectors
 * of tools/profile-backup/profile_backup_vectors.json and on files of a profile made here.
 */
public class ProfileRestoreTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String VECTORS = "../../../tools/profile-backup/profile_backup_vectors.json";
    private static final String OLD_KEY = "the-key-of-the-profile-here";
    private static final byte[] OLD_DB = "the database of the profile here".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OLD_STORE = "the media store of the profile here".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OLD_SAVE = save("the identity of the profile here");
    private static final byte[] OLD_LOCK_KEY = "key.bin of the profile here".getBytes(StandardCharsets.UTF_8);
    /** What the end of a restore of version 1 says when its media store did not come (W27), and that alone. */
    private static final String FILES_DAMAGED = "{\"notesOnly\":true,\"notes\":{\"filesDamaged\":true}}";
    /** IOCipher's pages (DbRekeyHelper.IOCIPHER_PAGE_SIZE). */
    private static final int PAGE = 8192;

    private File root;
    private ProfileRestore.Places places;
    private final FakeSeal seal = new FakeSeal();
    private final FakeProbe probe = new FakeProbe();
    private final FakeDevice device = new FakeDevice();
    private JsonObject v1;
    private byte[] v1File;
    private String v1Key;

    @Before
    public void setUp() throws IOException
    {
        root = own.newFolder("restore");
        final File dbs = new File(root, "app_dbs");
        final File vfs = new File(root, "app_vfs");
        final File files = new File(root, "files");
        final File lock = new File(root, "no_backup");
        for (final File dir : new File[]{dbs, vfs, files, lock})
        {
            assertTrue(dir.mkdirs());
        }
        places = new ProfileRestore.Places(new File(dbs, "main.db"), new File(vfs, "files.db"),
                                           new File(files, "savedata.tox"), new File(lock, "key.bin"),
                                           new File(root, "app_restore"));
        write(places.database, OLD_DB);
        write(places.store, OLD_STORE);
        write(places.save, OLD_SAVE);
        probe.opens(OLD_DB, OLD_KEY);
        probe.opens(OLD_STORE, OLD_KEY);
        device.held = OLD_KEY;

        v1 = vectors().getAsJsonObject("v1");
        v1File = hex(v1.get("file").getAsString());
        v1Key = v1.getAsJsonObject("manifest").get("dbKey").getAsString();
        probe.opensDigest(v1.get("dbSha256").getAsString(), v1Key);
        probe.opensDigest(v1.get("vfsSha256").getAsString(), v1Key);
    }

    @After
    public void tearDown()
    {
        delete(root);
    }

    // ---- the vectors' version 1 file ----

    @Test
    public void the_v1_vector_is_staged_then_swapped_in_whole() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        // Staged: the profile here is as it was, and nothing of the backup is in the clear on disk.
        assertProfileHereUntouched();
        assertTrue(ProfileRestore.pending(places));
        final byte[] identity = identityOfVector();
        for (final File f : everyFile(root))
        {
            assertFalse(f.getPath(), contains(Files.readAllBytes(f.toPath()), identity));
        }

        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.RESTORED, result.outcome);
        assertEquals(v1.get("dbSha256").getAsString(), sha256(Files.readAllBytes(places.database.toPath())));
        assertEquals(v1.get("vfsSha256").getAsString(), sha256(Files.readAllBytes(places.store.toPath())));
        assertEquals(v1.getAsJsonObject("manifest").get("toxSha256").getAsString(),
                     sha256(Files.readAllBytes(places.save.toPath())));
        assertEquals("the backup's key is the key of the profile now", v1Key, device.installed);
        // A foreign identity: the next load re-anchors to it (REANCHOR), the password here goes with the old key.
        assertEquals(1, device.replaced.size());
        assertEquals("sameKey=false levelOne=false", device.replaced.get(0));
        assertNothingLeft();
    }

    @Test
    public void every_android_case_of_the_v1_vectors_comes_as_it_says() throws IOException
    {
        int cases = 0;
        for (final JsonElement element : v1.getAsJsonArray("cases"))
        {
            final JsonObject c = element.getAsJsonObject();
            if (!"android".equals(c.get("client").getAsString()))
            {
                continue;
            }
            final String name = c.get("case").getAsString();
            final String file = c.get("file").getAsString();
            final byte[] bytes = "the file".equals(file) ? v1File : hex(file);
            final String code = c.get("code").isJsonNull() ? null : c.get("code").getAsString();
            try
            {
                stage(bytes, c.get("password").getAsString(), c.get("runningVersionCode").getAsInt());
                assertNull(name, code);
                // Since 26.12.2026 (docs/PROFILE-BACKUP.md 2.6): what comes of its media store, and the note of the
                // end of the restore when none does.
                final boolean kept = "kept".equals(c.get("store").getAsString());
                assertEquals(name, kept, ProfileRestore.staged(places.store).isFile());
                assertEquals(name, !kept, new File(places.folder, ProfileRestore.AFTER).isFile());
                ProfileRestore.discard(places);
            }
            catch (IOException e)
            {
                assertEquals(name + ": " + e.getMessage(), code, ProfileRestore.codeOf(e));
                assertFalse(name, ProfileRestore.pending(places));
                assertNothingStaged();
            }
            assertProfileHereUntouched();
            cases++;
        }
        assertEquals(7, cases);
    }

    @Test
    public void a_file_cut_before_its_media_store_is_refused_and_stages_nothing() throws IOException
    {
        final int media = mediaStart(v1File, password("Android restores it"));
        for (final int cut : new int[]{8, 60, media / 2, media - 1})
        {
            final byte[] part = java.util.Arrays.copyOf(v1File, cut);
            try
            {
                stage(part, password("Android restores it"), 109000);
                fail("a file cut at " + cut + " was staged");
            }
            catch (IOException expected)
            {
                assertFalse(ProfileRestore.pending(places));
                assertNothingStaged();
                assertProfileHereUntouched();
            }
            assertEquals(ProfileRestore.Outcome.NONE, finish().outcome);
            assertProfileHereUntouched();
        }
    }

    @Test
    public void a_file_cut_in_its_media_store_comes_without_its_files() throws IOException
    {
        // Since 26.12.2026 (docs/PROFILE-BACKUP.md 2.6): the manifest opened and the database matched.
        final int media = mediaStart(v1File, password("Android restores it"));
        for (final int cut : new int[]{media, media + 4, media + 8, v1File.length - 1})
        {
            try
            {
                stage(java.util.Arrays.copyOf(v1File, cut), password("Android restores it"), 109000);
            }
            catch (IOException e)
            {
                fail("a file cut at " + cut + " in its media store was not staged: " + e.getMessage());
            }
            assertTrue(ProfileRestore.pending(places));
            assertFalse("no store staged at " + cut, ProfileRestore.staged(places.store).exists());
            assertProfileHereUntouched();
            if (cut < v1File.length - 1)
            {
                ProfileRestore.discard(places);
                assertNothingStaged();
            }
        }
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertEquals(v1.get("dbSha256").getAsString(), sha256(Files.readAllBytes(places.database.toPath())));
        assertFalse("the first start makes a new store", places.store.exists());
        assertEquals(FILES_DAMAGED, device.after);
        assertNothingLeft();
    }

    @Test
    public void a_database_its_key_does_not_open_is_refused_before_anything_is_swapped() throws IOException
    {
        probe.digests.remove(v1.get("dbSha256").getAsString());
        try
        {
            stage(v1File, password("Android restores it"), 109000);
            fail("staged a database that does not open");
        }
        catch (IOException e)
        {
            assertEquals("damaged", ProfileRestore.codeOf(e));
            assertEquals("damaged: database", e.getMessage());
        }
        assertNothingStaged();
        assertProfileHereUntouched();
    }

    @Test
    public void a_media_store_its_key_does_not_open_comes_as_none_and_the_end_says_so() throws IOException
    {
        // Since 26.12.2026: the identity and the database are whole, and a refusal of all of it helps nobody.
        probe.digests.remove(v1.get("vfsSha256").getAsString());
        try
        {
            stage(v1File, password("Android restores it"), 109000);
        }
        catch (IOException e)
        {
            fail("not staged: " + e.getMessage());
        }
        assertFalse(ProfileRestore.staged(places.store).exists());
        assertProfileHereUntouched();
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertFalse(places.store.exists());
        assertEquals(v1Key, device.installed);
        assertEquals(FILES_DAMAGED, device.after);
        assertNothingLeft();
    }

    @Test
    public void a_manifest_of_another_version_is_newer_as_the_contract_says() throws IOException
    {
        // docs/PROFILE-BACKUP.md 2.6 and the vector of the contract: Android said "damaged" of it before 26.12.2026.
        final JsonObject c = v1Case("a manifest of another version");
        final byte[] file = hex(c.get("file").getAsString());
        final String pass = c.get("password").getAsString();
        try
        {
            stage(file, pass, 109000);
            fail("staged a manifest of another version");
        }
        catch (IOException e)
        {
            assertEquals(e.getMessage(), "newer", ProfileRestore.codeOf(e));
        }
        assertNothingStaged();
        assertProfileHereUntouched();
        // The sheet of the password reads the header alone and takes its code the same way (askRestorePassword).
        try
        {
            BackupHelper.readHeader(new ByteArrayInputStream(file), pass.toCharArray());
            fail("read a manifest of another version");
        }
        catch (IOException e)
        {
            assertEquals(e.getMessage(), "newer", ProfileRestore.codeOf(e));
        }
    }

    // ---- a version 1 file whose media store changed between the writer's hash and its copy (26.12.2026) ----

    @Test
    public void a_media_store_that_changed_after_its_digest_comes_as_none_and_the_end_says_so() throws IOException
    {
        final Race race = race();
        probe.opens(race.db, race.key);
        try
        {
            stage(race.file, race.password, 109000);
        }
        catch (IOException e)
        {
            fail("not staged: " + e.getMessage());
        }
        assertTrue(ProfileRestore.pending(places));
        assertFalse("no store staged", ProfileRestore.staged(places.store).exists());
        assertProfileHereUntouched();

        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertArrayEquals(race.db, Files.readAllBytes(places.database.toPath()));
        assertArrayEquals(save("the identity of the backup"), Files.readAllBytes(places.save.toPath()));
        assertFalse("the first start makes a new store", places.store.exists());
        assertEquals(race.key, device.installed);
        assertEquals(FILES_DAMAGED, device.after);
        assertNothingLeft();
    }

    @Test
    public void a_media_store_that_changed_comes_as_copied_when_it_opens_and_checks_whole() throws IOException
    {
        final Race race = race();
        probe.opens(race.db, race.key);
        probe.opensWhole(race.copied, race.key);
        try
        {
            stage(race.file, race.password, 109000);
        }
        catch (IOException e)
        {
            fail("not staged: " + e.getMessage());
        }
        // Exactly its length as copied: the page the store grew by after its length was taken is never read.
        assertArrayEquals(race.copied, Files.readAllBytes(ProfileRestore.staged(places.store).toPath()));
        assertFalse(new File(places.folder, ProfileRestore.AFTER).exists());

        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertArrayEquals(race.copied, Files.readAllBytes(places.store.toPath()));
        assertNull("nothing to say", device.after);
        assertNothingLeft();
    }

    @Test
    public void a_media_store_that_changed_is_never_kept_for_opening_alone() throws IOException
    {
        // IOCipher opens it with the key, its integrity check does not pass: a torn store comes as none.
        final Race race = race();
        probe.opens(race.db, race.key);
        probe.opens(race.copied, race.key);
        try
        {
            stage(race.file, race.password, 109000);
        }
        catch (IOException e)
        {
            fail("not staged: " + e.getMessage());
        }
        assertFalse(ProfileRestore.staged(places.store).exists());
        assertTrue(new File(places.folder, ProfileRestore.AFTER).isFile());
        assertProfileHereUntouched();
    }

    @Test
    public void a_staged_identity_that_is_no_tox_save_is_never_swapped_in() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        Files.write(new File(places.folder, ProfileRestore.SAVE).toPath(),
                    seal.seal("not a save at all".getBytes(StandardCharsets.UTF_8)));
        ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("staging unreadable", result.step);
        assertProfileHereUntouched();
        assertNothingLeft();

        stage(v1File, password("Android restores it"), 109000);
        Files.write(new File(places.folder, ProfileRestore.SAVE).toPath(), new byte[]{1, 2, 3});
        result = finish();
        assertEquals("staging unreadable", result.step);
        assertProfileHereUntouched();
        assertNothingLeft();
    }

    // ---- the swap at the next start ----

    @Test
    public void a_failure_in_the_swap_puts_the_profile_here_back() throws IOException
    {
        // The check after the renames fails: the database moved in does not open.
        stage(v1File, password("Android restores it"), 109000);
        probe.failAfterMoveIn = true;
        write(new File(places.database.getPath() + "-journal"), "a hot journal".getBytes(StandardCharsets.UTF_8));
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("check", result.step);
        assertProfileHereUntouched();
        assertArrayEquals("the journal went back with its database", "a hot journal".getBytes(StandardCharsets.UTF_8),
                          Files.readAllBytes(new File(places.database.getPath() + "-journal").toPath()));
        assertNull("no key installed", device.installed);
        assertTrue("never said replaced", device.replaced.isEmpty());
        assertNothingLeft();
    }

    @Test
    public void a_key_the_device_does_not_keep_puts_the_profile_here_back() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        device.installWorks = false;
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("key", result.step);
        assertProfileHereUntouched();
        assertTrue(device.replaced.isEmpty());
        assertNothingLeft();
    }

    @Test
    public void staging_this_device_no_longer_opens_is_dropped_and_the_profile_here_stays() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        seal.lost = true;
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("staging unreadable", result.step);
        assertProfileHereUntouched();
        assertNothingLeft();
    }

    @Test
    public void the_old_journal_never_reaches_the_restored_database() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        write(new File(places.database.getPath() + "-journal"), "a hot journal".getBytes(StandardCharsets.UTF_8));
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertFalse(new File(places.database.getPath() + "-journal").exists());
        assertNothingLeft();
    }

    @Test
    public void a_start_cut_short_before_the_key_puts_the_profile_here_back() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        device.dieOnInstall = true;
        try
        {
            finish();
            fail("the start was meant to end in the swap");
        }
        catch (Death expected)
        {
            // the process ended here: files moved, key not kept
        }
        assertFalse(java.util.Arrays.equals(OLD_DB, Files.readAllBytes(places.database.toPath())));
        device.dieOnInstall = false;
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("cut short", result.step);
        assertProfileHereUntouched();
        assertNothingLeft();
    }

    @Test
    public void a_start_cut_short_after_the_key_finishes_the_restore() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        device.dieAfterInstall = true;
        try
        {
            finish();
            fail("the start was meant to end in the swap");
        }
        catch (Death expected)
        {
            // the process ended here: every file moved, the key kept
        }
        device.dieAfterInstall = false;
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.RESTORED, result.outcome);
        assertEquals(v1.get("dbSha256").getAsString(), sha256(Files.readAllBytes(places.database.toPath())));
        assertEquals(1, device.replaced.size());
        assertNothingLeft();
    }

    @Test
    public void a_start_cut_short_after_the_point_of_no_return_finishes_it() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        device.dieOnReplaced = true;
        try
        {
            finish();
            fail("the start was meant to end after the swap");
        }
        catch (Death expected)
        {
            // the files and the key are in place; the marks are not
        }
        device.dieOnReplaced = false;
        assertTrue(ProfileRestore.pending(places));
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertEquals(v1.getAsJsonObject("manifest").get("toxSha256").getAsString(),
                     sha256(Files.readAllBytes(places.save.toPath())));
        assertNothingLeft();
    }

    @Test
    public void a_last_step_that_fails_leaves_the_restore_waiting_for_the_next_start() throws IOException
    {
        // The start says W29's second line then (StartMainActivityWrapper, 26.12.2026): the restore still waits and
        // the next start finishes it. Every other failure leaves nothing waiting (assertNothingLeft): the first line.
        stage(v1File, password("Android restores it"), 109000);
        device.replacedWorks = false;
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("finishing", result.step);
        assertTrue(ProfileRestore.pending(places));
        assertEquals(v1.get("dbSha256").getAsString(), sha256(Files.readAllBytes(places.database.toPath())));
        assertEquals(v1Key, device.installed);
        device.replacedWorks = true;
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertEquals(1, device.replaced.size());
        assertNothingLeft();
    }

    @Test
    public void a_restore_being_finished_is_said_as_no_fault_of_the_file() throws Exception
    {
        // A staging over a restore that a start is finishing is refused (26.12.2026: in the words of the device's
        // failure, PasswordBackupHelper.stagingWords, not as a damaged file).
        stage(v1File, password("Android restores it"), 109000);
        Files.write(new File(places.folder, ProfileRestore.STATE).toPath(),
                    ProfileRestore.SWAPPING_STATE.getBytes(StandardCharsets.US_ASCII));
        try
        {
            stage(v1File, password("Android restores it"), 109000);
            fail("staged over a restore being finished");
        }
        catch (IOException e)
        {
            assertEquals(R.string.settings_import_tox_profile_failed, BackupRestoreWiringTest.words(e));
        }
        assertTrue(ProfileRestore.pending(places));
    }

    @Test
    public void a_same_key_restore_cut_short_half_way_never_counts_as_done() throws IOException
    {
        // A backup of this very profile: the device holds its key before the swap, so the key alone cannot tell how
        // far the swap got. The state a start cut short leaves after the database came in and the store went aside:
        probe.opens(OLD_DB, v1Key);
        device.held = v1Key;
        stage(v1File, password("Android restores it"), 109000);
        Files.write(new File(places.folder, ProfileRestore.STATE).toPath(),
                    ProfileRestore.SWAPPING_STATE.getBytes(StandardCharsets.US_ASCII));
        assertTrue(places.database.renameTo(ProfileRestore.old(places.database)));
        assertTrue(places.store.renameTo(ProfileRestore.old(places.store)));
        assertTrue(places.save.renameTo(ProfileRestore.old(places.save)));
        assertTrue(ProfileRestore.staged(places.database).renameTo(places.database));
        write(places.save, identityOfVector());
        // The store did not come in: the profile here goes back whole, though the identity and the key would fit.
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("cut short", result.step);
        assertProfileHereUntouched();
        assertTrue(device.replaced.isEmpty());
        assertNothingLeft();
    }

    @Test
    public void a_same_key_restore_cut_short_after_its_renames_goes_on() throws IOException
    {
        // A backup of this very profile: the device holds its key before the swap, and the old database opens with it.
        probe.opens(OLD_DB, v1Key);
        device.held = v1Key;
        stage(v1File, password("Android restores it"), 109000);
        probe.dieOnCheck = true;
        try
        {
            finish();
            fail("the start was meant to end in the swap");
        }
        catch (Death expected)
        {
            // ended after the renames, before the check and the key
        }
        probe.dieOnCheck = false;
        // Every file is in its place and the key is held: the swap had done its renames, so it goes on.
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertEquals("sameKey=true levelOne=false", device.replaced.get(0));
        assertNothingLeft();
    }

    @Test
    public void staging_is_refused_while_a_restore_is_being_finished() throws IOException
    {
        stage(v1File, password("Android restores it"), 109000);
        device.dieOnInstall = true;
        try
        {
            finish();
        }
        catch (Death expected)
        {
            // a swap cut short
        }
        try
        {
            stage(v1File, password("Android restores it"), 109000);
            fail("a second restore threw away the state of the first");
        }
        catch (IOException expected)
        {
            assertTrue(ProfileRestore.pending(places));
        }
        device.dieOnInstall = false;
        finish();
        assertProfileHereUntouched();
    }

    @Test
    public void a_state_is_written_over_the_one_before_and_never_over_a_folder() throws Exception
    {
        // KHANDAQ (PRF-02, 26.12.2026): writeState puts state.new over state, which is there from the first state on.
        // File.renameTo does that on Android (rename(2)) and fails on Windows, where the JVM tests run, so no test
        // reached the end of a swap there. ProfileRestore.moveOver replaces it on both.
        final java.lang.reflect.Method moveOver = ProfileRestore.class.getDeclaredMethod("moveOver", File.class,
                                                                                         File.class);
        moveOver.setAccessible(true);
        final File state = new File(root, "state");
        final File next = new File(root, "state.new");
        write(state, "staged".getBytes(StandardCharsets.US_ASCII));
        write(next, "swapping".getBytes(StandardCharsets.US_ASCII));
        assertEquals(true, moveOver.invoke(null, next, state));
        assertArrayEquals("swapping".getBytes(StandardCharsets.US_ASCII), Files.readAllBytes(state.toPath()));
        assertFalse(next.exists());
        // As File.renameTo: false and nothing moved, never an exception.
        final File elsewhere = new File(root, "elsewhere");
        assertEquals(false, moveOver.invoke(null, new File(root, "missing"), elsewhere));
        assertFalse(elsewhere.exists());
        final File folder = new File(root, "a folder");
        assertTrue(folder.mkdirs());
        write(new File(folder, "inside"), "kept".getBytes(StandardCharsets.US_ASCII));
        write(next, "committed".getBytes(StandardCharsets.US_ASCII));
        assertEquals(false, moveOver.invoke(null, next, folder));
        assertTrue(next.isFile());
        assertArrayEquals("kept".getBytes(StandardCharsets.US_ASCII),
                          Files.readAllBytes(new File(folder, "inside").toPath()));
    }

    // ---- the lock, the password, the parked identities ----

    @Test
    public void the_lock_at_level_2_goes_to_level_1_with_the_profile_whose_key_it_holds() throws IOException
    {
        write(places.lockKey, OLD_LOCK_KEY);
        stage(v1File, password("Android restores it"), 109000);
        final ProfileRestore.Result result = finish();
        assertEquals(ProfileRestore.Outcome.RESTORED_LEVEL_ONE, result.outcome);
        assertFalse(places.lockKey.exists());
        assertEquals("sameKey=false levelOne=true", device.replaced.get(0));
        assertNothingLeft();
    }

    @Test
    public void the_lock_s_key_comes_back_with_the_profile_when_the_swap_fails() throws IOException
    {
        write(places.lockKey, OLD_LOCK_KEY);
        stage(v1File, password("Android restores it"), 109000);
        device.installWorks = false;
        assertEquals(ProfileRestore.Outcome.FAILED, finish().outcome);
        assertArrayEquals(OLD_LOCK_KEY, Files.readAllBytes(places.lockKey.toPath()));
        assertProfileHereUntouched();
    }

    @Test
    public void a_backup_of_this_very_profile_keeps_its_password_and_its_lock() throws IOException
    {
        probe.opens(OLD_DB, v1Key);
        device.held = v1Key;
        write(places.lockKey, OLD_LOCK_KEY);
        stage(v1File, password("Android restores it"), 109000);
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertEquals("sameKey=true levelOne=false", device.replaced.get(0));
        assertArrayEquals(OLD_LOCK_KEY, Files.readAllBytes(places.lockKey.toPath()));
    }

    @Test
    public void the_parked_copies_of_the_old_identity_go_only_when_the_restore_finished() throws IOException
    {
        final File parked = new File(places.save.getParentFile(), "savedata.tox.broken");
        final File parkedLater = new File(places.save.getParentFile(), "savedata.tox.broken.1765500000000");
        write(parked, OLD_SAVE);
        write(parkedLater, OLD_SAVE);
        stage(v1File, password("Android restores it"), 109000);
        device.installWorks = false;
        finish();
        assertTrue(parked.exists() && parkedLater.exists());
        device.installWorks = true;
        stage(v1File, password("Android restores it"), 109000);
        assertEquals(ProfileRestore.Outcome.RESTORED, finish().outcome);
        assertFalse(parked.exists());
        assertFalse(parkedLater.exists());
    }

    @Test
    public void nothing_waits_when_nothing_was_staged() throws IOException
    {
        assertFalse(ProfileRestore.pending(places));
        assertEquals(ProfileRestore.Outcome.NONE, finish().outcome);
        assertProfileHereUntouched();
        // A staging cut short before its state leaves files a start removes and never takes.
        assertTrue(places.folder.mkdirs());
        write(ProfileRestore.staged(places.database), "half a database".getBytes(StandardCharsets.UTF_8));
        write(new File(places.folder, ProfileRestore.KEY), seal.seal(v1Key.getBytes(StandardCharsets.UTF_8)));
        assertEquals(ProfileRestore.Outcome.NONE, finish().outcome);
        assertNothingStaged();
        assertProfileHereUntouched();
    }

    // ---- version 2: read and checked whole, built at the start, then the same swap ----

    @Test
    public void a_version_2_backup_is_staged_built_at_the_start_and_swapped_in() throws IOException
    {
        final JsonObject backup = backupVector("the identity alone");
        final byte[] file = hex(backup.get("file").getAsString());
        ProfileRestore.stageV2(new ByteArrayInputStream(file), new LockVaultTestPrimitives(),
                               backup.get("password").getAsString(), places, seal, null);
        assertProfileHereUntouched();
        assertTrue(ProfileRestore.pending(places));
        // The file is kept as it came (sealed by its password), the key of its chunks sealed for this device.
        assertArrayEquals(file, Files.readAllBytes(new File(places.folder, ProfileRestore.BACKUP).toPath()));
        final FakeBuilder builder = new FakeBuilder();
        final ProfileRestore.Result result = ProfileRestore.finish(places, seal, probe, device, builder,
                                                                   new LockVaultTestPrimitives());
        assertEquals(ProfileRestore.Outcome.RESTORED, result.outcome);
        assertEquals(backup.getAsJsonObject("reads").get("identitySha256").getAsString(),
                     sha256(Files.readAllBytes(places.save.toPath())));
        assertArrayEquals(builder.DB, Files.readAllBytes(places.database.toPath()));
        assertEquals(FakeBuilder.KEY, device.installed);
        assertEquals("what the build left reaches the end of the swap", "pins", device.after);
        assertNothingLeft();
    }

    @Test
    public void a_version_2_refusal_stages_nothing() throws IOException
    {
        final String[][] cases = {{"the wrong password", "wrong_password"},
                                  {"a byte of the sealed text changed", "damaged"},
                                  {"meta whose counts are not those of the content", "damaged"}};
        for (final String[] c : cases)
        {
            final JsonObject refusal = refusalVector(c[0]);
            try
            {
                ProfileRestore.stageV2(new ByteArrayInputStream(hex(refusal.get("file").getAsString())),
                                       new LockVaultTestPrimitives(), refusal.get("password").getAsString(), places,
                                       seal, null);
                fail(c[0]);
            }
            catch (BackupV2.Refused e)
            {
                assertEquals(c[0], c[1], e.code);
            }
            assertFalse(ProfileRestore.pending(places));
            assertNothingStaged();
            assertProfileHereUntouched();
        }
    }

    @Test
    public void a_build_that_fails_leaves_the_profile_here() throws IOException
    {
        final JsonObject backup = backupVector("the identity alone");
        ProfileRestore.stageV2(new ByteArrayInputStream(hex(backup.get("file").getAsString())),
                               new LockVaultTestPrimitives(), backup.get("password").getAsString(), places, seal, null);
        final FakeBuilder builder = new FakeBuilder();
        builder.fail = true;
        final ProfileRestore.Result result = ProfileRestore.finish(places, seal, probe, device, builder,
                                                                   new LockVaultTestPrimitives());
        assertEquals(ProfileRestore.Outcome.FAILED, result.outcome);
        assertEquals("build", result.step);
        assertProfileHereUntouched();
        assertNothingLeft();
    }

    /** The build of Android at the start (AndroidBackupImport): reads the content to its end, writes two files. */
    private final class FakeBuilder implements ProfileRestore.Builder
    {
        static final String KEY = "the-key-of-the-built-profile";
        final byte[] DB = "the built database".getBytes(StandardCharsets.UTF_8);
        boolean fail = false;

        @Override
        public ProfileRestore.Built build(final java.io.InputStream content, final File database, final File store)
                throws IOException
        {
            final byte[][] save = new byte[1][];
            BackupContent.read(content, new BackupContent.Sink()
            {
                public void meta(final Map<String, Object> meta)
                {
                }

                public void identity(final byte[] identity)
                {
                    save[0] = identity.clone();
                }

                public void profile(final java.util.List<String> blocked)
                {
                }

                public void avatar(final byte[] picture, final String kind)
                {
                }

                public void appearance(final KqExchange.Read read, final byte[] bytes)
                {
                }

                public void chatLooks(final Map<String, Object> entries)
                {
                }

                public void chatPicture(final String key, final byte[] jpeg)
                {
                }

                public void chat(final Map<String, Object> header)
                {
                }

                public void message(final Map<String, Object> message)
                {
                }

                public void chatEnd(final int skipped)
                {
                }

                public java.io.OutputStream file(final String sha256)
                {
                    return null;
                }

                public void fileEnd(final String sha256, final long size)
                {
                }
            });
            if (fail)
            {
                write(database, "half a database".getBytes(StandardCharsets.UTF_8));
                throw new IOException("a build that failed");
            }
            write(database, DB);
            write(store, "the built store".getBytes(StandardCharsets.UTF_8));
            probe.opens(DB, KEY);
            probe.opens("the built store".getBytes(StandardCharsets.UTF_8), KEY);
            return new ProfileRestore.Built(KEY, save[0], "pins".getBytes(StandardCharsets.UTF_8));
        }
    }

    private JsonObject backupVector(final String name) throws IOException
    {
        for (final JsonElement e : vectors().getAsJsonArray("backups"))
        {
            if (name.equals(e.getAsJsonObject().get("case").getAsString()))
            {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError(name);
    }

    private JsonObject refusalVector(final String name) throws IOException
    {
        for (final JsonElement e : vectors().getAsJsonArray("refusals"))
        {
            if (name.equals(e.getAsJsonObject().get("case").getAsString()))
            {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError(name);
    }

    // ---- helpers ----

    private void stage(final byte[] file, final String pass, final int running) throws IOException
    {
        ProfileRestore.stageV1(new ByteArrayInputStream(file), pass.toCharArray(), running, places, seal, probe, null);
    }

    private ProfileRestore.Result finish()
    {
        return ProfileRestore.finish(places, seal, probe, device);
    }

    private String password(final String caseName)
    {
        return v1Case(caseName).get("password").getAsString();
    }

    private JsonObject v1Case(final String caseName)
    {
        for (final JsonElement element : v1.getAsJsonArray("cases"))
        {
            final JsonObject c = element.getAsJsonObject();
            if (caseName.equals(c.get("case").getAsString()))
            {
                return c;
            }
        }
        throw new AssertionError(caseName);
    }

    /** Where the length of the media store of a version 1 file begins: after its header and its database. */
    private static int mediaStart(final byte[] file, final String pass) throws IOException
    {
        final ByteArrayInputStream in = new ByteArrayInputStream(file);
        final BackupHelper.Manifest m = BackupHelper.readHeader(in, pass.toCharArray());
        return (int) (file.length - in.available() + m.dbLen);
    }

    /** A version 1 file the writer made while its media store changed and grew between its hash and its copy. */
    private static final class Race
    {
        final String key = "the-key-of-the-backup";
        final String password = "the password of the backup";
        byte[] db;
        /** The first bytes of the store as it was copied, as many as its length written before it. */
        byte[] copied;
        byte[] file;
    }

    /**
     * BackupHelper.writeBackup of 0.2.108 and before (unchanged since) on a store that a checkpoint rewrites and
     * grows by a page while the database is copied: after the store was hashed and its length taken, before its
     * copy, which goes to its end.
     */
    private Race race() throws IOException
    {
        final File folder = new File(root, "writer");
        assertTrue(folder.mkdirs());
        final File db = new File(folder, "main.db");
        final File store = new File(folder, "files.db");
        final Race race = new Race();
        race.db = filled("the database of the backup ", 3 * PAGE + 100);
        final byte[] before = filled("the media store of the backup ", 4 * PAGE);
        write(db, race.db);
        write(store, before);
        final boolean[] changed = {false};
        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        BackupHelper.writeBackup(out, race.password.toCharArray(), 1_765_000_000_000L, 108000, race.key,
                                 save("the identity of the backup"), db, store, (done, total) ->
                {
                    if (!changed[0])
                    {
                        changed[0] = true;
                        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(store, "rw"))
                        {
                            f.seek(100);
                            f.write('#');
                            f.seek(f.length());
                            f.write(filled("a page the checkpoint added ", PAGE));
                        }
                        catch (IOException e)
                        {
                            throw new AssertionError(e);
                        }
                    }
                    return true;
                });
        assertTrue(changed[0]);
        race.file = out.toByteArray();
        final byte[] after = Files.readAllBytes(store.toPath());
        race.copied = java.util.Arrays.copyOf(after, before.length);
        // What lies in the file: the store copied to its end, a page longer than the length written before it.
        assertArrayEquals(after, java.util.Arrays.copyOfRange(race.file, race.file.length - after.length,
                                                              race.file.length));
        assertEquals(before.length, java.nio.ByteBuffer.wrap(race.file, race.file.length - after.length - 8, 8)
                                                       .getLong());
        assertFalse(java.util.Arrays.equals(before, race.copied));
        return race;
    }

    private static byte[] filled(final String text, final int size)
    {
        final byte[] unit = text.getBytes(StandardCharsets.UTF_8);
        final byte[] out = new byte[size];
        for (int i = 0; i < size; i++)
        {
            out[i] = unit[i % unit.length];
        }
        return out;
    }

    private byte[] identityOfVector() throws IOException
    {
        // The manifest's save, read back with the vector's own password through Android's reader.
        final BackupHelper.Manifest m = BackupHelper.readHeader(new ByteArrayInputStream(v1File),
                                                                password("Android restores it").toCharArray());
        assertEquals(v1.getAsJsonObject("manifest").get("toxSha256").getAsString(), sha256(m.toxSavedata));
        return m.toxSavedata;
    }

    private void assertProfileHereUntouched() throws IOException
    {
        assertArrayEquals(OLD_DB, Files.readAllBytes(places.database.toPath()));
        assertArrayEquals(OLD_STORE, Files.readAllBytes(places.store.toPath()));
        assertArrayEquals(OLD_SAVE, Files.readAllBytes(places.save.toPath()));
        assertFalse(ProfileRestore.old(places.database).exists());
        assertFalse(ProfileRestore.old(places.store).exists());
        assertFalse(ProfileRestore.old(places.save).exists());
    }

    private void assertNothingStaged()
    {
        assertFalse(ProfileRestore.staged(places.database).exists());
        assertFalse(ProfileRestore.staged(places.store).exists());
        final String[] left = places.folder.list();
        assertTrue(left == null || left.length == 0);
    }

    private void assertNothingLeft()
    {
        assertNothingStaged();
        assertFalse(ProfileRestore.pending(places));
        for (final File f : everyFile(root))
        {
            assertFalse(f.getPath(), f.getName().endsWith(ProfileRestore.OLD) || f.getName().endsWith(".new"));
        }
    }

    private static List<File> everyFile(final File dir)
    {
        final List<File> all = new ArrayList<>();
        final File[] inside = dir.listFiles();
        if (inside != null)
        {
            for (final File f : inside)
            {
                if (f.isDirectory())
                {
                    all.addAll(everyFile(f));
                }
                else
                {
                    all.add(f);
                }
            }
        }
        return all;
    }

    private static boolean contains(final byte[] haystack, final byte[] needle)
    {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++)
        {
            for (int j = 0; j < needle.length; j++)
            {
                if (haystack[i + j] != needle[j])
                {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static byte[] save(final String rest)
    {
        final byte[] tail = rest.getBytes(StandardCharsets.UTF_8);
        final byte[] out = new byte[ProfileRestore.TOX_SAVE_MAGIC.length + tail.length];
        System.arraycopy(ProfileRestore.TOX_SAVE_MAGIC, 0, out, 0, ProfileRestore.TOX_SAVE_MAGIC.length);
        System.arraycopy(tail, 0, out, ProfileRestore.TOX_SAVE_MAGIC.length, tail.length);
        return out;
    }

    private static void write(final File file, final byte[] bytes) throws IOException
    {
        Files.write(file.toPath(), bytes);
    }

    private static void delete(final File f)
    {
        final File[] inside = f.listFiles();
        if (inside != null)
        {
            for (final File each : inside)
            {
                delete(each);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static String sha256(final byte[] bytes)
    {
        try
        {
            final StringBuilder out = new StringBuilder();
            for (final byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
            {
                out.append(String.format("%02x", b & 0xff));
            }
            return out.toString();
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    static byte[] hex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    static JsonObject vectors() throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    /** The end of the process in the middle of a step: an Error, which no catch of the swap takes. */
    static final class Death extends Error
    {
    }

    /** The Keystore of a device: XOR with a fixed pad; lost when the device no longer has the key. */
    static final class FakeSeal implements ProfileRestore.Seal
    {
        boolean lost = false;

        @Override
        public byte[] seal(final byte[] plain)
        {
            final byte[] out = new byte[plain.length + 1];
            out[0] = 0x5a;
            for (int i = 0; i < plain.length; i++)
            {
                out[i + 1] = (byte) (plain[i] ^ 0xa5 ^ i);
            }
            return out;
        }

        @Override
        public byte[] open(final byte[] sealed) throws IOException
        {
            if (lost || sealed.length == 0 || sealed[0] != 0x5a)
            {
                throw new IOException("the key is gone");
            }
            final byte[] out = new byte[sealed.length - 1];
            for (int i = 0; i < out.length; i++)
            {
                out[i] = (byte) (sealed[i + 1] ^ 0xa5 ^ i);
            }
            return out;
        }
    }

    /** SQLCipher: a file opens with the key its bytes were registered with. */
    final class FakeProbe implements ProfileRestore.Probe
    {
        final Map<String, String> digests = new HashMap<>();
        /** Of the files that open: those whose integrity check passes too. */
        final java.util.Set<String> whole = new java.util.HashSet<>();
        boolean failAfterMoveIn = false;
        boolean dieOnCheck = false;

        void opens(final byte[] bytes, final String key)
        {
            digests.put(sha256(bytes), key);
        }

        void opensWhole(final byte[] bytes, final String key)
        {
            opens(bytes, key);
            whole.add(sha256(bytes));
        }

        /** IOCipher's store: it opens with the key and SQLite's integrity check passes. */
        public boolean storeWhole(final File file, final String key)
        {
            try
            {
                return opensWith(file, key) && whole.contains(sha256(Files.readAllBytes(file.toPath())));
            }
            catch (IOException e)
            {
                return false;
            }
        }

        void opensDigest(final String digest, final String key)
        {
            digests.put(digest, key);
        }

        @Override
        public boolean database(final File file, final String key)
        {
            if (file.equals(places.database) && !ProfileRestore.staged(places.database).exists()
                && ProfileRestore.old(places.database).exists())
            {
                if (dieOnCheck)
                {
                    throw new Death();
                }
                if (failAfterMoveIn)
                {
                    return false;
                }
            }
            return opensWith(file, key);
        }

        @Override
        public boolean store(final File file, final String key)
        {
            return opensWith(file, key);
        }

        private boolean opensWith(final File file, final String key)
        {
            try
            {
                return file.isFile() && file.length() > 0
                       && key.equals(digests.get(sha256(Files.readAllBytes(file.toPath()))));
            }
            catch (IOException e)
            {
                return false;
            }
        }
    }

    /** Where a phone keeps the key of its profile, and the marks of a replaced profile. */
    static final class FakeDevice implements ProfileRestore.Device
    {
        String held;
        String installed;
        boolean installWorks = true;
        boolean dieOnInstall = false;
        boolean dieAfterInstall = false;
        boolean dieOnReplaced = false;
        /** PasswordBackupHelper.markProfileReplaced returns false when the preferences were not written. */
        boolean replacedWorks = true;
        String after;
        final List<String> replaced = new ArrayList<>();

        @Override
        public boolean installKey(final String key)
        {
            if (dieOnInstall)
            {
                throw new Death();
            }
            if (!installWorks)
            {
                return false;
            }
            installed = key;
            held = key;
            if (dieAfterInstall)
            {
                throw new Death();
            }
            return true;
        }

        @Override
        public boolean holdsKey(final String key)
        {
            return key.equals(held);
        }

        @Override
        public boolean profileReplaced(final boolean sameKey, final boolean lockLevelOne, final byte[] after)
        {
            if (dieOnReplaced)
            {
                throw new Death();
            }
            if (!replacedWorks)
            {
                return false;
            }
            this.after = after == null ? null : new String(after, StandardCharsets.UTF_8);
            replaced.add("sameKey=" + sameKey + " levelOne=" + lockLevelOne);
            return true;
        }
    }

    @Test
    public void the_vectors_file_is_there()
    {
        assertNotNull(v1);
    }
}
