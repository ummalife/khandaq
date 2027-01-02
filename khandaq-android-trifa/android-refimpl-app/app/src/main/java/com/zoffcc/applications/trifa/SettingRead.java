package com.zoffcc.applications.trifa;

import android.util.Log;

import androidx.annotation.Nullable;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the read of one value of the profile's settings (HelperGeneric.read_g_opts)
 * that a store keeps in memory, when that read may fail, as AirBlockList reads the blocked keys. A read that fails is
 * never taken for a value that is not there: the store keeps nothing for it, and the next access reads again, one not
 * asked for by the person once the pause after the read that failed is over (HelperGeneric.g_opts_unread_pause_ms);
 * the store's writer reads it again by itself while that database is open, after the pause (1 ms at least), doubled
 * each time, a minute at most. What waits for the value, a change the person did not make or a request that came, runs
 * on the writer once it reads, in its order and in the same profile only, WAITING_MOST at most, the oldest going first.
 * A value this version cannot read stays as it is until a write goes over it, which sets it aside under a key of its
 * own first (HelperGeneric.set_g_opts_aside).
 *
 * <p>Every call but the constructors and {@link #readable} is made under the store's lock.
 */
final class SettingRead
{
    /** What waits for one value, at most; past it the oldest goes. */
    static final int WAITING_MOST = 64;
    private static final long RETRY_LONGEST_MS = 60_000L;

    private final String key;
    private final String tag;
    private final Object lock;
    private final Supplier<ScheduledExecutorService> writer;
    private final BooleanSupplier readsNow;
    /** Whether this version reads a stored value of {@link #key}. */
    private final Predicate<String> readsValue;
    /** The database open now, as the store knows it: a read that ends with another open is one that failed. */
    private final Supplier<Object> openNow;

    /** The database whose last read of the value failed, or null; when it failed. */
    @Nullable
    private Object unreadSource = null;
    private long unreadAtNs = 0L;
    /** The database the writer reads the value of again by itself, or null; the pause before its next read. */
    @Nullable
    private Object retrySource = null;
    private long retryDelayMs = 0L;
    /** A value read that this version cannot read, and the database it was read from, until a write sets it aside. */
    @Nullable
    private String unreadable = null;
    @Nullable
    private Object unreadableSource = null;
    private final List<Waiting> waiting = new ArrayList<>();

    private static final class Waiting
    {
        final Object source;
        final Runnable again;

        Waiting(final Object source, final Runnable again)
        {
            this.source = source;
            this.again = again;
        }
    }

    /** A read of the profile's settings that may fail, as HelperGeneric.read_g_opts and read_g_opts_like read. */
    interface Read<T>
    {
        T read() throws HelperGeneric.GOptsUnread;
    }

    /**
     * {@code readsNow}, under {@code lock}, makes the store read the value of the open database now, keeping it as any
     * read it asks for, and says whether it read.
     */
    SettingRead(final String key, final String tag, final Object lock, final Supplier<ScheduledExecutorService> writer,
                final BooleanSupplier readsNow)
    {
        this(key, tag, lock, writer, readsNow, SettingRead::readable);
    }

    /** As above, for a value that is no list in JSON: {@code readsValue} says whether this version reads one. */
    SettingRead(final String key, final String tag, final Object lock, final Supplier<ScheduledExecutorService> writer,
                final BooleanSupplier readsNow, final Predicate<String> readsValue)
    {
        this(key, tag, lock, writer, readsNow, readsValue, () -> TrifaToxService.orma);
    }

    /** As above, for a store that knows the database open itself ({@code openNow}), as OnlineAsks does. */
    SettingRead(final String key, final String tag, final Object lock, final Supplier<ScheduledExecutorService> writer,
                final BooleanSupplier readsNow, final Predicate<String> readsValue, final Supplier<Object> openNow)
    {
        this.key = key;
        this.tag = tag;
        this.lock = lock;
        this.writer = writer;
        this.readsNow = readsNow;
        this.readsValue = readsValue;
        this.openNow = openNow;
    }

    /** Whether this version reads a stored value of a list: none, or a JSON array. */
    static boolean readable(@Nullable final String json)
    {
        if (json == null || json.trim().isEmpty())
        {
            return true;
        }
        try
        {
            return JsonParser.parseString(json).isJsonArray();
        }
        catch (RuntimeException e)
        {
            return false;
        }
    }

    /**
     * The stored value in {@code source}, the open database, read now; null when there is none. Throws while it does
     * not read and, for a read not asked for by the person ({@code now} false), within the pause after a read of it
     * that failed, without a read then. A read that ends with another database open is one that failed.
     */
    @Nullable
    String read(final Object source, final boolean now) throws HelperGeneric.GOptsUnread
    {
        final String stored = readRows(source, now, () -> HelperGeneric.read_g_opts(key));
        final boolean canRead = readsValue.test(stored);
        unreadable = canRead ? null : stored;
        unreadableSource = canRead ? null : source;
        return stored;
    }

    /**
     * As {@link #read}, for what {@code read} reads in {@code source}, the open database: the rows of several keys, as
     * read_g_opts_like reads them, which the store tells readable or not itself.
     */
    <T> T readRows(final Object source, final boolean now, final Read<T> read) throws HelperGeneric.GOptsUnread
    {
        if (!now && waits(source))
        {
            throw new HelperGeneric.GOptsUnread("within the pause after a read of " + key + " that failed");
        }
        final T rows;
        try
        {
            rows = read.read();
            if (openNow.get() != source)
            {
                throw new HelperGeneric.GOptsUnread("another database opened during the read");
            }
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            failed(source);
            throw e;
        }
        unreadSource = null;
        retrySource = null;
        return rows;
    }

    /** Whether a read not asked for by the person waits: the last read in {@code source} failed within the pause. */
    boolean waits(final Object source)
    {
        return unreadSource == source
               && System.nanoTime() - unreadAtNs < TimeUnit.MILLISECONDS.toNanos(HelperGeneric.g_opts_unread_pause_ms);
    }

    /** A read of the store's values in {@code source} failed: nothing is kept for it, and the writer reads again. */
    void failed(final Object source)
    {
        Log.i(tag, "load: " + key + " does not read, kept as it is");
        unreadSource = source;
        unreadAtNs = System.nanoTime();
        retry(source);
    }

    /** Whether the last read in {@code source} failed: what showed none then hears once it reads. */
    boolean unread(final Object source)
    {
        return unreadSource == source;
    }

    /**
     * {@code again} waits for the value of the database whose read just failed, and runs on the writer once it reads.
     * What waited for another database can never run: it goes.
     */
    void hold(final Runnable again)
    {
        final Object source = unreadSource;
        if (source == null)
        {
            // Nothing failed: nothing to wait for.
            writer.get().execute(again);
            return;
        }
        final int before = waiting.size();
        waiting.removeIf(w -> w.source != source);
        if (waiting.size() < before)
        {
            Log.i(tag, "what waited for " + key + " of another profile went: " + (before - waiting.size()));
        }
        if (waiting.size() >= WAITING_MOST)
        {
            waiting.remove(0);
            Log.i(tag, "what waited longest for " + key + " went: too many wait");
        }
        waiting.add(new Waiting(source, again));
    }

    /** The value of {@code source} read: what waited for it runs on the writer, in its order; another's goes. */
    void settled(final Object source)
    {
        if (waiting.isEmpty())
        {
            return;
        }
        int gone = 0;
        for (final Waiting w : waiting)
        {
            if (w.source == source)
            {
                writer.get().execute(w.again);
            }
            else
            {
                gone++;
            }
        }
        waiting.clear();
        if (gone > 0)
        {
            Log.i(tag, "what waited for " + key + " of another profile went: " + gone);
        }
    }

    /** A value of {@code source} this version could not read, once, for the write that goes over it. */
    @Nullable
    String takeAside(final Object source)
    {
        final String aside = (unreadableSource == source) ? unreadable : null;
        unreadable = null;
        unreadableSource = null;
        return aside;
    }

    private void retry(final Object source)
    {
        if (retrySource == source)
        {
            return;
        }
        retrySource = source;
        retryDelayMs = Math.max(1L, HelperGeneric.g_opts_unread_pause_ms);
        plan(source);
    }

    private void plan(final Object source)
    {
        final long delay = retryDelayMs;
        retryDelayMs = Math.min(RETRY_LONGEST_MS, delay * 2L);
        writer.get().schedule(() -> {
            synchronized (lock)
            {
                if (retrySource != source)
                {
                    return;
                }
                if (TrifaToxService.orma != source)
                {
                    retrySource = null;
                    return;
                }
                if (readsNow.getAsBoolean())
                {
                    retrySource = null;
                    settled(source);
                }
                else
                {
                    plan(source);
                }
            }
        }, delay, TimeUnit.MILLISECONDS);
    }
}
