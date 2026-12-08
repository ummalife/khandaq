package com.zoffcc.applications.trifa;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;


import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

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
 *
 * KHANDAQ (task 18, A3): a key made again for the flag (5.1) is made under the second alias, khandaq_lock_bind_v1_b,
 * beside the one in use, and takes over only once the vault is written under it ({@link Keys}); the two aliases take
 * turns, and a plain preference names the one in use and whether its key has the flag.
 */
final class LockKeystoreBinding implements LockVault.Binder
{
    static final String ALIAS = "khandaq_lock_bind_v1";
    static final String ALIAS_B = "khandaq_lock_bind_v1_b";
    /** The alias of the key in use; ALIAS when not set. */
    static final String PREF_ALIAS = "PREF__lock_bind_alias";
    /** Whether the key in use was made with the unlocked-only flag. */
    static final String PREF_UNLOCKED_ONLY = "PREF__lock_bind_unlocked_only";
    /** Whether the staged key, beside the one in use, was made with the flag. */
    static final String PREF_STAGED_UNLOCKED_ONLY = "PREF__lock_bind_staged_unlocked_only";
    private static final String TAG = "trifa.LockBinding";
    private static final String STORE = "AndroidKeyStore";

    private final Context context;
    private final String alias;

    /** The key in use. */
    LockKeystoreBinding(final Context context)
    {
        this(context, aliasInUse(context));
    }

