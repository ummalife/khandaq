package com.zoffcc.applications.trifa;

import org.khandaq.messenger.BuildConfig;

import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.VisibleForTesting;
import androidx.preference.PreferenceManager;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import static com.zoffcc.applications.trifa.MainActivity.MAIN_DB_NAME;
import static com.zoffcc.applications.trifa.TRIFAGlobals.PREF__DB_secrect_key__user_hash;

/**
 * Stores auto-generated DB keys in Android Keystore instead of plaintext prefs.
 */
public final class DbSecretKeyStorage
{
    private static final String TAG = "trifa.DbSecretKeyStorage";
    /**
     * KHANDAQ (04.12.2026): the repair of the key material after an app update (repairAfterAppUpgrade), on its thread
     * (onApplicationStart); null while none ran in this process. Every way into the key waits for it.
     */
    private static volatile CountDownLatch upgradeRepair = null;
    private static volatile Thread upgradeRepairThread = null;
    /** How long a way into the key waits for the repair at most; it goes on after that, as it did before. */
    private static final long UPGRADE_REPAIR_WAIT_S = 30;
    /** The thread the last repair ran on, for the tests. */
    @VisibleForTesting
    static volatile Thread lastUpgradeRepairThread = null;
    private static final String PREFS_AUTO_KEY = "DB_secrect_key";
    private static final String PREFS_MIGRATED = "DB_secrect_key_keystore_migrated";
    private static final String KEYSTORE_ALIAS = "khandaq_db_auto_key";
    private static final String PREFS_ENC_BLOB = "DB_secrect_key_enc";
    private static final String PREFS_ENC_IV = "DB_secrect_key_iv";
    private static final String PREFS_AUTO_KEY_LEGACY_BACKUP = "DB_secrect_key_legacy_backup";
    private static final String PREFS_LAST_WORKING_ENC = "DB_last_working_key_enc";
    private static final String PREFS_LAST_WORKING_IV = "DB_last_working_key_iv";
    private static final String PREFS_INSTALLED_VERSION_CODE = "khandaq_installed_version_code";
    /**
     * KHANDAQ (redesign stage 4, E20): the profile's name for the sign-in page, which shows it before
     * the encrypted database is open. Written while the profile is open, removed with the profile.
     */
    static final String PREFS_PROFILE_NAME = "khandaq_profile_name";
    private static final String KEYSTORE_LAST_WORKING_ALIAS = "khandaq_db_last_working_key";

    // KHANDAQ (security NEW-3): the recovery backup is no longer stored in plaintext. It is encrypted
    // with a DEVICE-BOUND key derived from ANDROID_ID (PBKDF2), which survives the TEE/Keystore being
    // invalidated on app upgrade — so DB-key recovery still works — yet a stolen prefs file alone (no
    // device / ANDROID_ID) no longer yields the key.
    private static final String PREFS_DEVICE_BACKUP_ENC = "DB_secrect_key_devbk_enc";
    private static final String PREFS_DEVICE_BACKUP_IV = "DB_secrect_key_devbk_iv";
    private static final byte[] DEVICE_BACKUP_SALT =
            "khandaq.db.devicebackup.v1".getBytes(StandardCharsets.UTF_8);

    /**
     * KHANDAQ (task 18, A7): the database key of this profile was the automatic one when the main space went to level
     * 2. Plain, and no secret: it keeps the profile what it was (prefersManualPasswordUnlock) once the copies of the
     * key are gone, and says what to write again when the space comes back to level 1.
     */
    static final String PREFS_LEVEL2_AUTO_KEY = "DB_level2_auto_key";

    private DbSecretKeyStorage()
    {
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the preferences that are the profile's own key records:
     * every copy of its database key, the salt of its password, what level 2 keeps of it, the state of a change of its
     * password under way, and its name. A profile set aside takes them with it (KeptProfiles) and gets them back when
     * it is opened again; the next profile starts without them, as after a delete.
     */
    static String[] profilePrefs()
    {
        return new String[]{PREFS_AUTO_KEY, PREFS_MIGRATED, PREFS_ENC_BLOB, PREFS_ENC_IV, PREFS_AUTO_KEY_LEGACY_BACKUP,
                            PREFS_LAST_WORKING_ENC, PREFS_LAST_WORKING_IV, PREFS_DEVICE_BACKUP_ENC,
                            PREFS_DEVICE_BACKUP_IV, "DB_secret_salt", PREFS_PROFILE_NAME, PREFS_LEVEL2_AUTO_KEY,
                            PREFS_REKEY_OLD_ENC, PREFS_REKEY_OLD_IV, PREFS_REKEY_NEW_ENC, PREFS_REKEY_NEW_IV,
                            PREFS_REKEY_SALT, PREFS_REKEY_PREV_SALT, PREFS_REKEY_PENDING, PREFS_REKEY_ABORTED};
    }

    /**
     * KHANDAQ (task 18, A7; docs/DESIGN-spaces.md 5.1, 5.6): at level 2 no copy of the database key is kept on the
     * device so that the profile opens without the PIN: none is written, and those there go (dropDeviceCopies). The key
     * is then only in key.bin, under the main space's SK, and in memory while the profile is open.
     */
    static boolean deviceCopiesForbidden(final Context context)
    {
        // KHANDAQ (task 18, A9; 5.1): the second space's secret is only in its key.bin, always.
        if (Spaces.secondLive())
        {
            return true;
        }
        return context != null && AppLockHelper.vaultOn && AppLockHelper.lockSession(context).levelTwo();
    }

    /**
     * The copies of the database key this device keeps taken away (the move to level 2, once key.bin holds it): the
     * automatic key and its device backup, the last key that worked, and the Keystore keys that wrapped them.
     */
    static void dropDeviceCopies(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return;
        }
        // The profile without a password of its own: its key was the automatic one (prefersManualPasswordUnlock).
        final boolean auto = !prefersManualPasswordUnlock(context);
        clearAutoGeneratedKey(context);
        final SharedPreferences.Editor edit = PreferenceManager.getDefaultSharedPreferences(context).edit()
                .remove(PREFS_LAST_WORKING_ENC)
                .remove(PREFS_LAST_WORKING_IV);
        if (auto)
        {
            edit.putBoolean(PREFS_LEVEL2_AUTO_KEY, true);
        }
        edit.commit();
        // KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the keys of the Keystore stay while a profile is set
        // aside (KeptProfiles): its copies of the key are wrapped with them, and they are its way back in. This
        // profile's copies are gone above either way.
        if (KeptProfiles.any(context))
        {
            return;
        }
        for (final String alias : new String[]{KEYSTORE_ALIAS, KEYSTORE_LAST_WORKING_ALIAS})
        {
            try
            {
                final java.security.KeyStore store = java.security.KeyStore.getInstance("AndroidKeyStore");
                store.load(null);
                store.deleteEntry(alias);
            }
            catch (Exception e)
            {
                Log.w(TAG, "dropDeviceCopies: " + alias + ": " + e.getClass().getSimpleName());
            }
        }
    }

