package com.zoffcc.applications.trifa;

import com.zoffcc.applications.trifa.PinActivity.Step;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): a new recovery key that was not written leaves the lock as it
 * was. Settings > New recovery key, the current PIN right and the key's write refused: the page says nothing was
 * written and asks the current PIN again, and its right answer tries the key once more. Before, the page went on to
 * Set a PIN, and a new PIN typed twice made a whole new lock in place of the one there was (LockSession.make): the
 * person's recovery key and the second space's PIN and key opened nothing any more, and at level 2 key.bin stayed
 * sealed under the space key that was gone, so after the next start the profile opened with its password only, where
 * it has one. A whole new lock is made on a new lock's page only (PinActivity.newPinMakesLock). Unit tests run without
 * the app's resources, so the page's wiring is read in its source; the lock itself is the real LockSession.
 */
public class LockRecoveryKeyUnwrittenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PIN = "582039";
    private static final String NEW_PIN = "730418";
    private static final byte[] KEY = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    private static final byte[] SECRET = "the database key".getBytes(StandardCharsets.UTF_8);

    /** Every page of the lock (PinActivity's modes). */
    private static final List<String> PAGES = Arrays.asList(PinActivity.MODE_SET, PinActivity.MODE_UNLOCK,
                                                            PinActivity.MODE_CHANGE, PinActivity.MODE_BIOMETRIC,
                                                            PinActivity.MODE_OPEN, PinActivity.MODE_LEVEL,
                                                            PinActivity.MODE_FORMAT, PinActivity.MODE_RECOVERY,
                                                            PinActivity.MODE_SPACE, PinActivity.MODE_DELETE);

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private long monotonic = 1000;

    // ---- the decisions, over every page ----

    @Test
    public void only_a_new_lock_s_page_makes_a_whole_new_lock()
    {
        final List<String> pages = pages();
        assertTrue("every page there is: " + pages, pages.containsAll(PAGES));
        for (final String page : pages)
        {
            assertEquals(page, PinActivity.MODE_SET.equals(page), PinActivity.newPinMakesLock(page));
        }
    }

    @Test
    public void a_new_key_not_written_asks_the_current_pin_again_and_any_other_page_its_new_pin()
    {
        for (final String page : pages())
        {
            assertEquals(page, PinActivity.MODE_RECOVERY.equals(page) ? Step.CURRENT : Step.NEW,
                         PinActivity.afterNotWritten(page));
        }
    }

    // ---- the lock: level 2, a new key refused ----

    @Test
    public void a_level_two_lock_whose_new_key_was_not_written_stays_as_it_was() throws Exception
    {
        final File vaultFile = new File(folder.getRoot(), "lock/vault.bin");
        final LockSession lock = session(vaultFile);
        final LockVault.Slot made = lock.make(PIN, LockVault.FORMAT_SIX, KEY.clone());
        assertNotNull(made);
        assertTrue(lock.writeProfileSecret(made, SECRET));
        assertTrue("level 2, as the lock reads it before any PIN", lock.levelTwo());
        final byte[] vault = Files.readAllBytes(vaultFile.toPath());
        final byte[] keyBin = Files.readAllBytes(lock.keyFile().toPath());

        // Settings > New recovery key: the current PIN right, then the write of the key refused.
        monotonic++;
        final LockSession.Result right = lock.attemptAt(PIN, 0);
        assertNotNull(right.opened);
        final File refused = new File(vaultFile.getPath() + ".new");
        assertTrue(refused.mkdirs());
        assertFalse(lock.newRecoveryKey(right.opened, lock.newRecoveryKeyBytes()));
        assertTrue(refused.delete());
        right.opened.wipe();

        // The page goes on as it decides; where that is the new PIN, it is typed twice and the page writes it.
        final Step next = PinActivity.afterNotWritten(PinActivity.MODE_RECOVERY);
        if (next == Step.NEW && PinActivity.newPinMakesLock(PinActivity.MODE_RECOVERY))
        {
            lock.make(NEW_PIN, LockVault.FORMAT_SIX, lock.newRecoveryKeyBytes());
        }

        // The lock as it was: the vault (both spaces' slots), key.bin, the PIN, the profile's key, the person's key.
        assertArrayEquals("the vault", vault, Files.readAllBytes(vaultFile.toPath()));
        assertArrayEquals("key.bin", keyBin, Files.readAllBytes(lock.keyFile().toPath()));
        assertTrue(lock.levelTwo());
        monotonic++;
        final LockSession.Result again = lock.attemptAt(PIN, 0);
        assertNotNull("the PIN in force opens", again.opened);
        assertArrayEquals(made.sk, again.opened.sk);
        assertArrayEquals("and the profile's key with it", SECRET, lock.profileSecret(again.opened));
        monotonic++;
        final LockSession.Result key = lock.attemptRecovery(LockVault.recoveryText(KEY));
        assertNotNull("the recovery key the person has opens", key.opened);
        assertArrayEquals(made.sk, key.opened.sk);
        // And the page asks that PIN again: its right answer tries the key once more.
        assertEquals(Step.CURRENT, next);
    }

    // ---- the page's wiring ----

    @Test
    public void a_write_refused_goes_where_the_page_decides_and_says_nothing_changed()
    {
        final String pin = pin();
        assertTrue("the current PIN right: a new key", pin.contains(
                "if(MODE_RECOVERY.equals(mode)){makeRecoveryKey();return;}"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(pin, "privatevoidmakeRecoveryKey()"),
                                   "finalbooleandone=lock.newRecoveryKey(slot,key);",
                                   "main.post(()->written(done,done?key:null));");
        final String written = ChatPinsTest.body(pin, "privatevoidwritten(finalbooleandone,@Nullablefinalbyte[]key)");
        // RESULT_OK, which Settings answers with The lock was changed., only once written.
        assertTrue(written.contains("if(done){setResult(RESULT_OK);"));
        assertEquals("one result", written.indexOf("setResult("), written.lastIndexOf("setResult("));
        assertTrue("refused: the step the page decides, then the words", written.endsWith(
                "Log.i(TAG,\"thelockwasnotwritten\");if(afterNotWritten(mode)==Step.CURRENT){backToCheck();}"
                + "else{moveTo(Step.NEW);}refuse(R.string.air_lock_not_written);}"));
    }

    @Test
    public void a_new_pin_typed_twice_makes_a_whole_new_lock_on_a_new_lock_s_page_only()
    {
        final String pin = pin();
        ChatPinsTest.assertInOrder(ChatPinsTest.body(pin, "privatevoidconfirmNew(finalStringtyped)"),
                                   "if(!vault){AppLockHelper.savePin(this,first);",
                                   "if(forgot){remakeAfterForgot(first);return;}",
                                   "finalbooleanmakes=newPinMakesLock(mode);",
                                   "if(change){written=opened!=null&&lock.changePin(opened,first);}",
                                   "elseif(reformat){written=opened!=null&&lock.changeFormat(opened,first,into,key);}",
                                   "elseif(create){",
                                   "}elseif(makes){finalLockVault.Slotmade=lock.make(first,format,key);",
                                   "else{written=false;}finalbooleandone=written;",
                                   "main.post(()->written(done,done?key:null));");
        assertEquals("one lock made on the page", pin.indexOf(".make("), pin.lastIndexOf(".make("));
    }

    // ---- helpers ----

    /** Every MODE_ of PinActivity: a page of the lock. */
    private static List<String> pages()
    {
        final List<String> out = new ArrayList<>();
        for (final Field field : PinActivity.class.getDeclaredFields())
        {
            final int modifiers = field.getModifiers();
            if (field.getName().startsWith("MODE_") && field.getType() == String.class && Modifier.isStatic(modifiers)
                && Modifier.isFinal(modifiers))
            {
                try
                {
                    field.setAccessible(true);
                    out.add((String) field.get(null));
                }
                catch (IllegalAccessException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        return out;
    }

    private LockSession session(final File vaultFile)
    {
        final LockStateStore state = new LockStateStore(new File(folder.getRoot(), "lock/state"),
                                                        new File(folder.getRoot(), "no_backup/copy"),
                                                        body -> LockSecondSpaceTest.hmac(new byte[]{7}, body), false);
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
        return new LockSession(vaultFile, state, new LockVaultTestPrimitives(), new LockSecondSpaceTest.Binding(),
                               clock, none, 1, 64, true);
    }

    private static String pin()
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + "PinActivity.java"));
    }
}
