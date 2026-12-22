package com.zoffcc.applications.trifa;

import org.junit.Rule;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 10.1): the chats of a backup wait between the two halves of the export in a
 * file of the cache, sealed under a key that only the spill holds, and come back as they went in; nothing of them is on
 * the disk in the clear, a changed byte is refused, and the file goes on close.
 */
public class BackupSpillTest
{
    @Rule
    public final OwnFolders cache = new OwnFolders();

    @Test
    public void what_goes_in_comes_back_in_its_order_across_chunks_in_memory_and_in_a_file() throws IOException
    {
        final byte[] chats = new byte[3 * BackupSpill.CHUNK + 1234];
        new Random(7).nextBytes(chats);
        assertArrayEquals(chats, roundTrip(null, chats));
        assertArrayEquals(chats, roundTrip(cache.getRoot(), chats));
        assertArrayEquals(new byte[0], roundTrip(cache.getRoot(), new byte[0]));
        assertEquals("the file went on close", 0, spills().length);
    }

    @Test
    public void nothing_of_a_chat_is_on_the_disk_in_the_clear() throws IOException
    {
        final byte[] line = "{\"t\":1,\"from\":\"me\",\"text\":\"Intercom code at mum's: 2741\"}\n"
                .getBytes(StandardCharsets.UTF_8);
        try (BackupSpill spill = new BackupSpill(cache.getRoot()))
        {
            final OutputStream out = spill.output();
            for (int i = 0; i < 2000; i++)
            {
                out.write(line);
            }
            spill.input().close();
            final byte[] onDisk = Files.readAllBytes(spills()[0].toPath());
            assertTrue(onDisk.length > 2000L * line.length);
            assertFalse(new String(onDisk, StandardCharsets.ISO_8859_1).contains("Intercom code"));
        }
        assertEquals(0, spills().length);
    }

    /** Each chunk has a nonce of its own: two chunks of the same bytes are not the same on the disk. */
    @Test
    public void two_chunks_of_the_same_bytes_differ_on_the_disk() throws IOException
    {
        final byte[] same = new byte[BackupSpill.CHUNK];
        try (BackupSpill spill = new BackupSpill(cache.getRoot()))
        {
            spill.output().write(same);
            spill.output().write(same);
            spill.input().close();
            final byte[] onDisk = Files.readAllBytes(spills()[0].toPath());
            final int sealed = (onDisk.length) / 2;
            assertEquals(2 * sealed, onDisk.length);
            assertFalse(java.util.Arrays.equals(java.util.Arrays.copyOfRange(onDisk, 4, sealed),
                                                java.util.Arrays.copyOfRange(onDisk, sealed + 4, 2 * sealed)));
        }
    }

    @Test
    public void a_changed_byte_in_the_file_is_refused() throws IOException
    {
        final byte[] chats = new byte[BackupSpill.CHUNK + 10];
        new Random(3).nextBytes(chats);
        try (BackupSpill spill = new BackupSpill(cache.getRoot()))
        {
            spill.output().write(chats);
            final File file = spills()[0];
            final InputStream back = spill.input();
            try (RandomAccessFile raw = new RandomAccessFile(file, "rw"))
            {
                raw.seek(100);
                final int b = raw.read();
                raw.seek(100);
                raw.write(b ^ 1);
            }
            try
            {
                readAll(back);
                fail("a changed spill was read");
            }
            catch (IOException expected)
            {
                assertEquals("the chats of the backup were damaged in the cache", expected.getMessage());
            }
        }
        assertEquals(0, spills().length);
    }

    @Test
    public void it_is_read_back_once_and_nothing_is_written_after() throws IOException
    {
        try (BackupSpill spill = new BackupSpill(null))
        {
            spill.output().write(1);
            spill.input();
            try
            {
                spill.output().write(2);
                fail("written after the read back");
            }
            catch (IOException expected)
            {
                assertEquals("the chats of the backup were read back already", expected.getMessage());
            }
            try
            {
                spill.input();
                fail("read back twice");
            }
            catch (IOException expected)
            {
                assertEquals("the chats of the backup were read back already", expected.getMessage());
            }
        }
    }

    @Test
    public void a_backup_that_ended_before_its_close_leaves_a_file_the_next_one_takes_away() throws IOException
    {
        // As on a phone (AndroidBackupSource.spillFolder): a folder inside the app's own, never one of them itself.
        final File folder = cache.newFolder("backup-spill");
        final File old = new File(folder, BackupSpill.PREFIX + "1.bin");
        final File running = new File(folder, BackupSpill.PREFIX + "2.bin");
        final File other = new File(folder, "photo.jpg");
        for (final File f : new File[]{old, running, other})
        {
            Files.write(f.toPath(), new byte[]{1});
        }
        final long now = System.currentTimeMillis();
        assertTrue(old.setLastModified(now - BackupSpill.STALE_MS - 1000L));
        BackupSpill.sweep(folder, now);
        assertFalse(old.exists());
        assertTrue("one written now may belong to a backup still running", running.exists());
        assertTrue(other.exists());
        BackupSpill.sweep(null, now);
    }

    private byte[] roundTrip(final File folder, final byte[] chats) throws IOException
    {
        try (BackupSpill spill = new BackupSpill(folder))
        {
            final OutputStream out = spill.output();
            int at = 0;
            final Random sizes = new Random(11);
            while (at < chats.length)
            {
                final int n = Math.min(chats.length - at, 1 + sizes.nextInt(BackupSpill.CHUNK / 3));
                out.write(chats, at, n);
                at += n;
            }
            assertEquals(chats.length, spill.size());
            try (InputStream back = spill.input())
            {
                return readAll(back);
            }
        }
    }

    private File[] spills()
    {
        final File[] all = cache.getRoot().listFiles((dir, name) -> name.startsWith(BackupSpill.PREFIX));
        return all == null ? new File[0] : all;
    }

    private static byte[] readAll(final InputStream in) throws IOException
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buf = new byte[5000];
        int n;
        while ((n = in.read(buf)) > 0)
        {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