    /**
     * The copies of the database key written again, on the way back to level 1, while key.bin still holds it: the last
     * key that worked, and the automatic key where the profile had one. Only when it returns true may key.bin go: the
     * automatic key reads back as dbSecretKey, or the profile has a password, which opens it whatever the copies.
     */
    static synchronized boolean restoreDeviceCopies(final Context context, final String dbSecretKey)
    {
        awaitUpgradeRepair();
        if (context == null || TextUtils.isEmpty(dbSecretKey))
        {
            return false;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final boolean auto = prefs.getBoolean(PREFS_LEVEL2_AUTO_KEY, false);
        final boolean held;
        restoringCopies = true;
        try
        {
            if (auto)
            {
                writeAutoGeneratedKey(context, dbSecretKey);
            }
            writeLastWorkingDbSecretKey(context, dbSecretKey);
            held = !auto || holdsCopy(context, dbSecretKey);
        }
        finally
        {
            restoringCopies = false;
        }
        if (!held)
        {
            Log.w(TAG, "restoreDeviceCopies: no copy reads back; key.bin stays");
            return false;
        }
        prefs.edit().remove(PREFS_LEVEL2_AUTO_KEY).commit();
        return true;
    }

    /** Whether a copy this device keeps reads back as key: the automatic key, its backup, the last key that worked. */
    static boolean holdsCopy(final Context context, final String key)
    {
        return !TextUtils.isEmpty(key)
               && (key.equals(loadAutoGeneratedKey(context)) || key.equals(readDeviceBackup(context))
                   || key.equals(loadLastWorkingDbSecretKey(context)));
    }

    /** True while restoreDeviceCopies writes the copies of the way back to level 1, key.bin still there. */
    private static volatile boolean restoringCopies = false;

    private static SecretKey deviceBackupKey(final Context context) throws Exception
    {
        String androidId = android.provider.Settings.Secure.getString(
                context.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        if (androidId == null)
        {
            androidId = "";
        }
        final String material = androidId + ":" + context.getPackageName();
        final javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(
                material.toCharArray(), DEVICE_BACKUP_SALT, 50_000, 256);
        final javax.crypto.SecretKeyFactory skf =
                javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        final byte[] derived = skf.generateSecret(spec).getEncoded();
        return new javax.crypto.spec.SecretKeySpec(derived, "AES");
    }

    /** Store the recovery backup encrypted with the device-bound key, dropping any plaintext copy. */
    private static void storeDeviceBackup(final Context context, final String key)
    {
        if (context == null || TextUtils.isEmpty(key) || (!restoringCopies && deviceCopiesForbidden(context)))
        {
            return;
        }
        try
        {
            final SecretKey k = deviceBackupKey(context);
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, k);
            final byte[] iv = cipher.getIV();
            final byte[] enc = cipher.doFinal(key.getBytes(StandardCharsets.UTF_8));
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .putString(PREFS_DEVICE_BACKUP_ENC, Base64.encodeToString(enc, Base64.NO_WRAP))
                    .putString(PREFS_DEVICE_BACKUP_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .remove(PREFS_AUTO_KEY_LEGACY_BACKUP)   // never keep a plaintext copy
                    .commit();
        }
        catch (Exception e)
        {
            Log.w(TAG, "storeDeviceBackup failed: " + e.getMessage());
        }
    }

    /** Read the device-encrypted recovery backup; transparently migrates any old plaintext copy. */
    private static String readDeviceBackup(final Context context)
    {
        if (context == null)
        {
            return null;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        // One-time migration: an older build stored the backup in plaintext — re-encrypt + wipe it.
        final String plain = prefs.getString(PREFS_AUTO_KEY_LEGACY_BACKUP, null);
        if (!TextUtils.isEmpty(plain))
        {
            storeDeviceBackup(context, plain);
        }

        try
        {
            final String enc = prefs.getString(PREFS_DEVICE_BACKUP_ENC, null);
            final String ivB64 = prefs.getString(PREFS_DEVICE_BACKUP_IV, null);
            if (enc == null || ivB64 == null)
            {
                return plain;
            }
            final SecretKey k = deviceBackupKey(context);
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, k,
                    new GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            Log.w(TAG, "readDeviceBackup failed: " + e.getMessage());
            return plain;
        }
    }

    static void saveAutoGeneratedKey(final Context context, final String plaintextKey)
    {
        awaitUpgradeRepair();
        if (deviceCopiesForbidden(context))
        {
            // Level 2 (task 18, A7): the key lives in key.bin and in memory only.
            Log.i(TAG, "saveAutoGeneratedKey: level 2, no device copy");
            return;
        }
        writeAutoGeneratedKey(context, plaintextKey);
    }

    private static void writeAutoGeneratedKey(final Context context, final String plaintextKey)
    {
        awaitUpgradeRepair();
        if (context == null || plaintextKey == null || plaintextKey.isEmpty())
        {
            return;
        }

        try
        {
            final SecretKey secretKey = getOrCreateKey();
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);
            final byte[] iv = cipher.getIV();
            final byte[] encrypted = cipher.doFinal(plaintextKey.getBytes(StandardCharsets.UTF_8));

            final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            prefs.edit()
                    .putString(PREFS_ENC_BLOB, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .putString(PREFS_ENC_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .putBoolean(PREFS_MIGRATED, true)
                    .remove(PREFS_AUTO_KEY)
                    .commit();

            // Recovery backup for when the Keystore key is invalidated on upgrade — encrypted, not plaintext.
            storeDeviceBackup(context, plaintextKey);
        }
        catch (Throwable e)
        {
            // Keystore unavailable on this device: keep only a device-encrypted backup, never plaintext.
            //
            // KHANDAQ (re-audit 2026-08-21): Throwable, not Exception. The version guard in
            // getOrCreateKey now prevents the NoClassDefFoundError this was missing, but the cost of
            // being wrong here is not a failed function — it is a user who can never open their
            // profile again. In that trade, swallowing an Error and writing the device-encrypted
            // backup beats propagating it. Same choice already made at the Throwable catch below.
            Log.w(TAG, "keystore save failed, using device-encrypted backup: " + e);
            storeDeviceBackup(context, plaintextKey);
        }
    }

    static String loadAutoGeneratedKey(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return null;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        migratePlaintextToKeystore(context, prefs);

        try
        {
            final String enc = prefs.getString(PREFS_ENC_BLOB, null);
            final String ivB64 = prefs.getString(PREFS_ENC_IV, null);
            if (enc == null || ivB64 == null)
            {
                return prefs.getString(PREFS_AUTO_KEY, null);
            }

            final SecretKey secretKey = getOrCreateKey();
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey,
                    new GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)));
            final byte[] plain = cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP));
            final String key = new String(plain, StandardCharsets.UTF_8);
            // KHANDAQ (#12): keep a keystore-INDEPENDENT recovery backup fresh on every successful load.
            // Some OEMs (notably MIUI/Xiaomi) drop AndroidKeyStore keys on reboot/OS update; without a
            // backup written on a normal launch (this path) such a device can no longer decrypt the
            // keystore blob and the user is permanently locked out at the password screen.
            // storeDeviceBackup() encrypts with a device-bound key (ANDROID_ID), never plaintext.
            // Write-once (only if missing) so we don't pay PBKDF2 on every launch.
            if (prefs.getString(PREFS_DEVICE_BACKUP_ENC, null) == null)
            {
                storeDeviceBackup(context, key);
            }
            return key;
        }
        catch (Throwable e)
        {
            // Throwable for the same reason as the save path above: a locked-out profile is worse
            // than a swallowed Error, and the fallbacks below are the designed recovery.
            Log.w(TAG, "keystore load failed: " + e);
            final String legacy = prefs.getString(PREFS_AUTO_KEY, null);
            if (!TextUtils.isEmpty(legacy))
            {
                return legacy;
            }
            return readDeviceBackup(context);
        }
    }

    private static void migratePlaintextToKeystore(final Context context, final SharedPreferences prefs)
    {
        if (prefs.getBoolean(PREFS_MIGRATED, false))
        {
            return;
        }

        final String legacy = prefs.getString(PREFS_AUTO_KEY, null);
        if (legacy != null && !legacy.isEmpty())
        {
            saveAutoGeneratedKey(context, legacy);
        }
    }

    static void clearAutoGeneratedKey(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit()
                .remove(PREFS_AUTO_KEY)
                .remove(PREFS_ENC_BLOB)
                .remove(PREFS_ENC_IV)
                .remove(PREFS_MIGRATED)
                .remove(PREFS_AUTO_KEY_LEGACY_BACKUP)
                .remove(PREFS_DEVICE_BACKUP_ENC)
                .remove(PREFS_DEVICE_BACKUP_IV)
                .commit();
    }

    static boolean hasAutoGeneratedKeyStored(final Context context)
    {
        return !TextUtils.isEmpty(loadAutoGeneratedKey(context));
    }

    /** True when the user chose a manual password instead of skip/auto-key mode. */
    static boolean prefersManualPasswordUnlock(final Context context)
    {
        if (context == null)
        {
            return false;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (prefs.contains("DB_secret_salt"))
        {
            return true;
        }
        if (prefs.getBoolean(PREFS_LEVEL2_AUTO_KEY, false))
        {
            // Level 2 (task 18, A7): the automatic key went into key.bin; the profile has no password still.
            return false;
        }

        return prefs.getBoolean("PW_SET_SCREEN_DONE", false)
                && !hasAutoGeneratedKeyStored(context);
    }

    private static SecretKey getOrCreateKey() throws Exception
    {
        return getOrCreateKey(KEYSTORE_ALIAS);
    }

    private static SecretKey getOrCreateKey(final String alias) throws Exception
    {
        // KHANDAQ (re-audit 2026-08-21, found by turning release lint back on): this method uses
        // KeyGenParameterSpec and KeyProperties, both API 23, while the app ships with
        // minSdkVersion 21. There was no version check anywhere in this file.
        //
        // That is not a lint nitpick, it is a crash. On Android 5.0/5.1 resolving those classes
        // throws NoClassDefFoundError — an Error, not an Exception — so the `catch (Exception e)`
        // in both callers does NOT catch it, and the app dies at the moment it saves or loads the
        // database key: profile creation and unlock.
        //
        // The fallback those callers implement is already the right one ("Keystore unavailable on
        // this device: keep only a device-encrypted backup, never plaintext"). It simply never ran.
        // Throwing an ordinary exception here hands control to it, which is what the design intended
        // all along — and it is also what makes the 21 NewApi errors go away honestly rather than by
        // being silenced.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M)
        {
            throw new UnsupportedOperationException(
                    "AndroidKeyStore AES keys need API 23; this device is API " + Build.VERSION.SDK_INT);
        }

        final KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);

        if (!ks.containsAlias(alias))
        {
            final KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            final KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build();
            kg.init(spec);
            kg.generateKey();
        }

        return (SecretKey) ks.getKey(alias, null);
    }

    /** PBKDF2 with per-device salt; legacy SHA-256 remains for migration. */
    static String deriveManualPasswordHash(final Context context, final String password) throws Exception
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String saltB64 = prefs.getString("DB_secret_salt", null);

        if (saltB64 == null)
        {
            saltB64 = generateSaltB64();
            prefs.edit().putString("DB_secret_salt", saltB64).commit();
        }

        return deriveManualPasswordHashWithSalt(password, saltB64);
    }

    /**
     * KHANDAQ (#10 change password): pure PBKDF2 derivation with an explicit salt and NO side
     * effects. deriveManualPasswordHash() persists a missing salt immediately, which flips
     * prefersManualPasswordUnlock() — deadly if a password change is aborted before the rekey.
     * The change-password flow derives with a candidate salt and only commits it on success.
     */
    static String deriveManualPasswordHashWithSalt(final String password, final String saltB64) throws Exception
    {
        final byte[] salt = Base64.decode(saltB64, Base64.NO_WRAP);
        final javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(
                password.toCharArray(), salt, 120_000, 256);
        final javax.crypto.SecretKeyFactory skf =
                javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        final byte[] derived = skf.generateSecret(spec).getEncoded();
        return TrifaSetPatternActivity.bytesToString(derived);
    }

    static String generateSaltB64()
    {
        final byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return Base64.encodeToString(salt, Base64.NO_WRAP);
    }

    static void onApplicationStart(final Context context)
    {
        // KHANDAQ (task 18, A9): the second space keeps no key here; its secret came from its key.bin.
        if (context == null || Spaces.secondLive())
        {
            return;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final int previousVersion = prefs.getInt(PREFS_INSTALLED_VERSION_CODE, 0);
        final int currentVersion = BuildConfig.VERSION_CODE;

        if (previousVersion > 0 && currentVersion > previousVersion)
        {
            Log.i(TAG, "app upgrade detected: " + previousVersion + " -> " + currentVersion);
            // KHANDAQ (04.12.2026): the repair calls the Android Keystore, which on a busy device kept the main thread
            // past the start of the app ("failed to complete startup", 0.2.98 and 0.2.100). It runs on a thread of its
            // own; every way into the key waits for it (awaitUpgradeRepair), the start screen off the main thread.
            final Context app = (context.getApplicationContext() != null) ? context.getApplicationContext() : context;
            final CountDownLatch repair = new CountDownLatch(1);
            final Thread thread = new Thread(() -> {
                lastUpgradeRepairThread = Thread.currentThread();
                try
                {
                    repairAfterUpgradeOnce(app, prefs);
                }
                finally
                {
                    // The version moves on when the repair ended, as before: at most one try per update, and
                    // another only if the process died during it.
                    prefs.edit().putInt(PREFS_INSTALLED_VERSION_CODE, currentVersion).commit();
                    repair.countDown();
                }
            }, "kq-key-repair");
            upgradeRepairThread = thread;
            upgradeRepair = repair;
            thread.start();
            return;
        }

        // Without an update nothing waits: the version code is noted, as before.
        if (previousVersion != currentVersion)
        {
            prefs.edit().putInt(PREFS_INSTALLED_VERSION_CODE, currentVersion).commit();
        }
    }

    /**
     * KHANDAQ (04.12.2026): an update's repair of the key material runs in this process now
     * (onApplicationStart, on a thread of its own), until it ends.
     */
    static boolean upgradeRepairPending()
    {
        final CountDownLatch repair = upgradeRepair;
        return (repair != null) && (repair.getCount() > 0);
    }

    /**
     * KHANDAQ (04.12.2026): waits until an update's repair of the key material ended, at most UPGRADE_REPAIR_WAIT_S,
     * so that nothing reads or writes the key half repaired. The repair's own calls go on at once.
     */
    static void awaitUpgradeRepair()
    {
        final CountDownLatch repair = upgradeRepair;
        if ((repair == null) || (Thread.currentThread() == upgradeRepairThread))
        {
            return;
        }
        try
        {
            if (!repair.await(UPGRADE_REPAIR_WAIT_S, TimeUnit.SECONDS))
            {
                Log.w(TAG, "upgrade repair still running after " + UPGRADE_REPAIR_WAIT_S + " s: going on");
            }
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    private static void repairAfterUpgradeOnce(final Context context, final SharedPreferences prefs)
    {
        try
        {
            repairAfterAppUpgrade(context, prefs);
        }
        catch (Throwable t)
        {
            // KHANDAQ (crash-on-launch guard): the upgrade repair is BEST-EFFORT. On some
            // devices the Android Keystore or the encrypted device-backup file can throw after
            // an OS/app update (invalidated/rotated key, KeyStoreException/ProviderException,
            // I/O). It starts from MainApplication.onCreate, before the app-wide
            // UncaughtExceptionHandler is armed, and an unguarded throw ended the app at its start
            // (the silent "splash -> won't open after update"). Swallow it: the real DB secret key
            // still resolves later through the normal unlock/heal path, so losing this one repair
            // pass is non-fatal.
            Log.i(TAG, "repairAfterAppUpgrade failed (non-fatal): " + t.getMessage());
        }
    }

    private static void repairAfterAppUpgrade(final Context context, final SharedPreferences prefs)
    {
        final String existingBackup = readDeviceBackup(context);
        final String autoKey = prefs.getString(PREFS_AUTO_KEY, null);
        if (TextUtils.isEmpty(existingBackup) && !TextUtils.isEmpty(autoKey))
        {
            storeDeviceBackup(context, autoKey);
        }

        final String loadedKey = loadAutoGeneratedKey(context);
        if (TextUtils.isEmpty(existingBackup) && !TextUtils.isEmpty(loadedKey))
        {
            storeDeviceBackup(context, loadedKey);
        }

        if (hasExistingUserDatabase(context))
        {
            final String resolved = resolveDbSecretKey(context);
            if (!TextUtils.isEmpty(resolved))
            {
                persistLastWorkingDbSecretKey(context, resolved);
                if (TextUtils.isEmpty(readDeviceBackup(context))
                        && !prefs.contains("DB_secret_salt"))
                {
                    storeDeviceBackup(context, resolved);
                }
            }
        }
    }

    static boolean hasExistingUserDatabase(final Context context)
    {
        if (context == null)
        {
            return false;
        }

        final String dbPath = context.getDir("dbs", Context.MODE_PRIVATE).getAbsolutePath()
                + "/" + MAIN_DB_NAME;
        final File dbFile = new File(dbPath);
        return dbFile.isFile() && dbFile.length() > 512;
    }

    /**
     * KHANDAQ (Профиль → Детали → Удалить профиль): erase the encrypted user DB and ALL key
     * material. MUST run in a fresh process, before the DB/VFS is opened — see
     * {@link StartMainActivityWrapper} which calls this when the pending-wipe flag is set.
     */
    static void wipeUserProfile(final Context context)
    {
        awaitUpgradeRepair();
        // KHANDAQ (task 18, A9): never from inside the second space, whose way out is Delete this space (13.3).
        if (context == null || Spaces.secondLive())
        {
            return;
        }
        // 1) delete the encrypted DB directory (main.db, files.db, -wal, -journal, ...)
        try
        {
            deleteRecursive(context, context.getDir("dbs", Context.MODE_PRIVATE));
        }
        catch (Exception ignored)
        {
        }
        // 1b) KHANDAQ (redesign stage 4): the rest of the profile. The encrypted file store
        // (app_vfs/files.db) and the Tox save (files/savedata.tox) stayed behind, sealed with the old
        // key, so the new profile that "Forgot the password?" and Delete profile lead to could not
        // start: the store failed to mount and the app stopped on Wrong Credentials (reproduced on
        // emulator-5580, 12.11.2026). The save goes with its parked and rekey copies, and the
        // plaintext copies of files opened from the store go with the cache.
        try
        {
            deleteRecursive(context, context.getDir("vfs", Context.MODE_PRIVATE));
        }
        catch (Exception ignored)
        {
        }
        deleteToxSaves(context, context.getFilesDir());
        // KHANDAQ (testers' ideas, 0.2.67): a photo of the first launch still waiting for the profile.
        deleteRecursive(context, AirFirstPhoto.file(context));
        deleteChildren(context, context.getCacheDir());
        try
        {
            final File external = context.getExternalFilesDir(null);
            if (external != null)
            {
                deleteRecursive(context, new File(external, "tmpdir"));
                deleteRecursive(context, new File(external, "vfs_export"));
                // KHANDAQ (G-32): what an earlier export of all files left, its plain save with it. Only the next
                // such export swept it, and its screen is gone. Never at the start: the person may have made it to
                // take it away.
                deleteRecursive(context, new File(external, "fullexport"));
            }
        }
        catch (Exception ignored)
        {
        }
        clearPendingRekey(context);
        // KHANDAQ (PRF-02): a restore staged for the next start goes with the profile (its database and store went
        // with the folders above).
        try
        {
            deleteRecursive(context, context.getDir("restore", Context.MODE_PRIVATE));
        }
        catch (Exception ignored)
        {
        }
        // 2) clear all stored key material + the onboarding gate from default prefs
        try
        {
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .remove(PREFS_AUTO_KEY)
                    .remove(PREFS_MIGRATED)
                    .remove(PREFS_ENC_BLOB)
                    .remove(PREFS_ENC_IV)
                    .remove(PREFS_AUTO_KEY_LEGACY_BACKUP)
                    .remove(PREFS_LAST_WORKING_ENC)
                    .remove(PREFS_LAST_WORKING_IV)
                    .remove(PREFS_DEVICE_BACKUP_ENC)
                    .remove(PREFS_DEVICE_BACKUP_IV)
                    .remove(PREFS_SESSION_LOGGED_IN)
                    // KHANDAQ (redesign stage 4): the password salt and the identity anchor belonged to
                    // the deleted profile. A kept salt made a new profile without a password count as
                    // one with a password (prefersManualPasswordUnlock); a kept anchor made the new
                    // identity look like a lost one (MainActivity.accept_loaded_identity).
                    .remove("DB_secret_salt")
                    .remove("kq_own_tox_pubkey")
                    .remove("kq_identity_block_count")
                    .remove(MainActivity.PREF_IDENTITY_REANCHOR_ONCE)
                    .remove(CreateProfileActivity.PREF_ONBOARDING_DISPLAY_NAME)
                    .remove(AirFirstPhoto.PREF_PENDING)
                    .remove(PREFS_PROFILE_NAME)
                    // KHANDAQ (docs/KEEP-HISTORY.md, level F, 02.01.2027): two more of the profile's own records, which
                    // a set aside takes with it (KeptProfiles.carried) and a delete left. The next profile read them
                    // as its own: back from level 2, one with a password got an automatic key (restoreDeviceCopies),
                    // and a start said once that a change of the password had stopped (consumeRekeyAbortedFlag).
                    .remove(PREFS_LEVEL2_AUTO_KEY)
                    .remove(PREFS_REKEY_ABORTED)
                    // The app lock guarded the deleted profile. Kept, it locked the new profile behind a
                    // PIN that whoever made it may not know, and the PIN screen has no way out.
                    .remove(AppLockHelper.PREF_ENABLED)
                    .remove(AppLockHelper.PREF_PIN_HASH)
                    .remove(AppLockHelper.PREF_PIN_SALT)
                    .remove(AppLockHelper.PREF_ERASE_AFTER_TEN)
                    // The note that the deleted profile's files did not open (stage 5).
                    .remove(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED)
                    // KHANDAQ (docs/KEEP-HISTORY.md, H1b): the mark of an import over the deleted profile whose chats
                    // no start loaded yet (ImportHold): it holds no chat of the next profile.
                    .remove(ImportHold.PREF)
                    // KHANDAQ (docs/KEEP-HISTORY.md, H1c): and what stands beside it (ImportLeftovers).
                    .remove(ImportHold.KEY_BEFORE)
                    .remove(ImportHold.SWEPT)
                    // KHANDAQ (docs/KEEP-HISTORY.md, W8b): and the state of its swap (ImportSwap); its files are
                    // savedata.tox files, which go below.
                    .remove(ImportSwap.PREF)
                    .putBoolean("PW_SET_SCREEN_DONE", false)
                    .commit();
        }
        catch (Exception ignored)
        {
        }
        // 2a) KHANDAQ (task 18, A11): the lock vault guarded the deleted profile too, and at level 2 its key.bin held the
        // profile's only key: kept, it made the next profile count as one at level 2 (deviceCopiesForbidden). The lock
        // goes whole, with its keys. And the photos chosen as chat wallpapers (task 16, stage 3, part 3), which live
        // outside the profile's folders, in noBackupFilesDir/wallpapers (KqPhotoFolder).
        try
        {
            AppLockHelper.eraseLock(context);
        }
        catch (Exception ignored)
        {
        }
        deleteRecursive(context, new File(context.getNoBackupFilesDir(), KqPhotoFolder.WALLPAPERS));
        // KHANDAQ (23.12.2026; docs/DESIGN-spaces.md 13.3): the vault took the second space's slots with it, so its PIN
        // and its recovery key open nothing any more and nothing reaches its folders: they go too, as with Erase
        // everything. Nothing without the switch, as the lock's own erase of the second space (LockSession).
        if (Spaces.spacesOn)
        {
            try
            {
                SpaceKeeper.eraseAll(context);
            }
            catch (Exception ignored)
            {
            }
        }
        // 2b) KHANDAQ (0.2.64): the push previews of the deleted profile: its master key, so that no K its contacts
        // were given opens anything any more, the keys they gave it, and the rest of what previews keep.
        try
        {
            PushPreviewStore.wipeAll(context);
        }
        catch (Exception ignored)
        {
        }
        // 2c) KHANDAQ (docs/KEEP-HISTORY.md, H1b): what the deleted profile left of its chats outside the database, all
        // a set aside takes with a profile (KeptProfiles): the pins of its chats and of its messages, and the state of
        // its chats (the stars, the places, the circles played, what its groups show a new member, their hidden lists
        // and their moderation); a profile set aside keeps its own in its profile.json. And the notification channels
        // of the chats with a sound of their own, which carry the names of the chats (SoundChannels).
        try
        {
            KeptProfiles.forgetChats(context);
        }
        catch (Exception ignored)
        {
        }
        try
        {
            SoundChannels.chatsGone(context.getSystemService(NotificationManager.class));
        }
        catch (Exception ignored)
        {
        }
        // 2d) KHANDAQ (docs/KEEP-HISTORY.md, H1c): the notifications of the main space it showed, the names of its
        // chats and the words of their messages in them (the second space's stay); the crash files, whose log of the
        // app's process named its contacts and which are marked with no profile; and the plain copies of the files it
        // sent (outgoing), which its messages point to, unless a profile is set aside: the copies of what that one
        // sent are in the same folder. Erase everything deletes those profiles first, and the copies whatever is left
        // of them (AppLockHelper.finishErase).
        SpaceNotifications.removeMainSpace(context);
        try
        {
            for (final File crashes : CrashReportFiles.dirs(context))
            {
                deleteRecursive(context, crashes);
            }
        }
        catch (Exception ignored)
        {
        }
        if (!KeptProfiles.any(context))
        {
            deleteOutgoingCopies(context);
        }
        // 3) drop the Android Keystore aliases used to wrap the DB key
        // KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): not while a profile is set aside (KeptProfiles): its
        // copies of the key are wrapped with the same keys, and they are its way back in. Erase everything deletes
        // the profiles set aside first (AppLockHelper.finishErase), so the keys go with the last of them.
        if (!KeptProfiles.any(context))
        {
            try
            {
                final KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                if (ks.containsAlias(KEYSTORE_ALIAS))
                {
                    ks.deleteEntry(KEYSTORE_ALIAS);
                }
                if (ks.containsAlias(KEYSTORE_LAST_WORKING_ALIAS))
                {
                    ks.deleteEntry(KEYSTORE_LAST_WORKING_ALIAS);
                }
            }
            catch (Exception ignored)
            {
            }
        }
        // 4) reset the in-memory password hash global
        try
        {
            PREF__DB_secrect_key__user_hash = "";
        }
        catch (Exception ignored)
        {
        }
    }

    /** The Tox save of the profile with the copies MainActivity parks and DbRekeyHelper stages. */
    private static void deleteToxSaves(final Context context, final File filesDir)
    {
        // KHANDAQ (22.12.2026): only a folder of the app's own (DeleteGuard).
        final File[] files = (filesDir == null) || !DeleteGuard.allows(context, filesDir) ? null : filesDir.listFiles();
        if (files == null)
        {
            return;
        }
        for (final File f : files)
        {
            if (f.getName().startsWith("savedata.tox"))
            {
                deleteRecursive(context, f);
            }
        }
    }

    private static void deleteChildren(final Context context, final File dir)
    {
        DeleteGuard.emptyFolder(context, dir, null);
    }

    /** KHANDAQ (22.12.2026): with all it holds, through no link, inside the app's folders only (DeleteGuard). */
    private static void deleteRecursive(final Context context, final File f)
    {
        DeleteGuard.deleteTree(context, f);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): the plain copies of the files sent, each in a folder of its own under
     * outgoing in the external files (HelperFiletransfer.claim_outgoing_copy), with that folder.
     */
    static void deleteOutgoingCopies(final Context context)
    {
        try
        {
            final File external = context.getExternalFilesDir(null);
            if (external != null)
            {
                deleteRecursive(context, new File(external, "outgoing"));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    static void persistLastWorkingDbSecretKey(final Context context, final String dbSecretKey)
    {
        awaitUpgradeRepair();
        if (deviceCopiesForbidden(context))
        {
            // Level 2 (task 18, A7): the key lives in key.bin and in memory only.
            return;
        }
        writeLastWorkingDbSecretKey(context, dbSecretKey);
    }

    private static void writeLastWorkingDbSecretKey(final Context context, final String dbSecretKey)
    {
        awaitUpgradeRepair();
        if (context == null || TextUtils.isEmpty(dbSecretKey))
        {
            return;
        }

        try
        {
            final SecretKey secretKey = getOrCreateKey(KEYSTORE_LAST_WORKING_ALIAS);
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);
            final byte[] iv = cipher.getIV();
            final byte[] encrypted = cipher.doFinal(dbSecretKey.getBytes(StandardCharsets.UTF_8));

            PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .putString(PREFS_LAST_WORKING_ENC, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .putString(PREFS_LAST_WORKING_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .commit();
        }
        catch (Exception e)
        {
            Log.w(TAG, "persistLastWorkingDbSecretKey failed: " + e.getMessage());
        }
    }

    /**
     * KHANDAQ (#28): after restoring a password backup, make the backup's DB key the one the app
     * uses going forward. Writes it to every store {@link #resolveDbSecretKey} consults — the
     * primary Keystore blob + ANDROID_ID device backup ({@link #saveAutoGeneratedKey}) and the
     * last-working slot — re-wrapped for THIS device. Must run BEFORE the restored SQLCipher DB /
     * IOCipher VFS are first opened, otherwise a fresh auto key would be generated and the restored
     * data could never be decrypted. The candidate probe in resolveDbSecretKey tolerates a stale
     * user-password hash (it simply fails to open the restored DB and falls through to this key).
     */
    static void persistRestoredDbSecretKey(final Context context, final String dbSecretKey)
    {
        awaitUpgradeRepair();
        if (context == null || TextUtils.isEmpty(dbSecretKey))
        {
            return;
        }
        saveAutoGeneratedKey(context, dbSecretKey);
        persistLastWorkingDbSecretKey(context, dbSecretKey);
        MainActivity.PREF__DB_secrect_key = dbSecretKey;
    }

    // ---------------------------------------------------------------------------------------------
    // KHANDAQ (#10 change password): staging slot for a pending DB rekey. The old + new passphrases
    // (and the salt that must be committed as DB_secret_salt on success) survive the process restart
    // Keystore-wrapped, never in plaintext, and are wiped as soon as the rekey finishes or aborts.
    // ---------------------------------------------------------------------------------------------
    private static final String KEYSTORE_REKEY_ALIAS = "khandaq_db_rekey_staging";
    private static final String PREFS_REKEY_OLD_ENC = "DB_rekey_old_enc";
    private static final String PREFS_REKEY_OLD_IV = "DB_rekey_old_iv";
    private static final String PREFS_REKEY_NEW_ENC = "DB_rekey_new_enc";
    private static final String PREFS_REKEY_NEW_IV = "DB_rekey_new_iv";
    private static final String PREFS_REKEY_SALT = "DB_rekey_staged_salt";
    // the salt that was live BEFORE staging (plaintext — a salt is not a secret; it must survive a
    // Keystore loss so an aborted rekey can restore the original unlock state exactly)
    private static final String PREFS_REKEY_PREV_SALT = "DB_rekey_prev_salt";
    private static final String REKEY_NO_PREV_SALT = "__none__";
    static final String PREFS_REKEY_PENDING = "DB_rekey_pending";
    static final String PREFS_REKEY_ABORTED = "DB_rekey_aborted";

    // ---- persisted login session (tester report: logout must stick across app close; and the app
    // must NOT re-ask the profile password after the OS kills the idle process — the app-lock PIN is
    // the idle gate, the password gates only an explicit logout) --------------------------------
    static final String PREFS_SESSION_LOGGED_IN = "DB_session_logged_in";

    /** Default TRUE: existing installs never wrote the flag; only an explicit logout clears it. */
    static boolean isSessionLoggedIn(final Context context)
    {
        if (context == null)
        {
            return true;
        }
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(PREFS_SESSION_LOGGED_IN, true);
    }

    static void setSessionLoggedIn(final Context context, final boolean loggedIn)
    {
        if (context == null)
        {
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean(PREFS_SESSION_LOGGED_IN, loggedIn).commit();
    }

    /**
     * KHANDAQ (redesign stage 4, E20): keeps the profile's name for the sign-in page, which shows it
     * (and hands it to password managers as the username) before the database is open. The name is
     * what contacts see, not a secret; it goes with the profile in wipeUserProfile.
     */
    static void rememberProfileName(final Context context, final String name)
    {
        if (context == null)
        {
            return;
        }
        final String clean = name == null ? "" : name.trim();
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (clean.isEmpty())
        {
            prefs.edit().remove(PREFS_PROFILE_NAME).apply();
        }
        else if (!clean.equals(prefs.getString(PREFS_PROFILE_NAME, null)))
        {
            prefs.edit().putString(PREFS_PROFILE_NAME, clean).apply();
        }
    }

    /** The name kept by rememberProfileName, or an empty string when there is none yet. */
    static String loadProfileName(final Context context)
    {
        if (context == null)
        {
            return "";
        }
        final String name = PreferenceManager.getDefaultSharedPreferences(context).getString(PREFS_PROFILE_NAME, "");
        return name == null ? "" : name;
    }

    // ---- KHANDAQ (rekey): file-level GCM staging for the tox savedata snapshot ----------------
    // (same Keystore staging key as the rekey passphrases; IV length-prefixed in the file)

    static boolean encryptFileWithRekeyStagingKey(final Context ctx, final java.io.File in,
                                                  final java.io.File out)
    {
        try
        {
            final byte[] plain = readAllFileBytes(in);
            final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, getOrCreateKey(KEYSTORE_REKEY_ALIAS));
            final byte[] iv = c.getIV();
            final byte[] enc = c.doFinal(plain);
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out))
            {
                fos.write(iv.length);
                fos.write(iv);
                fos.write(enc);
                fos.getFD().sync();
            }
            return out.length() > 0;
        }
        catch (Exception e)
        {
            Log.w(TAG, "encryptFileWithRekeyStagingKey failed: " + e.getMessage());
            return false;
        }
    }

    static boolean decryptFileWithRekeyStagingKey(final Context ctx, final java.io.File in,
                                                  final java.io.File out)
    {
        try
        {
            final byte[] all = readAllFileBytes(in);
            final int ivLen = all[0] & 0xff;
            final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, getOrCreateKey(KEYSTORE_REKEY_ALIAS),
                   new GCMParameterSpec(128, java.util.Arrays.copyOfRange(all, 1, 1 + ivLen)));
            final byte[] plain = c.doFinal(java.util.Arrays.copyOfRange(all, 1 + ivLen, all.length));
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out))
            {
                fos.write(plain);
                fos.getFD().sync();
            }
            return true;
        }
        catch (Exception e)
        {
            Log.w(TAG, "decryptFileWithRekeyStagingKey failed: " + e.getMessage());
            return false;
        }
    }

    private static byte[] readAllFileBytes(final java.io.File f) throws Exception
    {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f))
        {
            final byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length)
            {
                final int n = in.read(buf, off, buf.length - off);
                if (n < 0)
                {
                    throw new java.io.EOFException();
                }
                off += n;
            }
            return buf;
        }
    }

    static boolean stagePendingRekey(final Context context, final String oldKey, final String newKey,
                                     final String saltB64)
    {
        awaitUpgradeRepair();
        if (context == null || TextUtils.isEmpty(oldKey) || TextUtils.isEmpty(newKey)
            || TextUtils.isEmpty(saltB64))
        {
            return false;
        }
        try
        {
            final SecretKey secretKey = getOrCreateKey(KEYSTORE_REKEY_ALIAS);

            final Cipher c1 = Cipher.getInstance("AES/GCM/NoPadding");
            c1.init(Cipher.ENCRYPT_MODE, secretKey);
            final byte[] iv1 = c1.getIV();
            final byte[] enc1 = c1.doFinal(oldKey.getBytes(StandardCharsets.UTF_8));

            final Cipher c2 = Cipher.getInstance("AES/GCM/NoPadding");
            c2.init(Cipher.ENCRYPT_MODE, secretKey);
            final byte[] iv2 = c2.getIV();
            final byte[] enc2 = c2.doFinal(newKey.getBytes(StandardCharsets.UTF_8));

            final SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
            final String prevSalt = sp.getString("DB_secret_salt", REKEY_NO_PREV_SALT);
            sp.edit()
                    .putString(PREFS_REKEY_OLD_ENC, Base64.encodeToString(enc1, Base64.NO_WRAP))
                    .putString(PREFS_REKEY_OLD_IV, Base64.encodeToString(iv1, Base64.NO_WRAP))
                    .putString(PREFS_REKEY_NEW_ENC, Base64.encodeToString(enc2, Base64.NO_WRAP))
                    .putString(PREFS_REKEY_NEW_IV, Base64.encodeToString(iv2, Base64.NO_WRAP))
                    .putString(PREFS_REKEY_SALT, saltB64)
                    .putString(PREFS_REKEY_PREV_SALT, prevSalt)
                    .putBoolean(PREFS_REKEY_PENDING, true)
                    .commit();
            return true;
        }
        catch (Exception e)
        {
            Log.w(TAG, "stagePendingRekey failed: " + e.getMessage());
            return false;
        }
    }

    /** @return {oldKey, newKey, saltB64} or null when nothing (valid) is staged. */
    static String[] loadPendingRekey(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return null;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (!prefs.getBoolean(PREFS_REKEY_PENDING, false))
        {
            return null;
        }
        try
        {
            final String oldEnc = prefs.getString(PREFS_REKEY_OLD_ENC, null);
            final String oldIv = prefs.getString(PREFS_REKEY_OLD_IV, null);
            final String newEnc = prefs.getString(PREFS_REKEY_NEW_ENC, null);
            final String newIv = prefs.getString(PREFS_REKEY_NEW_IV, null);
            final String salt = prefs.getString(PREFS_REKEY_SALT, null);
            if (oldEnc == null || oldIv == null || newEnc == null || newIv == null || salt == null)
            {
                return null;
            }

            final SecretKey secretKey = getOrCreateKey(KEYSTORE_REKEY_ALIAS);

            final Cipher c1 = Cipher.getInstance("AES/GCM/NoPadding");
            c1.init(Cipher.DECRYPT_MODE, secretKey,
                    new GCMParameterSpec(128, Base64.decode(oldIv, Base64.NO_WRAP)));
            final String oldKey = new String(c1.doFinal(Base64.decode(oldEnc, Base64.NO_WRAP)),
                    StandardCharsets.UTF_8);

            final Cipher c2 = Cipher.getInstance("AES/GCM/NoPadding");
            c2.init(Cipher.DECRYPT_MODE, secretKey,
                    new GCMParameterSpec(128, Base64.decode(newIv, Base64.NO_WRAP)));
            final String newKey = new String(c2.doFinal(Base64.decode(newEnc, Base64.NO_WRAP)),
                    StandardCharsets.UTF_8);

            return new String[]{oldKey, newKey, salt};
        }
        catch (Exception e)
        {
            Log.w(TAG, "loadPendingRekey failed: " + e.getMessage());
            return null;
        }
    }

    static void clearPendingRekey(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .remove(PREFS_REKEY_OLD_ENC)
                .remove(PREFS_REKEY_OLD_IV)
                .remove(PREFS_REKEY_NEW_ENC)
                .remove(PREFS_REKEY_NEW_IV)
                .remove(PREFS_REKEY_SALT)
                .remove(PREFS_REKEY_PREV_SALT)
                .remove(PREFS_REKEY_PENDING)
                .commit();
        try
        {
            final KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(KEYSTORE_REKEY_ALIAS);
        }
        catch (Exception ignored)
        {
        }
    }

    // ---------------------------------------------------------------------------------------------
    // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 3.5 and 6.3): what a restore stages for the next start (the database
    // key of the backup and its Tox save) is sealed under a Keystore key of its own, never written in the clear.
    // ---------------------------------------------------------------------------------------------
    private static final String KEYSTORE_RESTORE_ALIAS = "khandaq_restore_staging";

    /** The bytes sealed for this device: the length of the nonce, the nonce, then AES-GCM's output. */
    static byte[] sealForRestore(final byte[] plain) throws java.io.IOException
    {
        try
        {
            final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, getOrCreateKey(KEYSTORE_RESTORE_ALIAS));
            final byte[] iv = c.getIV();
            final byte[] sealed = c.doFinal(plain);
            final byte[] out = new byte[1 + iv.length + sealed.length];
            out[0] = (byte) iv.length;
            System.arraycopy(iv, 0, out, 1, iv.length);
            System.arraycopy(sealed, 0, out, 1 + iv.length, sealed.length);
            return out;
        }
        catch (Exception e)
        {
            throw new java.io.IOException("seal: " + e.getClass().getSimpleName());
        }
    }

    static byte[] openForRestore(final byte[] sealed) throws java.io.IOException
    {
        try
        {
            final int ivLen = sealed[0] & 0xff;
            final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, getOrCreateKey(KEYSTORE_RESTORE_ALIAS),
                   new GCMParameterSpec(128, java.util.Arrays.copyOfRange(sealed, 1, 1 + ivLen)));
            return c.doFinal(java.util.Arrays.copyOfRange(sealed, 1 + ivLen, sealed.length));
        }
        catch (Exception e)
        {
            throw new java.io.IOException("open: " + e.getClass().getSimpleName());
        }
    }

    /**
     * KHANDAQ (#10): restore the pre-staging salt state exactly — used when an interrupted rekey is
     * rolled back after the Keystore staging became unreadable (the DBs are back on the old key, so
     * the unlock state must be the pre-change one too). The staged prev-salt survives Keystore loss
     * because a salt is not a secret and is stored plaintext.
     */
    static void restorePreRekeySalt(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final String prevSalt = prefs.getString(PREFS_REKEY_PREV_SALT, null);
        if (prevSalt == null)
        {
            return; // nothing staged — leave as-is
        }
        if (REKEY_NO_PREV_SALT.equals(prevSalt))
        {
            prefs.edit().remove("DB_secret_salt").commit();
        }
        else
        {
            prefs.edit().putString("DB_secret_salt", prevSalt).commit();
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, level G, 02.01.2027): true once the last step of a change of the password has
     * written the salt it staged. ChangePasswordActivity stages a fresh salt for every change, and DbRekeyHelper writes
     * it only in that step, after both databases opened with the new key: before it, the two differ.
     */
    static boolean stagedSaltWritten(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return false;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final String staged = prefs.getString(PREFS_REKEY_SALT, null);
        return !TextUtils.isEmpty(staged) && staged.equals(prefs.getString("DB_secret_salt", null));
    }

    static void markRekeyAborted(final Context context)
    {
        if (context == null)
        {
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean(PREFS_REKEY_ABORTED, true)
                .commit();
    }

    static String loadLastWorkingDbSecretKey(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return null;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        try
        {
            final String enc = prefs.getString(PREFS_LAST_WORKING_ENC, null);
            final String ivB64 = prefs.getString(PREFS_LAST_WORKING_IV, null);
            if (enc == null || ivB64 == null)
            {
                return null;
            }

            final SecretKey secretKey = getOrCreateKey(KEYSTORE_LAST_WORKING_ALIAS);
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey,
                    new GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)));
            final byte[] plain = cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP));
            return new String(plain, StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            Log.w(TAG, "loadLastWorkingDbSecretKey failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * KHANDAQ (task 18, A7): whether key opens this profile's database, as resolveDbSecretKey probes it. Nothing goes
     * into key.bin that does not, or the next start would find a key that opens nothing.
     */
    static boolean opensDatabase(final Context context, final String key)
    {
        if (context == null || TextUtils.isEmpty(key))
        {
            return false;
        }
        final String dbPath = context.getDir("dbs", Context.MODE_PRIVATE).getAbsolutePath() + "/" + MAIN_DB_NAME;
        return new File(dbPath).isFile() && OrmaDatabase.probeEncryptedDatabase(dbPath, key);
    }

    static String resolveDbSecretKey(final Context context)
    {
        awaitUpgradeRepair();
        final Spaces.Live second = Spaces.live();
        if (second != null)
        {
            // KHANDAQ (task 18, A9; 5.1): the second space's profile secret, from its key.bin at the start.
            return second.secret;
        }
        if (context == null)
        {
            return "";
        }

        final String dbPath = context.getDir("dbs", Context.MODE_PRIVATE).getAbsolutePath()
                + "/" + MAIN_DB_NAME;
        final File dbFile = new File(dbPath);
        final boolean existingDatabase = dbFile.isFile() && dbFile.length() > 512;

        final List<String> candidates = buildDbSecretKeyCandidates(context);
        if (candidates.isEmpty())
        {
            return "";
        }

        if (!existingDatabase)
        {
            return candidates.get(0);
        }

        for (final String candidate : candidates)
        {
            if (OrmaDatabase.probeEncryptedDatabase(dbPath, candidate))
            {
                Log.i(TAG, "resolveDbSecretKey: matched existing database");
                persistLastWorkingDbSecretKey(context, candidate);
                return candidate;
            }
        }

        Log.w(TAG, "resolveDbSecretKey: no candidate opened existing database");
        return "";
    }

    // KHANDAQ (#195): expose the ordered DB-key candidate list so tox savedata decryption can
    // try the same keys the DB probe does. savedata.tox may be encrypted under an older key
    // after a rekey/restore, and unlike the DB key it had no multi-candidate fallback.
    static List<String> candidateDbSecretKeys(final Context context)
    {
        awaitUpgradeRepair();
        final Spaces.Live second = Spaces.live();
        if (second != null)
        {
            // KHANDAQ (task 18, A9): one key opens the second space's Tox save, its own.
            return new ArrayList<>(java.util.Collections.singletonList(second.secret));
        }
        return buildDbSecretKeyCandidates(context);
    }

    private static List<String> buildDbSecretKeyCandidates(final Context context)
    {
        final Set<String> ordered = new LinkedHashSet<>();

        if (!TextUtils.isEmpty(PREF__DB_secrect_key__user_hash))
        {
            ordered.add(PREF__DB_secrect_key__user_hash);
        }

        final String lastWorking = loadLastWorkingDbSecretKey(context);
        if (!TextUtils.isEmpty(lastWorking))
        {
            ordered.add(lastWorking);
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final String deviceBackup = readDeviceBackup(context);
        if (!TextUtils.isEmpty(deviceBackup))
        {
            ordered.add(deviceBackup);
        }

        final String autoKey = loadAutoGeneratedKey(context);
        if (!TextUtils.isEmpty(autoKey))
        {
            ordered.add(autoKey);
        }

        final String legacyAuto = prefs.getString(PREFS_AUTO_KEY, null);
        if (!TextUtils.isEmpty(legacyAuto))
        {
            ordered.add(legacyAuto);
        }

        return new ArrayList<>(ordered);
    }

    static String unlockManualPasswordHash(final Context context, final String password)
    {
        awaitUpgradeRepair();
        if (context == null || TextUtils.isEmpty(password))
        {
            return null;
        }

        final List<String> candidates = buildManualPasswordHashCandidates(context, password);
        if (candidates.isEmpty())
        {
            return null;
        }

        final String dbPath = context.getDir("dbs", Context.MODE_PRIVATE).getAbsolutePath()
                + "/" + MAIN_DB_NAME;
        final File dbFile = new File(dbPath);
        final boolean existingDatabase = dbFile.isFile() && dbFile.length() > 512;

        if (existingDatabase)
        {
            for (final String candidate : candidates)
            {
                if (OrmaDatabase.probeEncryptedDatabase(dbPath, candidate))
                {
                    Log.i(TAG, "unlockManualPasswordHash: matched existing database");
                    return candidate;
                }
            }
            Log.w(TAG, "unlockManualPasswordHash: password did not open existing database");
            return null;
        }

        return candidates.get(0);
    }

    private static List<String> buildManualPasswordHashCandidates(final Context context, final String password)
    {
        final Set<String> ordered = new LinkedHashSet<>();

        try
        {
            ordered.add(TrifaSetPatternActivity.bytesToString(
                    TrifaSetPatternActivity.sha256(TrifaSetPatternActivity.StringToBytes2(password))));
        }
        catch (Exception e)
        {
            Log.w(TAG, "legacy password hash failed: " + e.getMessage());
        }

        try
        {
            final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            if (prefs.contains("DB_secret_salt"))
            {
                ordered.add(deriveManualPasswordHash(context, password));
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "PBKDF2 password hash failed: " + e.getMessage());
        }

        return new ArrayList<>(ordered);
    }

    /**
     * After reinstall Samsung/Google may restore prefs with a Keystore blob that cannot be
     * decrypted on this device. Skip-mode users then see a password screen they never had.
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the copies are cleared and the first launch comes back only where
     * no database is there; with one, nothing changes.
     */
    static boolean recoverInconsistentUnlockStateIfNeeded(final Context context)
    {
        awaitUpgradeRepair();
        if (context == null)
        {
            return false;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (!prefs.getBoolean("PW_SET_SCREEN_DONE", false))
        {
            return false;
        }

        if (prefs.contains("DB_secret_salt"))
        {
            return false;
        }

        if (TextUtils.isEmpty(prefs.getString(PREFS_ENC_BLOB, null)))
        {
            return false;
        }

        if (!TextUtils.isEmpty(loadAutoGeneratedKey(context)))
        {
            return false;
        }

        if (!TextUtils.isEmpty(resolveDbSecretKey(context)))
        {
            Log.i(TAG, "recoverInconsistentUnlockState: resolved DB key from fallback candidates");
            return false;
        }

        // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): with the profile's database there, these copies are the only way
        // into it: a later start whose Keystore gives its key again, or that reads the device copy on the phone that
        // wrote it, opens it with them. Cleared, the database never opened again. They stay, and the start goes on
        // to the sign-in page as it did after the clearing: never a first launch over an existing profile, which can
        // overwrite keys.
        if (hasExistingUserDatabase(context))
        {
            Log.w(TAG, "recoverInconsistentUnlockState: no copy opens the existing DB now, all kept");
            return false;
        }

        Log.w(TAG, "recoverInconsistentUnlockState: orphaned keystore prefs after reinstall/restore");
        clearOrphanedKeystoreEntries(context, prefs);
        prefs.edit().putBoolean("PW_SET_SCREEN_DONE", false).commit();
        return true;
    }

    private static void clearOrphanedKeystoreEntries(final Context context, final SharedPreferences prefs)
    {
        prefs.edit()
                .remove(PREFS_ENC_BLOB)
                .remove(PREFS_ENC_IV)
                .remove(PREFS_MIGRATED)
                .remove(PREFS_AUTO_KEY)
                .remove(PREFS_LAST_WORKING_ENC)
                .remove(PREFS_LAST_WORKING_IV)
                .remove(PREFS_AUTO_KEY_LEGACY_BACKUP)
                .remove(PREFS_DEVICE_BACKUP_ENC)
                .remove(PREFS_DEVICE_BACKUP_IV)
                .commit();
        clearAutoGeneratedKey(context);
    }
}
