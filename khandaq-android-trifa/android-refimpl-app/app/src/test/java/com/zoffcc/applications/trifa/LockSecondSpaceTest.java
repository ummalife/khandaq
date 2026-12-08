package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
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
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, 5.4, 6, 7.2, 11, 13.3): the second space in the lock vault. Its
 * PIN opens slot 1 and its recovery key recovery slot 1; the main space's PIN may not be its PIN; a change of one
 * space's slots keeps the other's; the settings of a space count the other space's PIN as wrong; deleting it, another
 * format, the lock made anew and the lock taken away leave nothing of it, its folders included. Without the switch,
 * the vault behaves as before it.
 */
public class LockSecondSpaceTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static final String MAIN = "582039";
    private static final String SECOND = "730418";
    private static final byte[] ID = new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};

    /** Y = HMAC(key, X); a key in use and a staged one, as the key store has (5.1). */
    static final class Binding implements LockSession.Binding
    {
        final byte[] keys = new byte[2];
        int live = 0;
        byte made = 0;
        boolean due = false;
        int staged = 0;

        LockVault.Binder binderOf(final int place)
        {
            return new LockVault.Binder()
            {
                @Override
                public int binding()
                {
                    return LockVault.BINDING_ANDROID;
                }

                @Override
                public byte[] bind(final byte[] x)
                {
                    return keys[place] != 0 ? hmac(new byte[]{keys[place]}, x) : null;
                }
            };
        }

        @Override
        public LockVault.Binder binder()
        {
            return binderOf(live);
        }

        @Override
        public List<LockVault.Binder> binders()
        {
            final List<LockVault.Binder> out = new ArrayList<>();
            out.add(binderOf(live));
            if (keys[1 - live] != 0)
            {
                out.add(binderOf(1 - live));
            }
            return out;
        }

        @Override
        public void opened(final int index)
        {
            if (index == 1)
            {
                live = 1 - live;
            }
            keys[1 - live] = 0;
        }

        @Override
        public boolean ensureKey()
        {
            if (keys[live] == 0)
            {
                keys[live] = ++made;
            }
            return true;
        }

        @Override
        public boolean dueForFlag()
        {
            return due;
        }

        @Override
        public LockVault.Binder stageKey()
        {
            staged++;
            keys[1 - live] = ++made;
            return binderOf(1 - live);
        }

        @Override
        public void commitStaged()
        {
            keys[live] = 0;
            live = 1 - live;
            due = false;
        }

        @Override
        public void deleteKeys()
        {
            keys[0] = 0;
            keys[1] = 0;
        }
    }

    /** The second space's folders, as the lock sees them. */
    static final class Folders implements LockSession.SecondSpace
    {
        boolean there = false;
        int erased = 0;

        @Override
        public boolean exists()
        {
            return there;
        }

        @Override
        public void erase()
        {
            erased++;
            there = false;
        }
    }

    static byte[] hmac(final byte[] key, final byte[] body)
    {
        try
        {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(body);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    private long monotonic = 1000;
    private Binding binding;
    private Folders folders;
    private File vaultFile;
    private LockSession session;
    private final LockVaultTestPrimitives primitives = new LockVaultTestPrimitives();

    private LockSession session(final boolean spaces)
    {
        final LockStateStore state = new LockStateStore(new File(folder.getRoot(), "files/lock/state"),
                                                        new File(folder.getRoot(), "no_backup/lock-state-copy"),
                                                        body -> hmac(new byte[]{7}, body), false);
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
        return new LockSession(vaultFile, state, primitives, binding, clock, none, 1, 64, true, spaces, folders);
    }

    @Before
    public void setUp()
    {
        binding = new Binding();
        folders = new Folders();
        vaultFile = new File(folder.getRoot(), "files/lock/vault.bin");
        session = session(true);
    }

    private byte[] sk(final int fill)
    {
        final byte[] out = new byte[32];
        Arrays.fill(out, (byte) fill);
        return out;
    }

    /** A main lock, then a second space under SECOND with its recovery key; the recovery key of each space. */
    private byte[][] twoSpaces()
    {
        final byte[] mainKey = session.newRecoveryKeyBytes();
        final byte[] secondKey = session.newRecoveryKeyBytes();
        assertNotNull(session.make(MAIN, LockVault.FORMAT_SIX, mainKey));
        final LockVault.Slot second = session.makeSecond(ID, sk(9), SECOND, secondKey);
        assertNotNull(second);
        folders.there = true;
        assertEquals(1, second.index);
        return new byte[][]{mainKey, secondKey};
    }

    private LockVault.Slot opens(final String pin)
    {
        monotonic += 10;
        return session.attempt(pin).opened;
    }

    @Test
    public void each_pin_opens_its_own_space()
    {
        final byte[][] keys = twoSpaces();
        assertEquals(LockVault.VAULT_SIZE, vaultFile.length());
        final LockVault.Slot main = opens(MAIN);
        assertEquals(0, main.index);
        final LockVault.Slot second = opens(SECOND);
        assertEquals(1, second.index);
        assertEquals(LockVault.KIND_SECOND, second.kind);
        assertEquals(2, second.level);
        assertArrayEquals(ID, second.spaceId);
        assertArrayEquals(sk(9), second.sk);
        assertNull(opens("194827"));
        // Each recovery key opens its own space's recovery slot.
        assertEquals(0, session.attemptRecovery(LockVault.recoveryText(keys[0])).opened.index);
        monotonic += 10;
        final LockVault.Slot recovered = session.attemptRecovery(LockVault.recoveryText(keys[1])).opened;
        assertEquals(1, recovered.index);
        assertArrayEquals(sk(9), recovered.sk);
    }

    @Test
    public void the_main_pin_and_a_weak_pin_are_no_second_space_s_pin()
    {
        session.make(MAIN, LockVault.FORMAT_SIX, session.newRecoveryKeyBytes());
        final byte[] before = read();
        assertNull(session.makeSecond(ID, sk(9), MAIN, session.newRecoveryKeyBytes()));
        assertNull(session.makeSecond(ID, sk(9), "123456", session.newRecoveryKeyBytes()));
        assertNull(session.makeSecond(ID, sk(9), "12345", session.newRecoveryKeyBytes()));
        assertArrayEquals("the vault is left as it was", before, read());
        assertEquals("opens_other", session.changeRefusal(MAIN, 1));
        assertEquals("weak", session.changeRefusal("123456", 1));
    }

    @Test
    public void a_change_of_one_space_keeps_the_other()
    {
        final byte[][] keys = twoSpaces();
        // The main space's new PIN, level and recovery key.
        assertTrue(session.changePin(opens(MAIN), "604917"));
        assertTrue(session.setLevel(opens("604917"), "604917", 2));
        final byte[] mainKey = session.newRecoveryKeyBytes();
        assertTrue(session.newRecoveryKey(opens("604917"), mainKey));
        assertEquals(1, opens(SECOND).index);
        monotonic += 10;
        assertEquals(1, session.attemptRecovery(LockVault.recoveryText(keys[1])).opened.index);
        // The second space's new PIN and recovery key.
        assertTrue(session.changePin(opens(SECOND), "916204"));
        final byte[] secondKey = session.newRecoveryKeyBytes();
        assertTrue(session.newRecoveryKey(opens("916204"), secondKey));
        assertNull(opens(SECOND));
        assertEquals(1, opens("916204").index);
        assertEquals(0, opens("604917").index);
        assertEquals(2, opens("604917").level);
        monotonic += 10;
        assertEquals(0, session.attemptRecovery(LockVault.recoveryText(mainKey)).opened.index);
        monotonic += 10;
        assertNull("the old key of the second space", session.attemptRecovery(LockVault.recoveryText(keys[1])).opened);
        monotonic += 10;
        assertEquals(1, session.attemptRecovery(LockVault.recoveryText(secondKey)).opened.index);
        // A space's new PIN may not open the other space.
        assertEquals("opens_other", session.changeRefusal("604917", 1));
        assertEquals("opens_other", session.changeRefusal("916204", 0));
    }

    @Test
    public void the_settings_of_a_space_count_the_other_space_s_pin_as_wrong()
    {
        twoSpaces();
        for (int i = 1; i <= 4; i++)
        {
            final LockSession.Result result = session.attemptAt(SECOND, 0);
            assertFalse(result.right);
            assertNull(result.opened);
            assertEquals(0, result.wait);
            monotonic++;
        }
        // The fifth waits, as five wrong PINs do: nothing tells the second space's PIN apart.
        assertEquals(30, session.attemptAt(SECOND, 0).wait);
        monotonic += 40;
        assertTrue(session.attemptAt(MAIN, 0).right);
        monotonic += 1;
        assertTrue(session.attemptAt(SECOND, 1).right);
        monotonic += 1;
        assertFalse(session.attemptAt(MAIN, 1).right);
    }

    @Test
    public void deleting_the_second_space_leaves_nothing_of_it_in_the_vault()
    {
        final byte[][] keys = twoSpaces();
        assertTrue(session.dropSecond());
        assertNull(opens(SECOND));
        monotonic += 10;
        assertNull(session.attemptRecovery(LockVault.recoveryText(keys[1])).opened);
        assertEquals(0, opens(MAIN).index);
        monotonic += 10;
        assertEquals(0, session.attemptRecovery(LockVault.recoveryText(keys[0])).opened.index);
    }

    @Test
    public void another_format_the_lock_made_anew_and_the_lock_taken_away_erase_the_second_space()
    {
        twoSpaces();
        assertTrue(session.changeFormat(opens(MAIN), "4815", LockVault.FORMAT_FOUR, session.newRecoveryKeyBytes()));
        assertEquals(1, folders.erased);
        assertNull(opens(SECOND));

        folders.there = true;
        assertNotNull(session.remake(null, 1, "4826", session.newRecoveryKeyBytes()));
        assertEquals(2, folders.erased);

        folders.there = true;
        session.remove();
        assertEquals(3, folders.erased);
    }

    @Test
    public void a_new_key_for_its_flag_waits_while_a_second_space_needs_the_one_in_use()
    {
        twoSpaces();
        binding.due = true;
        assertTrue(session.changePin(opens(MAIN), "604917"));
        assertEquals("no key staged with a second space", 0, binding.staged);
        assertEquals(1, opens(SECOND).index);
        folders.there = false;
        assertTrue(session.changePin(opens("604917"), "604918"));
        assertEquals(1, binding.staged);
    }

    @Test
    public void the_second_space_s_recovery_key_sets_its_new_pin_and_keeps_the_main_space()
    {
        final byte[][] keys = twoSpaces();
        monotonic += 10;
        final LockVault.Slot recovered = session.attemptRecovery(LockVault.recoveryText(keys[1])).opened;
        final byte[] newKey = session.newRecoveryKeyBytes();
        assertNull("the main space's PIN is refused", session.remakeSecond(recovered, MAIN, newKey));
        final LockVault.Slot made = session.remakeSecond(recovered, "250913", newKey);
        assertNotNull(made);
        assertArrayEquals(sk(9), made.sk);
        assertEquals(1, opens("250913").index);
        assertNull(opens(SECOND));
        assertEquals(0, opens(MAIN).index);
        monotonic += 10;
        assertEquals(0, session.attemptRecovery(LockVault.recoveryText(keys[0])).opened.index);
        monotonic += 10;
        assertEquals(1, session.attemptRecovery(LockVault.recoveryText(newKey)).opened.index);
        assertEquals("not a folder erased", 0, folders.erased);
    }

    @Test
    public void without_the_switch_there_is_no_second_space_and_its_slots_are_drawn_anew()
    {
        session = session(false);
        session.make(MAIN, LockVault.FORMAT_SIX, session.newRecoveryKeyBytes());
        assertNull(session.makeSecond(ID, sk(9), SECOND, session.newRecoveryKeyBytes()));
        assertFalse(session.dropSecond());
        final byte[] before = read();
        assertTrue(session.changePin(opens(MAIN), "604917"));
        final byte[] after = read();
        final int at = LockVault.slotOffset(LockVault.UNLOCK, 1);
        assertFalse("slot 1 drawn anew, as before A9",
                    Arrays.equals(Arrays.copyOfRange(before, at, at + LockVault.SLOT_SIZE),
                                  Arrays.copyOfRange(after, at, at + LockVault.SLOT_SIZE)));
        session.remove();
        assertEquals(0, folders.erased);
    }

    private byte[] read()
    {
        try
        {
            return Files.readAllBytes(vaultFile.toPath());
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }
}
