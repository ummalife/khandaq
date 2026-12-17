package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * KHANDAQ (ANR, 17.12.2026): the bytes a cancelled file of theirs leaves in its temp folder are removed on a thread of
 * their own when the cancel comes on the main thread: there the store took 323 ms to remove the part of a file of
 * 419 MB (the emulator walk, Cancel on the go). Their path is read at the cancel, so a row deleted right after leaves
 * nothing behind. What would write that file again (Download again, Accept) runs after its removal (after), on the
 * main thread, so not a byte of the old part is in the new file.
 */
final class IncomingTempDeletes
{
    /** The removals, one after another in the order asked, and what waits for them after them. */
    static final ExecutorService REMOVER = Executors.newSingleThreadExecutor(work -> {
        final Thread thread = new Thread(work, "kq-ft-temp-delete");
        thread.setDaemon(true);
        return thread;
    });

    /** Removes the bytes at a path; a test puts its own here. */
    static volatile Consumer<String> removeAt = HelperFiletransfer::delete_tmpfile_at;

    /** Transfers whose bytes are still to be removed, with the removals of them queued. */
    private static final ConcurrentHashMap<Long, Integer> PENDING = new ConcurrentHashMap<>();

    private IncomingTempDeletes()
    {
    }

    /**
     * Removes the temp file of a transfer: on REMOVER when asked on the main thread, at once elsewhere (as an
     * auto-delete of the message does, which deletes its rows next).
     */
    static void remove(final long filetransferId)
    {
        final String path = HelperFiletransfer.filetransfer_tmpfile_path(filetransferId);
        if (path == null)
        {
            return;
        }
        if (Looper.myLooper() != Looper.getMainLooper())
        {
            removeAt.accept(path);
            return;
        }
        PENDING.merge(filetransferId, 1, Integer::sum);
        try
        {
            REMOVER.execute(() -> {
                try
                {
                    removeAt.accept(path);
                }
                finally
                {
                    PENDING.computeIfPresent(filetransferId, (id, queued) -> (queued > 1) ? queued - 1 : null);
                }
            });
        }
        catch (RuntimeException rejected)
        {
            PENDING.computeIfPresent(filetransferId, (id, queued) -> (queued > 1) ? queued - 1 : null);
            removeAt.accept(path);
        }
    }

    /**
     * Whether a removal of the transfer's bytes is still to come; if so, work runs on the main thread after it, and
     * the caller leaves it to that.
     */
    static boolean after(final long filetransferId, final Runnable work)
    {
        if (!PENDING.containsKey(filetransferId))
        {
            return false;
        }
        REMOVER.execute(() -> new Handler(Looper.getMainLooper()).post(work));
        return true;
    }
}
