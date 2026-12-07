package com.zoffcc.applications.trifa;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A7; docs/DESIGN-spaces.md 5.1, 5.6): level 2 of the main space in the lock. The level is sealed in
 * the main slot under the PIN in force only; key.bin holds the profile secret under the space's SK and says level 2
 * before any PIN; a change of the PIN keeps the level; the lock taken away takes key.bin with it. Without the vault
 * there is no level 2.
 */
public class LockLevelTwoTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private long monotonic = 1000;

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
                                                        LockLevelTwoTest::hmac, false);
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
    public void the_level_is_sealed_under_the_pin_in_force_only()
    {
        final LockSession lock = session(true);
        final LockVault.Slot made = lock.make("582039", LockVault.FORMAT_SIX);
        assertEquals(1, made.level);
        assertFalse("a PIN not in force moves no level", lock.setLevel(made, "907316", 2));
        monotonic++;
        assertEquals(1, lock.attempt("582039").opened.level);
        assertTrue(lock.setLevel(made, "582039", 2));
        monotonic++;
        final LockSession.Result opened = lock.attempt("582039");
        assertEquals(2, opened.opened.level);
        assertArrayEquals("the same space", made.sk, opened.opened.sk);
        assertFalse(lock.setLevel(opened.opened, "582039", 3));
    }

    @Test
    public void key_bin_holds_the_secret_under_sk_and_says_level_two() throws Exception
    {
        final LockSession lock = session(true);
        final LockVault.Slot made = lock.make("582039", LockVault.FORMAT_SIX);
        assertFalse(lock.levelTwo());
        assertNull(lock.profileSecret(made));
        final byte[] secret = "the database key".getBytes(StandardCharsets.UTF_8);
        assertTrue(lock.writeProfileSecret(made, secret));
        assertTrue(lock.levelTwo());
        assertArrayEquals(secret, lock.profileSecret(made));
        // The file opens with the space's SK and nothing else.
        final LockVault.Slot other = new LockVault.Slot(0, LockVault.KIND_MAIN, 2, new byte[LockVault.SPACE_ID_SIZE],
                                                        new byte[LockVault.KEY_SIZE]);
        assertNull(lock.profileSecret(other));
        // key.bin is the main space's: a second space's slot, even with the same SK, neither reads nor writes it.
        final LockVault.Slot second = new LockVault.Slot(1, LockVault.KIND_SECOND, 2, made.spaceId, made.sk);
        assertNull(lock.profileSecret(second));
        assertFalse(lock.writeProfileSecret(second, secret));
        final byte[] file = java.nio.file.Files.readAllBytes(lock.keyFile().toPath());
        assertArrayEquals(secret,
                          LockVault.openProfileSecret(new LockVaultTestPrimitives(), made.sk, made.spaceId, file));
        assertFalse("no secret, no file", lock.writeProfileSecret(made, new byte[0]));

        lock.removeProfileSecret();
        assertFalse(lock.levelTwo());
    }

    @Test
    public void a_pin_change_keeps_the_level_and_the_lock_taken_away_takes_key_bin()
    {
        final LockSession lock = session(true);
        final LockVault.Slot made = lock.make("582039", LockVault.FORMAT_SIX);
        assertTrue(lock.setLevel(made, "582039", 2));
        monotonic++;
        final LockVault.Slot open = lock.attempt("582039").opened;
        assertTrue(lock.writeProfileSecret(open, new byte[]{1, 2, 3}));
        assertTrue(lock.changePin(open, "907316"));
        monotonic++;
        final LockSession.Result changed = lock.attempt("907316");
        assertNotNull(changed.opened);
        assertEquals("the level stays with a new PIN", 2, changed.opened.level);
        assertArrayEquals(new byte[]{1, 2, 3}, lock.profileSecret(changed.opened));

        lock.remove();
        assertFalse(lock.keyFile().exists());
        assertFalse(lock.levelTwo());
    }

    @Test
    public void without_the_vault_there_is_no_level_two() throws Exception
    {
        final LockSession on = session(true);
        final LockVault.Slot made = on.make("582039", LockVault.FORMAT_SIX);
        assertTrue(on.writeProfileSecret(made, new byte[]{9}));
        final LockSession off = session(false);
        assertFalse(off.levelTwo());
        assertNull(off.profileSecret(made));
        assertFalse(off.writeProfileSecret(made, new byte[]{9}));
    }
}
