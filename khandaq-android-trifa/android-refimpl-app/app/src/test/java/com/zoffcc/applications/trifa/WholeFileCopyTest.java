package com.zoffcc.applications.trifa;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14): a copy out of the encrypted store is whole or not there. copy_vfs_file_to_real_file gave the
 * name of its copy back when the storage filled up halfway, and the caches of a video's frame and of its player kept
 * that half file for good: the preview and the player broke without a word. And the size above which a file to send
 * goes by the Storage Access Framework was counted in units of 1014 KiB, not of a MiB.
 */
public class WholeFileCopyTest
{
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static byte[] bytes(final int n)
    {
        final byte[] b = new byte[n];
        for (int i = 0; i < n; i++)
        {
            b[i] = (byte) (i * 31);
        }
        return b;
    }

    /** A source that gives {@code good} bytes, then fails as a full storage or a damaged store does. */
    private static InputStream failingAfter(final byte[] good)
    {
        return new InputStream()
        {
            private int at;

            @Override
            public int read() throws IOException
            {
                if (at >= good.length)
                {
                    throw new IOException("ENOSPC (No space left on device)");
                }
                return good[at++] & 0xff;
            }

            @Override
            public int read(final byte[] b, final int off, final int len) throws IOException
            {
                if (at >= good.length)
                {
                    throw new IOException("ENOSPC (No space left on device)");
                }
                final int n = Math.min(len, good.length - at);
                System.arraycopy(good, at, b, off, n);
                at += n;
                return n;
            }
        };
    }

    @Test
    public void a_whole_copy_is_kept() throws Exception
    {
        final byte[] source = bytes(3 * WholeFileCopy.BUFFER_BYTES + 17);
        final File dst = new File(folder.getRoot(), "media_1_vthumb.mp4");
        assertTrue(WholeFileCopy.copy(new ByteArrayInputStream(source), dst, source.length));
        assertArrayEquals(source, Files.readAllBytes(dst.toPath()));

        // A size not known beforehand, or a file that grew while it was read, is taken as it came.
        final File unknown = new File(folder.getRoot(), "unknown.bin");
        assertTrue(WholeFileCopy.copy(new ByteArrayInputStream(source), unknown, -1L));
        assertEquals(source.length, unknown.length());
        final File grew = new File(folder.getRoot(), "grew.bin");
        assertTrue(WholeFileCopy.copy(new ByteArrayInputStream(source), grew, source.length - 5L));
        assertEquals(source.length, grew.length());
    }

    @Test
    public void a_copy_cut_short_leaves_nothing_behind() throws Exception
    {
        final File dst = new File(folder.getRoot(), "media_2_play.mp4");
        assertFalse(WholeFileCopy.copy(failingAfter(bytes(WholeFileCopy.BUFFER_BYTES + 3)), dst, 10_000_000L));
        assertFalse(dst.exists());

        // A source that ends before its size: a short read of the store.
        final File shortCopy = new File(folder.getRoot(), "short.mp4");
        assertFalse(WholeFileCopy.copy(new ByteArrayInputStream(bytes(1000)), shortCopy, 1001L));
        assertFalse(shortCopy.exists());

        // A file of the same name from before is not taken for the copy either.
        final File stale = new File(folder.getRoot(), "stale.mp4");
        Files.write(stale.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        assertFalse(WholeFileCopy.copy(failingAfter(bytes(10)), stale, 20L));
        assertFalse(stale.exists());
    }

    @Test
    public void the_store_gives_no_name_for_a_copy_that_is_not_whole() throws Exception
    {
        final String helper = read("src/main/java/com/zoffcc/applications/trifa/HelperGeneric.java");
        final int start = helper.indexOf("static String copy_vfs_file_to_real_file(");
        assertTrue(start > 0);
        final String body = helper.substring(start, helper.indexOf("\n    }\n", start));
        assertTrue(body, body.contains("WholeFileCopy.copy(new info.guardianproject.iocipher.FileInputStream(f_real), f2,"));
        final int failed = body.indexOf("catch (Exception e)");
        assertTrue(body, failed > 0 && body.indexOf("return null;", failed) > failed);
        assertFalse(body, body.contains("while ((length = is.read(buffer)) > 0)"));
    }

    @Test
    public void the_size_for_the_storage_framework_is_counted_in_mib() throws Exception
    {
        assertEquals(1024L * 1024L, TRIFAGlobals.MiByte_BYTES);
        assertEquals(2L * 1024L * 1024L * 1024L, TRIFAGlobals.FT_OUTGOING_FILESIZE_BYTE_USE_STORAGE_FRAMEWORK);
        // KHANDAQ (task 14): the cap is 2 GiB too, so a picked file of exactly the cap is copied all the same: every
        // picked file goes to its copy before the size of the storage framework is read.
        assertEquals(TRIFAGlobals.FT_OUTGOING_FILESIZE_BYTE_USE_STORAGE_FRAMEWORK,
                     TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES);
        final String add = read("src/main/java/com/zoffcc/applications/trifa/MessageListActivity.java");
        final int start = add.indexOf("boolean use_file_size_manual, final boolean startTransferImmediately)");
        final int copied = add.indexOf(
                "if (uri != null)\n        {\n            // KHANDAQ (task 14, docs/LARGE-FILES.md", start);
        final int framework = add.indexOf("if (file_size < FT_OUTGOING_FILESIZE_BYTE_USE_STORAGE_FRAMEWORK)", start);
        assertTrue(start > 0 && copied > start && framework > copied);
        assertTrue(add.indexOf("return prepare_outgoing_file(", copied) < framework);
    }

    private static String read(final String name) throws IOException
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
