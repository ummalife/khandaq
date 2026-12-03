package com.zoffcc.applications.trifa;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * KHANDAQ (task 14): a copy of a file that is whole or not there at all. copy_vfs_file_to_real_file gave the name of
 * its copy back whatever happened, so a copy out of the encrypted store cut short by a full storage, or by a read that
 * failed, stayed under that name; the caches of a video's frame and of its player
 * (ChatMediaHelper.resolveVfsToCachedPath) kept it for good, as it was not empty, and the preview and the player broke
 * without a word. Nothing here touches Android, so the JVM tests run it as the phone does.
 */
final class WholeFileCopy
{
    /** Bytes read and written per step. */
    static final int BUFFER_BYTES = 64 * 1024;

    private WholeFileCopy()
    {
    }

    /**
     * Writes {@code in} to {@code dst}, which it replaces. True only when the source ended without an error and gave
     * at least {@code expectedBytes} (a file may grow while it is read; below 0 is a size not known); otherwise what
     * there is of {@code dst} is deleted. {@code in} is closed either way.
     */
    static boolean copy(final InputStream in, final File dst, final long expectedBytes)
    {
        boolean whole = false;
        long copied = 0L;
        try (InputStream source = in; OutputStream out = new FileOutputStream(dst))
        {
            final byte[] buffer = new byte[BUFFER_BYTES];
            int n;
            // As the store was read before: a step of nothing ends the file. Its size tells a short one.
            while ((n = source.read(buffer)) > 0)
            {
                out.write(buffer, 0, n);
                copied += n;
            }
            whole = (expectedBytes < 0L) || (copied >= expectedBytes);
        }
        catch (IOException | RuntimeException e)
        {
            // A write into a full storage, a read that failed, or the close of either: not whole.
            whole = false;
        }
        if (!whole)
        {
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
        }
        return whole;
    }
}
