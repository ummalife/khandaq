package com.zoffcc.applications.trifa;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.Key;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, F14): the space key crossing the restart of a switch. Android runs
 * one profile per process, so opening the second space ends the process and starts a new one that loads only that
 * space. Its slot (index, id, SK) crosses in lock/handoff.bin, sealed by a Keystore key made for this one switch; the
 * new process takes it at its start: the file and the key go whatever it holds, and anything older than 30 seconds of
 * running time, from another boot or under another key is refused, so the second space never starts by itself.
 */
final class SpaceHandoff
{
    static final byte[] MAGIC = "KHQHAND1".getBytes(StandardCharsets.US_ASCII);
    static final int VERSION = 1;
    /** The new process takes it within this much running time (3.3). */
    static final long MAX_AGE_MS = 30_000L;
    static final String ALIAS = "khandaq_space_handoff_v1";
    static final String FILE = "handoff.bin";
    private static final int PLAIN_SIZE = 1 + LockVault.SPACE_ID_SIZE + LockVault.KEY_SIZE + 8;

    /** The key of one switch: sealing makes it anew, opening reads under it, forget takes it away. */
    interface Sealer
    {
        /** plain under a new key with associated; the bytes to keep (the IV and the sealed bytes), or null. */
        @Nullable
        byte[] seal(@NonNull byte[] plain, @NonNull byte[] associated);

        /** What seal gave, opened under the key there is; null when it does not open. */
        @Nullable
        byte[] open(@NonNull byte[] sealed, @NonNull byte[] associated);

        /** The key taken away. */
        void forget();
    }

    private SpaceHandoff()
    {
    }

    /** lock/handoff.bin beside the vault: Erase everything takes it with the lock. */
    @NonNull
    static File file(@NonNull final File lockDir)
    {
        return new File(lockDir, FILE);
    }

    private static byte[] associated(@NonNull final String boot)
    {
        final byte[] bootBytes = boot.getBytes(StandardCharsets.UTF_8);
        final byte[] out = Arrays.copyOf(MAGIC, MAGIC.length + 1 + bootBytes.length);
        out[MAGIC.length] = VERSION;
        System.arraycopy(bootBytes, 0, out, MAGIC.length + 1, bootBytes.length);
        return out;
    }

