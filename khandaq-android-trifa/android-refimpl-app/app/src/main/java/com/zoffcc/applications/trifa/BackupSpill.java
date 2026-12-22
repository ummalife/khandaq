package com.zoffcc.applications.trifa;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 10.1): where the chats of a backup, laid out once by the export, wait until
 * meta and the sections before them are written. They go into a file of the app's cache sealed with AES-256-GCM under a
 * key that lives only in this object, 64 KiB a chunk, each chunk with its own nonce (its index): nothing of a chat is
 * ever on the disk in the clear, and a long history needs a chunk of memory, not the whole of it. Without a folder (the
 * JVM tests) the sealed chunks stay in memory. The file goes on close whatever happened; one left by a process that
 * ended meanwhile can never be read again, and the next backup takes it away ({@link #sweep}).
 */
final class BackupSpill implements Closeable
{
    static final String PREFIX = "kbk-spill-";
    static final int CHUNK = 64 * 1024;
    /** A file older than this was left by a backup that ended with its process. */
    static final long STALE_MS = 6L * 60L * 60L * 1000L;
    private static final int TAG_BYTES = 16;

    private final File file;
    private final ByteArrayOutputStream memory;
    private final byte[] key = new byte[32];
    private final byte[] chunk = new byte[CHUNK];
    private DataOutputStream sink;
    private DataInputStream source;
    private int filled;
    private long chunks;
    private long size;
    private boolean readBack;

    /** A spill in a new file of {@code folder}, or in memory for a null folder. */
    BackupSpill(final File folder) throws IOException
    {
        new SecureRandom().nextBytes(key);
        if (folder == null)
        {
            file = null;
            memory = new ByteArrayOutputStream();
            sink = new DataOutputStream(memory);
            return;
        }
        if (!folder.isDirectory() && !folder.mkdirs())
        {
            throw new IOException("no folder for the chats of the backup");
        }
        memory = null;
        file = File.createTempFile(PREFIX, ".bin", folder);
        try
        {
            sink = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file), CHUNK + 64));
        }
        catch (IOException e)
        {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            throw e;
        }
    }

    /** The bytes written so far, in the clear. */
    long size()
    {
        return size;
    }

    /** Where the chats are written; closing it changes nothing. */
    OutputStream output()
    {
        return new OutputStream()
        {
            @Override
            public void write(final int b) throws IOException
            {
                put(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(final byte[] b, final int off, final int len) throws IOException
            {
                put(b, off, len);
            }
        };
    }

    /** Everything written, in its order; once, and nothing can be written after it. */
    InputStream input() throws IOException
    {
        if (readBack)
        {
            throw new IOException("the chats of the backup were read back already");
        }
        if (filled > 0)
        {
            seal();
        }
        readBack = true;
        sink.close();
        sink = null;
        source = new DataInputStream(file == null ? new ByteArrayInputStream(memory.toByteArray())
                                                  : new BufferedInputStream(new FileInputStream(file), CHUNK + 64));
        final DataInputStream in = source;
        return new InputStream()
        {
            private byte[] plain = new byte[0];
            private int at;
            private long next;

            private boolean more() throws IOException
            {
                while (at >= plain.length)
                {
                    if (next >= chunks)
                    {
                        return false;
                    }
                    final int length = in.readInt();
                    if (length < TAG_BYTES || length > CHUNK + TAG_BYTES)
                    {
                        throw new IOException("the chats of the backup were damaged in the cache");
                    }
                    final byte[] sealed = new byte[length];
                    in.readFully(sealed);
                    plain = crypt(Cipher.DECRYPT_MODE, next++, sealed, sealed.length);
                    at = 0;
                }
                return true;
            }

            @Override
            public int read() throws IOException
            {
                return more() ? plain[at++] & 0xff : -1;
            }

            @Override
            public int read(final byte[] b, final int off, final int len) throws IOException
            {
                if (len == 0)
                {
                    return 0;
                }
                if (!more())
                {
                    return -1;
                }
                final int n = Math.min(len, plain.length - at);
                System.arraycopy(plain, at, b, off, n);
                at += n;
                return n;
            }

            @Override
            public void close() throws IOException
            {
                in.close();
            }
        };
    }

    /** The file goes and the key is forgotten, whatever came before. */
    @Override
    public void close()
    {
        closeQuietly(sink);
        closeQuietly(source);
        sink = null;
        source = null;
        Arrays.fill(key, (byte) 0);
        Arrays.fill(chunk, (byte) 0);
        if (file != null)
        {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    /** Takes away the files of backups that ended with their process: their key went with it. */
    static void sweep(final File folder, final long now)
    {
        // KHANDAQ (22.12.2026): only a folder of the app's own (DeleteGuard).
        final File[] left = (folder == null) || !DeleteGuard.allows(null, folder) ? null : folder.listFiles();
        if (left == null)
        {
            return;
        }
        for (final File f : left)
        {
            if (f.getName().startsWith(PREFIX) && now - f.lastModified() > STALE_MS)
            {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private void put(final byte[] b, int off, int len) throws IOException
    {
        if (readBack)
        {
            throw new IOException("the chats of the backup were read back already");
        }
        while (len > 0)
        {
            final int n = Math.min(len, CHUNK - filled);
            System.arraycopy(b, off, chunk, filled, n);
            filled += n;
            off += n;
            len -= n;
            size += n;
            if (filled == CHUNK)
            {
                seal();
            }
        }
    }

    private void seal() throws IOException
    {
        final byte[] sealed = crypt(Cipher.ENCRYPT_MODE, chunks++, chunk, filled);
        sink.writeInt(sealed.length);
        sink.write(sealed);
        filled = 0;
    }

    private byte[] crypt(final int mode, final long index, final byte[] data, final int length) throws IOException
    {
        final byte[] nonce = new byte[12];
        for (int i = 0; i < 8; i++)
        {
            nonce[4 + i] = (byte) (index >>> (56 - 8 * i));
        }
        try
        {
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BYTES * 8, nonce));
            return cipher.doFinal(data, 0, length);
        }
        catch (GeneralSecurityException e)
        {
            throw new IOException("the chats of the backup were damaged in the cache", e);
        }
    }

    private static void closeQuietly(final Closeable c)
    {
        if (c == null)
        {
            return;
        }
        try
        {
            c.close();
        }
        catch (IOException ignored)
        {
        }
    }
}
