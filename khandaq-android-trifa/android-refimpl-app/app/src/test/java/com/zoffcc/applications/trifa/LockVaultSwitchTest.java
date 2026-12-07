package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 14, 17): the lock vault is behind a switch of the build, off until A11
 * brings the recovery key (AppLockHelper.LOCK_VAULT). With it off the PIN record of 4 digits is the lock, as before the
 * vault: a PIN is saved there, checked there, kept there after a right entry, and a vault file is no lock; Change the
 * PIN is not offered, and the PIN screen reads the switch before it uses the vault. Its tries go through LockSession,
 * which keeps the waits of section 6 for it (LockSessionTest; lock/state needs the Keystore, which Robolectric has
 * not, so the waits are not seen here).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockVaultSwitchTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Context context;

    @Before
    public void off()
    {
        context = ApplicationProvider.getApplicationContext();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        AppLockHelper.clearPin(context);
    }

    @After
    public void clean()
    {
        AppLockHelper.clearPin(context);
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    private static String code(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(JAVA + name)), StandardCharsets.UTF_8);
    }

    @Test
    public void the_switch_is_off_in_this_build()
    {
        assertFalse(AppLockHelper.LOCK_VAULT);
        assertFalse(AppLockHelper.vaultOn);
    }

    @Test
    public void with_it_off_the_pin_record_is_the_lock() throws IOException
    {
        assertFalse(AppLockHelper.hasPin(context));
        // A vault file, which a build with the switch on would have made, is no lock here.
        final File vault = AppLockHelper.vaultFile(context);
        assertTrue(vault.getParentFile().mkdirs() || vault.getParentFile().isDirectory());
        Files.write(vault.toPath(), new byte[456]);
        assertFalse(AppLockHelper.hasPin(context));

        AppLockHelper.savePin(context, "1234");
        assertTrue(AppLockHelper.hasPin(context));
        assertTrue(AppLockHelper.verifyPin(context, "1234"));
        assertFalse(AppLockHelper.verifyPin(context, "1235"));
        final LockSession lock = AppLockHelper.lockSession(context);
        assertEquals(LockVault.FORMAT_FOUR, lock.format());
        assertFalse(lock.attempt("1235").right);
        final LockSession.Result right = lock.attempt("1234");
        assertTrue(right.right);
        assertNull("nothing is opened or made", right.opened);
        assertTrue("a right entry keeps the record", AppLockHelper.hasOldPin(context));
        assertNull(lock.make("582039", LockVault.FORMAT_SIX));

        AppLockHelper.clearPin(context);
        assertFalse(AppLockHelper.hasPin(context));
        assertTrue("turning it off with the switch off leaves a vault file alone", vault.exists());
    }

    @Test
    public void the_screens_read_the_switch_before_they_use_the_vault() throws IOException
    {
        final String pin = code("PinActivity.java");
        assertTrue(pin.contains("vault = AppLockHelper.vaultOn;"));
        assertTrue(pin.contains("format = LockVault.FORMAT_FOUR;"));
        assertTrue(pin.contains(
                "if (!vault && (MODE_CHANGE.equals(mode) || MODE_BIOMETRIC.equals(mode) || MODE_OPEN.equals(mode)\n"
                + "                           || MODE_LEVEL.equals(mode) || MODE_FORMAT.equals(mode)))"));
        assertTrue(pin.contains("chosen(typed, vault && weakNew(typed));"));
        assertTrue(pin.contains("final LockSession.Result result = lock.attempt(typed);"));
        assertTrue(pin.contains("AppLockHelper.savePin(this, first);"));
        final String details = code("AirLockSettingsActivity.java");
        assertTrue(details.contains("lockSwitch.isChecked() && AppLockHelper.vaultOn"));
        final String helper = code("AppLockHelper.java");
        assertTrue(helper.contains("LockVault.DEFAULT_PASSES, LockVault.DEFAULT_MEMORY_KIB, vaultOn);"));
        assertTrue(helper.contains("static volatile boolean vaultOn = LOCK_VAULT;"));
    }
}
