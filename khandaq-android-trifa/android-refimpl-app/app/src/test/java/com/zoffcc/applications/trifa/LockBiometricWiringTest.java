package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.hardware.biometrics.BiometricManager;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowBiometricManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A5; docs/DESIGN-spaces.md 9.1, F7): biometrics are the system's own mechanism: the platform's
 * BiometricPrompt with a CryptoObject (no androidx.biometric), over a Keystore key that needs strong biometrics for
 * every use and that a new enrolment invalidates. They need the vault (there is no slot to unwrap without it), go with
 * the lock, and are offered only where the phone can; nothing of a face or a fingerprint is kept, and no boolean opens.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LockBiometricWiringTest
{
    private static final String MAIN = "src/main/";
    private static final String JAVA = MAIN + "java/com/zoffcc/applications/trifa/";

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    @Test
    public void the_key_needs_strong_biometrics_for_every_use_and_a_new_enrolment_ends_it() throws IOException
    {
        final String key = read(JAVA + "LockBiometric.java");
        assertTrue(key.contains("KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT"));
        assertTrue(key.contains(".setBlockModes(KeyProperties.BLOCK_MODE_GCM)"));
        assertTrue(key.contains(".setUserAuthenticationRequired(true)"));
        assertTrue(key.contains(".setInvalidatedByBiometricEnrollment(true)"));
        assertTrue(key.contains("spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);"));
        // Nothing but the key's own validity: no period in which a use needs no prompt.
        assertFalse(key.contains("setUserAuthenticationValidityDurationSeconds"));
    }

    @Test
    public void the_prompt_is_the_platforms_over_a_crypto_object() throws IOException
    {
        final String pin = read(JAVA + "PinActivity.java");
        assertTrue(pin.contains("import android.hardware.biometrics.BiometricPrompt;"));
        assertTrue(pin.contains("new BiometricPrompt.CryptoObject(cipher)"));
        assertTrue(pin.contains("builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG);"));
        // What opens is the slot the answered cipher unwraps, counted as a right PIN (section 6).
        assertTrue(pin.contains("final LockVault.Slot slot = LockBiometric.open(cipher, record);"));
        assertTrue(pin.contains("lock.biometricOpened(slot)"));
        assertTrue(pin.contains("catch (android.security.keystore.KeyPermanentlyInvalidatedException e)"));
        assertTrue(pin.contains(
                "if (!vault && (MODE_CHANGE.equals(mode) || MODE_BIOMETRIC.equals(mode) || MODE_OPEN.equals(mode)"));
        // The lock over the open profile only: before it opens at level 2 the PIN is entered once (5.6).
        assertTrue(pin.contains("biometrics = MODE_UNLOCK.equals(mode) && vault && LockBiometric.on(this)"
                                + " && LockBiometric.available(this);"));
        // F7: no library; the permission the platform's prompt needs.
        assertFalse(read("build.gradle").contains("androidx.biometric"));
        assertTrue(read(MAIN + "AndroidManifest.xml").contains("android.permission.USE_BIOMETRIC"));
    }

    @Test
    public void biometrics_go_with_the_lock_and_need_the_vault() throws IOException
    {
        final String helper = read(JAVA + "AppLockHelper.java");
        final String biometricsGo = "// The biometric copy of the slot and its key go with the lock (task 18, A5).";
        assertTrue(helper.contains("lockSession(c).remove();\n        " + biometricsGo
                                   + "\n        LockBiometric.turnOff(c);"));
        final String settings = read(JAVA + "AirLockSettingsActivity.java");
        assertTrue(settings.contains("lockSwitch.isChecked() && AppLockHelper.vaultOn && AppLockHelper.hasPin(this)"));
        assertTrue(settings.contains("&& LockBiometric.available(this);"));
        assertTrue(settings.contains("on.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_BIOMETRIC);"));
    }

    @Test
    public void biometrics_are_offered_only_where_strong_ones_are_enrolled()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final ShadowBiometricManager shadow = Shadow.extract(context.getSystemService(BiometricManager.class));
        shadow.setCanAuthenticate(false);
        assertFalse(LockBiometric.available(context));
        shadow.setCanAuthenticate(true);
        shadow.setAuthenticatorType(BiometricManager.Authenticators.BIOMETRIC_STRONG);
        assertTrue(LockBiometric.available(context));
        // Offered is not on: on is a record sealed by the prompt.
        assertFalse(LockBiometric.on(context));
    }
}
