package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 15): the phone verifies the signature of the update manifest as the desktop and iOS do, against
 * tools/updates/sshsig_vectors.json (25 cases of one throwaway key), and trusts the release key published on
 * khandaq.org, which is not the key of the vectors.
 */
public class SshSigTest
{
    private static final String VECTORS = "../../../tools/updates/sshsig_vectors.json";
    private static final String PUBLISHED = "../../../web/downloads/KHANDAQ-RELEASE-SIGNING.pub";
    private static JsonObject all;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        all = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
    }

    @Test
    public void verifiesAsTheVectorsSay()
    {
        final byte[] key = SshSig.ed25519Key(all.get("publicKey").getAsString());
        assertNotNull(key);
        final List<String> wrong = new ArrayList<>();
        int valid = 0;
        for (final JsonElement element : all.getAsJsonArray("cases"))
        {
            final JsonObject one = element.getAsJsonObject();
            final byte[] message = Base64.getDecoder().decode(one.get("message").getAsString());
            final byte[] signature = one.get("signature").getAsString().getBytes(StandardCharsets.UTF_8);
            final boolean want = one.get("valid").getAsBoolean();
            final boolean got = SshSig.verify(message, signature, key, one.get("namespace").getAsString(),
                                              UpdateTestSigner.JDK);
            if (got != want)
            {
                wrong.add(one.get("name").getAsString() + ": " + got);
            }
            valid += want ? 1 : 0;
        }
        assertEquals("", String.join("\n", wrong));
        assertEquals(25, all.getAsJsonArray("cases").size());
        assertTrue("valid and invalid cases both", valid > 0 && valid < 25);
    }

    @Test
    public void takesTheKeyOfTheSignatureIntoAccount()
    {
        // The other key verifies the one case it signed, and nothing signed by the key of the vectors.
        final byte[] other = SshSig.ed25519Key(all.get("otherKey").getAsString());
        assertNotNull(other);
        int byOther = 0;
        for (final JsonElement element : all.getAsJsonArray("cases"))
        {
            final JsonObject one = element.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final boolean got = SshSig.verify(Base64.getDecoder().decode(one.get("message").getAsString()),
                                              one.get("signature").getAsString().getBytes(StandardCharsets.UTF_8),
                                              other, one.get("namespace").getAsString(), UpdateTestSigner.JDK);
            assertEquals(name, "signed by another key".equals(name), got);
            byOther += got ? 1 : 0;
        }
        assertEquals(1, byOther);
    }

    @Test
    public void verifiesWhatTheThrowawaySignerSigns()
    {
        final UpdateTestSigner signer = new UpdateTestSigner();
        final byte[] message = "{\"schema\": \"khandaq-update/2\"}\n".getBytes(StandardCharsets.UTF_8);
        final byte[] signature = signer.sign(message, UpdatePolicy.NAMESPACE);
        assertTrue(SshSig.verify(message, signature, signer.publicKey, UpdatePolicy.NAMESPACE, UpdateTestSigner.JDK));
        assertFalse(SshSig.verify(message, signature, signer.publicKey, "khandaq-desktop-update", UpdateTestSigner.JDK));
        assertFalse(SshSig.verify(message, signature, new UpdateTestSigner().publicKey, UpdatePolicy.NAMESPACE,
                                  UpdateTestSigner.JDK));
        final byte[] changed = message.clone();
        changed[3] ^= 1;
        assertFalse(SshSig.verify(changed, signature, signer.publicKey, UpdatePolicy.NAMESPACE, UpdateTestSigner.JDK));
        // A verifier that says yes to anything is still held to the blob around the signature.
        assertFalse(SshSig.verify(message, signature, signer.publicKey, "khandaq-release", (m, s, k) -> true));
        assertFalse(SshSig.verify(message, new byte[0], signer.publicKey, UpdatePolicy.NAMESPACE, (m, s, k) -> true));
    }

    @Test
    public void trustsThePublishedReleaseKeyAlone() throws Exception
    {
        final String[] published = new String(Files.readAllBytes(new File(PUBLISHED).toPath()),
                                               StandardCharsets.US_ASCII).trim().split("\\s+");
        assertEquals("ssh-ed25519", published[0]);
        assertEquals(published[1], UpdateCheck.RELEASE_KEY);
        final byte[] release = SshSig.ed25519Key(UpdateCheck.RELEASE_KEY);
        assertNotNull(release);
        assertEquals(32, release.length);
        assertFalse("the vectors are signed by a throwaway key",
                    UpdateCheck.RELEASE_KEY.equals(all.get("publicKey").getAsString()));
        final JsonObject first = all.getAsJsonArray("cases").get(0).getAsJsonObject();
        assertFalse(SshSig.verify(Base64.getDecoder().decode(first.get("message").getAsString()),
                                  first.get("signature").getAsString().getBytes(StandardCharsets.UTF_8), release,
                                  UpdatePolicy.NAMESPACE, UpdateTestSigner.JDK));
    }

    @Test
    public void readsOnlyAnEd25519KeyBlob()
    {
        assertNull(SshSig.ed25519Key(null));
        assertNull(SshSig.ed25519Key(""));
        assertNull(SshSig.ed25519Key(UpdateCheck.RELEASE_KEY.substring(0, UpdateCheck.RELEASE_KEY.length() - 4)));
        assertNull(SshSig.ed25519Key(UpdateCheck.RELEASE_KEY + "AAAA"));
        final byte[] key = SshSig.ed25519Key(UpdateCheck.RELEASE_KEY);
        final byte[] blob = UpdateTestSigner.concat(SshSig.sshString("ssh-ed25519".getBytes(StandardCharsets.US_ASCII)),
                                                    SshSig.sshString(key));
        assertArrayEquals(key, SshSig.ed25519Key(Base64.getEncoder().encodeToString(blob)));
        final byte[] rsa = UpdateTestSigner.concat(SshSig.sshString("ssh-rsa".getBytes(StandardCharsets.US_ASCII)),
                                                   SshSig.sshString(key));
        assertNull(SshSig.ed25519Key(Base64.getEncoder().encodeToString(rsa)));
    }
}
