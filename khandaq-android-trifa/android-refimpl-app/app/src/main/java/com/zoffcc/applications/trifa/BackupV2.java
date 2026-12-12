package com.zoffcc.applications.trifa;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.1 to 2.4 and 3): version 2 of the encrypted backup, the file every client
 * writes and reads: a header of 64 bytes, then the content sealed in chunks of 64 KiB. The keys come from the password
 * by Argon2id v1.3 and HKDF-SHA256, the chunks are sealed by XChaCha20-Poly1305 (IETF), the lock's primitives
 * (LockVault.Primitives: the native libsodium on a phone, the test stand-ins on the JVM). The content is read and
 * written as a stream: never more than a chunk of it in memory. Plain Java; the vectors of
 * tools/profile-backup/profile_backup_vectors.json hold it to the reference.
 */
final class BackupV2
{
    static final int SCHEME_V1 = 1;
    static final int SCHEME_V2 = 2;
    static final int HEADER_SIZE = 64;
    static final int SALT_SIZE = 16;
    static final int PREFIX_SIZE = 16;
    static final int CHECK_SIZE = 16;
    static final int CHUNK = 65536;
    static final int TAG = 16;
    /** What a client writes: the lock vault's parameters (docs/DESIGN-spaces.md 5.2). */
    static final int T_WRITE = 3;
    static final int M_WRITE_KIB = 64 * 1024;
    /** What a reader takes before it runs the key derivation. */
    static final int T_MIN = 1;
    static final int T_MAX = 10;
    static final int M_MIN_KIB = 8;
    static final int M_MAX_KIB = 256 * 1024;
    private static final byte[] DATA_INFO = "khandaq backup v2 data".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CHECK_INFO = "khandaq backup v2 check".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SAVE_HEAD = {0, 0, 0, 0, 0x1f, 0x1b, (byte) 0xed, 0x15};
    private static final byte[] ENCRYPTED_SAVE_HEAD = "toxEsave".getBytes(StandardCharsets.US_ASCII);

    private BackupV2()
    {
    }

    /** A file that is not restored, with its code of section 9: not_backup, android_v1, newer, wrong_password, damaged. */
    static final class Refused extends BackupHelper.BackupException
    {
        static final String NOT_BACKUP = "not_backup";
        static final String ANDROID_V1 = "android_v1";
        static final String NEWER = "newer";
        static final String WRONG_PASSWORD = "wrong_password";
        static final String DAMAGED = "damaged";

        final String code;
        /** The step, for Details and the log: never a name, a key, a path or a count of a person's things. */
        final String detail;

        Refused(final String code, final String detail)
        {
            super(detail == null ? code : code + ": " + detail);
            this.code = code;
            this.detail = detail;
        }
    }

    // ---- the first bytes (2.1) ----

    /** What Import profile does with a file, from its first bytes alone: backup, save, encrypted_save or unknown. */
    static String kindOfFile(final byte[] head)
    {
        if (startsWith(head, BackupHelper.MAGIC))
        {
            return "backup";
        }
        if (startsWith(head, ENCRYPTED_SAVE_HEAD))
        {
            return "encrypted_save";
        }
        if (startsWith(head, SAVE_HEAD))
        {
            return "save";
        }
        return "unknown";
    }

    /** The version byte after the magic, or -1 for a file too short to have one or no backup at all. */
    static int schemeOf(final byte[] head)
    {
        if (head.length < BackupHelper.MAGIC.length + 1 || !startsWith(head, BackupHelper.MAGIC))
        {
            return -1;
        }
        return head[BackupHelper.MAGIC.length] & 0xff;
    }

    // ---- the header and the keys (2.2, 2.3) ----

    static final class Header
    {
        final int passes;
        final int memoryKib;
        final byte[] salt;
        final byte[] prefix;
        final byte[] check;
        final byte[] bytes;

        Header(final byte[] bytes)
        {
            this.bytes = bytes;
            passes = (int) u32(bytes, 8);
            memoryKib = (int) u32(bytes, 12);
            salt = Arrays.copyOfRange(bytes, 16, 32);
            prefix = Arrays.copyOfRange(bytes, 32, 48);
            check = Arrays.copyOfRange(bytes, 48, 64);
        }
    }

