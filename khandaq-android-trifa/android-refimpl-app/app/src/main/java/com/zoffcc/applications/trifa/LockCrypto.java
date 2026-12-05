package com.zoffcc.applications.trifa;

import java.util.Arrays;

/**
 * KHANDAQ (task 18, A1; docs/DESIGN-spaces.md 5.2, 5.4, F4): the two primitives of the lock vault, Argon2id v1.3 and
 * XChaCha20-Poly1305 (IETF), from the libsodium 1.0.18 linked into libjni-c-toxcore.so. The vault itself (A2) is
 * built on these in Java and held to the shared vectors (tools/spaces/spaces_vectors.json), as the desktop's is.
 *
 * Every method refuses a malformed argument with an IllegalArgumentException before it reaches the native code, so
 * that a wrong length is a programming error and never a quiet empty result; a native failure gives null.
 */
public final class LockCrypto
{
    public static final int KEY_BYTES = 32;
    public static final int SALT_BYTES = 16;
    public static final int NONCE_BYTES = 24;
    public static final int TAG_BYTES = 16;
    /** The parameters of the vault (5.2): 3 passes, 64 MiB. */
    public static final int DEFAULT_PASSES = 3;
    public static final int DEFAULT_MEMORY_KIB = 64 * 1024;

    private LockCrypto()
    {
    }

    /**
     * X = Argon2id v1.3 (password, salt, passes, memoryKib KiB, p = 1), 32 bytes. Slow on purpose (about half a
     * second at the vault's parameters): never on the main thread. The caller wipes the password once it returns.
     *
     * @return the 32 bytes, or null when libsodium could not have the memory
     */
    public static byte[] argon2id(final byte[] password, final byte[] salt, final int passes, final int memoryKib)
    {
        if (password == null || salt == null || salt.length != SALT_BYTES || passes < 1 || memoryKib < 8)
        {
            throw new IllegalArgumentException("argon2id: a password, a salt of 16 bytes, passes and memory");
        }
        final byte[] x = new byte[KEY_BYTES];
        if (MainActivity.khandaq_argon2id(password, password.length, salt, passes, memoryKib, x) != 0)
        {
            Arrays.fill(x, (byte) 0);
            return null;
        }
        return x;
    }

    /** The plain text sealed under key and nonce, with associated bound to it: the ciphertext and its 16-byte tag. */
    public static byte[] seal(final byte[] key, final byte[] nonce, final byte[] plain, final byte[] associated)
    {
        checkKeyAndNonce(key, nonce);
        if (plain == null || associated == null)
        {
            throw new IllegalArgumentException("seal: a plain text and associated data, both possibly empty");
        }
        final byte[] sealed = new byte[plain.length + TAG_BYTES];
        if (MainActivity.khandaq_xchacha_seal(key, nonce, plain, plain.length, associated, associated.length, sealed)
            != 0)
        {
            return null;
        }
        return sealed;
    }

    /** The plain text of sealed, or null when its tag does not hold under key, nonce and associated. */
    public static byte[] open(final byte[] key, final byte[] nonce, final byte[] sealed, final byte[] associated)
    {
        checkKeyAndNonce(key, nonce);
        if (sealed == null || sealed.length < TAG_BYTES || associated == null)
        {
            throw new IllegalArgumentException("open: a sealed text of at least its tag, and associated data");
        }
        final byte[] plain = new byte[sealed.length - TAG_BYTES];
        if (MainActivity.khandaq_xchacha_open(key, nonce, sealed, sealed.length, associated, associated.length, plain)
            != 0)
        {
            return null;
        }
        return plain;
    }

    private static void checkKeyAndNonce(final byte[] key, final byte[] nonce)
    {
        if (key == null || key.length != KEY_BYTES || nonce == null || nonce.length != NONCE_BYTES)
        {
            throw new IllegalArgumentException("a key of 32 bytes and a nonce of 24");
        }
    }
}
