package com.zoffcc.applications.trifa;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * KHANDAQ (task 15): a throwaway Ed25519 key of the JDK, made for one test run and never written anywhere, that signs
 * as ssh-keygen -Y sign does (SSHSIG, sha512), and the JDK's Ed25519 as the verifier of SshSig in place of the native
 * library the JVM has not.
 */
final class UpdateTestSigner
{
    /** The DER of an X.509 Ed25519 public key, before its 32 bytes (RFC 8410). */
    private static final byte[] X509_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    static final SshSig.Verifier JDK = (message, signature, publicKey) -> {
        try
        {
            final byte[] encoded = new byte[X509_PREFIX.length + publicKey.length];
            System.arraycopy(X509_PREFIX, 0, encoded, 0, X509_PREFIX.length);
            System.arraycopy(publicKey, 0, encoded, X509_PREFIX.length, publicKey.length);
            final PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
            final Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(message);
            return verifier.verify(signature);
        }
        catch (GeneralSecurityException | IllegalArgumentException e)
        {
            return false;
        }
    };

    private final KeyPair pair;
    /** The 32 bytes of the public key. */
    final byte[] publicKey;

    UpdateTestSigner()
    {
        try
        {
            pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        }
        catch (GeneralSecurityException e)
        {
            throw new IllegalStateException(e);
        }
        final byte[] encoded = pair.getPublic().getEncoded();
        if (encoded.length != X509_PREFIX.length + 32
            || !Arrays.equals(Arrays.copyOf(encoded, X509_PREFIX.length), X509_PREFIX))
        {
            throw new IllegalStateException("not an X.509 Ed25519 key");
        }
        publicKey = Arrays.copyOfRange(encoded, X509_PREFIX.length, encoded.length);
    }

    /** The armoured SSHSIG over message in nameSpace, as ssh-keygen writes it. */
    byte[] sign(final byte[] message, final String nameSpace)
    {
        try
        {
            final byte[] type = "ssh-ed25519".getBytes(StandardCharsets.US_ASCII);
            final byte[] magic = "SSHSIG".getBytes(StandardCharsets.US_ASCII);
            final byte[] space = nameSpace.getBytes(StandardCharsets.US_ASCII);
            final byte[] hashName = "sha512".getBytes(StandardCharsets.US_ASCII);
            final byte[] digest = MessageDigest.getInstance("SHA-512").digest(message);
            final byte[] signed = concat(magic, SshSig.sshString(space), SshSig.sshString(new byte[0]),
                                         SshSig.sshString(hashName), SshSig.sshString(digest));
            final Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(pair.getPrivate());
            signer.update(signed);
            final byte[] raw = signer.sign();
            final byte[] blob = concat(magic, new byte[]{0, 0, 0, 1},
                                       SshSig.sshString(concat(SshSig.sshString(type), SshSig.sshString(publicKey))),
                                       SshSig.sshString(space), SshSig.sshString(new byte[0]),
                                       SshSig.sshString(hashName),
                                       SshSig.sshString(concat(SshSig.sshString(type), SshSig.sshString(raw))));
            final String base64 = Base64.getEncoder().encodeToString(blob);
            final StringBuilder armour = new StringBuilder("-----BEGIN SSH SIGNATURE-----\n");
            for (int at = 0; at < base64.length(); at += 70)
            {
                armour.append(base64, at, Math.min(base64.length(), at + 70)).append('\n');
            }
            return armour.append("-----END SSH SIGNATURE-----\n").toString().getBytes(StandardCharsets.US_ASCII);
        }
        catch (GeneralSecurityException e)
        {
            throw new IllegalStateException(e);
        }
    }

    static byte[] concat(final byte[]... parts)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts)
        {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }
}
