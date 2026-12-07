package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A5; docs/DESIGN-spaces.md 5.1, 9.1): lock/bio.bin, the biometric copy of the target space's slot,
 * under an AES-GCM key of the test's own in place of the Keystore key the prompt releases: one size whichever space it
 * opens, back as itself under its key and nothing under another or changed. A slot the prompt unwrapped counts as a
 * right PIN for section 6, and is refused during a wait as a typed PIN is; without the vault there is nothing to open.
 */
public class LockBiometricTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private SecretKey key;
    private long monotonic = 1000;

    @Before
    public void setUp() throws Exception
    {
        final KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        key = generator.generateKey();
    }

    private Cipher encrypt(final SecretKey with) throws Exception
    {
        final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, with);
        return cipher;
    }

    private Cipher decrypt(final SecretKey with, final byte[] record) throws Exception
    {
        final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, with, new GCMParameterSpec(LockBiometric.TAG_BITS, LockBiometric.iv(record)));
        return cipher;
    }

    private static byte[] sk(final int seed)
    {
        final byte[] sk = new byte[LockVault.KEY_SIZE];
        Arrays.fill(sk, (byte) seed);
        return sk;
    }

    @Test
    public void the_record_is_one_size_and_opens_under_its_key_only() throws Exception
    {
        final byte[] main = LockBiometric.seal(encrypt(key), 0, sk(7));
        final byte[] second = LockBiometric.seal(encrypt(key), 1, sk(9));
        assertEquals(LockBiometric.RECORD_SIZE, main.length);
        assertEquals("the file says nothing about which space it opens", main.length, second.length);

        final LockVault.Slot opened = LockBiometric.open(decrypt(key, main), main);
        assertNotNull(opened);
        assertEquals(0, opened.index);
        assertEquals(LockVault.KIND_MAIN, opened.kind);
        assertArrayEquals(sk(7), opened.sk);
        final LockVault.Slot other = LockBiometric.open(decrypt(key, second), second);
        assertEquals(1, other.index);
        assertEquals(LockVault.KIND_SECOND, other.kind);

        final KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        assertNull("another key", LockBiometric.open(decrypt(generator.generateKey(), main), main));
        final byte[] changed = main.clone();
        changed[changed.length - 20] ^= 1;
        assertNull("a changed byte", LockBiometric.open(decrypt(key, changed), changed));
        assertNull("no record", LockBiometric.iv(new byte[LockBiometric.RECORD_SIZE]));
        assertNull(LockBiometric.iv(Arrays.copyOf(main, main.length - 1)));
        final byte[] version = main.clone();
        version[LockBiometric.MAGIC.length] = 2;
        assertNull("a version this build does not read", LockBiometric.iv(version));
    }

    /** A record that opens under its key but names no unlock slot opens nothing. */
    @Test
    public void a_record_naming_no_unlock_slot_opens_nothing() throws Exception
    {
        final Cipher encrypt = encrypt(key);
        final byte[] plain = new byte[LockBiometric.PLAIN_SIZE];
        plain[0] = 2;
        final byte[] sealed = encrypt.doFinal(plain);
        final byte[] record = new byte[LockBiometric.RECORD_SIZE];
        System.arraycopy(LockBiometric.MAGIC, 0, record, 0, LockBiometric.MAGIC.length);
        record[LockBiometric.MAGIC.length] = LockBiometric.VERSION;
        System.arraycopy(encrypt.getIV(), 0, record, LockBiometric.MAGIC.length + 1, LockBiometric.IV_SIZE);
        System.arraycopy(sealed, 0, record, LockBiometric.MAGIC.length + 1 + LockBiometric.IV_SIZE, sealed.length);
        assertNotNull("the record reads", LockBiometric.iv(record));
        assertNull(LockBiometric.open(decrypt(key, record), record));
    }

    @Test(expected = java.security.GeneralSecurityException.class)
    public void only_an_unlock_slot_and_its_key_are_sealed() throws Exception
    {
        LockBiometric.seal(encrypt(key), 2, sk(7));
    }

    /** A binding that answers with HMAC under a fixed key, and a clock the test moves. */
    private LockSession session(final boolean vaultOn)
    {
        final LockSession.Binding binding = new LockSession.Binding()
        {
            private final LockVault.Binder binder = new LockVault.Binder()
            {
                @Override
                public int binding()
                {
                    return LockVault.BINDING_ANDROID;
                }

                @Override
                public byte[] bind(final byte[] x)
                {
                    return hmac(x);
                }
            };

            @Override
            public LockVault.Binder binder()
            {
                return binder;
            }

            @Override
            public List<LockVault.Binder> binders()
            {
                final List<LockVault.Binder> list = new ArrayList<>();
                list.add(binder);
                return list;
            }

            @Override
            public void opened(final int index)
            {
            }

            @Override
            public boolean ensureKey()
            {
                return true;
            }

            @Override
            public boolean dueForFlag()
            {
                return false;
            }

            @Override
            public LockVault.Binder stageKey()
            {
                return null;
            }

            @Override
            public void commitStaged()
            {
            }

            @Override
            public void deleteKeys()
            {
            }
        };
        final LockSession.Clock clock = new LockSession.Clock()
        {
            @Override
            public String boot()
            {
                return "boot-1";
            }

            @Override
            public long monotonic()
            {
                return monotonic;
            }

            @Override
            public long wall()
            {
                return 1_800_000_000L;
            }
        };
        final LockSession.OldPin none = new LockSession.OldPin()
        {
            @Override
            public boolean has()
            {
                return false;
            }

            @Override
            public boolean verify(final String typed)
            {
                return false;
            }

            @Override
            public void clear()
            {
            }
        };
        final LockStateStore state = new LockStateStore(new File(folder.getRoot(), "lock/state"),
                                                        new File(folder.getRoot(), "no_backup/copy"),
                                                        LockBiometricTest::hmac, false);
        return new LockSession(new File(folder.getRoot(), "lock/vault.bin"), state, new LockVaultTestPrimitives(),
                               binding, clock, none, 1, 64, vaultOn);
    }

    private static byte[] hmac(final byte[] body)
    {
        try
        {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(new byte[]{3}, "HmacSHA256"));
            return mac.doFinal(body);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    @Test
    public void a_slot_the_prompt_unwrapped_counts_as_a_right_pin() throws Exception
    {
        final LockSession lock = session(true);
        final LockVault.Slot made = lock.make("582039", LockVault.FORMAT_SIX);
        final byte[] record = LockBiometric.seal(encrypt(key), made.index, made.sk);
        for (int i = 1; i <= 4; i++)
        {
            assertEquals(0, lock.attempt("000000").wait);
            monotonic++;
        }
        final LockSession.Result opened = lock.biometricOpened(LockBiometric.open(decrypt(key, record), record));
        assertTrue(opened.right);
        assertArrayEquals(made.sk, opened.opened.sk);
        // n went back to 0: four wrong tries more before a wait.
        for (int i = 1; i <= 4; i++)
        {
            monotonic++;
            assertEquals("the count began again at the biometric unlock", 0, lock.attempt("000000").wait);
        }
        monotonic++;
        assertEquals(30, lock.attempt("000000").wait);

        // During the wait the prompt's answer is refused as a typed PIN is.
        monotonic += 5;
        final LockSession.Result during = lock.biometricOpened(LockBiometric.open(decrypt(key, record), record));
        assertFalse(during.right);
        assertTrue(during.refusedByWait);
        assertNull(during.opened);
        assertEquals(25, during.wait);
    }

    @Test
    public void without_the_vault_there_is_nothing_for_biometrics_to_open() throws Exception
    {
        final LockSession off = session(false);
        final byte[] record = LockBiometric.seal(encrypt(key), 0, sk(7));
        final LockSession.Result result = off.biometricOpened(LockBiometric.open(decrypt(key, record), record));
        assertFalse(result.right);
        assertNull(result.opened);
        assertTrue(result.noAnswer);
    }
}
