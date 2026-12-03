package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): the hashes of a group file over 200 MiB that its v2 BEGIN carries:
 * SHA-256 of the whole file, and the hash of the notice its sender sent for old members. Kept in the key/value table
 * (g_opts, no schema change) by group and message, on the side that sends the file and on the side that takes it, so
 * that a BEGIN sent again after a restart names the same notice, and a file resumed after a restart is checked whole.
 */
final class GroupFileHashes
{
    /** g_opts key prefix: "kqngcsha_" + group|msg; the value "file hash hex:notice hash hex". */
    static final String PREFIX = "kqngcsha_";
    /** A read of the file for its hash takes at most this much at once (section 4). */
    static final int READ_BYTES = 256 * 1024;

    /** Reads and writes the table; the JVM tests give one of their own. */
    interface Store
    {
        @Nullable
        String get(String key);

        void put(String key, String value);

        void remove(String key);
    }

    static final Store G_OPTS = new Store()
    {
        @Override
        public String get(final String key)
        {
            return HelperGeneric.get_g_opts(key);
        }

        @Override
        public void put(final String key, final String value)
        {
            HelperGeneric.set_g_opts(key, value);
        }

        @Override
        public void remove(final String key)
        {
            HelperGeneric.del_g_opts(key);
        }
    };

    /** The two hashes of one file. */
    static final class Pair
    {
        final byte[] file;
        final byte[] notice;

        Pair(final byte[] file, final byte[] notice)
        {
            this.file = file;
            this.notice = notice;
        }
    }

    private GroupFileHashes()
    {
    }

    static String key(final String groupId, final String msgIdHex)
    {
        return PREFIX + groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHex.toLowerCase(Locale.ROOT);
    }

    static void put(final Store store, final String groupId, final String msgIdHex, final Pair pair)
    {
        store.put(key(groupId, msgIdHex), hex(pair.file) + ":" + hex(pair.notice));
    }

    /** The hashes kept for the file, or null for none or a value that is not two hashes. */
    @Nullable
    static Pair get(final Store store, final String groupId, final String msgIdHex)
    {
        final String value = store.get(key(groupId, msgIdHex));
        if (value == null)
        {
            return null;
        }
        final int colon = value.indexOf(':');
        if (colon != 64 || value.length() != 64 + 1 + 2 * LargeFileRules.NOTICE_HASH_BYTES)
        {
            return null;
        }
        final byte[] file = unhex(value.substring(0, colon));
        final byte[] notice = unhex(value.substring(colon + 1));
        return (file == null || notice == null) ? null : new Pair(file, notice);
    }

    static void forget(final Store store, final String groupId, final String msgIdHex)
    {
        store.remove(key(groupId, msgIdHex));
    }

    /** SHA-256 of what {@code in} gives to its end, read 256 KiB at a time; the stream is the caller's to close. */
    static byte[] sha256Of(final InputStream in) throws IOException
    {
        final MessageDigest digest = sha256();
        final byte[] buffer = new byte[READ_BYTES];
        int n;
        while ((n = in.read(buffer)) != -1)
        {
            digest.update(buffer, 0, n);
        }
        return digest.digest();
    }

    static MessageDigest sha256()
    {
        try
        {
            return MessageDigest.getInstance("SHA-256");
        }
        catch (NoSuchAlgorithmException e)
        {
            // Every Java has SHA-256.
            throw new IllegalStateException(e);
        }
    }

    static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        }
        return out.toString();
    }

    @Nullable
    static byte[] unhex(final String text)
    {
        if ((text.length() & 1) != 0)
        {
            return null;
        }
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            final int hi = Character.digit(text.charAt(2 * i), 16);
            final int lo = Character.digit(text.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0)
            {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
