package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * KHANDAQ (task 18, A5; docs/DESIGN-spaces.md 5.1, 9.1): biometrics on Android. The platform's BiometricPrompt with a
 * CryptoObject, from Android 9, over an AES-GCM key of the Android Keystore that needs strong biometrics for every use
 * and that a new enrolment invalidates. Khandaq never sees or keeps a face or a fingerprint: the system answers by
 * letting the key unwrap lock/bio.bin, the copy of the target space's slot index and SK. No boolean opens anything.
 *
 * The record is one size whatever space it opens, so the file says nothing about which one it is. Its layout and its
 * sealing take a Cipher the caller has initialized (the prompt answered), so the JVM tests run them with a key of their
 * own; the key store, the file and the prompt's availability are the parts that need the phone.
 */
final class LockBiometric
{
    static final String ALIAS = "khandaq_lock_bio_v1";
    private static final String TAG = "trifa.LockBiometric";
    private static final String STORE = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    static final byte[] MAGIC = "KHQBIO1".getBytes(StandardCharsets.US_ASCII);
    static final int VERSION = 1;
    static final int IV_SIZE = 12;
    static final int TAG_BITS = 128;
    /** The slot index and SK: one size for every space. */
    static final int PLAIN_SIZE = 1 + LockVault.KEY_SIZE;
    static final int RECORD_SIZE = MAGIC.length + 1 + IV_SIZE + PLAIN_SIZE + TAG_BITS / 8;

    private LockBiometric()
    {
    }

    // ---- the record (JVM) ----

    /** The record of a slot under an encrypt cipher the prompt answered: the IV it chose, then the sealed slot. */
    static byte[] seal(final Cipher encrypt, final int index, final byte[] sk) throws GeneralSecurityException
    {
        if (index < 0 || index > 1 || sk.length != LockVault.KEY_SIZE)
        {
            throw new GeneralSecurityException("an unlock slot and its key");
        }
        final byte[] plain = new byte[PLAIN_SIZE];
        plain[0] = (byte) index;
        System.arraycopy(sk, 0, plain, 1, sk.length);
        try
        {
            final byte[] iv = encrypt.getIV();
            final byte[] sealed = encrypt.doFinal(plain);
            if (iv == null || iv.length != IV_SIZE || sealed.length != PLAIN_SIZE + TAG_BITS / 8)
            {
                throw new GeneralSecurityException("not the cipher of the record");
            }
            final byte[] record = new byte[RECORD_SIZE];
            System.arraycopy(MAGIC, 0, record, 0, MAGIC.length);
            record[MAGIC.length] = VERSION;
            System.arraycopy(iv, 0, record, MAGIC.length + 1, IV_SIZE);
            System.arraycopy(sealed, 0, record, MAGIC.length + 1 + IV_SIZE, sealed.length);
            return record;
        }
        finally
        {
            Arrays.fill(plain, (byte) 0);
        }
    }

    /** The IV of a record, for the decrypt cipher the prompt is asked to answer; null for no record. */
    static byte[] iv(final byte[] record)
    {
        if (record == null || record.length != RECORD_SIZE
            || !Arrays.equals(Arrays.copyOf(record, MAGIC.length), MAGIC) || record[MAGIC.length] != VERSION)
        {
            return null;
        }
        return Arrays.copyOfRange(record, MAGIC.length + 1, MAGIC.length + 1 + IV_SIZE);
    }

