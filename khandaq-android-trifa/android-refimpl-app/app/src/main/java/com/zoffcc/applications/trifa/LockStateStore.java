package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.Key;
import java.security.KeyStore;

import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 6, "Where it is kept"; the lock/state of section 17's A2): the wrong
 * tries of the lock kept beside the vault, in files/lock/state with an HMAC under a key of the Android Keystore that
 * needs no PIN, and a copy of n, the end of the wait and the running time written last in a second file, outside the
 * lock folder. Both are read: the larger n and end of the wait and the smaller running time are taken. A record that
 * fails its HMAC counts as n = 5. Tamper-evident, not tamper-proof: on a rooted phone both can be reset, and what holds
 * then is the vault's cost per guess in the key store (5.3).
 *
 * The files and the signer are given, so that the JVM tests run it on folders of their own.
 */
final class LockStateStore
{
    static final String KEY_ALIAS = "khandaq_lock_state_v1";
    private static final String TAG = "trifa.LockState";

    private final File record;
    private final File copy;
    private final LockTries.Signer signer;
    private final boolean eraseOn;

    LockStateStore(final File record, final File copy, final LockTries.Signer signer, final boolean eraseOn)
    {
        this.record = record;
        this.copy = copy;
        this.signer = signer;
        this.eraseOn = eraseOn;
    }

    /** The store of this app: files/lock/state, its copy in no_backup, the Keystore's HMAC key. */
    static LockStateStore of(final Context context, final boolean eraseOn)
    {
        return new LockStateStore(new File(new File(context.getFilesDir(), "lock"), "state"),
                                  new File(context.getNoBackupFilesDir(), "lock-state-copy"), KEYSTORE_SIGNER, eraseOn);
    }

    /** The wrong tries as they were kept: a fresh count when nothing was, n = 5 for a record that fails. */
    LockTries.Lock load()
    {
        final byte[] stored = read(record);
        final byte[] copied = read(copy);
        if (stored == null && copied == null)
        {
            return new LockTries.Lock(eraseOn);
        }
        LockTries.Lock lock = new LockTries.Lock(eraseOn);
        boolean recordRead = false;
        if (stored != null && LockTries.deserialize(stored, signer, lock))
        {
            recordRead = true;
        }
        else
        {
            // No record beside a copy, or one that fails its HMAC: n = 5 (section 6).
            lock = LockTries.failedRecord(eraseOn);
        }
        if (copied != null)
        {
            LockTries.takeCopy(copied, lock, recordRead);
        }
        return lock;
    }

    /** The record and its copy written; false when the record could not be. */
    boolean save(final LockTries.Lock lock)
    {
        final byte[] bytes = LockTries.serialize(lock, signer);
        if (bytes == null)
        {
            Log.i(TAG, "save: the key store gave no HMAC");
            return false;
        }
        final boolean written = write(record, bytes);
        write(copy, LockTries.copyBytes(lock));
        return written;
    }

    /** Both taken away: Erase everything, and turning the lock off. */
    void delete()
    {
        // noinspection ResultOfMethodCallIgnored
        record.delete();
        // noinspection ResultOfMethodCallIgnored
        copy.delete();
    }

    /** The key of the record taken away: Erase everything (AppLockHelper.eraseLock). */
    static void deleteKey()
    {
        try
        {
            final KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            store.deleteEntry(KEY_ALIAS);
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteKey:EE:" + e.getClass().getSimpleName());
        }
    }

    private static byte[] read(final File file)
    {
        try
        {
            return file.isFile() ? Files.readAllBytes(file.toPath()) : null;
        }
        catch (IOException e)
        {
            return null;
        }
    }

    /** Written beside, synced, then renamed over: a crash leaves the old file or the new one, never half. */
    private static boolean write(final File file, final byte[] bytes)
    {
        final File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs())
        {
            return false;
        }
        final File next = new File(file.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(next))
        {
            out.write(bytes);
            out.getFD().sync();
        }
        catch (IOException e)
        {
            return false;
        }
        // KHANDAQ (lock, 23.12.2026): an atomic move is rename(2) on Android, as File.renameTo was, and replaces
        // the file there; on Windows renameTo replaces none, so the JVM tests there could not write it twice.
        try
        {
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                       StandardCopyOption.REPLACE_EXISTING);
            return true;
        }
        catch (IOException e)
        {
            return false;
        }
    }

    // ---- this phone's clocks (section 6) ----

    /** The boot of this phone: Android counts them (API 24 and later), and a new count is a new boot. */
    static String bootId(final Context context)
    {
        return "boot-" + Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    /** The monotonic time of this boot in seconds, sleep included. */
    static long monotonicSeconds()
    {
        return SystemClock.elapsedRealtime() / 1000L;
    }

    // ---- the record's key ----

    /** HMAC-SHA256 with a Keystore key that needs no PIN, made at the first write. */
    static final LockTries.Signer KEYSTORE_SIGNER = body -> {
        try
        {
            final KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            Key key = store.getKey(KEY_ALIAS, null);
            if (!(key instanceof SecretKey))
            {
                final KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
                                                                        "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN).build());
                key = generator.generateKey();
            }
            final Mac mac = Mac.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256);
            mac.init(key);
            return mac.doFinal(body);
        }
        catch (Exception e)
        {
            Log.i(TAG, "mac:EE:" + e.getClass().getSimpleName() + ":" + e.getMessage());
            return null;
        }
    };
}