    /**
     * The fields of a version 2 header, before any password: refused by its bytes alone (a version 1 backup as
     * android_v1, which a caller on Android reads with BackupHelper instead; a later version as newer; parameters out of
     * range as damaged). head holds what the file has, up to the 64 bytes of a header.
     */
    static Header readHeader(final byte[] head) throws Refused
    {
        final int scheme = schemeOf(head);
        if (scheme < 0)
        {
            throw new Refused(Refused.NOT_BACKUP, null);
        }
        if (scheme == SCHEME_V1)
        {
            throw new Refused(Refused.ANDROID_V1, null);
        }
        if (scheme != SCHEME_V2)
        {
            throw new Refused(Refused.NEWER, "scheme");
        }
        if (head.length < HEADER_SIZE)
        {
            throw new Refused(Refused.DAMAGED, "header");
        }
        final Header header = new Header(Arrays.copyOf(head, HEADER_SIZE));
        if (u32(head, 8) < T_MIN || u32(head, 8) > T_MAX || u32(head, 12) < M_MIN_KIB || u32(head, 12) > M_MAX_KIB)
        {
            throw new Refused(Refused.DAMAGED, "kdf");
        }
        return header;
    }

    /** X, the key of the chunks and the check of the password (2.3). */
    static final class Keys
    {
        final byte[] data;
        final byte[] check;

        Keys(final byte[] data, final byte[] check)
        {
            this.data = data;
            this.check = check;
        }

        void wipe()
        {
            Arrays.fill(data, (byte) 0);
            Arrays.fill(check, (byte) 0);
        }
    }

    /** The keys of a password: Argon2id of its NFC UTF-8 (nothing trimmed), then HKDF-SHA256 under two labels. */
    static Keys keys(final LockVault.Primitives primitives, final String password, final byte[] salt, final int passes,
                     final int memoryKib) throws IOException
    {
        final byte[] typed = LockVault.normalizePassword(password);
        final byte[] x;
        try
        {
            x = primitives.argon2id(typed, salt, passes, memoryKib);
        }
        finally
        {
            Arrays.fill(typed, (byte) 0);
        }
        return keysOf(x);
    }

    /** The keys from X, which is wiped. */
    static Keys keysOf(final byte[] x) throws IOException
    {
        if (x == null)
        {
            throw new IOException("the key derivation did not run");
        }
        try
        {
            return new Keys(LockVault.hkdfSha256(x, DATA_INFO, 32), LockVault.hkdfSha256(x, CHECK_INFO, CHECK_SIZE));
        }
        finally
        {
            Arrays.fill(x, (byte) 0);
        }
    }

    static byte[] headerBytes(final int passes, final int memoryKib, final byte[] salt, final byte[] prefix,
                              final byte[] check)
    {
        if (salt.length != SALT_SIZE || prefix.length != PREFIX_SIZE || check.length != CHECK_SIZE)
        {
            throw new IllegalArgumentException("header fields");
        }
        final byte[] out = new byte[HEADER_SIZE];
        System.arraycopy(BackupHelper.MAGIC, 0, out, 0, BackupHelper.MAGIC.length);
        out[7] = SCHEME_V2;
        putU32(out, 8, passes);
        putU32(out, 12, memoryKib);
        System.arraycopy(salt, 0, out, 16, SALT_SIZE);
        System.arraycopy(prefix, 0, out, 32, PREFIX_SIZE);
        System.arraycopy(check, 0, out, 48, CHECK_SIZE);
        return out;
    }

    static byte[] nonce(final byte[] prefix, final long index)
    {
        final byte[] out = new byte[24];
        System.arraycopy(prefix, 0, out, 0, PREFIX_SIZE);
        for (int i = 0; i < 8; i++)
        {
            out[16 + i] = (byte) (index >>> (56 - 8 * i));
        }
        return out;
    }

    // ---- the chunks (2.4): the writer ----