    LockKeystoreBinding(final Context context, final String alias)
    {
        this.context = context.getApplicationContext();
        this.alias = alias;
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
            final Key key = storedKey(alias);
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
            if (storedKey(alias) instanceof SecretKey)
            {
                return true;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "ensureKey:EE:" + e.getClass().getSimpleName() + ":" + e.getMessage());
            return false;
        }
        return make() != null;
    }

    /** Whether the key is there. */
    boolean hasKey()
    {
        try
        {
            return storedKey(alias) instanceof SecretKey;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * A new key under this alias, in StrongBox where the phone has it: whether it has the unlocked-only flag, or null
     * when the key store could not make it.
     */
    Boolean make()
    {
        try
        {
            final boolean strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                                      && context.getPackageManager().hasSystemFeature(
                    PackageManager.FEATURE_STRONGBOX_KEYSTORE);
            final boolean unlockedOnly = screenLock(context);
            if (strongBox)
            {
                try
                {
                    generate(alias, true, unlockedOnly);
                    return unlockedOnly;
                }
                catch (Exception e)
                {
                    // StrongBoxUnavailableException above all (Android 9 and later only, so not named here).
                    Log.i(TAG, "make: no StrongBox key (" + e.getClass().getSimpleName() + ":" + e.getMessage()
                               + "), the key store's own");
                }
            }
            generate(alias, false, unlockedOnly);
            Log.i(TAG, "make: made, unlocked only: " + unlockedOnly);
            return unlockedOnly;
        }
        catch (Exception e)
        {
            // What failed and why, never the key's material (the key store does not give it).
            Log.i(TAG, "make:EE:" + e.getClass().getSimpleName() + ":" + e.getMessage());
            return null;
        }
    }

    /** The key taken away, as Erase everything and turning the lock off do; false when the key store refuses. */
    boolean deleteKey()
    {
        try
        {
            final KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            store.deleteEntry(alias);
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "deleteKey:EE:" + e.getClass().getSimpleName());
            return false;
        }
    }

    private static Key storedKey(final String alias) throws Exception
    {
        final KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        return store.getKey(alias, null);
    }

    /**
     * Whether a key made now gets the unlocked-only flag: Android 9 and later, where the phone has a screen lock.
     * Without one there is nothing to be unlocked, and the key store may refuse the flag.
     */
    static boolean screenLock(final Context context)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
        {
            return false;
        }
        final KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard != null && keyguard.isDeviceSecure();
    }

    static String aliasInUse(final Context context)
    {
        return ALIAS_B.equals(Spaces.devicePreferences(context.getApplicationContext())
                                              .getString(PREF_ALIAS, ALIAS)) ? ALIAS_B : ALIAS;
    }

    private static void generate(final String alias, final boolean strongBox, final boolean unlockedOnly)
            throws Exception
    {
        final KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            spec.setIsStrongBoxBacked(strongBox);
            spec.setUnlockedDeviceRequired(unlockedOnly);
        }
        final KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, STORE);
        generator.init(spec.build());
        generator.generateKey();
    }

    /**
     * The binding's keys as the lock uses them (LockSession.Binding): the key in use, and the staged one of a key
     * change (5.1). The preferences are written with commit(), so the alias in use is on disk before the old key goes.
     */
    static final class Keys implements LockSession.Binding
    {
        private final Context context;

        Keys(final Context context)
        {
            this.context = context.getApplicationContext();
        }

        /** The device's, whatever space runs (task 18, A8): the binding is the device's. */
        private SharedPreferences prefs()
        {
            return Spaces.devicePreferences(context);
        }

        private String other()
        {
            return ALIAS.equals(aliasInUse(context)) ? ALIAS_B : ALIAS;
        }

        @Override
        public LockVault.Binder binder()
        {
            return new LockKeystoreBinding(context, aliasInUse(context));
        }

        @Override
        public List<LockVault.Binder> binders()
        {
            final List<LockVault.Binder> binders = new ArrayList<>(2);
            binders.add(binder());
            final LockKeystoreBinding staged = new LockKeystoreBinding(context, other());
            if (staged.hasKey())
            {
                binders.add(staged);
            }
            return binders;
        }

        @Override
        public void opened(final int index)
        {
            if (index == 1)
            {
                // The vault was written under the staged key, and the process ended before it took over.
                commitStaged();
                return;
            }
            // The process ended before the vault was written under the staged key: that key opens nothing.
            new LockKeystoreBinding(context, other()).deleteKey();
            prefs().edit().remove(PREF_STAGED_UNLOCKED_ONLY).commit();
        }

        @Override
        public boolean ensureKey()
        {
            final LockKeystoreBinding inUse = new LockKeystoreBinding(context, aliasInUse(context));
            if (inUse.hasKey())
            {
                return true;
            }
            final Boolean flag = inUse.make();
            if (flag == null)
            {
                return false;
            }
            prefs().edit().putBoolean(PREF_UNLOCKED_ONLY, flag).commit();
            return true;
        }

        @Override
        public boolean dueForFlag()
        {
            return screenLock(context) && !prefs().getBoolean(PREF_UNLOCKED_ONLY, false);
        }

        @Override
        public LockVault.Binder stageKey()
        {
            final LockKeystoreBinding staged = new LockKeystoreBinding(context, other());
            staged.deleteKey();
            final Boolean flag = staged.make();
            if (flag == null)
            {
                return null;
            }
            prefs().edit().putBoolean(PREF_STAGED_UNLOCKED_ONLY, flag).commit();
            return staged;
        }

        @Override
        public void commitStaged()
        {
            final String old = aliasInUse(context);
            final SharedPreferences prefs = prefs();
            prefs.edit()
                 .putString(PREF_ALIAS, other())
                 .putBoolean(PREF_UNLOCKED_ONLY, prefs.getBoolean(PREF_STAGED_UNLOCKED_ONLY, false))
                 .remove(PREF_STAGED_UNLOCKED_ONLY)
                 .commit();
            new LockKeystoreBinding(context, old).deleteKey();
            Log.i(TAG, "commitStaged: the new key is in use");
        }

        @Override
        public void deleteKeys()
        {
            new LockKeystoreBinding(context, ALIAS).deleteKey();
            new LockKeystoreBinding(context, ALIAS_B).deleteKey();
            prefs().edit()
                   .remove(PREF_ALIAS)
                   .remove(PREF_UNLOCKED_ONLY)
                   .remove(PREF_STAGED_UNLOCKED_ONLY)
                   .commit();
        }
    }
}
