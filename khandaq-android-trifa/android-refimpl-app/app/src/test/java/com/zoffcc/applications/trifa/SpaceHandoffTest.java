package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, 16, F14): the handoff of a switch. The next process takes the slot
 * once, within 30 seconds of running time and on the same boot, under the key of that switch; the file and the key go
 * whatever it held, so it is never read twice, and an older, foreign or altered one opens nothing.
 */
public class SpaceHandoffTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** AES-GCM under a key in memory, made anew at each seal, as the Keystore's is. */
    static final class MemorySealer implements SpaceHandoff.Sealer
    {
        SecretKey key;
        int forgotten = 0;

        @Override
        public byte[] seal(final byte[] plain, final byte[] associated)
        {
            try
            {
                final KeyGenerator generator = KeyGenerator.getInstance("AES");
                generator.init(256);
                key = generator.generateKey();
                final byte[] iv = new byte[12];
                new SecureRandom().nextBytes(iv);
                final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
                cipher.updateAAD(associated);
                final byte[] sealed = cipher.doFinal(plain);
                final byte[] out = Arrays.copyOf(iv, 12 + sealed.length);
                System.arraycopy(sealed, 0, out, 12, sealed.length);
                return out;
            }
            catch (Exception e)
            {
                return null;
            }
        }

        @Override
        public byte[] open(final byte[] sealed, final byte[] associated)
        {
            try
            {
                if (key == null)
                {
                    return null;
                }
                final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Arrays.copyOf(sealed, 12)));
                cipher.updateAAD(associated);
                return cipher.doFinal(sealed, 12, sealed.length - 12);
            }
            catch (Exception e)
            {
                return null;
            }
        }

        @Override
        public void forget()
        {
            forgotten++;
            key = null;
        }
    }

    private File file;
    private MemorySealer sealer;
    private final byte[] id = new byte[16];
    private final byte[] sk = new byte[32];

    @Before
    public void setUp()
    {
        file = SpaceHandoff.file(new File(folder.getRoot(), "files/lock"));
        sealer = new MemorySealer();
        Arrays.fill(id, (byte) 3);
        Arrays.fill(sk, (byte) 7);
    }

    private LockVault.Slot slot()
    {
        return new LockVault.Slot(1, LockVault.KIND_SECOND, 2, id.clone(), sk.clone());
    }

    @Test
    public void the_next_process_takes_the_slot_once()
    {
        assertTrue(SpaceHandoff.leave(file, sealer, "boot-4", 100_000L, slot()));
        assertTrue(file.isFile());
        final LockVault.Slot taken = SpaceHandoff.take(file, sealer, "boot-4", 101_500L);
        assertNotNull(taken);
        assertEquals(1, taken.index);
        assertEquals(LockVault.KIND_SECOND, taken.kind);
        assertArrayEquals(id, taken.spaceId);
        assertArrayEquals(sk, taken.sk);
        // The file and the key are gone: read twice, it gives nothing.
        assertFalse(file.exists());
        assertNull(sealer.key);
        assertNull(SpaceHandoff.take(file, sealer, "boot-4", 101_600L));
    }

    @Test
    public void an_old_one_is_refused_and_still_taken_away()
    {
        SpaceHandoff.leave(file, sealer, "boot-4", 100_000L, slot());
        assertNull(SpaceHandoff.take(file, sealer, "boot-4", 130_001L));
        assertFalse(file.exists());
        assertNull(sealer.key);
        // Exactly 30 seconds is still in time.
        SpaceHandoff.leave(file, sealer, "boot-4", 100_000L, slot());
        assertNotNull(SpaceHandoff.take(file, sealer, "boot-4", 130_000L));
    }

    @Test
    public void one_from_the_future_or_another_boot_is_refused()
    {
        SpaceHandoff.leave(file, sealer, "boot-4", 100_000L, slot());
        assertNull(SpaceHandoff.take(file, sealer, "boot-4", 99_999L));
        SpaceHandoff.leave(file, sealer, "boot-4", 100_000L, slot());
        assertNull(SpaceHandoff.take(file, sealer, "boot-5", 100_001L));
        assertFalse(file.exists());
    }

    @Test
    public void one_under_another_key_or_altered_opens_nothing()
    {
        SpaceHandoff.leave(file, sealer, "boot-4", 100_000L, slot());
        // The key of this switch made again (another switch began, or a key the system lost): nothing opens.
        final MemorySealer other = new MemorySealer();
        other.seal(new byte[1], new byte[1]);
        assertNull(SpaceHandoff.take(file, other, "boot-4", 100_001L));
        assertFalse(file.exists());

        SpaceHandoff.leave(file, sealer, "boot-4", 100_000L, slot());
        try
        {
            final byte[] bytes = Files.readAllBytes(file.toPath());
            bytes[bytes.length - 20] ^= 1;
            Files.write(file.toPath(), bytes);
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
        assertNull(SpaceHandoff.take(file, sealer, "boot-4", 100_001L));
        assertNull(sealer.key);
    }

    @Test
    public void a_key_store_that_cannot_seal_leaves_no_file()
    {
        final SpaceHandoff.Sealer refusing = new SpaceHandoff.Sealer()
        {
            @Override
            public byte[] seal(final byte[] plain, final byte[] associated)
            {
                return null;
            }

            @Override
            public byte[] open(final byte[] sealed, final byte[] associated)
            {
                return null;
            }

            @Override
            public void forget()
            {
            }
        };
        assertFalse(SpaceHandoff.leave(file, refusing, "boot-4", 100_000L, slot()));
        assertFalse(file.exists());
    }
}
