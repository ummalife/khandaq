package com.zoffcc.applications.trifa;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.security.Key;
import java.security.KeyStore;

import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/**
 * KHANDAQ (task 18, A2; docs/DESIGN-spaces.md 5.1, 5.3): the binding of the lock vault on Android. Y = HMAC-SHA256 with
 * a key of the Android Keystore over X, so every guess at a copied vault costs one operation in this phone's key
 * store, and none anywhere else.
 *
 * The key, khandaq_lock_bind_v1, never leaves the key store: in StrongBox where the phone has one, and, where the
 * phone has a screen lock, usable only while it is unlocked (Android 9 and later). It is made when a vault is made
 * ({@link #ensureKey}), and never in passing: an attempt without the key gets no answer, not a wrong PIN, so a lost
 * key cannot pass for a wrong guess.
 */
final class LockKeystoreBinding implements LockVault.Binder
{
    static final String ALIAS = "khandaq_lock_bind_v1";
    private static final String TAG = "trifa.LockBinding";
    private static final String STORE = "AndroidKeyStore";

    private final Context context;

    LockKeystoreBinding(final Context context)
    {
        this.context = context.getApplicationContext();
    }

    @Override
    public int binding()
    {
        return LockVault.BINDING_ANDROID;
    }

    /** Y, 32 bytes; null when the key is not there or the key store refuses (the phone locked, the key lost). */
    @Override
    public byte[] bind(final byte[] x)
    {
        try
        {
            final Key key = storedKey();
            if (!(key instanceof SecretKey))
            {
                return null;
            }
            final Mac mac = Mac.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256);
            mac.init(key);
            return mac.doFinal(x);
        }
        catch (Exception e)
        {
            // Never the input or the key: what failed is enough.
            Log.i(TAG, "bind:EE:" + e.getClass().getSimpleName());
            return null;
        }
    }

    /** The key, made when there is none yet; false when the key store cannot make it. */
    boolean ensureKey()
    {
        try
        {
            if (storedKey() instanceof SecretKey)
            {
                return true;
            }
            final boolean strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                                      && context.getPackageManager().hasSystemFeature(
                    PackageManager.FEATURE_STRONGBOX_KEYSTORE);
            // Only while the phone is unlocked, where the phone has a screen lock: without one there is nothing to be
            // unlocked, and the key store may refuse the flag.
            final KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            final boolean unlockedOnly = keyguard != null && keyguard.isDeviceSecure();
            if (strongBox)
            {
                try
                {
                    generate(true, unlockedOnly);
                    return true;
                }
                catch (Exception e)
                {
                    // StrongBoxUnavailableException above all (Android 9 and later only, so not named here).
                    Log.i(TAG, "ensureKey: no StrongBox key (" + e.getClass().getSimpleName() + ":" + e.getMessage()
                               + "), the key store's own");
                }
            }
            generate(false, unlockedOnly);
            Log.i(TAG, "ensureKey: made, unlocked only: " + unlockedOnly);
            return true;
        }
        catch (Exception e)
        {
            // What failed and why, never the key's material (the key store does not give it).
            Log.i(TAG, "ensureKey:EE:" + e.getClass().getSimpleName() + ":" + e.getMessage());
            return false;
        }
    }

    /** The key taken away, as Erase everything and turning the lock off do; false when the key store refuses. */
    boolean deleteKey()
    {
        try
        {
            final KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            store.deleteEntry(ALIAS);
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteKey:EE:" + e.getClass().getSimpleName());
            return false;
        }
    }

    private static Key storedKey() throws Exception
    {
        final KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        return store.getKey(ALIAS, null);
    }

    private static void generate(final boolean strongBox, final boolean unlockedOnly) throws Exception
    {
        final KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            spec.setIsStrongBoxBacked(strongBox);
            spec.setUnlockedDeviceRequired(unlockedOnly);
        }
        final KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, STORE);
        generator.init(spec.build());
        generator.generateKey();
    }
}