    /** The slot the record holds, under a decrypt cipher the prompt answered; null when it does not open. */
    static LockVault.Slot open(final Cipher decrypt, final byte[] record)
    {
        if (iv(record) == null)
        {
            return null;
        }
        byte[] plain = null;
        try
        {
            plain = decrypt.doFinal(Arrays.copyOfRange(record, MAGIC.length + 1 + IV_SIZE, RECORD_SIZE));
            if (plain.length != PLAIN_SIZE || (plain[0] != 0 && plain[0] != 1))
            {
                return null;
            }
            final int index = plain[0];
            return new LockVault.Slot(index, index == 0 ? LockVault.KIND_MAIN : LockVault.KIND_SECOND, 1,
                                      new byte[LockVault.SPACE_ID_SIZE], Arrays.copyOfRange(plain, 1, PLAIN_SIZE));
        }
        catch (GeneralSecurityException e)
        {
            return null;
        }
        finally
        {
            if (plain != null)
            {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    // ---- the phone ----

    /** lock/bio.bin, beside the vault. */
    static File file(final Context context)
    {
        return new File(AppLockHelper.vaultFile(context).getParentFile(), "bio.bin");
    }

    /** The record kept, or null. */
    static byte[] record(final Context context)
    {
        try
        {
            final File file = file(context);
            final byte[] bytes = file.isFile() ? Files.readAllBytes(file.toPath()) : null;
            return iv(bytes) != null ? bytes : null;
        }
        catch (IOException e)
        {
            return null;
        }
    }

    /**
     * Whether biometrics are on: a record kept (its key is asked when it is used). The lock screen offers them by this,
     * whichever space they open (9.1: it does not tell).
     */
    static boolean on(final Context context)
    {
        return record(context) != null;
    }

    // ---- the target (task 18, A9; docs/DESIGN-spaces.md 9.1) ----

    /**
     * The tag of the record a space wrote, kept in that space's own settings: what tells a space whether biometrics open
     * it, so its own row says so (8), without a flag of the target anywhere (5.1): the record itself, sealed under the
     * biometric key, is what opens a space. A record written again by the other space has another tag.
     */
    static final String PREF_TAG = "PREF__lock_bio_tag";

    static String tag(final byte[] record)
    {
        try
        {
            final byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(record);
            return SpaceKeeper.hex(digest);
        }
        catch (GeneralSecurityException e)
        {
            return "";
        }
    }

    /**
     * Whether biometrics open the space this process runs: a record kept, written by it. Without the switch, as before
     * it, any record. A record of the builds before the tags is the main space's while no second space exists.
     */
    static boolean opensThisSpace(final Context context)
    {
        final byte[] record = record(context);
        if (record == null)
        {
            return false;
        }
        if (!Spaces.spacesOn)
        {
            return true;
        }
        final String mine = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
                                                                 .getString(PREF_TAG, null);
        if (mine != null)
        {
            return mine.equals(tag(record));
        }
        return !Spaces.secondLive() && !SpaceKeeper.folders(context).exists();
    }

    /**
     * The main space, before a second space is made or erased (13.3): a record it wrote before the tags is marked its
     * own; a record the other space wrote goes with that space (not moved to the main space).
     */
    static void forgetOtherTarget(final Context context)
    {
        final byte[] record = record(context);
        if (record == null || !Spaces.spacesOn || Spaces.secondLive())
        {
            return;
        }
        final android.content.SharedPreferences mine =
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(context);
        final String tag = mine.getString(PREF_TAG, null);
        if (tag == null && !SpaceKeeper.folders(context).exists())
        {
            mine.edit().putString(PREF_TAG, tag(record)).commit();
        }
        else if (tag == null || !tag.equals(tag(record)))
        {
            turnOff(context);
        }
    }

    /**
     * Whether this phone can offer biometrics that release a key: Android 9 and later (8.0 and 8.1 have no
     * BiometricPrompt, F7), with strong biometrics enrolled. On Android 9 a key that needs the person exists only with
     * a fingerprint enrolled, which is what that version asks.
     */
    @SuppressWarnings("deprecation")
    static boolean available(final Context context)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
        {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            final BiometricManager manager = context.getSystemService(BiometricManager.class);
            return manager != null && manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                                      == BiometricManager.BIOMETRIC_SUCCESS;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        {
            final BiometricManager manager = context.getSystemService(BiometricManager.class);
            return manager != null && manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
        }
        final android.hardware.fingerprint.FingerprintManager fingerprints =
                context.getSystemService(android.hardware.fingerprint.FingerprintManager.class);
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) && fingerprints != null
               && fingerprints.isHardwareDetected() && fingerprints.hasEnrolledFingerprints();
    }

    /**
     * A cipher that seals a new record, for the prompt to answer: the key made again first, so a copy of an older
     * target is never left under it. Null when the key store cannot make the key (no strong biometrics enrolled).
     */
    static Cipher encryptCipher()
    {
        try
        {
            delete();
            generate();
            final Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, storedKey());
            return cipher;
        }
        catch (Exception e)
        {
            Log.i(TAG, "encryptCipher:EE:" + e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * The cipher that opens the record, for the prompt to answer. Null when there is none to make; a key a new
     * enrolment invalidated throws KeyPermanentlyInvalidatedException, which the caller answers by turning biometrics
     * off.
     */
    static Cipher decryptCipher(final byte[] record) throws GeneralSecurityException
    {
        final byte[] iv = iv(record);
        final Key key;
        try
        {
            key = storedKey();
        }
        catch (IOException e)
        {
            return null;
        }
        if (iv == null || !(key instanceof SecretKey))
        {
            return null;
        }
        final Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        return cipher;
    }

    /** The record written beside the vault: beside, synced, then renamed over. */
    static boolean write(final Context context, final byte[] record)
    {
        final File file = file(context);
        final File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs())
        {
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
            return false;
        }
        if (!next.renameTo(file))
        {
            return false;
        }
        if (Spaces.spacesOn)
        {
            // The space that wrote it is the target from now on (A9): its tag in its own settings.
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit()
                                                 .putString(PREF_TAG, tag(record)).commit();
        }
        return true;
    }

    /** Biometrics off: the record and its key taken away (turning them off, the lock off, a new enrolment). */
    static void turnOff(final Context context)
    {
        // noinspection ResultOfMethodCallIgnored
        file(context).delete();
        delete();
        if (Spaces.spacesOn)
        {
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit().remove(PREF_TAG)
                                                 .commit();
        }
    }

    private static Key storedKey() throws GeneralSecurityException, IOException
    {
        final KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        return store.getKey(ALIAS, null);
    }

    private static void delete()
    {
        try
        {
            final KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            store.deleteEntry(ALIAS);
        }
        catch (Exception e)
        {
            Log.i(TAG, "delete:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * The key: AES-256-GCM in the Android Keystore, for every use only after strong biometrics (Android 11 and later:
     * setUserAuthenticationParameters(0, BIOMETRIC_STRONG); Android 9 and 10: authentication required with no
     * validity period, which only a biometric CryptoObject meets), invalidated by a new enrolment.
     */
    @SuppressWarnings("deprecation")
    private static void generate() throws Exception
    {
        final KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
        }
        final KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(spec.build());
        generator.generateKey();
    }
}
