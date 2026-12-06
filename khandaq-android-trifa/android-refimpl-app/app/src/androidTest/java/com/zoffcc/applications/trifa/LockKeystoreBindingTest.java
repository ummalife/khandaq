package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A2; docs/DESIGN-spaces.md 5.3, 5.5): the vault's binding in this phone's key store, and a whole
 * vault through the native primitives (libsodium of libjni-c-toxcore.so), on an emulator or a device:
 *   - Y is HMAC-SHA256 of X under a key that stays in the key store: the same X gives the same Y, another X another;
 *   - no key, no answer: an attempt without the key gives null, never a wrong-PIN result, and no key is made then;
 *   - a vault bound here opens with its PIN through the binding and not without it, and its recovery key opens it
 *     without the binding, as it must after the key is lost.
 */
@RunWith(AndroidJUnit4.class)
public class LockKeystoreBindingTest
{
    private static Context context;

    @BeforeClass
    public static void loadNativeLibrary()
    {
        System.loadLibrary("jni-c-toxcore");
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @After
    public void takeTheKeyAway()
    {
        new LockKeystoreBinding(context).deleteKey();
    }

    @Test
    public void y_is_the_key_stores_hmac_of_x()
    {
        final LockKeystoreBinding binding = new LockKeystoreBinding(context);
        binding.deleteKey();
        final byte[] x = new byte[32];
        Arrays.fill(x, (byte) 3);
        assertNull("no key, no answer", binding.bind(x));
        assertNull("and no key made in passing", binding.bind(x));
        assertTrue(binding.ensureKey());
        assertTrue("a key there stays", binding.ensureKey());
        final byte[] y = binding.bind(x);
        assertNotNull(y);
        assertEquals(32, y.length);
        assertArrayEquals(y, binding.bind(x));
        final byte[] other = Arrays.copyOf(x, x.length);
        other[0] ^= 1;
        assertFalse(Arrays.equals(y, binding.bind(other)));
        assertFalse("Y is not X", Arrays.equals(x, y));
        assertEquals(LockVault.BINDING_ANDROID, binding.binding());
    }

    @Test
    public void a_vault_bound_here_opens_with_its_pin_through_the_binding()
    {
        final LockKeystoreBinding binding = new LockKeystoreBinding(context);
        assertTrue(binding.ensureKey());
        final LockVault.Primitives primitives = LockVault.NATIVE;
        final byte[] salt = primitives.random(LockVault.SALT_SIZE);
        final byte[] header = LockVault.headerBytes(
                new LockVault.Header(1, 1024, salt, LockVault.BINDING_ANDROID, LockVault.FORMAT_SIX));
        final byte[] sk = primitives.random(LockVault.KEY_SIZE);
        final byte[] plain = LockVault.slotPlain(LockVault.KIND_MAIN, 1, new byte[LockVault.SPACE_ID_SIZE], sk);
        final byte[] x = primitives.argon2id("582039".getBytes(StandardCharsets.US_ASCII), salt, 1, 1024);
        final byte[] y = binding.bind(x);
        assertNotNull(y);
        final byte[] recovery = primitives.random(LockVault.RECOVERY_KEY_SIZE);
        final byte[] vault = LockVault.buildVault(primitives, header, new byte[][]{
                LockVault.sealSlot(primitives, header, LockVault.UNLOCK, 0, LockVault.unlockKey(y, 0),
                                   primitives.random(LockVault.NONCE_SIZE), plain),
                null,
                LockVault.sealSlot(primitives, header, LockVault.RECOVERY, 0, LockVault.recoverySlotKey(recovery, 0),
                                   primitives.random(LockVault.NONCE_SIZE), plain),
                null});

        final LockVault.Slot opened = LockVault.unlock(primitives, binding, vault, "582039");
        assertNotNull(opened);
        assertArrayEquals(sk, opened.sk);
        assertNull(LockVault.unlock(primitives, binding, vault, "582038"));
        assertNull("not without the binding", LockVault.unlock(primitives, LockVault.NO_BINDING, vault, "582039"));

        // The key gone (a restore on another phone, Erase everything): the PIN gets no answer, the recovery key opens.
        assertTrue(binding.deleteKey());
        assertNull(LockVault.unlock(primitives, binding, vault, "582039"));
        final LockVault.Slot recovered = LockVault.unlockWithRecovery(primitives, vault, recovery);
        assertNotNull(recovered);
        assertArrayEquals(sk, recovered.sk);
    }
}
