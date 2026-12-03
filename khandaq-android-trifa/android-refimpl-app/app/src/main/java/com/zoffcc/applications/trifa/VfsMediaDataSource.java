package com.zoffcc.applications.trifa;

import android.media.MediaDataSource;

import java.io.Closeable;
import java.io.IOException;

/**
 * KHANDAQ (task 18, X1c): a file of the encrypted store as a {@link MediaDataSource}, decrypted as it is read, so that
 * a video's picture and header are read with no copy of it anywhere else. The extractor asks for many small pieces:
 * the store is read ahead in windows of {@link #WINDOW_BYTES}, and a read of a window or more goes to it directly.
 */
final class VfsMediaDataSource extends MediaDataSource
{
    static final int WINDOW_BYTES = 64 * 1024;

    /** Random access to the bytes of one file: of the encrypted store, or a plain file in tests. */
    interface Reader extends Closeable
    {
        long size() throws IOException;

        /** Up to {@code size} bytes from {@code position}; -1 at the end of the file. */
        int read(long position, byte[] buffer, int offset, int size) throws IOException;
    }

    static Reader openVfs(final String vfsPath) throws IOException
    {
        final info.guardianproject.iocipher.RandomAccessFile file = new info.guardianproject.iocipher.RandomAccessFile(
                new info.guardianproject.iocipher.File(vfsPath), "r");
        return new Reader()
        {
            @Override
            public long size() throws IOException
            {
                return file.length();
            }

            @Override
            public int read(long position, byte[] buffer, int offset, int size) throws IOException
            {
                file.seek(position);
                return file.read(buffer, offset, size);
            }

            @Override
            public void close() throws IOException
            {
                file.close();
            }
        };
    }

    private final Reader reader;
    private final byte[] window = new byte[WINDOW_BYTES];
    private long windowStart;
    private int windowLength;
    private long size = Long.MIN_VALUE;
    private boolean closed;

    VfsMediaDataSource(Reader reader)
    {
        this.reader = reader;
    }

    /** Called by the extractor's threads, one at a time. */
    @Override
    public synchronized int readAt(long position, byte[] buffer, int offset, int size) throws IOException
    {
        if (closed)
        {
            throw new IOException("closed");
        }
        if (size <= 0)
        {
            return 0;
        }
        final long total = getSize();
        if ((position < 0) || ((total >= 0) && (position >= total)))
        {
            return -1;
        }
        if ((position < windowStart) || (position >= windowStart + windowLength))
        {
            if (size >= WINDOW_BYTES)
            {
                return reader.read(position, buffer, offset, size);
            }
            fill(position);
            if (windowLength == 0)
            {
                return -1;
            }
        }
        final int at = (int) (position - windowStart);
        final int n = Math.min(size, windowLength - at);
        System.arraycopy(window, at, buffer, offset, n);
        return n;
    }

    private void fill(long position) throws IOException
    {
        windowStart = position;
        windowLength = 0;
        while (windowLength < WINDOW_BYTES)
        {
            final int n = reader.read(position + windowLength, window, windowLength, WINDOW_BYTES - windowLength);
            if (n <= 0)
            {
                break;
            }
            windowLength += n;
        }
    }

    @Override
    public synchronized long getSize() throws IOException
    {
        if (size == Long.MIN_VALUE)
        {
            size = reader.size();
        }
        return size;
    }

    @Override
    public synchronized void close() throws IOException
    {
        if (!closed)
        {
            closed = true;
            windowLength = 0;
            reader.close();
        }
    }
}
