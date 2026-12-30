package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.annotation.WorkerThread;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md section 7.1): the files a share from another app sends to one chat,
 * opened while the share may read them. The right to read a shared file belongs to the share screen (ShareActivity)
 * and ends with it. The copy of each file for sending (HelperFiletransfer.open_outgoing_copy_source) ran later, on
 * the thread that stages it once the chat is open, and its provider refused it: the file did not go, and its row went
 * as it came. The share screen now opens them first, off the main thread, each within {@link #OPEN_TIMEOUT_MS}, and
 * the copy reads the file held for it. At most {@link #MAX_HELD} are held at once, the first one held closed for a new
 * one when all places are taken; one is closed when no copy of its share began for {@link #KEEP_MS}.
 */
final class SharedSources
{
    private static final String TAG = "SharedSources";

    /**
     * The most files held at once, of all shares: a phone before Android 10 gives a process 1024 descriptors, and its
     * sockets and its database take a part of them. A share of more files to one chat is copied while its screen
     * stays, as a share to several chats is (ShareActivity.shareTo).
     */
    static final int MAX_HELD = 40;
    /** How long the opening of one file may take: a provider that fetches it from a cloud can take minutes. */
    static final long OPEN_TIMEOUT_MS = 30_000L;
    /**
     * How long a file stays held for its copy after the last copy of its share began: the copies of a share go one
     * after another, each within seconds unless its provider fetches it.
     */
    static final long KEEP_MS = 30L * 60L * 1000L;

    /** The files held, the first one held first. Guarded by itself. */
    private static final ArrayDeque<Held> HELD = new ArrayDeque<>();

    private SharedSources()
    {
    }

    /** What the share screen does with its files once they are opened, on the main thread. */
    interface Sending
    {
        void send(Prepared held);
    }

    /** A file opened for a share, with its name and size as its provider gave them while the share could read it. */
    private static final class Held
    {
        final String address;
        final AssetFileDescriptor file;
        final String name;
        final long size;
        /** The share it came with: the copy of one of its files keeps the others held from then on. */
        final Object share;
        long heldAt = 0L;

        Held(final String address, final AssetFileDescriptor file, final String name, final long size,
             final Object share)
        {
            this.address = address;
            this.file = file;
            this.name = name;
            this.size = size;
            this.share = share;
        }

        void close()
        {
            closeQuietly(file);
        }
    }

    /** What the opening of a share's files came to. */
    static final class Prepared
    {
        /**
         * The files to send, in their order: those opened and held, and those whose address is no content uri, which
         * need no right to be read (a photo the preview cropped).
         */
        final List<Uri> uris;
        /** How many could not be opened, or not in time. */
        final int failed;
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): whether the place they go to was closed to us as they
         * were opened, read off the main thread (prepare); false when nothing was asked.
         */
        final boolean placeClosed;
        private final List<Held> held;

        Prepared(final List<Uri> uris, final int failed, final List<Held> held)
        {
            this(uris, failed, held, false);
        }

        private Prepared(final List<Uri> uris, final int failed, final List<Held> held, final boolean placeClosed)
        {
            this.uris = Collections.unmodifiableList(uris);
            this.failed = failed;
            this.held = held;
            this.placeClosed = placeClosed;
        }

        /** These files, the place they go to read as {@code closed}. */
        Prepared placeRead(final boolean closed)
        {
            return new Prepared(uris, failed, held, closed);
        }

        /** Closes what is still held of them: their send was left (Cancel), or their screen closed first. */
        void release()
        {
            synchronized (HELD)
            {
                for (final Held one : held)
                {
                    if (HELD.removeFirstOccurrence(one))
                    {
                        one.close();
                    }
                }
            }
        }
    }

    /** The opening of one share's files as its screen runs it: {@link #cancel} when it closes or a newer one comes. */
    static final class Preparation
    {
        private final CountDownLatch handed = new CountDownLatch(1);
        private boolean cancelled = false;
        private int opening = 0;

        /**
         * Nothing of the share goes: the files still opening are given up, their providers asked to stop, and those
         * opened are closed ({@link #hold}). Any thread.
         */
        synchronized void cancel()
        {
            cancelled = true;
            notifyAll();
        }

        synchronized boolean isCancelled()
        {
            return cancelled;
        }

        /** For tests: until the files are opened or given up, and what came of it is posted to the main thread. */
        @VisibleForTesting
        boolean awaitHanded(final long timeoutMs) throws InterruptedException
        {
            return handed.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        private synchronized boolean begin()
        {
            if (cancelled)
            {
                return false;
            }
            opening++;
            return true;
        }

        private synchronized void ended()
        {
            opening--;
            notifyAll();
        }

        /** Until every file opened or failed, the time is up, or the share is cancelled. */
        private synchronized void await(final long timeoutMs)
        {
            final long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));
            while ((opening > 0) && !cancelled)
            {
                final long left = end - System.nanoTime();
                if (left <= 0L)
                {
                    return;
                }
                try
                {
                    TimeUnit.NANOSECONDS.timedWait(this, left);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** One file of a share while it is opened. */
    private static final class Slot
    {
        final Uri uri;
        final CancellationSignal signal = new CancellationSignal();
        private Held opened = null;
        private boolean givenUp = false;

        Slot(final Uri uri)
        {
            this.uri = uri;
        }

        /** From the thread that opened it: false when it was given up meanwhile; the file is then closed. */
        synchronized boolean opened(final Held held)
        {
            if (givenUp)
            {
                return false;
            }
            opened = held;
            return true;
        }

        /** The file opened, or null: one still opening is given up, and closed once it comes. */
        Held end()
        {
            final Held held;
            synchronized (this)
            {
                givenUp = true;
                held = opened;
            }
            if (held == null)
            {
                signal.cancel();
            }
            return held;
        }
    }

    /**
     * Opens {@code uris} for the share of {@code screen} off the main thread ({@link #hold}), then hands what came of
     * it to {@code send} on the main thread. A file that could not be opened does not go, and {@code notSent} is said
     * under the field of the chat that opens next. Nothing is handed, and what was opened is closed, when the
     * preparation was cancelled or {@code screen} is finishing by then. Main thread.
     */
    static Preparation prepare(final Activity screen, final List<Uri> uris, final long timeoutMs,
                               final CharSequence notSent, final Sending send)
    {
        return prepare(screen, uris, timeoutMs, notSent, null, send);
    }

    /**
     * As {@link #prepare(Activity, List, long, CharSequence, Sending)}. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md
     * rule 60): {@code placeClosed}, when not null, is asked off the main thread once the files are held, before they
     * are handed: whether the place they go to is closed to us now (Prepared.placeClosed). One that fails counts as
     * closed.
     */
    static Preparation prepare(final Activity screen, final List<Uri> uris, final long timeoutMs,
                               final CharSequence notSent, @Nullable final BooleanSupplier placeClosed,
                               final Sending send)
    {
        final Preparation preparation = new Preparation();
        final Context app = screen.getApplicationContext();
        final List<Uri> files = new ArrayList<>(uris);
        final Handler main = new Handler(Looper.getMainLooper());
        final Thread opening = new Thread(() -> {
            final Prepared held = hold(app, files, timeoutMs, preparation).placeRead(closed(placeClosed));
            main.post(() -> {
                if (preparation.isCancelled() || screen.isFinishing() || screen.isDestroyed())
                {
                    held.release();
                    return;
                }
                if (held.failed > 0)
                {
                    AirComposerNotice.sayOnReturn(notSent, true);
                }
                send.send(held);
            });
            preparation.handed.countDown();
        }, "khandaq-share-prepare");
        opening.setDaemon(true);
        opening.start();
        return preparation;
    }

    /** {@code placeClosed} asked, off the main thread: false for none, true when it fails. */
    @WorkerThread
    static boolean closed(@Nullable final BooleanSupplier placeClosed)
    {
        if (placeClosed == null)
        {
            return false;
        }
        try
        {
            return placeClosed.getAsBoolean();
        }
        catch (Throwable e)
        {
            Log.i(TAG, "closed:EE:" + e.getClass().getSimpleName());
            return true;
        }
    }

    /**
     * Opens every content uri of {@code uris}, each on a thread of its own, all within {@code timeoutMs}, and holds
     * those opened for their copies ({@link #take}). One that is not opened by then is given up: its provider is asked
     * to stop, and a file it still gives is closed. Past {@link #MAX_HELD} a file is not opened. A cancelled
     * preparation holds nothing.
     */
    @WorkerThread
    static Prepared hold(final Context context, final List<Uri> uris, final long timeoutMs,
                         final Preparation preparation)
    {
        final List<Slot> slots = new ArrayList<>(uris.size());
        final Object share = new Object();
        int opening = 0;
        for (final Uri uri : uris)
        {
            if (uri == null)
            {
                continue;
            }
            final Slot slot = new Slot(uri);
            slots.add(slot);
            if (!isContent(uri))
            {
                continue;
            }
            if ((opening >= MAX_HELD) || !preparation.begin())
            {
                slot.end();
                continue;
            }
            opening++;
            final Thread open = new Thread(() -> open(context, slot, share, preparation), "khandaq-share-open");
            open.setDaemon(true);
            open.start();
        }
        preparation.await(timeoutMs);

        final boolean cancelled = preparation.isCancelled();
        final List<Uri> going = new ArrayList<>(slots.size());
        final List<Held> held = new ArrayList<>(slots.size());
        int failed = 0;
        for (final Slot slot : slots)
        {
            if (!isContent(slot.uri))
            {
                going.add(slot.uri);
                continue;
            }
            final Held one = slot.end();
            if (one == null)
            {
                failed++;
            }
            else if (cancelled)
            {
                one.close();
            }
            else
            {
                held.add(one);
                going.add(slot.uri);
            }
        }
        if (cancelled)
        {
            Log.i(TAG, "hold:cancelled");
            return new Prepared(new ArrayList<>(), failed, new ArrayList<>());
        }
        keep(held);
        Log.i(TAG, "hold:held=" + held.size() + " failed=" + failed);
        return new Prepared(going, failed, held);
    }

    /**
     * The file held for {@code address}, the uri of a shared file as its send names it: taken once, as a stream that
     * closes it; the other files of its share are kept for {@link #KEEP_MS} from now. Null when none is held.
     */
    @Nullable
    static InputStream take(@Nullable final String address)
    {
        if (address == null)
        {
            return null;
        }
        final Held held;
        synchronized (HELD)
        {
            final long now = SystemClock.elapsedRealtime();
            expire(now);
            held = first(address);
            if (held != null)
            {
                HELD.removeFirstOccurrence(held);
                for (final Held other : HELD)
                {
                    if (other.share == held.share)
                    {
                        other.heldAt = now;
                    }
                }
            }
        }
        if (held == null)
        {
            return null;
        }
        try
        {
            return held.file.createInputStream();
        }
        catch (IOException e)
        {
            Log.i(TAG, "take:EE:" + e.getMessage());
            held.close();
            return null;
        }
    }

    /** The name of a file held for {@code uri}, as its provider gave it while the share could read it; else null. */
    @Nullable
    static String nameOf(@Nullable final Uri uri)
    {
        if (uri == null)
        {
            return null;
        }
        synchronized (HELD)
        {
            final Held held = first(uri.toString());
            return (held == null) ? null : held.name;
        }
    }

    /** The size of a file held for {@code uri}, as its provider gave it while the share could read it; else -1. */
    static long sizeOf(@Nullable final Uri uri)
    {
        if (uri == null)
        {
            return -1L;
        }
        synchronized (HELD)
        {
            final Held held = first(uri.toString());
            return (held == null) ? -1L : held.size;
        }
    }

    /** For tests: how many files are held now, those past {@link #KEEP_MS} closed first. */
    @VisibleForTesting
    static int heldCount()
    {
        synchronized (HELD)
        {
            expire(SystemClock.elapsedRealtime());
            return HELD.size();
        }
    }

    /** For tests: closes every file held. */
    @VisibleForTesting
    static void closeAll()
    {
        synchronized (HELD)
        {
            while (!HELD.isEmpty())
            {
                HELD.pollFirst().close();
            }
        }
    }

    private static void open(final Context context, final Slot slot, final Object share,
                             final Preparation preparation)
    {
        AssetFileDescriptor file = null;
        Held held = null;
        try
        {
            file = context.getContentResolver().openAssetFileDescriptor(slot.uri, "r", slot.signal);
            if (file != null)
            {
                held = new Held(slot.uri.toString(), file,
                                HelperFiletransfer.resolve_attachment_display_name(context, slot.uri, null),
                                HelperFiletransfer.resolve_uri_file_size(context, slot.uri), share);
            }
        }
        catch (Throwable t)
        {
            // The provider's own words: a share without the right to read its file says so here.
            Log.i(TAG, "open:EE:" + t);
            closeQuietly(file);
        }
        if ((held != null) && !slot.opened(held))
        {
            Log.i(TAG, "open:came after it was given up");
            held.close();
        }
        preparation.ended();
    }

    private static void keep(final List<Held> held)
    {
        synchronized (HELD)
        {
            final long now = SystemClock.elapsedRealtime();
            expire(now);
            for (final Held one : held)
            {
                while (HELD.size() >= MAX_HELD)
                {
                    Log.i(TAG, "keep:the first one held closed for a new one");
                    HELD.pollFirst().close();
                }
                one.heldAt = now;
                HELD.addLast(one);
            }
        }
    }

    /** Closes the files held for {@link #KEEP_MS} with no copy of their share since: none took them. Under HELD. */
    private static void expire(final long now)
    {
        for (final Iterator<Held> all = HELD.iterator(); all.hasNext(); )
        {
            final Held one = all.next();
            if ((now - one.heldAt) >= KEEP_MS)
            {
                Log.i(TAG, "expire:a file no copy took is closed");
                all.remove();
                one.close();
            }
        }
    }

    /** The first file held for {@code address}. Under HELD. */
    @Nullable
    private static Held first(final String address)
    {
        for (final Held one : HELD)
        {
            if (one.address.equals(address))
            {
                return one;
            }
        }
        return null;
    }

    private static boolean isContent(final Uri uri)
    {
        return ContentResolver.SCHEME_CONTENT.equals(uri.getScheme());
    }

    private static void closeQuietly(@Nullable final AssetFileDescriptor file)
    {
        if (file == null)
        {
            return;
        }
        try
        {
            file.close();
        }
        catch (IOException | RuntimeException e)
        {
            Log.i(TAG, "close:EE:" + e.getMessage());
        }
    }
}
