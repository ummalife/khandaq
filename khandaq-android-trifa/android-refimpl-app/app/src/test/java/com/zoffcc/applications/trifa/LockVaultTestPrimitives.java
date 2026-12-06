package com.zoffcc.applications.trifa;

import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.modes.ChaCha20Poly1305;
import org.bouncycastle.crypto.params.AEADParameters;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.crypto.params.KeyParameter;

import java.security.SecureRandom;
import java.util.Arrays;

/**
 * KHANDAQ (task 18, A2): the vault's primitives for the JVM tests, where libjni-c-toxcore.so does not load: Argon2id
 * v1.3 from Bouncy Castle, and XChaCha20-Poly1305 as libsodium makes it (HChaCha20 of the key and the first 16 bytes
 * of the nonce, then ChaCha20-Poly1305 IETF under that key with four zero bytes and the last 8). The vectors hold both
 * to libsodium's own answers; LockCryptoNativeTest holds the native ones to the same vectors on a device.
 */
final class LockVaultTestPrimitives implements LockVault.Primitives
{
    private final SecureRandom random = new SecureRandom();

    @Override
    public byte[] argon2id(final byte[] password, final byte[] salt, final int passes, final int memoryKib)
    {
        final Argon2BytesGenerator generator = new Argon2BytesGenerator();
        generator.init(new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                               .withVersion(Argon2Parameters.ARGON2_VERSION_13).withSalt(salt).withIterations(passes)
                               .withMemoryAsKB(memoryKib).withParallelism(1).build());
        final byte[] out = new byte[32];
        generator.generateBytes(password, out);
        return out;
    }

    @Override
    public byte[] seal(final byte[] key, final byte[] nonce, final byte[] plain, final byte[] associated)
    {
        return aead(true, key, nonce, plain, associated);
    }

    @Override
    public byte[] open(final byte[] key, final byte[] nonce, final byte[] sealed, final byte[] associated)
    {
        return aead(false, key, nonce, sealed, associated);
    }

    @Override
    public byte[] random(final int size)
    {
        final byte[] out = new byte[size];
        random.nextBytes(out);
        return out;
    }

    private static byte[] aead(final boolean seal, final byte[] key, final byte[] nonce, final byte[] input,
                               final byte[] associated)
    {
        final byte[] subkey = hchacha20(key, Arrays.copyOf(nonce, 16));
        final byte[] ietfNonce = new byte[12];
        System.arraycopy(nonce, 16, ietfNonce, 4, 8);
        final ChaCha20Poly1305 cipher = new ChaCha20Poly1305();
        cipher.init(seal, new AEADParameters(new KeyParameter(subkey), 128, ietfNonce, associated));
        final byte[] out = new byte[cipher.getOutputSize(input.length)];
        try
        {
            final int written = cipher.processBytes(input, 0, input.length, out, 0);
            cipher.doFinal(out, written);
            return out;
        }
        catch (InvalidCipherTextException e)
        {
            return null;
        }
    }

    /** HChaCha20 (draft-irtf-cfrg-xchacha): 20 rounds over the key and 16 nonce bytes, words 0..3 and 12..15 out. */
    static byte[] hchacha20(final byte[] key, final byte[] nonce16)
    {
        final int[] s = new int[16];
        s[0] = 0x61707865;
        s[1] = 0x3320646E;
        s[2] = 0x79622D32;
        s[3] = 0x6B206574;
        for (int i = 0; i < 8; i++)
        {
            s[4 + i] = le32(key, 4 * i);
        }
        for (int i = 0; i < 4; i++)
        {
            s[12 + i] = le32(nonce16, 4 * i);
        }
        for (int round = 0; round < 10; round++)
        {
            quarter(s, 0, 4, 8, 12);
            quarter(s, 1, 5, 9, 13);
            quarter(s, 2, 6, 10, 14);
            quarter(s, 3, 7, 11, 15);
            quarter(s, 0, 5, 10, 15);
            quarter(s, 1, 6, 11, 12);
            quarter(s, 2, 7, 8, 13);
            quarter(s, 3, 4, 9, 14);
        }
        final byte[] out = new byte[32];
        final int[] words = {s[0], s[1], s[2], s[3], s[12], s[13], s[14], s[15]};
        for (int i = 0; i < 8; i++)
        {
            out[4 * i] = (byte) words[i];
            out[4 * i + 1] = (byte) (words[i] >>> 8);
            out[4 * i + 2] = (byte) (words[i] >>> 16);
            out[4 * i + 3] = (byte) (words[i] >>> 24);
        }
        return out;
    }

    private static void quarter(final int[] s, final int a, final int b, final int c, final int d)
    {
        s[a] += s[b];
        s[d] = Integer.rotateLeft(s[d] ^ s[a], 16);
        s[c] += s[d];
        s[b] = Integer.rotateLeft(s[b] ^ s[c], 12);
        s[a] += s[b];
        s[d] = Integer.rotateLeft(s[d] ^ s[a], 8);
        s[c] += s[d];
        s[b] = Integer.rotateLeft(s[b] ^ s[c], 7);
    }

    private static int le32(final byte[] b, final int at)
    {
        return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8) | ((b[at + 2] & 0xFF) << 16) | ((b[at + 3] & 0xFF) << 24);
    }
}
