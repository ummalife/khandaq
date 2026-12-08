package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 7.2, 13.1, 13.3): the input format row of Settings > Privacy > Lock. It
 * offers 6 digits, 4 digits and a password, only for a lock of the vault; another format goes to the PIN screen, which
 * asks for the current PIN in the format in force, then the new one in the new format, refused by 7.2 alone, and makes
 * the vault again with the same space key (LockSession.changeFormat, held in LockSessionTest).
 */
public class LockFormatWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String code(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(JAVA + name)), StandardCharsets.UTF_8);
    }

    @Test
    public void the_row_offers_the_three_formats_of_a_lock_of_the_vault()
    {
        assertArrayEquals(new int[]{LockVault.FORMAT_SIX, LockVault.FORMAT_FOUR, LockVault.FORMAT_PASSWORD},
                          AirLockSettingsActivity.FORMATS);
        for (final int each : AirLockSettingsActivity.FORMATS)
        {
            assertTrue(AirLockSettingsActivity.formatShown(each));
            assertTrue(PinActivity.formatOffered(each));
        }
        // No lock (format -1) and anything else: no row, and the PIN screen moves to nothing.
        assertFalse(AirLockSettingsActivity.formatShown(-1));
        assertFalse(PinActivity.formatOffered(5));
    }

    @Test
    public void the_row_follows_the_vault_and_opens_the_pin_screen_in_the_new_format() throws IOException
    {
        final String settings = code("AirLockSettingsActivity.java");
        assertTrue(settings.contains("final int format = lockSwitch.isChecked() && AppLockHelper.vaultOn\n"
                                     + "                               ? AppLockHelper.lockSession(this).format() : -1;"));
        assertTrue(settings.contains("formatRow.setVisibility(formatShown(format) ? View.VISIBLE : View.GONE);"));
        assertTrue(settings.contains("move.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_FORMAT);\n"
                                     + "                                    move.putExtra(PinActivity.EXTRA_FORMAT, each);"));
        // A11: the question first, as another format brings a new recovery key (11).
        assertTrue(settings.contains("AirQuestion.ask(this, getString(R.string.air_lock_format_title, formatName(this, each)),"));
        assertTrue(settings.contains("plateOf(this, lockRow, timeoutRow, formatRow, changeRow"));
    }

    @Test
    public void the_pin_screen_asks_the_current_pin_then_the_new_one_in_the_new_format() throws IOException
    {
        final String pin = code("PinActivity.java");
        assertTrue("without the vault there is no format to change",
                   pin.contains("|| MODE_LEVEL.equals(mode) || MODE_FORMAT.equals(mode) || MODE_RECOVERY.equals(mode)\n"
                                + "                           || MODE_SPACE.equals(mode) || MODE_DELETE.equals(mode)))\n"
                                + "            {\n"
                                + "                // Changing the PIN and biometrics come with the vault"));
        assertTrue(pin.contains("if (!formatOffered(newFormat) || newFormat == format)"));
        assertTrue("the input changes once the current PIN opened the lock",
                   pin.contains("                useFormat(newFormat);\n            }\n            moveTo(Step.NEW);"));
        assertTrue(pin.contains("chosen(typed, LockSession.formatRefusal(typed, format) != null);"));
        assertTrue(pin.contains("written = opened != null && lock.changeFormat(opened, first, into, key);"));
    }
}