    /**
     * The content sealed as it is written: every 64 KiB of it become a chunk at once, and close writes the last one
     * (empty after content of a whole number of chunks). It closes the stream under it. Nothing is written before
     * the header, so a writer that fails before its first byte leaves an empty file.
     */
    static final class Writer extends OutputStream
    {
        private final OutputStream out;
        private final LockVault.Primitives primitives;
        private final Keys keys;
        private final byte[] header;
        private final byte[] prefix;
        private final byte[] buffer = new byte[CHUNK];
        private int filled = 0;
        private long index = 0;
        private boolean closed = false;

        /** A new file with a random salt and prefix and the writer's parameters. */
        static Writer create(final OutputStream out, final LockVault.Primitives primitives, final String password)
                throws IOException
        {
            return new Writer(out, primitives, password, primitives.random(SALT_SIZE), primitives.random(PREFIX_SIZE),
                              T_WRITE, M_WRITE_KIB);
        }

        /** The test hook of the vectors: the salt, the prefix and the parameters given. */
        Writer(final OutputStream out, final LockVault.Primitives primitives, final String password, final byte[] salt,
               final byte[] prefix, final int passes, final int memoryKib) throws IOException
        {
            this.out = out;
            this.primitives = primitives;
            this.prefix = prefix.clone();
            keys = keys(primitives, password, salt, passes, memoryKib);
            header = headerBytes(passes, memoryKib, salt, prefix, keys.check);
            out.write(header);
        }

        @Override
        public void write(final int b) throws IOException
        {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(final byte[] b, int off, int len) throws IOException
        {
            if (closed)
            {
                throw new IOException("closed");
            }
            while (len > 0)
            {
                final int take = Math.min(len, CHUNK - filled);
                System.arraycopy(b, off, buffer, filled, take);
                filled += take;
                off += take;
                len -= take;
                if (filled == CHUNK)
                {
                    seal(false);
                }
            }
        }

        private void seal(final boolean last) throws IOException
        {
            final byte flag = (byte) (last ? 1 : 0);
            final byte[] associated = Arrays.copyOf(header, HEADER_SIZE + 1);
            associated[HEADER_SIZE] = flag;
            final byte[] plain = Arrays.copyOf(buffer, filled);
            final byte[] sealed = primitives.seal(keys.data, nonce(prefix, index), plain, associated);
            Arrays.fill(plain, (byte) 0);
            if (sealed == null)
            {
                throw new IOException("seal");
            }
            final byte[] head = new byte[5];
            head[0] = flag;
            putU32(head, 1, filled);
            out.write(head);
            out.write(sealed);
            index++;
            filled = 0;
        }

        /** The last chunk, then the stream under it closed; the keys are wiped either way. */
        @Override
        public void close() throws IOException
        {
            if (closed)
            {
                return;
            }
            closed = true;
            try
            {
                seal(true);
                out.flush();
            }
            finally
            {
                keys.wipe();
                Arrays.fill(buffer, (byte) 0);
                out.close();
            }
        }

        /** The keys wiped and nothing more written: a backup that did not finish (the caller removes the file). */
        void abandon()
        {
            closed = true;
            keys.wipe();
            Arrays.fill(buffer, (byte) 0);
        }
    }

    // ---- the chunks (2.4): the reader ----

    /**
     * The content of a version 2 file as it is opened, chunk by chunk: the password is checked against the header
     * before any chunk, then each chunk's flag, length, place and tag; the file must end right after the last chunk.
     * A refusal is thrown as {@link Refused} from the constructor or from read.
     */
    static final class Reader extends InputStream
    {
        private final InputStream in;
        private final LockVault.Primitives primitives;
        private final Header header;
        private final Keys keys;
        private byte[] plain = new byte[0];
        private int at = 0;
        private long index = 0;
        private boolean last = false;
        private boolean ended = false;

        Reader(final InputStream in, final LockVault.Primitives primitives, final String password) throws IOException
        {
            this.in = in;
            this.primitives = primitives;
            final byte[] head = new byte[HEADER_SIZE];
            final int got = readUpTo(in, head);
            header = readHeader(Arrays.copyOf(head, got));
            keys = keys(primitives, password, header.salt, header.passes, header.memoryKib);
            if (!MessageDigest.isEqual(keys.check, header.check))
            {
                keys.wipe();
                throw new Refused(Refused.WRONG_PASSWORD, null);
            }
        }

