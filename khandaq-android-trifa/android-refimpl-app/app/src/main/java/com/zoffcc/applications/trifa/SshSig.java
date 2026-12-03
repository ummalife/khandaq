package com.zoffcc.applications.trifa;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;

/**
 * KHANDAQ (task 15): an OpenSSH signature (PROTOCOL.sshsig) over the update manifest, checked as the desktop's
 * SshSig::verify and the reference (tools/updates/update_reference.py, verify_sshsig) check it, run against
 * tools/updates/sshsig_vectors.json by SshSigTest: the armour, the SSHSIG magic, version 1, this ssh-ed25519 key,
 * this namespace, an empty reserved field, sha512 and a 64-byte ssh-ed25519 signature with nothing after any of it;
 * then Ed25519 over what the key signed. The Ed25519 arithmetic is the {@link Verifier}'s: libsodium through JNI in
 * the app, the JDK's in the JVM tests. Pure Java.
 */
final class SshSig
{
    /** The Ed25519 check of a raw 64-byte signature by a raw 32-byte key. */
    interface Verifier
    {
        boolean verify(byte[] message, byte[] signature, byte[] publicKey);
    }

    /** libsodium's crypto_sign_verify_detached, shipped in the app (MainActivity.khandaq_ed25519_verify). */
    static final Verifier NATIVE = (message, signature, publicKey) -> {
        try
        {
            return MainActivity.khandaq_ed25519_verify(message, message.length, signature, publicKey) == 0;
        }
        catch (Throwable e)
        {
            // The native library is not there: nothing verifies.
            return false;
        }
    };

