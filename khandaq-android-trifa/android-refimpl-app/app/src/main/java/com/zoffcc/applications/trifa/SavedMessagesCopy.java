package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 4): the copies into Saved Messages that a person starts on the main
 * thread (a file sent in Saved Messages, Forward of files to Saved Messages) run here instead, one at a time in the
 * order they were asked for. The copy of a file of 2 GB on the main thread stopped the app until it ended (an ANR
 * after 5 s), and nothing showed meanwhile. They run on {@link #OUTGOING_COPIES}, the thread of the copies of a send
 * to a person, so the caption of a send, which waits for those copies (MessageListActivity
 * .after_outgoing_file_preparations), still comes after its files.
 *
 * <p>A copy that takes more than {@link #SAY_SAVING_AFTER_MS} says that it saves ("Saving to Saved Messages"), so a
 * long one is not silence; its outcome is handed back on the main thread.
 */
final class SavedMessagesCopy
{
    private static final String TAG = "trifa.SavedMessagesCopy";
    /** A copy still running after this says that it saves. */
    static final long SAY_SAVING_AFTER_MS = 1000L;

    /** The one serial thread of the outgoing copies (MessageListActivity.OUTGOING_COPY_EXEC is this one). */
    static final ExecutorService OUTGOING_COPIES = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "khandaq-outgoing-copy"));

    private SavedMessagesCopy()
    {
    }

    /**
     * Runs {@code copy} off the main thread; {@code saying} on the main thread when it still runs after
     * {@link #SAY_SAVING_AFTER_MS}, and {@code after} on the main thread with what it returned (-1 when it threw).
     * Any thread.
     */
    static void start(final LongSupplier copy, final Runnable saying, final LongConsumer after)
    {
        final Handler main = new Handler(Looper.getMainLooper());
        final AtomicBoolean over = new AtomicBoolean(false);
        final Runnable sayNow = () -> {
            if (!over.get())
            {
                saying.run();
            }
        };
        main.postDelayed(sayNow, SAY_SAVING_AFTER_MS);
        OUTGOING_COPIES.execute(() -> {
            long result = -1L;
            try
            {
                result = copy.getAsLong();
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "copy:EE:" + e.getMessage());
            }
            finally
            {
                over.set(true);
                main.removeCallbacks(sayNow);
            }
            final long outcome = result;
            main.post(() -> after.accept(outcome));
        });
    }

    /** Whether this runs on the main thread, where a copy must not. */
    static boolean onMainThread()
    {
        return Looper.myLooper() == Looper.getMainLooper();
    }
}
