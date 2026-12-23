package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    private static String file(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /** The one match of a pattern's first group in a text, or a failure naming what was looked for. */
    private static String only(final String text, final String regex)
    {
        final Matcher found = Pattern.compile(regex).matcher(text);
        assertTrue(regex, found.find());
        final String value = found.group(1);
        assertFalse(regex + " twice", found.find());
        return value;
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
        // As does the PIN asked again before a recovery key held over an absence (docs/DESIGN-spaces.md 11).
        assertTrue("their fields count tries and waits", pin.contains(
                "return step == Step.CURRENT || step == Step.RECOVERY || step == Step.PROFILE || step == Step.AGAIN;"));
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
        // KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 7.2, 11): a new PIN that opens the other space, whose slots
        // are kept, is refused with the words of a weak one, not "Nothing was written", after either space's way back.
        assertTrue(pin.contains("final boolean refused = made == null && lock.forgotRefusal(first, 0) != null;"));
        assertTrue(pin.contains("final boolean refused = made == null && lock.forgotRefusal(first, 1) != null;"));
        final String words = "refuse(refused ? cannotUseWords() : R.string.air_lock_not_written);";
        assertTrue(words, pin.contains(words));
        assertTrue("after both ways back", pin.indexOf(words) != pin.lastIndexOf(words));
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
        assertTrue(pin.contains("getString(R.string.air_lock_remaining, numerals.format(triesLeft))"));
        assertTrue(pin.contains("triesLeft = result.remaining;"));
        assertEquals(3, LockEraseQuestion.HOLD_SECONDS);
        final String question = code("LockEraseQuestion.java");
        assertTrue(question.contains("v.postDelayed(holdDone, HOLD_SECONDS * 1000L);"));
        assertTrue(question.contains("sheet.dismissThen(() -> askOnceMore(activity, erase));"));
        final String settings = code("AirLockSettingsActivity.java");
        assertTrue(settings.contains("eraseRow.setOnClickListener(v -> LockEraseQuestion.ask(this, () -> {"));
        assertTrue(settings.contains("prefs.edit().putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, checked).apply();"));
    }

    /**
     * Since the way back, the lock's words say nothing untrue about it (docs/DESIGN-spaces.md 11, 14). A lock made from
     * the PIN of a build before the vault has no recovery key: its vault is made with none, on Android and on iOS. So
     * the words under New recovery key and the question before another format do not say the person has a key, on any
     * client, and the three say the same. A PIN can be recovered now, so the notes the vault shows (Android's section
     * note, the note and the new PIN's note of iOS) do not say it cannot.
     */
    @Test
    public void the_lock_words_neither_presume_a_recovery_key_nor_deny_one() throws IOException
    {
        assertTrue("an older PIN becomes a vault without a key",
                   code("LockSession.java").contains("opened = make(typed, LockVault.FORMAT_FOUR);"));
        assertTrue(file("../../../khandaq-ios/Antidote/LockSession.swift")
                           .contains("opened = make(typed, format: LockVault.formatFour)"));
        final String android = file("src/main/res/values/strings_air_security.xml");
        final String ios = file("../../../khandaq-ios/Antidote/en.lproj/Localizable.strings");
        final String desktop = file("../../../khandaq-desktop/src/widget/air/airstrings.cpp");
        final String detail = only(android, "<string name=\"air_lock_new_recovery_detail\">([^<]*)</string>");
        final String format = only(android, "<string name=\"air_lock_format_message\">([^<]*)</string>");
        assertEquals(detail, only(ios, "(?m)^\"air_lock_new_recovery_detail\" = \"([^\"]*)\";$"));
        assertEquals(detail, only(desktop, "\\{Text::LockNewRecoveryDetail, QT_TRANSLATE_NOOP3\\(\"Air\", \"([^\"]*)\""));
        assertEquals(format, only(desktop, "\\{Text::LockFormatMessage, QT_TRANSLATE_NOOP3\\(\"Air\", \"([^\"]*)\""));
        for (final String words : new String[]{detail, format})
        {
            assertFalse(words, words.contains("you have now"));
        }
        final String[] notes = {only(android, "<string name=\"air_lock_section_note\">([^<]*)</string>"),
                                only(ios, "(?m)^\"air_security_pin_note\" = \"([^\"]*)\";$"),
                                only(ios, "(?m)^\"air_pin_set_note\" = \"([^\"]*)\";$")};
        for (final String words : notes)
        {
            assertFalse(words, words.contains("cannot be recovered"));
        }
    }
}