    private static final byte[] BEGIN = "-----BEGIN SSH SIGNATURE-----".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] END = "-----END SSH SIGNATURE-----".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] KEY_TYPE = "ssh-ed25519".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] HASH_NAME = "sha512".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] MAGIC = "SSHSIG".getBytes(StandardCharsets.US_ASCII);
    private static final int KEY_SIZE = 32;
    private static final int SIGNATURE_SIZE = 64;
    private static final int ARMOUR_LIMIT = 16 * 1024;

    private SshSig()
    {
    }

    /** Reads the SSH wire format: big-endian lengths, each string within what is left. */
    private static final class Reader
    {
        private final byte[] data;
        private int at;

        Reader(final byte[] data)
        {
            this.data = data;
        }

        byte[] raw(final int count)
        {
            if (count < 0 || count > data.length - at)
            {
                return null;
            }
            final byte[] out = Arrays.copyOfRange(data, at, at + count);
            at += count;
            return out;
        }

        long u32()
        {
            if (data.length - at < 4)
            {
                return -1;
            }
            final long value = ((data[at] & 0xFFL) << 24) | ((data[at + 1] & 0xFFL) << 16)
                               | ((data[at + 2] & 0xFFL) << 8) | (data[at + 3] & 0xFFL);
            at += 4;
            return value;
        }

        byte[] string()
        {
            final long length = u32();
            if (length < 0 || length > data.length - at)
            {
                return null;
            }
            return raw((int) length);
        }

        boolean atEnd()
        {
            return at == data.length;
        }
    }

    static byte[] sshString(final byte[] value)
    {
        final byte[] out = new byte[4 + value.length];
        out[0] = (byte) (value.length >>> 24);
        out[1] = (byte) (value.length >>> 16);
        out[2] = (byte) (value.length >>> 8);
        out[3] = (byte) value.length;
        System.arraycopy(value, 0, out, 4, value.length);
        return out;
    }

    private static boolean base64Character(final int c)
    {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '/'
               || c == '=';
    }

    /** Base64 decoded only when encoding the result again gives the same text; else null. */
    private static byte[] decodeCanonical(final byte[] base64)
    {
        if (base64.length == 0 || base64.length % 4 != 0)
        {
            return null;
        }
        for (final byte c : base64)
        {
            if (!base64Character(c))
            {
                return null;
            }
        }
        try
        {
            final byte[] out = Base64.getDecoder().decode(base64);
            return Arrays.equals(Base64.getEncoder().encode(out), base64) ? out : null;
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    private static boolean whitespace(final byte c)
    {
        return c == ' ' || c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r';
    }

    private static boolean startsWith(final byte[] data, final int from, final int to, final byte[] prefix)
    {
        if (to - from < prefix.length)
        {
            return false;
        }
        for (int i = 0; i < prefix.length; i++)
        {
            if (data[from + i] != prefix[i])
            {
                return false;
            }
        }
        return true;
    }

    /** The SSHSIG blob of an armoured signature, or null (the rules of update_reference.dearmor). */
    static byte[] dearmor(final byte[] armoured)
    {
        if (armoured == null || armoured.length > ARMOUR_LIMIT)
        {
            return null;
        }
        int start = 0;
        int end = armoured.length;
        while (start < end && whitespace(armoured[start]))
        {
            start++;
        }
        while (end > start && whitespace(armoured[end - 1]))
        {
            end--;
        }
        if (end - start < BEGIN.length + END.length || !startsWith(armoured, start, end, BEGIN)
            || !startsWith(armoured, end - END.length, end, END))
        {
            return null;
        }
        final int bodyStart = start + BEGIN.length;
        final int bodyEnd = end - END.length;
        // The armour lines stand on lines of their own.
        final boolean opens = (bodyEnd - bodyStart >= 1 && armoured[bodyStart] == '\n')
                              || (bodyEnd - bodyStart >= 2 && armoured[bodyStart] == '\r'
                                  && armoured[bodyStart + 1] == '\n');
        if (!opens || armoured[bodyEnd - 1] != '\n')
        {
            return null;
        }
        final ByteArrayOutputStream base64 = new ByteArrayOutputStream(bodyEnd - bodyStart);
        for (int i = bodyStart; i < bodyEnd; i++)
        {
            final byte c = armoured[i];
            if (c == '\n' || c == '\r')
            {
                continue;
            }
            if (!base64Character(c))
            {
                return null;
            }
            base64.write(c);
        }
        return decodeCanonical(base64.toByteArray());
    }

    /** The 32 bytes of an Ed25519 key from the base64 blob of an OpenSSH public key line; null when it is not one. */
    static byte[] ed25519Key(final String base64Blob)
    {
        if (base64Blob == null)
        {
            return null;
        }
        final byte[] blob = decodeCanonical(base64Blob.getBytes(StandardCharsets.US_ASCII));
        if (blob == null)
        {
            return null;
        }
        final Reader reader = new Reader(blob);
        final byte[] type = reader.string();
        final byte[] key = type == null ? null : reader.string();
        if (type == null || !Arrays.equals(type, KEY_TYPE) || key == null || key.length != KEY_SIZE
            || !reader.atEnd())
        {
            return null;
        }
        return key;
    }

    /** Whether armoured is a signature over message by publicKey (32 bytes) in nameSpace. */
    static boolean verify(final byte[] message, final byte[] armoured, final byte[] publicKey, final String nameSpace,
                          final Verifier verifier)
    {
        if (message == null || publicKey == null || publicKey.length != KEY_SIZE || nameSpace == null
            || nameSpace.isEmpty() || verifier == null)
        {
            return false;
        }
        final byte[] blob = dearmor(armoured);
        if (blob == null)
        {
            return false;
        }
        final Reader reader = new Reader(blob);
        final byte[] magic = reader.raw(MAGIC.length);
        if (magic == null || !Arrays.equals(magic, MAGIC) || reader.u32() != 1)
        {
            return false;
        }
        final byte[] signer = reader.string();
        final byte[] signedNameSpace = signer == null ? null : reader.string();
        final byte[] reserved = signedNameSpace == null ? null : reader.string();
        final byte[] hashName = reserved == null ? null : reader.string();
        final byte[] signature = hashName == null ? null : reader.string();
        if (signature == null || !reader.atEnd())
        {
            return false;
        }
        final byte[] expectedSigner = concat(sshString(KEY_TYPE), sshString(publicKey));
        if (!Arrays.equals(signer, expectedSigner)
            || !Arrays.equals(signedNameSpace, nameSpace.getBytes(StandardCharsets.US_ASCII)) || reserved.length != 0
            || !Arrays.equals(hashName, HASH_NAME))
        {
            return false;
        }
        final Reader inner = new Reader(signature);
        final byte[] type = inner.string();
        final byte[] raw = type == null ? null : inner.string();
        if (type == null || !Arrays.equals(type, KEY_TYPE) || raw == null || raw.length != SIGNATURE_SIZE
            || !inner.atEnd())
        {
            return false;
        }
        // What the key signed: the magic, then the namespace, the reserved field, the hash name and the hash of the
        // message, each as an SSH string.
        final byte[] digest;
        try
        {
            digest = MessageDigest.getInstance("SHA-512").digest(message);
        }
        catch (Exception e)
        {
            return false;
        }
        final byte[] signedData = concat(MAGIC, sshString(signedNameSpace), sshString(reserved), sshString(hashName),
                                         sshString(digest));
        return verifier.verify(signedData, raw, publicKey);
    }

    private static byte[] concat(final byte[]... parts)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts)
        {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }
}
