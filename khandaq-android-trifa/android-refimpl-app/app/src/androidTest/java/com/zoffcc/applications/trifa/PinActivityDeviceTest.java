package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Base64;

import androidx.lifecycle.Lifecycle;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.CoreMatchers.startsWith;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 7, 14): the PIN screen on a device, with the native Argon2id, the
 * Keystore binding and the files of this app: a lock set with 6 digits, a wrong PIN said and a right one let through,
 * the PIN of the builds before moved into a vault of 4 digits at its first right entry, and a PIN change that keeps the
 * space's key. Each test starts and ends without a lock. The vault is behind a switch of the build, off until A11
 * (AppLockHelper.LOCK_VAULT): these tests turn it on for their process, and one checks that with it off the PIN record
 * of 4 digits is the lock, as before the vault.
 */
@RunWith(AndroidJUnit4.class)
public class PinActivityDeviceTest
{
    private static final long ANSWER_MS = 20_000L;

    private Context context;

    @Before
    public void noLock()
    {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppLockHelper.vaultOn = true;
        AppLockHelper.clearPin(context);
    }

    @After
    public void takeTheLockAway()
    {
        AppLockHelper.vaultOn = true;
        AppLockHelper.clearPin(context);
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    static void waitUntilClosed(final ActivityScenario<PinActivity> lock)
    {
        final long until = SystemClock.uptimeMillis() + ANSWER_MS;
        while (lock.getState() != Lifecycle.State.DESTROYED)
        {
            if (SystemClock.uptimeMillis() > until)
            {
                fail("the right PIN did not open the lock");
            }
            SystemClock.sleep(200);
        }
    }

    @Test
    public void with_the_vault_off_the_pin_record_is_the_lock()
    {
        AppLockHelper.vaultOn = false;
        try (ActivityScenario<PinActivity> set = ActivityScenario.launchActivityForResult(screen(PinActivity.MODE_SET)))
        {
            // Four digits, and any of them, as before the vault.
            type("1234");
            type("1234");
            assertEquals(Activity.RESULT_OK, result(set).getResultCode());
        }
        assertTrue(AppLockHelper.hasOldPin(context));
        assertFalse("no vault is made", AppLockHelper.vaultFile(context).exists());
        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            type("1235");
            waitForWords(R.string.air_pin_wrong);
            type("1234");
            waitUntilClosed(lock);
        }
        assertTrue("the record is not moved", AppLockHelper.hasOldPin(context));
        assertFalse(AppLockHelper.vaultFile(context).exists());
        try (ActivityScenario<PinActivity> change = ActivityScenario.launchActivityForResult(
                screen(PinActivity.MODE_CHANGE)))
        {
            assertEquals("no Change the PIN without the vault", Activity.RESULT_CANCELED,
                         result(change).getResultCode());
        }
        AppLockHelper.clearPin(context);
        assertFalse(AppLockHelper.hasPin(context));
    }

