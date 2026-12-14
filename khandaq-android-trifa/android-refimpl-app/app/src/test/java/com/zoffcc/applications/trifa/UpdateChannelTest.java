package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SYS-07, 14.12.2026): the channel of a copy (docs/UPDATES.md sections 2.2 and 12.6). Google Play's
 * install is on play; a copy anything else installed is on direct only when it is signed with the Play App Signing
 * certificate, the key of the APK on khandaq.org, which then installs over it; any other copy, and a debug build, has
 * no channel and never checks. The certificates are read from the system as a copy has them: its signing history from
 * Android 9, its one signer before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class UpdateChannelTest
{
    private static final String OTHER = "d9afbb34ad2ed18d48263812143eb04a9de944b6ca1e88aacaa5635848bf4c5e";
    private static final List<String> PLAY_SIGNED = Collections.singletonList(UpdateCheck.PLAY_SIGNING_CERTIFICATE);

    @Test
    public void googlePlaysInstallIsOnPlayWhateverItsKey()
    {
        assertEquals(UpdatePolicy.PLAY, UpdateFlow.channelFor(false, UpdateCheck.PLAY_INSTALLER, PLAY_SIGNED));
        assertEquals("Play's internal sharing signs with a key of its own", UpdatePolicy.PLAY,
                     UpdateFlow.channelFor(false, UpdateCheck.PLAY_INSTALLER, Collections.singletonList(OTHER)));
    }

    @Test
    public void aCopyOfGooglePlaysKeyFromElsewhereIsOnDirect()
    {
        // The APK of khandaq.org opened in a browser or a file manager, one from GitHub or AppGallery, or adb.
        for (final String installer : Arrays.asList("com.google.android.packageinstaller", "com.android.chrome",
                                                    "com.huawei.appmarket", null))
        {
            assertEquals(String.valueOf(installer), UpdatePolicy.DIRECT,
                         UpdateFlow.channelFor(false, installer, PLAY_SIGNED));
        }
        assertEquals("Google Play's key before a rotation", UpdatePolicy.DIRECT,
                     UpdateFlow.channelFor(false, null, Arrays.asList(UpdateCheck.PLAY_SIGNING_CERTIFICATE, OTHER)));
    }

    @Test
    public void aCopyOfAnotherKeyHasNoChannel()
    {
        // A tester's APK, a build of the upload key: the APK of khandaq.org would not install over it.
        assertNull(UpdateFlow.channelFor(false, "com.google.android.packageinstaller", Collections.singletonList(OTHER)));
        assertNull("the system said nothing of its signers",
                   UpdateFlow.channelFor(false, null, Collections.<String>emptyList()));
        assertNull("a certificate is compared whole",
                   UpdateFlow.channelFor(false, null, Collections.singletonList(
                           UpdateCheck.PLAY_SIGNING_CERTIFICATE.toUpperCase(Locale.ROOT))));
    }

    @Test
    public void aDebugBuildNeverChecks()
    {
        assertNull(UpdateFlow.channelFor(true, UpdateCheck.PLAY_INSTALLER, PLAY_SIGNED));
        assertNull(UpdateFlow.channelFor(true, null, PLAY_SIGNED));
    }

    @Test
    public void theCertificatesAreTheSigningHistoryFromAndroid9() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Signature first = new Signature(new byte[]{1, 2, 3});
        final Signature last = new Signature(new byte[]{4, 5, 6});
        install(context, signing(new Signature[]{last}, new Signature[]{first, last}), null);
        assertEquals(Arrays.asList(sha256(first), sha256(last)), UpdateFlow.signingCertificatesOf(context));
        install(context, signing(new Signature[]{first, last}, null), null);
        assertTrue("two signers: no certificate is taken", UpdateFlow.signingCertificatesOf(context).isEmpty());
    }

    @Test
    @Config(sdk = 27)
    public void theCertificateIsTheOneSignerBeforeAndroid9() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Signature one = new Signature(new byte[]{7, 8, 9});
        install(context, null, new Signature[]{one});
        assertEquals(Collections.singletonList(sha256(one)), UpdateFlow.signingCertificatesOf(context));
        install(context, null, new Signature[]{one, new Signature(new byte[]{10})});
        assertTrue("two signers: no certificate is taken", UpdateFlow.signingCertificatesOf(context).isEmpty());
    }

    private static SigningInfo signing(final Signature[] signers, final Signature[] history)
    {
        final SigningInfo info = Shadow.newInstanceOf(SigningInfo.class);
        shadowOf(info).setSignatures(signers);
        if (history != null)
        {
            shadowOf(info).setPastSigningCertificates(history);
        }
        return info;
    }

    @SuppressWarnings("deprecation")
    private static void install(final Context context, final SigningInfo signing, final Signature[] signatures)
    {
        final PackageInfo info = new PackageInfo();
        info.packageName = context.getPackageName();
        if (signing != null)
        {
            // Android 9 and later only: before, PackageInfo has no such field.
            info.signingInfo = signing;
        }
        info.signatures = signatures;
        shadowOf(context.getPackageManager()).installPackage(info);
    }

    private static String sha256(final Signature signature) throws Exception
    {
        final StringBuilder hex = new StringBuilder();
        for (final byte b : MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()))
        {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        return hex.toString();
    }
}
