package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 6, 11, 13.3): how the screens use the way back, which LockSessionTest
 * and LockEraseTest hold. The lock has Forgot PIN with the vault: a recovery key always, the profile's password only
 * where the profile has one, Erase everything always, after a question held for 3 seconds; opened without the PIN,
 * the lock is made anew and its new recovery key shown. A new lock, another format, a new key and level 2 end on the
 * key's page; Change the PIN keeps the key there is. The tenth wrong try with erasing on erases at once.
 */
public class LockRecoveryWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String code(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(JAVA + name)), StandardCharsets.UTF_8);
    }

    @Test
    public void forgot_pin_offers_the_three_ways_on_the_lock_only() throws IOException
    {
        final String pin = code("PinActivity.java");
        assertTrue(pin.contains("if (unlockMode() && vault)\n        {\n            // Forgot PIN?"));
        assertTrue(pin.contains("sheet.verbThen(getString(R.string.air_lock_use_recovery), false, () -> toField(Step.RECOVERY));"));
        assertTrue(pin.contains("if (DbSecretKeyStorage.prefersManualPasswordUnlock(this))\n        {\n"
                                + "            sheet.otherVerb(getString(R.string.air_lock_use_profile_password)"));
        assertTrue(pin.contains("sheet.otherVerb(getString(R.string.air_lock_erase_everything), this::askErase);"));
        assertTrue("a recovery key and the password count as a PIN does", pin.contains(
                "final LockSession.Result result = recovery ? lock.attemptRecovery(typed) : lock.attemptPassword(() -> {"));
        assertTrue("their fields count tries and waits", pin.contains(
                "return step == Step.CURRENT || step == Step.RECOVERY || step == Step.PROFILE;"));
    }

    @Test
    public void opened_without_the_pin_the_lock_is_made_anew_with_a_new_key() throws IOException
    {
        final String pin = code("PinActivity.java");
        assertTrue(pin.contains("LockVault.Slot made = lock.remake(sk, level, first, key);"));
        assertTrue(pin.contains("final int level = lock.levelTwo() ? 2 : 1;"));
        assertTrue("the new PIN is checked by 7.2 alone: the binding's key may be what was lost",
                   pin.contains("if (MODE_FORMAT.equals(mode) || forgot)\n        {"));
        assertTrue("after the password a new SK: key.bin sealed again, biometrics off",
                   pin.contains("if (made != null && sk == null)\n            {\n"
                                + "                // A new space key: the biometric copy of the old one opens nothing (9.1).\n"
                                + "                LockBiometric.turnOff(app);"));
        assertTrue(pin.contains("lock.writeProfileSecret(made, secret)"));
    }

    @Test
    public void new_locks_formats_keys_and_level_two_show_a_key_and_change_keeps_it() throws IOException
    {
        final String pin = code("PinActivity.java");
        assertTrue(pin.contains("final byte[] key = change ? null : lock.newRecoveryKeyBytes();"));
        assertTrue(pin.contains("final LockVault.Slot made = lock.make(first, format, key);"));
        assertTrue(pin.contains("if (moved && level == 2)"));
        assertTrue(pin.contains("final boolean done = lock.newRecoveryKey(slot, key);"));
        // Shown once, never copied; Back is a key not kept, said in one sentence.
        assertTrue(pin.contains("text.setText(LockVault.recoveryText(key));"));
        assertTrue(pin.contains("text.setTextIsSelectable(false);"));
        assertFalse(pin.contains("ClipboardManager"));
        assertTrue(pin.contains("if (step == Step.KEY)\n        {\n            declineKey();"));
    }

    @Test
    public void the_tenth_wrong_try_with_erasing_on_erases_and_the_erase_is_held() throws IOException
    {
        final String pin = code("PinActivity.java");
        assertTrue(pin.contains("if (result.erase)\n        {\n"));
        assertTrue(pin.contains("getString(R.string.air_lock_remaining, numerals.format(result.remaining))"));
        assertEquals(3, LockEraseQuestion.HOLD_SECONDS);
        final String question = code("LockEraseQuestion.java");
        assertTrue(question.contains("v.postDelayed(holdDone, HOLD_SECONDS * 1000L);"));
        assertTrue(question.contains("sheet.dismissThen(() -> askOnceMore(activity, erase));"));
        final String settings = code("AirLockSettingsActivity.java");
        assertTrue(settings.contains("eraseRow.setOnClickListener(v -> LockEraseQuestion.ask(this, () -> {"));
        assertTrue(settings.contains("prefs.edit().putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, checked).apply();"));
    }
}
