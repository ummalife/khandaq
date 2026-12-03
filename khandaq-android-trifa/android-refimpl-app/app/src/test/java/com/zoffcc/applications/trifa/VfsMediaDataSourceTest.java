package com.zoffcc.applications.trifa;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 18, X1c): a file of the encrypted store as the MediaDataSource of a video's picture. The store is a
 * plain file here (the JVM has no IOCipher), reached through {@link VfsMediaDataSource.Reader}.
 */
public class VfsMediaDataSourceTest
{
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** A plain file, and every read asked of it. */
    private static final class PlainReader implements VfsMediaDataSource.Reader
    {
        final RandomAccessFile file;
        final List<Integer> asked = new ArrayList<>();
        int closes;

        PlainReader(File f) throws IOException
        {
            file = new RandomAccessFile(f, "r");
        }

        @Override
        public long size() throws IOException
        {
            return file.length();
        }

        @Override
        public int read(long position, byte[] buffer, int offset, int size) throws IOException
        {
            asked.add(size);
            file.seek(position);
            return file.read(buffer, offset, size);
        }

        @Override
        public void close() throws IOException
        {
            closes++;
            file.close();
        }
    }

    private File video(final int size) throws IOException
    {
        final byte[] b = new byte[size];
        new Random(18).nextBytes(b);
        final File f = new File(folder.getRoot(), "video.mp4");
        Files.write(f.toPath(), b);
        return f;
    }

    @Test
    public void reads_give_the_bytes_of_the_file_wherever_they_are_asked() throws Exception
    {
        final File f = video(300 * 1024 + 5);
        final byte[] all = Files.readAllBytes(f.toPath());
        final PlainReader reader = new PlainReader(f);
        final VfsMediaDataSource source = new VfsMediaDataSource(reader);
        assertEquals(all.length, source.getSize());

        // As an extractor reads: the header in small pieces, then here and there, then the end.
        final long[] at = {0, 8, 4, 32, 200_000, 70_000, all.length - 100, 1000, all.length - 1, 65_530};
        for (long position : at)
        {
            final byte[] got = new byte[188];
            final int n = source.readAt(position, got, 0, got.length);
            final int expected = (int) Math.min(got.length, all.length - position);
            assertTrue("read " + n + " at " + position, n > 0 && n <= expected);
            assertArrayEquals(Arrays.copyOfRange(all, (int) position, (int) position + n), Arrays.copyOf(got, n));
        }
        // At the end and past it, and a read of nothing.
        assertEquals(-1, source.readAt(all.length, new byte[16], 0, 16));
        assertEquals(-1, source.readAt(all.length + 10L, new byte[16], 0, 16));
        assertEquals(0, source.readAt(0, new byte[16], 0, 0));

        // A read of a window or more goes to the file itself, into the given offset.
        final byte[] large = new byte[VfsMediaDataSource.WINDOW_BYTES + 10];
        final int n = source.readAt(1234, large, 10, VfsMediaDataSource.WINDOW_BYTES);
        assertTrue(n > 0);
        assertArrayEquals(Arrays.copyOfRange(all, 1234, 1234 + n), Arrays.copyOfRange(large, 10, 10 + n));
        source.close();
    }

    @Test
    public void the_store_is_read_in_windows_and_not_in_the_extractors_small_pieces() throws Exception
    {
        final File f = video(5 * VfsMediaDataSource.WINDOW_BYTES / 2);
        final PlainReader reader = new PlainReader(f);
        final VfsMediaDataSource source = new VfsMediaDataSource(reader);
        final byte[] piece = new byte[512];
        for (long position = 0; position < f.length(); position += piece.length)
        {
            assertTrue(source.readAt(position, piece, 0, piece.length) > 0);
        }
        // 2.5 windows, 320 reads of the extractor: three reads of the file, each for a whole window; the third
        // finds the end half way and asks once more for the rest of it.
        final int w = VfsMediaDataSource.WINDOW_BYTES;
        assertEquals(Arrays.asList(w, w, w, w / 2), reader.asked);
        source.close();
    }

    @Test
    public void once_closed_it_reads_nothing_and_closes_the_file_once() throws Exception
    {
        final PlainReader reader = new PlainReader(video(1000));
        final VfsMediaDataSource source = new VfsMediaDataSource(reader);
        assertTrue(source.readAt(0, new byte[10], 0, 10) > 0);
        source.close();
        source.close();
        assertEquals(1, reader.closes);
        try
        {
            source.readAt(0, new byte[10], 0, 10);
            fail("a closed source read");
        }
        catch (IOException expected)
        {
            // closed
        }
    }
}