    /**
     * The slot left for the next process: its index, id and SK with the running time now, sealed under a new key of
     * this switch; written beside, synced, then renamed. False when the key store or the file refuses.
     */
    static boolean leave(@NonNull final File file, @NonNull final Sealer sealer, @NonNull final String boot,
                         final long elapsedMs, @NonNull final LockVault.Slot slot)
    {
        final byte[] plain = ByteBuffer.allocate(PLAIN_SIZE).put((byte) slot.index).put(slot.spaceId).put(slot.sk)
                                       .putLong(elapsedMs).array();
        final byte[] sealed;
        try
        {
            sealed = sealer.seal(plain, associated(boot));
        }
        finally
        {
            Arrays.fill(plain, (byte) 0);
        }
        if (sealed == null)
        {
            return false;
        }
        final byte[] record = Arrays.copyOf(MAGIC, MAGIC.length + 1 + sealed.length);
        record[MAGIC.length] = VERSION;
        System.arraycopy(sealed, 0, record, MAGIC.length + 1, sealed.length);
        final File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs())
        {
            sealer.forget();
            return false;
        }
        final File next = new File(file.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(next))
        {
            out.write(record);
            out.getFD().sync();
        }
        catch (IOException e)
        {
            // noinspection ResultOfMethodCallIgnored
            next.delete();
            sealer.forget();
            return false;
        }
        if (!next.renameTo(file))
        {
            sealer.forget();
            return false;
        }
        return true;
    }

    /**
     * The slot the last process left, taken once: the file and the key go whatever happens, and null for none, one
     * that does not open, one of another boot, or one older than 30 seconds of running time (or from its future).
     */
    @Nullable
    static LockVault.Slot take(@NonNull final File file, @NonNull final Sealer sealer, @NonNull final String boot,
                               final long elapsedMs)
    {
        byte[] record = null;
        try
        {
            if (file.isFile())
            {
                record = Files.readAllBytes(file.toPath());
            }
        }
        catch (IOException ignored)
        {
            record = null;
        }
        finally
        {
            // noinspection ResultOfMethodCallIgnored
            file.delete();
            // noinspection ResultOfMethodCallIgnored
            new File(file.getPath() + ".new").delete();
        }
        byte[] plain = null;
        try
        {
            if (record == null || record.length <= MAGIC.length + 1
                || !Arrays.equals(Arrays.copyOf(record, MAGIC.length), MAGIC) || record[MAGIC.length] != VERSION)
            {
                return null;
            }
            plain = sealer.open(Arrays.copyOfRange(record, MAGIC.length + 1, record.length), associated(boot));
            if (plain == null || plain.length != PLAIN_SIZE)
            {
                return null;
            }
            final ByteBuffer in = ByteBuffer.wrap(plain);
            final int index = in.get();
            final byte[] spaceId = new byte[LockVault.SPACE_ID_SIZE];
            in.get(spaceId);
            final byte[] sk = new byte[LockVault.KEY_SIZE];
            in.get(sk);
            final long then = in.getLong();
            final long age = elapsedMs - then;
            if (index != 1 || age < 0 || age > MAX_AGE_MS)
            {
                Arrays.fill(sk, (byte) 0);
                return null;
            }
            return new LockVault.Slot(index, LockVault.KIND_SECOND, 2, spaceId, sk);
        }
        finally
        {
            if (plain != null)
            {
                Arrays.fill(plain, (byte) 0);
            }
            sealer.forget();
        }
    }

    /** The Keystore's: AES-GCM under a key that needs no person, made for each switch and taken away after it. */
    static final Sealer KEYSTORE = new Sealer()
    {
        private static final String STORE = "AndroidKeyStore";
        private static final String TRANSFORMATION = "AES/GCM/NoPadding";
        private static final int IV_SIZE = 12;

        @Nullable
        @Override
        public byte[] seal(@NonNull final byte[] plain, @NonNull final byte[] associated)
        {
            try
            {
                forget();
                final KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
                generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT
                                                                      | KeyProperties.PURPOSE_DECRYPT)
                                       .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                                       .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                                       .setKeySize(256)
                                       .build());
                final SecretKey key = generator.generateKey();
                final Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.ENCRYPT_MODE, key);
                cipher.updateAAD(associated);
                final byte[] sealed = cipher.doFinal(plain);
                final byte[] iv = cipher.getIV();
                if (iv == null || iv.length != IV_SIZE)
                {
                    forget();
                    return null;
                }
                final byte[] out = Arrays.copyOf(iv, IV_SIZE + sealed.length);
                System.arraycopy(sealed, 0, out, IV_SIZE, sealed.length);
                return out;
            }
            catch (Exception e)
            {
                forget();
                return null;
            }
        }

        @Nullable
        @Override
        public byte[] open(@NonNull final byte[] sealed, @NonNull final byte[] associated)
        {
            try
            {
                final KeyStore store = KeyStore.getInstance(STORE);
                store.load(null);
                final Key key = store.getKey(ALIAS, null);
                if (!(key instanceof SecretKey) || sealed.length <= IV_SIZE)
                {
                    return null;
                }
                final Cipher cipher = Cipher.getInstance(TRANSFORMATION);
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Arrays.copyOf(sealed, IV_SIZE)));
                cipher.updateAAD(associated);
                return cipher.doFinal(sealed, IV_SIZE, sealed.length - IV_SIZE);
            }
            catch (Exception e)
            {
                return null;
            }
        }

        @Override
        public void forget()
        {
            try
            {
                final KeyStore store = KeyStore.getInstance(STORE);
                store.load(null);
                if (store.containsAlias(ALIAS))
                {
                    store.deleteEntry(ALIAS);
                }
            }
            catch (Exception ignored)
            {
            }
        }
    };
}