        /**
         * A file read again with the key of its chunks, kept sealed for this device since it was checked with its
         * password (ProfileRestore: the build at the start, which has no password).
         */
        Reader(final InputStream in, final LockVault.Primitives primitives, final byte[] dataKey) throws IOException
        {
            this.in = in;
            this.primitives = primitives;
            final byte[] head = new byte[HEADER_SIZE];
            final int got = readUpTo(in, head);
            header = readHeader(Arrays.copyOf(head, got));
            keys = new Keys(dataKey.clone(), new byte[CHECK_SIZE]);
        }

        Header header()
        {
            return header;
        }

        /** A copy of the key of the chunks: what ProfileRestore seals to read the file again at the start. */
        byte[] dataKey()
        {
            return keys.data.clone();
        }

        @Override
        public int read() throws IOException
        {
            final byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException
        {
            if (len == 0)
            {
                return 0;
            }
            while (at == plain.length)
            {
                if (last)
                {
                    end();
                    return -1;
                }
                next();
            }
            final int n = Math.min(len, plain.length - at);
            System.arraycopy(plain, at, b, off, n);
            at += n;
            return n;
        }

        private void next() throws IOException
        {
            final byte[] head = new byte[5];
            if (readUpTo(in, head) < head.length)
            {
                throw new Refused(Refused.DAMAGED, "truncated");
            }
            final int flag = head[0] & 0xff;
            final long length = u32(head, 1);
            if ((flag != 0 && flag != 1) || length > CHUNK || (flag == 0 && length != CHUNK))
            {
                throw new Refused(Refused.DAMAGED, "chunk");
            }
            final byte[] sealed = new byte[(int) length + TAG];
            if (readUpTo(in, sealed) < sealed.length)
            {
                throw new Refused(Refused.DAMAGED, "truncated");
            }
            final byte[] associated = Arrays.copyOf(header.bytes, HEADER_SIZE + 1);
            associated[HEADER_SIZE] = (byte) flag;
            final byte[] opened = primitives.open(keys.data, nonce(header.prefix, index), sealed, associated);
            if (opened == null)
            {
                throw new Refused(Refused.DAMAGED, "chunk " + index);
            }
            Arrays.fill(plain, (byte) 0);
            plain = opened;
            at = 0;
            index++;
            last = flag == 1;
        }

        private void end() throws IOException
        {
            if (ended)
            {
                return;
            }
            ended = true;
            keys.wipe();
            if (in.read() >= 0)
            {
                throw new Refused(Refused.DAMAGED, "trailing");
            }
        }

        @Override
        public void close() throws IOException
        {
            keys.wipe();
            Arrays.fill(plain, (byte) 0);
            in.close();
        }
    }

    // ---- bytes ----

    /** Reads until buf is full or the stream ends; how many bytes it holds. */
    static int readUpTo(final InputStream in, final byte[] buf) throws IOException
    {
        int got = 0;
        while (got < buf.length)
        {
            final int n = in.read(buf, got, buf.length - got);
            if (n < 0)
            {
                break;
            }
            got += n;
        }
        return got;
    }

    static void readFully(final InputStream in, final byte[] buf) throws IOException
    {
        if (readUpTo(in, buf) < buf.length)
        {
            throw new EOFException();
        }
    }

    private static boolean startsWith(final byte[] data, final byte[] prefix)
    {
        if (data.length < prefix.length)
        {
            return false;
        }
        for (int i = 0; i < prefix.length; i++)
        {
            if (data[i] != prefix[i])
            {
                return false;
            }
        }
        return true;
    }

    static long u32(final byte[] in, final int at)
    {
        return ((in[at] & 0xffL) << 24) | ((in[at + 1] & 0xffL) << 16) | ((in[at + 2] & 0xffL) << 8)
               | (in[at + 3] & 0xffL);
    }

    static void putU32(final byte[] out, final int at, final long value)
    {
        out[at] = (byte) (value >>> 24);
        out[at + 1] = (byte) (value >>> 16);
        out[at + 2] = (byte) (value >>> 8);
        out[at + 3] = (byte) value;
    }
}
