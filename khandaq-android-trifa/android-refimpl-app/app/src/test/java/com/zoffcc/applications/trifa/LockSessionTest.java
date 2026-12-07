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
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 5.4, 5.5, 6, 14): the lock the PIN screen uses, on folders of its own:
 * a lock made opens with its PIN only; wrong tries wait as section 6 says and a try during a wait is not read; the PIN
 * of the builds before the vault moves into a vault at its first right entry; a PIN change keeps the space's key and
 * makes the binding's key again where 5.1 says. The primitives are the JVM tests' and the binding a test one.
 */
public class LockSessionTest
{
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private long monotonic = 1000;
    private final String boot = "boot-1";

    /**
     * A binding of this test: Y = HMAC(key, X), with two places for a key as the phone's key store has (the key in use
     * and a staged one), a counter that makes each new key differ, and a phone that may get a screen lock.
     */
    private final class TestBinding implements LockSession.Binding
    {
        final byte[] keys = new byte[2];
        final boolean[] flags = new boolean[2];
        int live = 0;
        byte made = 0;
        boolean screenLock = false;
        boolean storeAnswers = true;
        /** A key that is there but the key store refuses, as one some phones invalidate (A11). */
        int refusedKey = -1;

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
                    return storeAnswers && keys[place] != 0 && keys[place] != refusedKey
                           ? hmac(new byte[]{keys[place]}, x) : null;
                }
            };
        }

        private byte newKey()
        {
            return ++made;
        }

        @Override
        public LockVault.Binder binder()
        {
            return binderOf(live);
        }

        @Override
        public List<LockVault.Binder> binders()
        {
            final List<LockVault.Binder> list = new ArrayList<>();
            list.add(binderOf(live));
            if (keys[1 - live] != 0)
            {
                list.add(binderOf(1 - live));
            }
            return list;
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
                keys[live] = newKey();
                flags[live] = screenLock;
            }
            return true;
        }

        @Override
        public boolean dueForFlag()
        {
            return screenLock && !flags[live];
        }

        @Override
        public LockVault.Binder stageKey()
        {
            keys[1 - live] = newKey();
            flags[1 - live] = screenLock;
            return binderOf(1 - live);
        }

        @Override
        public void commitStaged()
        {
            keys[live] = 0;
            live = 1 - live;
        }

        @Override
        public void deleteKeys()
        {
            keys[0] = 0;
            keys[1] = 0;
        }
    }

    private static final class TestOldPin implements LockSession.OldPin
    {
        String pin = null;

        @Override
        public boolean has()
        {
            return pin != null;
        }

        @Override
        public boolean verify(final String typed)
        {
            return pin != null && pin.equals(typed);
        }

        @Override
        public void clear()
        {
            pin = null;
        }
    }

    private static byte[] hmac(final byte[] key, final byte[] body)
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

    private TestBinding binding;
    private TestOldPin oldPin;
    private File vaultFile;
    private LockSession session;
    private LockStateStore stateStore;
    private LockSession.Clock clock;

    @Before
    public void setUp()
    {
        binding = new TestBinding();
        oldPin = new TestOldPin();
        vaultFile = new File(folder.getRoot(), "files/lock/vault.bin");
        stateStore = new LockStateStore(new File(folder.getRoot(), "files/lock/state"),
                                                        new File(folder.getRoot(), "no_backup/lock-state-copy"),
                                                        body -> hmac(new byte[]{7}, body), false);
        clock = new LockSession.Clock()
        {
            @Override
            public String boot()
            {
                return boot;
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
        session = new LockSession(vaultFile, stateStore, new LockVaultTestPrimitives(), binding, clock, oldPin, 1, 64);
    }

    @Test
    public void a_lock_made_opens_with_its_pin_only()
    {
        assertFalse(session.hasLock());
        assertEquals(-1, session.format());
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        assertNotNull(made);
        assertTrue(session.hasLock());
        assertEquals(LockVault.FORMAT_SIX, session.format());
        assertEquals(LockVault.VAULT_SIZE, vaultFile.length());
        assertNull(session.make("12345", LockVault.FORMAT_SIX));

        final LockSession.Result right = session.attempt("582039");
        assertNotNull(right.opened);
        assertArrayEquals(made.sk, right.opened.sk);
        assertNull(session.attempt("582038").opened);
        // Arabic-Indic digits are the same PIN (5.2).
        monotonic += 10;
        assertNotNull(session.attempt("٥٨٢٠٣٩").opened);
    }

    @Test
    public void wrong_tries_wait_and_a_try_during_a_wait_is_not_read()
    {
        session.make("582039", LockVault.FORMAT_SIX);
        for (int i = 1; i <= 4; i++)
        {
            final LockSession.Result wrong = session.attempt("000000");
            assertNull(wrong.opened);
            assertEquals(0, wrong.wait);
            monotonic++;
        }
        final LockSession.Result fifth = session.attempt("000000");
        assertEquals(30, fifth.wait);
        monotonic += 10;
        assertEquals(20, session.waitLeft());
        // The right PIN during the wait is refused before it is read, and counts for nothing.
        final LockSession.Result during = session.attempt("582039");
        assertTrue(during.refusedByWait);
        assertNull(during.opened);
        assertEquals(20, during.wait);
        monotonic += 20;
        assertEquals(0, session.waitLeft());
        assertNotNull(session.attempt("582039").opened);
        // A right PIN starts the count again.
        monotonic++;
        assertEquals(0, session.attempt("000000").wait);
    }

    @Test
    public void the_pin_of_the_builds_before_moves_into_a_vault_at_its_first_right_entry()
    {
        oldPin.pin = "4590";
        assertTrue(session.hasLock());
        assertEquals(LockVault.FORMAT_FOUR, session.format());
        assertNull(session.attempt("4591").opened);
        assertTrue("a wrong PIN moves nothing", oldPin.has());
        assertFalse(vaultFile.exists());

        monotonic++;
        final LockSession.Result right = session.attempt("4590");
        assertNotNull(right.opened);
        assertFalse("the old record is removed", oldPin.has());
        assertEquals(LockVault.FORMAT_FOUR, session.format());
        final LockVault.Header header = LockVault.readHeader(session.vault());
        assertEquals(LockVault.BINDING_ANDROID, header.binding);
        monotonic++;
        assertArrayEquals(right.opened.sk, session.attempt("4590").opened.sk);
    }

    @Test
    public void a_pin_change_keeps_the_space_key_and_remakes_the_binding_where_due() throws Exception
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        final byte[] before = Files.readAllBytes(vaultFile.toPath());
        assertTrue(session.changePin(made, "907316"));
        assertEquals("no screen lock: the same key", 1, binding.keys[binding.live]);
        assertNull(session.attempt("582039").opened);
        monotonic++;
        assertArrayEquals(made.sk, session.attempt("907316").opened.sk);
        final byte[] after = Files.readAllBytes(vaultFile.toPath());
        assertArrayEquals("the header stays", Arrays.copyOf(before, 40), Arrays.copyOf(after, 40));
        assertFalse("the other slots are drawn anew",
                    Arrays.equals(Arrays.copyOfRange(before, 144, 456), Arrays.copyOfRange(after, 144, 456)));

        // The phone gets a screen lock: the next change makes a key with the flag, and the old key goes.
        binding.screenLock = true;
        monotonic++;
        assertTrue(session.changePin(made, "258147"));
        assertEquals(2, binding.keys[binding.live]);
        assertTrue(binding.flags[binding.live]);
        assertEquals("the old key is gone", 0, binding.keys[1 - binding.live]);
        assertFalse(binding.dueForFlag());
        monotonic++;
        assertArrayEquals(made.sk, session.attempt("258147").opened.sk);
    }

    @Test
    public void a_key_change_cut_short_still_opens()
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        binding.screenLock = true;
        // Cut short after the new key was made, before the vault was written: the old key opens, the new one goes.
        binding.stageKey();
        final LockSession.Result before = session.attempt("582039");
        assertArrayEquals(made.sk, before.opened.sk);
        assertEquals(1, binding.binders().size());
        assertEquals(1, binding.keys[binding.live]);

        // Cut short after the vault was written under the new key, before the key took over: the new key opens it,
        // and takes over.
        final LockVault.Binder staged = binding.stageKey();
        final LockSession.Binding real = binding;
        final LockSession cut = new LockSession(vaultFile, stateStore, new LockVaultTestPrimitives(),
                                                new LockSession.Binding()
                                                {
                                                    @Override
                                                    public LockVault.Binder binder()
                                                    {
                                                        return real.binder();
                                                    }

                                                    @Override
                                                    public List<LockVault.Binder> binders()
                                                    {
                                                        return real.binders();
                                                    }

                                                    @Override
                                                    public void opened(final int index)
                                                    {
                                                        real.opened(index);
                                                    }

                                                    @Override
                                                    public boolean ensureKey()
                                                    {
                                                        return real.ensureKey();
                                                    }

                                                    @Override
                                                    public boolean dueForFlag()
                                                    {
                                                        return true;
                                                    }

                                                    @Override
                                                    public LockVault.Binder stageKey()
                                                    {
                                                        return staged;
                                                    }

                                                    @Override
                                                    public void commitStaged()
                                                    {
                                                        // The process ends here.
                                                    }

                                                    @Override
                                                    public void deleteKeys()
                                                    {
                                                        real.deleteKeys();
                                                    }
                                                }, clock, oldPin, 1, 64);
        monotonic++;
        assertTrue(cut.changePin(made, "907316"));
        assertEquals("the old key is still the one in use", 1, binding.keys[binding.live]);
        monotonic++;
        final LockSession.Result after = session.attempt("907316");
        assertArrayEquals(made.sk, after.opened.sk);
        assertEquals("the new key took over", 3, binding.keys[binding.live]);
        assertEquals(1, binding.binders().size());
        monotonic++;
        assertNotNull(session.attempt("907316").opened);
    }

    @Test
    public void a_key_store_that_does_not_answer_counts_nothing()
    {
        session.make("582039", LockVault.FORMAT_SIX);
        binding.storeAnswers = false;
        for (int i = 0; i < 6; i++)
        {
            final LockSession.Result result = session.attempt("000000");
            assertTrue(result.noAnswer);
            assertFalse(result.right);
            assertEquals(0, result.wait);
            monotonic++;
        }
        binding.storeAnswers = true;
        assertEquals(0, session.waitLeft());
        for (int i = 1; i <= 4; i++)
        {
            assertEquals("the count began at the first answered try", 0, session.attempt("000000").wait);
            monotonic++;
        }
        assertEquals(30, session.attempt("000000").wait);
    }

    @Test
    public void a_right_old_pin_opens_when_the_vault_cannot_be_made()
    {
        oldPin.pin = "4590";
        binding.storeAnswers = false;
        final LockSession.Result right = session.attempt("4590");
        assertTrue(right.right);
        assertNull(right.opened);
        assertTrue("the old record stays for the next try", oldPin.has());
        assertFalse(vaultFile.exists());
        binding.storeAnswers = true;
        monotonic++;
        assertNotNull(session.attempt("4590").opened);
        assertFalse(oldPin.has());
    }

    @Test
    public void a_change_refuses_weak_pins_and_passwords()
    {
        session.make("582039", LockVault.FORMAT_SIX);
        assertEquals("weak", session.changeRefusal("123456"));
        assertNull(session.changeRefusal("907316"));
        assertNull("the same PIN again is its own slot", session.changeRefusal("582039"));
        session.remove();
        session.make("plain words 7", LockVault.FORMAT_PASSWORD);
        assertEquals("weak", session.changeRefusal("short1"));
        assertEquals("weak", session.changeRefusal("onlyletters"));
        assertNull(session.changeRefusal("other words 8"));
        monotonic++;
        assertNotNull(session.attempt("plain words 7").opened);
        monotonic++;
        assertNull(session.attempt("plain words 8").opened);
    }

    /**
     * Without the vault (AppLockHelper.LOCK_VAULT off until A11, DESIGN-spaces.md 14) the PIN record is the lock: its
     * tries wait as section 6 says, a try during a wait is not read, and a right PIN moves nothing into a vault.
     */
    @Test
    public void without_the_vault_the_old_pin_still_waits_after_the_fifth_wrong_try() throws Exception
    {
        final LockSession off = new LockSession(vaultFile, stateStore, new LockVaultTestPrimitives(), binding, clock,
                                                oldPin, 1, 64, false);
        oldPin.pin = "4590";
        assertTrue(off.hasLock());
        assertEquals(LockVault.FORMAT_FOUR, off.format());
        for (int i = 1; i <= 4; i++)
        {
            final LockSession.Result wrong = off.attempt("1111");
            assertFalse(wrong.right);
            assertEquals(0, wrong.wait);
            monotonic++;
        }
        assertEquals(30, off.attempt("1111").wait);
        monotonic += 10;
        assertEquals(20, off.waitLeft());
        final LockSession.Result during = off.attempt("4590");
        assertTrue("the right PIN during the wait is not read", during.refusedByWait);
        assertFalse(during.right);
        monotonic += 20;
        final LockSession.Result right = off.attempt("4590");
        assertTrue(right.right);
        assertNull("nothing is opened or made", right.opened);
        assertTrue("the record is not moved", oldPin.has());
        assertFalse(vaultFile.exists());
        assertNull(off.make("582039", LockVault.FORMAT_SIX));
        assertFalse(vaultFile.exists());
        assertEquals("no key is made", 0, binding.keys[binding.live]);

        // A vault made by a build with the switch on is no lock here, and turning the lock off leaves it and its key.
        session.make("582039", LockVault.FORMAT_SIX);
        oldPin.pin = null;
        assertFalse(off.hasLock());
        assertEquals(-1, off.format());
        oldPin.pin = "4590";
        for (int i = 1; i <= 4; i++)
        {
            monotonic++;
            off.attempt("1111");
        }
        off.remove();
        assertFalse(oldPin.has());
        assertTrue(vaultFile.exists());
        assertEquals(1, binding.keys[binding.live]);
        monotonic++;
        assertEquals("the four wrong tries went with the record: this one is the first", 0, off.attempt("1111").wait);
    }

    /**
     * Another input format (7.2, 13.3): the vault made again with a new salt and the format in its header, the main
     * slot under the new PIN or password with the same SK and level, so key.bin still opens; the old PIN opens nothing.
     */
    @Test
    public void a_format_change_keeps_the_space_key_and_level_in_a_vault_made_again() throws Exception
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        final byte[] secret = "the database key".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(session.writeProfileSecret(made, secret));
        assertTrue(session.setLevel(made, "582039", 2));
        final LockVault.Slot atTwo = session.attempt("582039").opened;
        assertEquals(2, atTwo.level);
        final byte[] before = Files.readAllBytes(vaultFile.toPath());

        assertTrue(session.changeFormat(atTwo, "plain words 7", LockVault.FORMAT_PASSWORD));
        assertEquals(LockVault.FORMAT_PASSWORD, session.format());
        final byte[] after = Files.readAllBytes(vaultFile.toPath());
        assertEquals(LockVault.VAULT_SIZE, after.length);
        assertFalse("a new salt", Arrays.equals(Arrays.copyOfRange(before, 18, 34), Arrays.copyOfRange(after, 18, 34)));
        assertFalse("the other slots are drawn anew",
                    Arrays.equals(Arrays.copyOfRange(before, 144, 456), Arrays.copyOfRange(after, 144, 456)));
        monotonic++;
        assertNull("the old PIN opens nothing", session.attempt("582039").opened);
        monotonic++;
        final LockVault.Slot opened = session.attempt("plain words 7").opened;
        assertNotNull(opened);
        assertArrayEquals(made.sk, opened.sk);
        assertEquals("the level stays", 2, opened.level);
        assertArrayEquals("key.bin opens with the same SK", secret, session.profileSecret(opened));

        assertTrue(session.changeFormat(opened, "4815", LockVault.FORMAT_FOUR));
        assertEquals(LockVault.FORMAT_FOUR, session.format());
        monotonic++;
        final LockVault.Slot four = session.attempt("4815").opened;
        assertArrayEquals(made.sk, four.sk);
        assertEquals(2, four.level);
    }

    @Test
    public void a_format_change_refuses_weak_input_and_leaves_the_vault()
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        final byte[] vault = session.vault();
        assertEquals("weak", LockSession.formatRefusal("1234", LockVault.FORMAT_FOUR));
        assertEquals("weak", LockSession.formatRefusal("48151", LockVault.FORMAT_FOUR));
        assertEquals("weak", LockSession.formatRefusal("short1", LockVault.FORMAT_PASSWORD));
        assertEquals("weak", LockSession.formatRefusal("onlyletters", LockVault.FORMAT_PASSWORD));
        assertEquals("weak", LockSession.formatRefusal("4815", 5));
        assertNull(LockSession.formatRefusal("4815", LockVault.FORMAT_FOUR));
        assertNull(LockSession.formatRefusal("plain words 7", LockVault.FORMAT_PASSWORD));
        assertFalse(session.changeFormat(made, "1234", LockVault.FORMAT_FOUR));
        assertFalse(session.changeFormat(made, "short1", LockVault.FORMAT_PASSWORD));
        final LockVault.Slot second = new LockVault.Slot(1, LockVault.KIND_SECOND, 2, new byte[16], made.sk);
        assertFalse("only the main space changes the format", session.changeFormat(second, "4815",
                                                                                  LockVault.FORMAT_FOUR));
        assertArrayEquals("nothing was written", vault, session.vault());
        monotonic++;
        assertNotNull(session.attempt("582039").opened);
    }

    @Test
    public void a_format_change_remakes_the_binding_key_where_due()
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        binding.screenLock = true;
        assertTrue(session.changeFormat(made, "4815", LockVault.FORMAT_FOUR));
        assertEquals(2, binding.keys[binding.live]);
        assertTrue(binding.flags[binding.live]);
        assertEquals("the old key is gone", 0, binding.keys[1 - binding.live]);
        monotonic++;
        assertArrayEquals(made.sk, session.attempt("4815").opened.sk);
    }

    // ---- the way back (task 18, A11; docs/DESIGN-spaces.md 11) ----

    private static final byte[] KEY_ONE = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    private static final byte[] KEY_TWO = {16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1};

    @Test
    public void the_recovery_key_opens_the_main_space_and_outlives_pin_and_level_changes()
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX, KEY_ONE.clone());
        final LockSession.Result byKey = session.attempt("582039");
        assertNotNull(byKey.opened);
        monotonic++;
        final LockSession.Result recovered = session.attemptRecovery(LockVault.recoveryText(KEY_ONE).toLowerCase());
        assertTrue(recovered.right);
        assertEquals(0, recovered.opened.index);
        assertArrayEquals(made.sk, recovered.opened.sk);
        monotonic++;
        assertFalse("another key opens nothing", session.attemptRecovery(LockVault.recoveryText(KEY_TWO)).right);

        // Change the PIN and the level: the recovery slot is kept as it is.
        assertTrue(session.changePin(made, "907316"));
        monotonic++;
        assertTrue(session.setLevel(session.attempt("907316").opened, "907316", 2));
        monotonic++;
        assertArrayEquals(made.sk, session.attemptRecovery(LockVault.recoveryText(KEY_ONE)).opened.sk);
    }

    @Test
    public void text_that_is_no_recovery_key_counts_nothing_and_a_wrong_key_counts()
    {
        session.make("582039", LockVault.FORMAT_SIX, KEY_ONE.clone());
        for (int i = 1; i <= 4; i++)
        {
            final LockSession.Result wrong = session.attemptRecovery(LockVault.recoveryText(KEY_TWO));
            assertFalse(wrong.right);
            assertFalse(wrong.notRecoveryKey);
            assertEquals(0, wrong.wait);
            monotonic++;
        }
        final LockSession.Result typo = session.attemptRecovery("not a key at all");
        assertTrue(typo.notRecoveryKey);
        assertEquals("not counted", 0, typo.wait);
        final LockSession.Result fifth = session.attemptRecovery(LockVault.recoveryText(KEY_TWO));
        assertFalse("the typo started no wait: this one is read", fifth.refusedByWait);
        assertEquals("the fifth counted try waits", 30, fifth.wait);
        monotonic += 10;
        final LockSession.Result during = session.attemptRecovery(LockVault.recoveryText(KEY_ONE));
        assertTrue("a wait refuses a recovery key unread", during.refusedByWait);
        assertNull(during.opened);
        monotonic += 20;
        assertTrue(session.attemptRecovery(LockVault.recoveryText(KEY_ONE)).right);
        monotonic++;
        assertEquals("a right key starts the count again", 0, session.attempt("000000").wait);
    }

    @Test
    public void the_profile_password_counts_on_the_same_counter()
    {
        session.make("582039", LockVault.FORMAT_SIX);
        final int[] checked = {0};
        for (int i = 1; i <= 4; i++)
        {
            assertFalse(session.attemptPassword(() -> ++checked[0] < 0).right);
            monotonic++;
        }
        assertEquals(30, session.attemptPassword(() -> ++checked[0] < 0).wait);
        final LockSession.Result during = session.attemptPassword(() -> ++checked[0] > 0);
        assertTrue(during.refusedByWait);
        assertEquals("a wait refuses it before the password is checked", 5, checked[0]);
        monotonic += 30;
        final LockSession.Result right = session.attemptPassword(() -> true);
        assertTrue(right.right);
        assertNull("the password opens no slot", right.opened);
    }

    @Test
    public void a_new_recovery_key_replaces_the_old_one()
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX, KEY_ONE.clone());
        assertTrue(session.newRecoveryKey(made, KEY_TWO.clone()));
        assertFalse(session.attemptRecovery(LockVault.recoveryText(KEY_ONE)).right);
        monotonic++;
        assertArrayEquals(made.sk, session.attemptRecovery(LockVault.recoveryText(KEY_TWO)).opened.sk);
        monotonic++;
        assertNotNull("the PIN still opens", session.attempt("582039").opened);
    }

    @Test
    public void another_format_brings_a_new_recovery_key()
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX, KEY_ONE.clone());
        assertTrue(session.changeFormat(made, "4815", LockVault.FORMAT_FOUR, KEY_TWO.clone()));
        assertFalse("the old key opens nothing", session.attemptRecovery(LockVault.recoveryText(KEY_ONE)).right);
        monotonic++;
        assertArrayEquals(made.sk, session.attemptRecovery(LockVault.recoveryText(KEY_TWO)).opened.sk);
    }

    @Test
    public void opened_without_the_pin_the_lock_is_made_anew()
    {
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX, KEY_ONE.clone());
        final byte[] before = session.vault();
        // The binding's key is there but refused, as on some phones when the screen lock changes (16.9).
        binding.refusedKey = binding.keys[binding.live];
        monotonic++;
        assertTrue(session.attempt("582039").noAnswer);
        final LockSession.Result recovered = session.attemptRecovery(LockVault.recoveryText(KEY_ONE));
        assertNull("a weak PIN is refused", session.remake(recovered.opened.sk, 1, "123456", KEY_TWO.clone()));
        final LockVault.Slot anew = session.remake(recovered.opened.sk, 1, "907316", KEY_TWO.clone());
        assertNotNull(anew);
        assertArrayEquals("the same space key", made.sk, anew.sk);
        assertNotEquals("a new key of the binding", binding.refusedKey, binding.keys[binding.live]);
        assertFalse("a new salt", Arrays.equals(Arrays.copyOfRange(before, 18, 34),
                                                Arrays.copyOfRange(session.vault(), 18, 34)));
        monotonic++;
        assertArrayEquals(made.sk, session.attempt("907316").opened.sk);
        monotonic++;
        assertNull(session.attempt("582039").opened);
        monotonic++;
        assertFalse(session.attemptRecovery(LockVault.recoveryText(KEY_ONE)).right);
        monotonic++;
        assertTrue(session.attemptRecovery(LockVault.recoveryText(KEY_TWO)).right);

        // After the profile password, which opens no slot: a new space key, the level kept, the old PIN record gone.
        oldPin.pin = "4590";
        monotonic++;
        final LockVault.Slot fresh = session.remake(null, 2, "258147", null);
        assertNotNull(fresh);
        assertFalse(Arrays.equals(made.sk, fresh.sk));
        assertFalse(oldPin.has());
        monotonic++;
        final LockVault.Slot opened = session.attempt("258147").opened;
        assertArrayEquals(fresh.sk, opened.sk);
        assertEquals(2, opened.level);
        assertFalse("no key was given: none opens", session.attemptRecovery(LockVault.recoveryText(KEY_TWO)).right);
    }

    @Test
    public void with_erasing_on_the_lock_says_what_is_left_and_the_tenth_erases()
    {
        final LockSession erasing = new LockSession(vaultFile, new LockStateStore(
                new File(folder.getRoot(), "files/lock/state"), new File(folder.getRoot(), "no_backup/lock-state-copy"),
                body -> hmac(new byte[]{7}, body), true), new LockVaultTestPrimitives(), binding, clock, oldPin, 1, 64);
        erasing.make("582039", LockVault.FORMAT_SIX);
        LockSession.Result wrong = null;
        for (int i = 1; i <= 10; i++)
        {
            monotonic += 3600;
            wrong = i % 2 == 0 ? erasing.attempt("000000") : erasing.attemptRecovery(LockVault.recoveryText(KEY_TWO));
            assertEquals("try " + i, i >= 7 && i < 10 ? 10 - i : -1, wrong.remaining);
            assertEquals(i == 10, wrong.erase);
        }
        monotonic += 3600;
        assertFalse("off by default", session.attempt("000000").erase);
    }

    @Test
    public void remove_takes_the_lock_away()
    {
        session.make("582039", LockVault.FORMAT_SIX);
        oldPin.pin = "4590";
        session.remove();
        assertFalse(session.hasLock());
        assertFalse(vaultFile.exists());
        assertEquals(0, binding.keys[0]);
        assertEquals(0, binding.keys[1]);
    }
}