    /** Without the vault the old PIN still waits after the fifth wrong try (section 6), with the keys off meanwhile. */
    @Test
    public void with_the_vault_off_the_old_pin_waits_after_the_fifth_wrong_try()
    {
        AppLockHelper.vaultOn = false;
        AppLockHelper.savePin(context, "4590");
        final String wait = context.getString(R.string.air_lock_wait, "\u0000").split("\u0000")[0];
        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            for (int i = 1; i <= 4; i++)
            {
                type("1111");
                waitForWords(R.string.air_pin_wrong);
                // The answer of a try comes 600 ms after its last key at the earliest; the keys wait for it.
                SystemClock.sleep(PinActivity.ANSWER_FLOOR_MS + 400);
            }
            type("1111");
            final long until = SystemClock.uptimeMillis() + ANSWER_MS;
            while (true)
            {
                try
                {
                    onView(withText(startsWith(wait))).check(matches(isDisplayed()));
                    break;
                }
                catch (NoMatchingViewException | AssertionError e)
                {
                    if (SystemClock.uptimeMillis() > until)
                    {
                        throw e;
                    }
                    SystemClock.sleep(200);
                }
            }
            // The keys are off during the wait: the right PIN does not open it.
            type("4590");
            SystemClock.sleep(PinActivity.ANSWER_FLOOR_MS + 1_000);
            assertEquals(Lifecycle.State.RESUMED, lock.getState());
        }
        assertTrue(AppLockHelper.hasOldPin(context));
        assertFalse(AppLockHelper.vaultFile(context).exists());
    }

    private Intent screen(final String mode)
    {
        return new Intent(context, PinActivity.class).putExtra(PinActivity.EXTRA_MODE, mode);
    }

    static void type(final String digits)
    {
        for (int i = 0; i < digits.length(); i++)
        {
            onView(withText(String.valueOf(digits.charAt(i)))).perform(click());
        }
    }

    /** The words appear within the time an attempt takes (Argon2id of 64 MiB on an emulator). */
    static void waitForWords(final int words)
    {
        final long until = SystemClock.uptimeMillis() + ANSWER_MS;
        while (true)
        {
            try
            {
                onView(withText(words)).check(matches(isDisplayed()));
                return;
            }
            catch (NoMatchingViewException | AssertionError e)
            {
                if (SystemClock.uptimeMillis() > until)
                {
                    throw e;
                }
                SystemClock.sleep(200);
            }
        }
    }

    private static Instrumentation.ActivityResult result(final ActivityScenario<PinActivity> scenario)
    {
        return scenario.getResult();
    }

    @Test
    public void a_lock_set_with_six_digits_opens_with_them_only()
    {
        try (ActivityScenario<PinActivity> set = ActivityScenario.launchActivityForResult(screen(PinActivity.MODE_SET)))
        {
            // A weak PIN is refused with the same words whatever the reason (7.2).
            type("123456");
            waitForWords(R.string.air_lock_cannot_use_pin);
            type("582039");
            type("582039");
            // A new lock ends on its recovery key (11): the result comes once the key is kept.
            waitForWords(R.string.air_lock_recovery_title);
            onView(withText(R.string.air_lock_recovery_kept)).perform(scrollTo(), click());
            assertEquals(Activity.RESULT_OK, result(set).getResultCode());
        }
        final LockSession session = AppLockHelper.lockSession(context);
        assertEquals(LockVault.FORMAT_SIX, session.format());
        assertTrue(AppLockHelper.hasPin(context));

        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            type("000000");
            waitForWords(R.string.air_pin_wrong);
            type("582039");
            waitUntilClosed(lock);
        }
    }

    @Test
    public void the_pin_of_the_builds_before_becomes_a_vault_of_four_digits() throws Exception
    {
        // The record as the builds before the vault wrote it: SHA-256(salt + PIN), both in Base64.
        final String salt = Base64.encodeToString(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16},
                                                  Base64.NO_WRAP);
        final MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(salt.getBytes(StandardCharsets.UTF_8));
        final String hash = Base64.encodeToString(sha.digest("4590".getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                         .putString(AppLockHelper.PREF_PIN_SALT, salt)
                         .putString(AppLockHelper.PREF_PIN_HASH, hash)
                         .commit();
        assertTrue(AppLockHelper.hasPin(context));
        assertEquals(LockVault.FORMAT_FOUR, AppLockHelper.lockSession(context).format());

        try (ActivityScenario<PinActivity> lock = ActivityScenario.launch(screen(PinActivity.MODE_UNLOCK)))
        {
            type("4591");
            waitForWords(R.string.air_pin_wrong);
            assertTrue("a wrong PIN moves nothing", AppLockHelper.hasOldPin(context));
            type("4590");
            waitUntilClosed(lock);
        }
        assertFalse("the old record is removed", AppLockHelper.hasOldPin(context));
        final LockSession session = AppLockHelper.lockSession(context);
        assertEquals(LockVault.FORMAT_FOUR, session.format());
        final LockVault.Header header = LockVault.readHeader(session.vault());
        assertEquals(LockVault.BINDING_ANDROID, header.binding);
        assertEquals(LockVault.DEFAULT_PASSES, header.passes);
        assertEquals(LockVault.DEFAULT_MEMORY_KIB, header.memoryKib);
        final LockSession.Result again = session.attempt("4590");
        assertNotNull(again.opened);
        again.opened.wipe();
    }

    @Test
    public void a_pin_change_keeps_the_space_key()
    {
        final LockSession session = AppLockHelper.lockSession(context);
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        assertNotNull(made);
        final byte[] sk = made.sk.clone();
        made.wipe();
        try (ActivityScenario<PinActivity> change = ActivityScenario.launchActivityForResult(
                screen(PinActivity.MODE_CHANGE)))
        {
            type("582039");
            waitForWords(R.string.air_lock_new_pin);
            type("907316");
            waitForWords(R.string.air_pin_repeat_title);
            type("907316");
            assertEquals(Activity.RESULT_OK, result(change).getResultCode());
        }
        final LockSession.Result old = session.attempt("582039");
        assertTrue(old.opened == null && !old.right);
        final LockSession.Result opened = session.attempt("907316");
        assertNotNull(opened.opened);
        assertArrayEquals(sk, opened.opened.sk);
        opened.opened.wipe();
    }

    /** A key change cut short (5.1): the staged key beside the one in use is tried, and the one that opens stays. */
    @Test
    public void the_keys_take_turns_and_a_change_cut_short_still_opens()
    {
        final LockKeystoreBinding.Keys keys = new LockKeystoreBinding.Keys(context);
        final LockSession session = AppLockHelper.lockSession(context);
        final LockVault.Slot made = session.make("582039", LockVault.FORMAT_SIX);
        assertNotNull(made);
        assertEquals(LockKeystoreBinding.ALIAS, LockKeystoreBinding.aliasInUse(context));
        assertEquals(1, keys.binders().size());

        // Staged and never used: the key in use opens, and the staged one goes.
        assertNotNull(keys.stageKey());
        assertEquals(2, keys.binders().size());
        final LockSession.Result first = session.attempt("582039");
        assertNotNull(first.opened);
        first.opened.wipe();
        assertEquals(1, keys.binders().size());
        assertEquals(LockKeystoreBinding.ALIAS, LockKeystoreBinding.aliasInUse(context));

        // Taken over: the other alias is in use, and the old key is gone.
        assertNotNull(keys.stageKey());
        keys.commitStaged();
        assertEquals(LockKeystoreBinding.ALIAS_B, LockKeystoreBinding.aliasInUse(context));
        assertEquals(1, keys.binders().size());
        assertFalse(new LockKeystoreBinding(context, LockKeystoreBinding.ALIAS).hasKey());
        made.wipe();

        keys.deleteKeys();
        assertFalse(new LockKeystoreBinding(context, LockKeystoreBinding.ALIAS_B).hasKey());
        assertEquals(LockKeystoreBinding.ALIAS, LockKeystoreBinding.aliasInUse(context));
    }
}
