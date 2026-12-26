package com.zoffcc.applications.trifa;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Locale;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md section 6): the restore of a backup in two halves, so that nothing of the
 * profile on this device is touched before the whole backup is read and checked, and nothing is said to be restored
 * before the profile from it is in place.
 * <p>
 * The first half ({@link #stageV1}) runs while the profile on this device goes on as it is: it reads the backup to
 * its end, checks every digest, opens the staged database and media store with their key, and keeps the identity and
 * the key sealed for this device only ({@link Seal}); a refusal or a failure removes what it staged. The second half
 * ({@link #finish}) runs at the next start, before the database opens and before toxcore starts (as the password
 * change's rekey, DbRekeyHelper): it sets the files of this profile aside, renames the staged ones into their places,
 * checks that they open, installs their key, and only then lets the old ones go. Any failure up to that point, or a
 * start cut short in the middle of it, puts the profile that was here back.
 * <p>
 * Plain Java with the device behind small interfaces, so the JVM tests run every step on real files.
 */
final class ProfileRestore
{
    /** The staged copy of a live file, beside it (one file system: a rename moves it in). */
    static final String STAGED = ".restore";
    /** A live file set aside while the restored one comes in; it goes when the restore finished. */
    static final String OLD = ".pre-restore";
    /** In the restore folder: how far the restore got. */
    static final String STATE = "state";
    /** In the restore folder: the staged profile's database key, sealed for this device. */
    static final String KEY = "key.sealed";
    /** In the restore folder: the staged identity (the plain Tox save), sealed for this device. */
    static final String SAVE = "save.sealed";
    /** In the restore folder: a live file that was not there, by its name (it goes again on a roll back). */
    static final String ABSENT = "absent-";
    /** In the restore folder: the staged key opens the database it replaces (a backup of this very profile). */
    static final String SAME_KEY = "same-key";
    /** In the restore folder: a version 2 backup, read and checked whole, whose profile is built at the start. */
    static final String BACKUP = "backup.kbk";
    /** In the restore folder: the key of the chunks of {@link #BACKUP}, sealed for this device. */
    static final String DATA_KEY = "data.sealed";
    /**
     * In the restore folder: what a build left for the end of the swap (Built.after), or the note of a version 1
     * restore whose media store did not come ({@link #FILES_DAMAGED}), sealed for this device.
     */
    static final String AFTER = "after.sealed";
    /**
     * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.6, 26.12.2026): the end of a version 1 restore whose media store did
     * not come says so (W27), and writes nothing else of the device (Device.profileReplaced).
     */
    private static final String FILES_DAMAGED = "{\"notesOnly\":true,\"notes\":{\"filesDamaged\":true}}";

    static final String STAGED_STATE = "staged";
    static final String SWAPPING_STATE = "swapping";
    static final String COMMITTED_STATE = "committed";

    /** The first bytes of a plain Tox save (docs/PROFILE-BACKUP.md 2.1). */
    static final byte[] TOX_SAVE_MAGIC = {0, 0, 0, 0, 0x1f, 0x1b, (byte) 0xed, 0x15};
    /** The sidecars SQLite keeps beside a database: they travel with it, a hot journal above all. */
    private static final String[] SIDECARS = {"-journal", "-wal", "-shm"};

    private ProfileRestore()
    {
    }

    /** Seals bytes so that only this device opens them (the Android Keystore on a phone). */
    interface Seal
    {
        byte[] seal(byte[] plain) throws IOException;

        byte[] open(byte[] sealed) throws IOException;
    }

    /** Whether a database file opens with a key (SQLCipher; the media store with IOCipher's page size). */
    interface Probe
    {
        boolean database(File file, String key);

        boolean store(File file, String key);

        /**
         * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.6, 26.12.2026): the media store opens with the key and SQLite's
         * integrity check of all its pages passes. It takes as long as the file is big: only at the staging of a store
         * that does not match its digest, never at the start.
         */
        boolean storeWhole(File file, String key);
    }

    /**
     * Builds a new profile from the content of a version 2 backup (docs/PROFILE-BACKUP.md 4, 6.3): its database and
     * media store into the files given (new, encrypted under a new key), at the start before the swap; what it
     * returns is the key of those files and the identity. A refusal or a failure throws: nothing is swapped then.
     */
    interface Builder
    {
        Built build(InputStream content, File database, File store) throws IOException;
    }

    static final class Built
    {
        final String key;
        final byte[] save;
        /** What waits for the end of the swap (Device.profileReplaced), sealed meanwhile; null for nothing. */
        final byte[] after;

        Built(final String key, final byte[] save, final byte[] after)
        {
            this.key = key;
            this.save = save;
            this.after = after;
        }
    }

    /** What the device keeps beside the files of its profile. */
    interface Device
    {
        /** The key written where this device keeps the key of its profile; true when a copy reads it back. */
        boolean installKey(String key);

        /** Whether a copy this device keeps reads back as this key. */
        boolean holdsKey(String key);

        /**
         * The profile was replaced: the restored identity is the one this device expects (PREF_IDENTITY_REANCHOR_ONCE,
         * as the import of a .tox file), the marks kept by row ids of the old profile go, the profile's password
         * stays only when the key did not change, and what a build left for this moment ({@code after}, null for
         * nothing) is written where the device keeps it; true once stored.
         */
        boolean profileReplaced(boolean sameKey, boolean lockLevelOne, byte[] after);
    }

    /** The files of the profile on this device, and the folder of the restore. */
    static final class Places
    {
        final File database;
        final File store;
        final File save;
        /**
         * The lock's key.bin of the main space (level 2), null without the lock vault: the key of the profile it opens,
         * sealed; it goes with that profile when the restored one has another key.
         */
        final File lockKey;
        final File folder;

        Places(final File database, final File store, final File save, final File lockKey, final File folder)
        {
            this.database = database;
            this.store = store;
            this.save = save;
            this.lockKey = lockKey;
            this.folder = folder;
        }

        File[] live()
        {
            return new File[]{database, store, save, lockKey};
        }
    }

    enum Outcome
    {
        /** No restore was waiting. */
        NONE,
        RESTORED,
        /** Restored; the lock was at level 2 for the old profile's key and is at level 1 now (section 6.7). */
        RESTORED_LEVEL_ONE,
        /**
         * Not restored: the profile that was here is in place as it was. With the step "finishing" alone the restored
         * profile is in place and only its last step waits: the next start does it.
         */
        FAILED
    }

    static final class Result
    {
        final Outcome outcome;
        /** The step that failed, for the person's Details and the log; never a name, a key or a path. */
        final String step;

        Result(final Outcome outcome, final String step)
        {
            this.outcome = outcome;
            this.step = step;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // First half: read, check and stage
    // ---------------------------------------------------------------------------------------------

    /**
     * Reads a version 1 backup to its end and stages it: the database and the media store beside the live ones, the
     * key and the identity sealed in the restore folder, then the state that says the restore waits for the next
     * start. Throws on a wrong password, a backup of a newer app, a file cut or changed before its media store, a
     * database that does not open with its key; whatever was staged is removed then, and the profile on this device
     * is never touched.
     * <p>
     * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.6, 26.12.2026): the media store, which the writer of 0.2.108 and
     * before copied while the app ran, comes as copied only when it is known whole: it matches its digest and opens
     * with the key, or it does not match and still opens and passes SQLite's integrity check (Probe.storeWhole).
     * Otherwise none is staged, the first start makes a new one, and the end of the restore says so (W27).
     */
    static BackupHelper.Manifest stageV1(final InputStream in, final char[] passphrase, final int runningVersionCode,
                                         final Places places, final Seal seal, final Probe probe,
                                         final BackupHelper.ProgressListener progress) throws IOException
    {
        final String state = readState(places);
        if (SWAPPING_STATE.equals(state) || COMMITTED_STATE.equals(state))
        {
            // A restore being finished is never thrown away for another: the next start finishes it first. No fault of
            // the file (PasswordBackupHelper.stagingWords).
            throw new IOException("a restore is being finished");
        }
        discard(places);
        final BackupHelper.Manifest manifest = BackupHelper.readHeader(in, passphrase);
        if (manifest.appVersionCode > runningVersionCode)
        {
            throw new Refusal(Refusal.NEWER, "made by a newer app");
        }
        try
        {
            if (!isToxSave(manifest.toxSavedata))
            {
                throw new Refusal(Refusal.DAMAGED, "identity");
            }
            mkdirs(places.folder);
            final long[] done = {0};
            BackupHelper.extractDatabase(in, manifest, staged(places.database), done, progress);
            final BackupHelper.Store store = BackupHelper.extractStore(in, manifest, staged(places.store), done,
                                                                       progress);
            if (!probe.database(staged(places.database), manifest.dbKey))
            {
                throw new Refusal(Refusal.DAMAGED, "database");
            }
            final File stagedStore = staged(places.store);
            if (!knownWhole(store, stagedStore, manifest.dbKey, probe))
            {
                deleteWithSidecars(stagedStore);
                if (stagedStore.exists())
                {
                    throw new IOException("media store");
                }
                writeSynced(new File(places.folder, AFTER),
                            seal.seal(FILES_DAMAGED.getBytes(StandardCharsets.UTF_8)));
            }
            writeSynced(new File(places.folder, KEY), seal.seal(manifest.dbKey.getBytes(StandardCharsets.UTF_8)));
            writeSynced(new File(places.folder, SAVE), seal.seal(manifest.toxSavedata));
            // Last: a staging cut short is never taken for a whole one.
            writeState(places, STAGED_STATE);
            return manifest;
        }
        catch (IOException | RuntimeException e)
        {
            discard(places);
            throw e;
        }
        finally
        {
            Arrays.fill(manifest.toxSavedata, (byte) 0);
        }
    }

    /** Whether the media store a version 1 file brought is known whole (docs/PROFILE-BACKUP.md 2.6, 26.12.2026). */
    private static boolean knownWhole(final BackupHelper.Store store, final File staged, final String key,
                                      final Probe probe)
    {
        switch (store)
        {
            case MATCHED:
                // As it was hashed: it opens with its key (an empty one stays, as it always did).
                return staged.length() == 0 || probe.store(staged, key);
            case CHANGED:
                // Copied while the app ran, after its hash: only when every page checks.
                return probe.storeWhole(staged, key);
            default:
                return false;
        }
    }

    /** A refusal with its code of docs/PROFILE-BACKUP.md section 9. */
    static final class Refusal extends BackupHelper.BackupException
    {
        static final String NEWER = "newer";
        static final String DAMAGED = "damaged";

        final String code;

        Refusal(final String code, final String step)
        {
            super(code + ": " + step);
            this.code = code;
        }
    }

    /** The refusal of docs/PROFILE-BACKUP.md section 9 that a failure of {@link #stageV1} is. */
    static String codeOf(final Exception e)
    {
        if (e instanceof Refusal)
        {
            return ((Refusal) e).code;
        }
        // KHANDAQ (26.12.2026): a manifest of another version is a newer app's (2.6, the contract's vector).
        if (e instanceof BackupHelper.NewerManifest)
        {
            return Refusal.NEWER;
        }
        if (e instanceof BackupHelper.BackupException && BackupHelper.WRONG_PASSWORD.equals(e.getMessage()))
        {
            return "wrong_password";
        }
        return Refusal.DAMAGED;
    }

    /**
     * Reads a version 2 backup to its end and stages it: every chunk opened, every section checked as a restore
     * reads it (the counts at the end included), the file itself kept in the restore folder as it came (sealed by its
     * password already) with the key of its chunks sealed for this device, then the state that says the restore
     * waits for the next start, which builds the profile from it and swaps it in. Throws on any refusal; whatever was
     * staged is removed then, and the profile on this device is never touched.
     */
    static BackupContent.Summary stageV2(final InputStream in, final LockVault.Primitives primitives,
                                         final String password, final Places places, final Seal seal,
                                         final BackupContent.Sink check) throws IOException
    {
        final String state = readState(places);
        if (SWAPPING_STATE.equals(state) || COMMITTED_STATE.equals(state))
        {
            throw new IOException("a restore is being finished");
        }
        discard(places);
        mkdirs(places.folder);
        final File copy = new File(places.folder, BACKUP);
        try (FileOutputStream out = new FileOutputStream(copy);
             BackupV2.Reader reader = new BackupV2.Reader(new Tee(in, out), primitives, password))
        {
            final byte[] dataKey = reader.dataKey();
            try
            {
                final BackupContent.Summary summary =
                        BackupContent.read(reader, check == null ? BackupContent.CHECK_ONLY : check);
                // The stream to its end: no byte after the last chunk.
                if (reader.read() >= 0)
                {
                    throw new BackupV2.Refused(BackupV2.Refused.DAMAGED, "trailing");
                }
                out.getFD().sync();
                writeSynced(new File(places.folder, DATA_KEY), seal.seal(dataKey));
                writeState(places, STAGED_STATE);
                return summary;
            }
            finally
            {
                Arrays.fill(dataKey, (byte) 0);
            }
        }
        catch (IOException | RuntimeException e)
        {
            discard(places);
            throw e;
        }
    }

    /** The bytes read from in, written to out as they go. */
    private static final class Tee extends InputStream
    {
        private final InputStream in;
        private final java.io.OutputStream out;

        Tee(final InputStream in, final java.io.OutputStream out)
        {
            this.in = in;
            this.out = out;
        }

        @Override
        public int read() throws IOException
        {
            final int b = in.read();
            if (b >= 0)
            {
                out.write(b);
            }
            return b;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException
        {
            final int n = in.read(b, off, len);
            if (n > 0)
            {
                out.write(b, off, n);
            }
            return n;
        }
    }

    /** Whether a restore waits for the next start. */
    static boolean pending(final Places places)
    {
        return new File(places.folder, STATE).isFile();
    }

    // ---------------------------------------------------------------------------------------------
    // Second half: the swap, at the next start
    // ---------------------------------------------------------------------------------------------

    /**
     * Puts a staged profile in place of this one, or finishes or undoes one that a start cut short. Call only from a
     * fresh process before the database and the media store are opened and before toxcore starts.
     */
    static Result finish(final Places places, final Seal seal, final Probe probe, final Device device)
    {
        return finish(places, seal, probe, device, null, null);
    }

    /** As above; a version 2 backup staged is first built into a new profile by builder (primitives open it). */
    static Result finish(final Places places, final Seal seal, final Probe probe, final Device device,
                         final Builder builder, final LockVault.Primitives primitives)
    {
        final String state = readState(places);
        if (STAGED_STATE.equals(state) && new File(places.folder, BACKUP).isFile())
        {
            final String step = build(places, seal, builder, primitives);
            if (step != null)
            {
                discard(places);
                return failed(step);
            }
        }
        if (state == null)
        {
            // A staging cut short (no state written) leaves nothing for a start to take.
            discard(places);
            return new Result(Outcome.NONE, null);
        }
        switch (state)
        {
            case STAGED_STATE:
                return swap(places, seal, probe, device);
            case SWAPPING_STATE:
                return recover(places, seal, probe, device);
            case COMMITTED_STATE:
                return commit(places, seal, device, sameKeyRecorded(places));
            default:
                discard(places);
                return failed("state");
        }
    }

    /**
     * The profile of a staged version 2 backup built beside the live one (a start cut short in the middle builds it
     * again from the start); then it is staged as a version 1 restore is, and the backup's copy goes. The step that
     * failed, or null.
     */
    private static String build(final Places places, final Seal seal, final Builder builder,
                                final LockVault.Primitives primitives)
    {
        if (builder == null || primitives == null)
        {
            return "build";
        }
        deleteWithSidecars(staged(places.database));
        deleteWithSidecars(staged(places.store));
        final byte[] dataKey = openSealed(new File(places.folder, DATA_KEY), seal);
        if (dataKey == null)
        {
            return "staging unreadable";
        }
        final Built built;
        try (InputStream file = new FileInputStream(new File(places.folder, BACKUP));
             BackupV2.Reader reader = new BackupV2.Reader(file, primitives, dataKey))
        {
            built = builder.build(reader, staged(places.database), staged(places.store));
        }
        catch (BackupV2.Refused e)
        {
            return "build: " + e.getMessage();
        }
        catch (IOException | RuntimeException e)
        {
            return "build";
        }
        finally
        {
            Arrays.fill(dataKey, (byte) 0);
        }
        try
        {
            if (built == null || built.key == null || !isToxSave(built.save))
            {
                return "build";
            }
            writeSynced(new File(places.folder, KEY), seal.seal(built.key.getBytes(StandardCharsets.UTF_8)));
            writeSynced(new File(places.folder, SAVE), seal.seal(built.save));
            if (built.after != null)
            {
                writeSynced(new File(places.folder, AFTER), seal.seal(built.after));
            }
        }
        catch (IOException e)
        {
            return "staging unwritable";
        }
        finally
        {
            if (built != null && built.save != null)
            {
                Arrays.fill(built.save, (byte) 0);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        new File(places.folder, BACKUP).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(places.folder, DATA_KEY).delete();
        return null;
    }

    private static Result swap(final Places places, final Seal seal, final Probe probe, final Device device)
    {
        final String key = openKey(places, seal);
        final byte[] save = openSave(places, seal);
        try
        {
            if (key == null || save == null || !isToxSave(save))
            {
                discard(places);
                return failed("staging unreadable");
            }
            final File stagedStore = staged(places.store);
            if (!probe.database(staged(places.database), key)
                || (stagedStore.length() > 0 && !probe.store(stagedStore, key)))
            {
                discard(places);
                return failed("staged database");
            }
            // The password of this profile stays only for a restore of its own key (a backup of this profile).
            final boolean sameKey = probe.database(places.database, key);
            if (sameKey && !writeQuietly(new File(places.folder, SAME_KEY), new byte[0]))
            {
                discard(places);
                return failed("staging unwritable");
            }
            if (!writeState(places, SWAPPING_STATE))
            {
                discard(places);
                return failed("staging unwritable");
            }
            String step = "set aside";
            try
            {
                for (final File live : places.live())
                {
                    // The lock's key.bin holds the key of the profile it opens: it stays for a backup of this very
                    // profile, and goes with the profile it holds the key of otherwise (section 6.7).
                    final boolean lockKeyStays = live == places.lockKey && sameKey;
                    if (live != null && !lockKeyStays && !setAside(places, live))
                    {
                        throw new IOException(step);
                    }
                }
                step = "move in";
                if (!renameWithSidecars(staged(places.database), places.database)
                    || (stagedStore.isFile() && !renameWithSidecars(stagedStore, places.store)))
                {
                    throw new IOException(step);
                }
                step = "identity";
                final File next = sibling(places.save, ".new");
                if (!writeQuietly(next, save) || !next.renameTo(places.save))
                {
                    //noinspection ResultOfMethodCallIgnored
                    next.delete();
                    throw new IOException(step);
                }
                step = "check";
                if (!probe.database(places.database, key)
                    || (places.store.length() > 0 && !probe.store(places.store, key)))
                {
                    throw new IOException(step);
                }
                step = "key";
                if (!device.installKey(key))
                {
                    throw new IOException(step);
                }
            }
            catch (IOException | RuntimeException e)
            {
                rollBack(places);
                discard(places);
                return failed(step);
            }
            // The point of no return: from here a start cut short finishes the restore.
            writeState(places, COMMITTED_STATE);
            return commit(places, seal, device, sameKey);
        }
        finally
        {
            if (save != null)
            {
                Arrays.fill(save, (byte) 0);
            }
        }
    }

    /**
     * A start cut short in the middle of the swap. When every staged file is in its place, the identity in place is
     * the staged one, the database opens with the staged key and the device holds that key, the swap had reached its
     * last step: the restore goes on to its end. Otherwise the profile that was here goes back.
     */
    private static Result recover(final Places places, final Seal seal, final Probe probe, final Device device)
    {
        final String key = openKey(places, seal);
        final byte[] save = openSave(places, seal);
        try
        {
            if (key != null && save != null && !staged(places.database).exists() && !staged(places.store).exists()
                && places.save.isFile() && Arrays.equals(readAll(places.save), save)
                && probe.database(places.database, key) && device.holdsKey(key))
            {
                writeState(places, COMMITTED_STATE);
                return commit(places, seal, device, sameKeyRecorded(places));
            }
        }
        catch (IOException ignored)
        {
            // the identity in place does not read: the profile that was here goes back
        }
        finally
        {
            if (save != null)
            {
                Arrays.fill(save, (byte) 0);
            }
        }
        rollBack(places);
        discard(places);
        return failed("cut short");
    }

    private static Result commit(final Places places, final Seal seal, final Device device, final boolean sameKey)
    {
        final boolean levelOne = places.lockKey != null && old(places.lockKey).isFile();
        final byte[] after = openSealed(new File(places.folder, AFTER), seal);
        if (!device.profileReplaced(sameKey, levelOne, after))
        {
            // The state stays: the next start finishes it.
            return failed("finishing");
        }
        for (final File live : places.live())
        {
            if (live != null)
            {
                deleteWithSidecars(old(live));
            }
        }
        // The parked copies of the old identity (MainActivity.newest_usable_parked_savedata) go with it: a start
        // that found the restored save unusable must never bring the replaced identity back.
        // KHANDAQ (22.12.2026): only in a folder of the app's own (DeleteGuard).
        final File saves = places.save.getParentFile();
        final File[] parked = !DeleteGuard.allows(null, saves) ? null : saves.listFiles(
                (dir, name) -> name.startsWith(places.save.getName() + ".broken"));
        if (parked != null)
        {
            for (final File f : parked)
            {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        discard(places);
        return new Result(levelOne ? Outcome.RESTORED_LEVEL_ONE : Outcome.RESTORED, null);
    }

    /** Every live file set aside goes back in its place; what came in where nothing was goes. */
    static void rollBack(final Places places)
    {
        for (final File live : places.live())
        {
            if (live == null)
            {
                continue;
            }
            final File aside = old(live);
            if (aside.isFile())
            {
                deleteWithSidecars(live);
                renameWithSidecars(aside, live);
            }
            else if (new File(places.folder, ABSENT + live.getName()).isFile())
            {
                deleteWithSidecars(live);
            }
        }
    }

    /** Removes everything staged and the state; never a live file or one set aside. */
    static void discard(final Places places)
    {
        deleteWithSidecars(staged(places.database));
        deleteWithSidecars(staged(places.store));
        //noinspection ResultOfMethodCallIgnored
        sibling(places.save, ".new").delete();
        // KHANDAQ (22.12.2026): only a folder of the app's own (DeleteGuard).
        final File[] inside = !DeleteGuard.allows(null, places.folder) ? null : places.folder.listFiles();
        if (inside != null)
        {
            for (final File f : inside)
            {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static boolean setAside(final Places places, final File live)
    {
        final File aside = old(live);
        deleteWithSidecars(aside);
        if (!live.isFile())
        {
            // Sidecars without their database belong to nothing.
            deleteWithSidecars(live);
            return writeQuietly(new File(places.folder, ABSENT + live.getName()), new byte[0]);
        }
        return renameWithSidecars(live, aside);
    }

    private static boolean sameKeyRecorded(final Places places)
    {
        return new File(places.folder, SAME_KEY).isFile();
    }

    private static Result failed(final String step)
    {
        return new Result(Outcome.FAILED, step);
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    static boolean isToxSave(final byte[] save)
    {
        return save != null && save.length > TOX_SAVE_MAGIC.length
               && Arrays.equals(Arrays.copyOf(save, TOX_SAVE_MAGIC.length), TOX_SAVE_MAGIC);
    }

    /**
     * KHANDAQ (task 32): the public key a plain Tox save holds, 64 hexadecimal digits in upper case, or null. After
     * the 8 bytes of the magic toxcore writes sections, each a length (4 bytes), a type (2) and a cookie (2), little
     * endian; the section of type 1 holds the nospam (4 bytes), the public key (32) and the secret key (32).
     */
    static String publicKeyOf(final byte[] save)
    {
        if (!isToxSave(save))
        {
            return null;
        }
        final int header = 8;
        final int nospam = 4;
        final int key = 32;
        int at = TOX_SAVE_MAGIC.length;
        while (at + header <= save.length)
        {
            final long length = (save[at] & 0xffL) | ((save[at + 1] & 0xffL) << 8) | ((save[at + 2] & 0xffL) << 16)
                                | ((save[at + 3] & 0xffL) << 24);
            final int type = (save[at + 4] & 0xff) | ((save[at + 5] & 0xff) << 8);
            if (type == 1)
            {
                final int from = at + header + nospam;
                if ((length < nospam + key) || (from + key > save.length))
                {
                    return null;
                }
                final StringBuilder out = new StringBuilder(2 * key);
                for (int i = from; i < from + key; i++)
                {
                    out.append(String.format(Locale.ROOT, "%02X", save[i] & 0xff));
                }
                return out.toString();
            }
            if (length > save.length - at - header)
            {
                return null;
            }
            at += header + (int) length;
        }
        return null;
    }

    static File staged(final File live)
    {
        return sibling(live, STAGED);
    }

    static File old(final File live)
    {
        return sibling(live, OLD);
    }

    private static File sibling(final File base, final String suffix)
    {
        return new File(base.getParentFile(), base.getName() + suffix);
    }

    private static String openKey(final Places places, final Seal seal)
    {
        final byte[] key = openSealed(new File(places.folder, KEY), seal);
        if (key == null || key.length == 0)
        {
            return null;
        }
        final String text = new String(key, StandardCharsets.UTF_8);
        Arrays.fill(key, (byte) 0);
        return text;
    }

    private static byte[] openSave(final Places places, final Seal seal)
    {
        return openSealed(new File(places.folder, SAVE), seal);
    }

    private static byte[] openSealed(final File file, final Seal seal)
    {
        try
        {
            return file.isFile() ? seal.open(readAll(file)) : null;
        }
        catch (IOException | RuntimeException e)
        {
            return null;
        }
    }

    private static String readState(final Places places)
    {
        final File file = new File(places.folder, STATE);
        if (!file.isFile())
        {
            return null;
        }
        try
        {
            return new String(readAll(file), StandardCharsets.US_ASCII).trim();
        }
        catch (IOException e)
        {
            return "";
        }
    }

    private static boolean writeState(final Places places, final String state)
    {
        final File next = new File(places.folder, STATE + ".new");
        // The state before is there from the first state on: moved over it (moveOver), never File.renameTo.
        return writeQuietly(next, state.getBytes(StandardCharsets.US_ASCII))
               && moveOver(next, new File(places.folder, STATE));
    }

    /**
     * KHANDAQ (PRF-02, 26.12.2026): {@code from} moved to {@code to}, which is replaced when it is there, as
     * File.renameTo does it on Android: there both are rename(2) (Files.move with ATOMIC_MOVE calls nothing else on
     * Linux), while on Windows, where the JVM tests run, renameTo fails over a file that is there and this replaces it
     * (MoveFileEx). As renameTo, false when nothing moved (a missing {@code from}, a folder at {@code to}), never an
     * exception, so the code goes as before.
     */
    private static boolean moveOver(final File from, final File to)
    {
        try
        {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
            return true;
        }
        catch (IOException | RuntimeException e)
        {
            return false;
        }
    }

    private static boolean writeQuietly(final File file, final byte[] bytes)
    {
        try
        {
            writeSynced(file, bytes);
            return true;
        }
        catch (IOException e)
        {
            return false;
        }
    }

    private static void writeSynced(final File file, final byte[] bytes) throws IOException
    {
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(bytes);
            out.getFD().sync();
        }
    }

    private static byte[] readAll(final File file) throws IOException
    {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buf = new byte[8192];
        try (InputStream in = new FileInputStream(file))
        {
            int n;
            while ((n = in.read(buf)) > 0)
            {
                bytes.write(buf, 0, n);
            }
        }
        return bytes.toByteArray();
    }

    private static void mkdirs(final File folder) throws IOException
    {
        if (!folder.isDirectory() && !folder.mkdirs())
        {
            throw new IOException("restore folder");
        }
    }

    private static boolean renameWithSidecars(final File from, final File to)
    {
        if (!from.renameTo(to))
        {
            return false;
        }
        for (final String sidecar : SIDECARS)
        {
            final File side = sibling(from, sidecar);
            if (side.isFile())
            {
                //noinspection ResultOfMethodCallIgnored
                side.renameTo(sibling(to, sidecar));
            }
        }
        return true;
    }

    private static void deleteWithSidecars(final File file)
    {
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        for (final String sidecar : SIDECARS)
        {
            //noinspection ResultOfMethodCallIgnored
            sibling(file, sidecar).delete();
        }
    }
}
