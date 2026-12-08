package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): the settings of the second space, a SharedPreferences backed by a
 * database of its own (SpaceSettingsDb, encrypted with the space's profile secret), so nothing of them is in a plain XML
 * file. One object per file name, as Android keeps them, and the same behaviour: the values in memory at once, the
 * listeners told on the main thread, apply() written in the background in order, commit() written before it returns;
 * a value read as another type throws ClassCastException.
 */
final class SpacePreferences implements SharedPreferences
{
    /** Where the values are kept: rows of (file, key, value), per file name. */
    interface Store
    {
        /** The values of one file, as written. */
        @NonNull
        Map<String, Object> load(@NonNull String file) throws Exception;

        /** One edit of a file: every key of it cleared first when clear, then each change (null: removed). */
        void write(@NonNull String file, boolean clear, @NonNull Map<String, Object> changes) throws Exception;
    }

    /** Where the listeners are told: the main thread on the phone; at once in the JVM tests. */
    interface Poster
    {
        void post(@NonNull Runnable runnable);
    }

    static final Poster MAIN_THREAD = new Poster()
    {
        @Nullable
        private Handler handler;

        @Override
        public synchronized void post(@NonNull final Runnable runnable)
        {
            if (Looper.myLooper() == Looper.getMainLooper())
            {
                runnable.run();
                return;
            }
            if (handler == null)
            {
                handler = new Handler(Looper.getMainLooper());
            }
            handler.post(runnable);
        }
    };

    /** Every write of every space's file, one after the other, off the caller's thread. */
    private static final ExecutorService WRITES = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-space-settings");
        thread.setDaemon(true);
        return thread;
    });

    /** A stand-in for null in the map of changes, which keeps nulls for removals. */
    private static final Object REMOVED = new Object();

    @NonNull
    private final String file;
    @NonNull
    private final Store store;
    @NonNull
    private final Poster poster;
    /** The values; null until loaded. */
    @Nullable
    private Map<String, Object> values;
    /** Kept weakly, as Android does. */
    private final WeakHashMap<OnSharedPreferenceChangeListener, Boolean> listeners = new WeakHashMap<>();

    SpacePreferences(@NonNull final String file, @NonNull final Store store, @NonNull final Poster poster)
    {
        this.file = file;
        this.store = store;
        this.poster = poster;
    }

    /** The values, loaded once; a store that cannot be read gives none, as a missing preferences file does. */
    @NonNull
    private synchronized Map<String, Object> values()
    {
        if (values == null)
        {
            Map<String, Object> loaded;
            try
            {
                loaded = new HashMap<>(store.load(file));
            }
            catch (Exception e)
            {
                loaded = new HashMap<>();
            }
            values = loaded;
        }
        return values;
    }

    @Override
    @NonNull
    public Map<String, ?> getAll()
    {
        synchronized (this)
        {
            return new HashMap<>(values());
        }
    }

    @Nullable
    @Override
    public String getString(final String key, @Nullable final String defValue)
    {
        synchronized (this)
        {
            final String v = (String) values().get(key);
            return v != null ? v : defValue;
        }
    }

    @Nullable
    @Override
    @SuppressWarnings("unchecked")
    public Set<String> getStringSet(final String key, @Nullable final Set<String> defValues)
    {
        synchronized (this)
        {
            final Set<String> v = (Set<String>) values().get(key);
            return v != null ? v : defValues;
        }
    }

    @Override
    public int getInt(final String key, final int defValue)
    {
        synchronized (this)
        {
            final Integer v = (Integer) values().get(key);
            return v != null ? v : defValue;
        }
    }

    @Override
    public long getLong(final String key, final long defValue)
    {
        synchronized (this)
        {
            final Long v = (Long) values().get(key);
            return v != null ? v : defValue;
        }
    }

    @Override
    public float getFloat(final String key, final float defValue)
    {
        synchronized (this)
        {
            final Float v = (Float) values().get(key);
            return v != null ? v : defValue;
        }
    }

    @Override
    public boolean getBoolean(final String key, final boolean defValue)
    {
        synchronized (this)
        {
            final Boolean v = (Boolean) values().get(key);
            return v != null ? v : defValue;
        }
    }

    @Override
    public boolean contains(final String key)
    {
        synchronized (this)
        {
            return values().containsKey(key);
        }
    }

    @Override
    @NonNull
    public Editor edit()
    {
        return new Edit();
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(final OnSharedPreferenceChangeListener listener)
    {
        synchronized (this)
        {
            listeners.put(listener, Boolean.TRUE);
        }
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(final OnSharedPreferenceChangeListener listener)
    {
        synchronized (this)
        {
            listeners.remove(listener);
        }
    }

    /** Every write queued so far, written (the space closing, 5.7: nothing it set is lost with the process). */
    static void flush()
    {
        try
        {
            WRITES.submit(() -> {
            }).get(10, TimeUnit.SECONDS);
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * An edit applied: to the values at once, then the listeners told of each key it touched (null first for a
     * clear, as Android 11 and later), and its write queued; the Future of that write.
     */
    @NonNull
    private Future<Boolean> applyEdit(final boolean clear, @NonNull final Map<String, Object> changes)
    {
        final List<String> touched = new ArrayList<>();
        final List<OnSharedPreferenceChangeListener> told;
        final Map<String, Object> written = new LinkedHashMap<>();
        synchronized (this)
        {
            final Map<String, Object> now = values();
            if (clear && !now.isEmpty())
            {
                now.clear();
            }
            for (final Map.Entry<String, Object> change : changes.entrySet())
            {
                final String key = change.getKey();
                final Object value = change.getValue();
                if (value == REMOVED)
                {
                    if (now.remove(key) != null)
                    {
                        touched.add(key);
                    }
                    written.put(key, null);
                }
                else
                {
                    final Object before = now.put(key, value);
                    if (before == null || !before.equals(value))
                    {
                        touched.add(key);
                    }
                    written.put(key, value);
                }
            }
            told = touched.isEmpty() && !clear ? Collections.emptyList() : new ArrayList<>(listeners.keySet());
        }
        if (!told.isEmpty())
        {
            poster.post(() -> {
                if (clear)
                {
                    for (final OnSharedPreferenceChangeListener listener : told)
                    {
                        listener.onSharedPreferenceChanged(this, null);
                    }
                }
                for (int i = touched.size() - 1; i >= 0; i--)
                {
                    for (final OnSharedPreferenceChangeListener listener : told)
                    {
                        listener.onSharedPreferenceChanged(this, touched.get(i));
                    }
                }
            });
        }
        return WRITES.submit(() -> {
            try
            {
                store.write(file, clear, written);
                return true;
            }
            catch (Exception e)
            {
                return false;
            }
        });
    }

    /** The changes of one edit, kept in the order they were made. */
    private final class Edit implements Editor
    {
        private final Map<String, Object> changes = new LinkedHashMap<>();
        private boolean clear = false;

        private Editor put(final String key, @Nullable final Object value)
        {
            synchronized (this)
            {
                changes.remove(key);
                changes.put(key, value == null ? REMOVED : value);
            }
            return this;
        }

        @Override
        @NonNull
        public Editor putString(final String key, @Nullable final String value)
        {
            return put(key, value);
        }

        @Override
        @NonNull
        public Editor putStringSet(final String key, @Nullable final Set<String> values)
        {
            return put(key, values == null ? null : new HashSet<>(values));
        }

        @Override
        @NonNull
        public Editor putInt(final String key, final int value)
        {
            return put(key, value);
        }

        @Override
        @NonNull
        public Editor putLong(final String key, final long value)
        {
            return put(key, value);
        }

        @Override
        @NonNull
        public Editor putFloat(final String key, final float value)
        {
            return put(key, value);
        }

        @Override
        @NonNull
        public Editor putBoolean(final String key, final boolean value)
        {
            return put(key, value);
        }

        @Override
        @NonNull
        public Editor remove(final String key)
        {
            return put(key, null);
        }

        @Override
        @NonNull
        public Editor clear()
        {
            synchronized (this)
            {
                clear = true;
            }
            return this;
        }

        @NonNull
        private Future<Boolean> submit()
        {
            final Map<String, Object> taken;
            final boolean cleared;
            synchronized (this)
            {
                taken = new LinkedHashMap<>(changes);
                cleared = clear;
                changes.clear();
                clear = false;
            }
            return applyEdit(cleared, taken);
        }

        @Override
        public boolean commit()
        {
            try
            {
                return submit().get();
            }
            catch (Exception e)
            {
                return false;
            }
        }

        @Override
        public void apply()
        {
            submit();
        }
    }
}
