package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * What the conversation screen remembers that the Tox profile and its history do not: when a contact's key was
 * verified in the dossier. The same mark as AirLocalStore on iOS; mute is the contact's own notification switch
 * (FriendList.notification_silent), which the notifications already obey.
 *
 * <p>All of it is one JSON value in the encrypted globals table, like drafts and AirRequestStore, so the Message and
 * FriendList tables keep their schema and nothing of it goes over the wire. Contacts are filed under a hash of their
 * key.
 *
 * <p>KHANDAQ (task 19A, MSG-22): this phone keeps no history of when a contact was online. The value of older
 * versions also held the hours each contact was seen online, for a day strip that is gone: they are read past, and
 * the value is written again without them once it is read.
 *
 * <p>Calls may come from any thread. Writes are coalesced and reach the database on one background thread; listeners
 * hear on the main thread.
 */
final class AirContactMarks
{
    private static final String TAG = "trifa.AirMarks";

    static final String OPTS_KEY = "air_contact_marks";
    /** Not final only so that a unit test need not wait for the write. */
    static volatile long writeDelayMs = 2_000L;

    private static final String FIELD_VERIFIED_MS = "verified_ms";

    interface Listener
    {
        void onAirContactMarksChanged();
    }

    /** The marks of one contact. */
    static final class Contact
    {
        /** When the key was verified, 0 when it was not. */
        final long verifiedMs;

        Contact(final long verifiedMs)
        {
            this.verifiedMs = Math.max(0L, verifiedMs);
        }

        boolean isEmpty()
        {
            return verifiedMs <= 0L;
        }
    }

    private static final Object LOCK = new Object();
    /** Null until read from the database. */
    private static Map<String, Contact> cache = null;
    /** The database the cache was read from: a profile switch replaces it, and the cache goes. */
    private static Object cacheSource = null;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static ScheduledExecutorService writer = null;
    private static boolean writePending = false;
    private static Handler mainHandler = null;

    private AirContactMarks()
    {
    }

    // ---- the dossier ----

    /** When the key was verified, 0 when it was not. */
    static long verifiedMs(final String publicKey)
    {
        synchronized (LOCK)
        {
            final Map<String, Contact> current = loadedLocked();
            final Contact contact = current == null ? null : current.get(hashedKey(publicKey));
            return contact == null ? 0L : contact.verifiedMs;
        }
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): verifiedMs for a backup; marks that do not read throw. */
    static long verifiedMsOrFail(final String publicKey) throws HelperGeneric.GOptsUnread
    {
        return verifiedMs(publicKey);
    }

    /** {@code whenMs} 0 takes the mark back. False when nothing was changed: no key, or no profile open. */
    static boolean setVerified(final String publicKey, final long whenMs)
    {
        final String key = hashedKey(publicKey);
        if (key.isEmpty())
        {
            return false;
        }
        synchronized (LOCK)
        {
            final Map<String, Contact> current = loadedLocked();
            if (current == null)
            {
                return false;
            }
            cache = withVerified(current, key, whenMs);
        }
        scheduleWrite();
        notifyListeners();
        return true;
    }

    /** Forgets everything about a contact, when the contact itself is removed. */
    static void forget(final String publicKey)
    {
        final String key = hashedKey(publicKey);
        boolean save = false;
        synchronized (LOCK)
        {
            final Map<String, Contact> current = loadedLocked();
            if (current != null && current.containsKey(key))
            {
                final Map<String, Contact> next = new HashMap<>(current);
                next.remove(key);
                cache = next;
                save = true;
            }
        }
        if (save)
        {
            scheduleWrite();
            notifyListeners();
        }
    }

    static void addListener(final Listener listener)
    {
        if (listener != null)
        {
            LISTENERS.addIfAbsent(listener);
        }
    }

    static void removeListener(final Listener listener)
    {
        LISTENERS.remove(listener);
    }

    // ---- storage ----

    /** The marks of the open profile, read the first time; null while no database is open. */
    private static Map<String, Contact> loadedLocked()
    {
        final Object source = TrifaToxService.orma;
        if (source == null)
        {
            return null;
        }
        if (cache == null || cacheSource != source)
        {
            Map<String, Contact> read;
            boolean rewrite = false;
            try
            {
                final String stored = HelperGeneric.get_g_opts(OPTS_KEY);
                read = decode(stored);
                // A value of an older version holds more than these marks (the hours online): it goes now.
                rewrite = stored != null && !stored.trim().isEmpty()
                          && !stored.equals(read.isEmpty() ? null : encode(read));
            }
            catch (Exception e)
            {
                Log.i(TAG, "load:EE:" + e.getMessage());
                read = new HashMap<>();
            }
            cache = read;
            cacheSource = source;
            if (rewrite)
            {
                scheduleWrite();
            }
        }
        return cache;
    }

    /** Takes LOCK itself (reentrant), so loadedLocked may call it. */
    private static void scheduleWrite()
    {
        final ScheduledExecutorService executor;
        synchronized (LOCK)
        {
            if (writePending)
            {
                return;
            }
            writePending = true;
            executor = writer();
        }
        executor.schedule(AirContactMarks::writeNow, writeDelayMs, TimeUnit.MILLISECONDS);
    }

    private static ScheduledExecutorService writer()
    {
        synchronized (LOCK)
        {
            if (writer == null)
            {
                writer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
                    final Thread thread = new Thread(runnable, "air-marks-writer");
                    thread.setDaemon(true);
                    return thread;
                });
            }
            return writer;
        }
    }

    /** For a unit test: returns once what the writer thread was given until now has run (writeDelayMs 0). */
    static void awaitWritesForTest() throws Exception
    {
        writer().schedule(() -> {
        }, 0L, TimeUnit.MILLISECONDS).get(20, TimeUnit.SECONDS);
    }

    private static void writeNow()
    {
        final String json;
        final Object source;
        synchronized (LOCK)
        {
            writePending = false;
            if (cache == null || cacheSource == null || cacheSource != TrifaToxService.orma)
            {
                return;
            }
            source = cacheSource;
            json = cache.isEmpty() ? null : encode(cache);
        }
        try
        {
            if (TrifaToxService.orma != source)
            {
                return;
            }
            if (json == null)
            {
                HelperGeneric.del_g_opts(OPTS_KEY);
            }
            else
            {
                HelperGeneric.set_g_opts(OPTS_KEY, json);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "write:EE:" + e.getMessage());
        }
    }

    private static void notifyListeners()
    {
        if (LISTENERS.isEmpty())
        {
            return;
        }
        final Handler handler;
        synchronized (LOCK)
        {
            if (mainHandler == null)
            {
                mainHandler = new Handler(Looper.getMainLooper());
            }
            handler = mainHandler;
        }
        handler.post(() -> {
            for (Listener listener : LISTENERS)
            {
                listener.onAirContactMarksChanged();
            }
        });
    }

    // ---- pure rules (unit tested) ----

    /** The table never names a contact: 16 bytes of SHA-256 over the upper-cased key, as on iOS. */
    static String hashedKey(final String publicKey)
    {
        if (publicKey == null || publicKey.trim().isEmpty())
        {
            return "";
        }
        try
        {
            final byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    publicKey.trim().toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16; i++)
            {
                hex.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xff));
            }
            return hex.toString();
        }
        catch (Exception e)
        {
            return "";
        }
    }

    static Map<String, Contact> withVerified(final Map<String, Contact> current, final String key, final long whenMs)
    {
        final Map<String, Contact> next = new HashMap<>(current);
        final Contact changed = new Contact(whenMs);
        if (changed.isEmpty())
        {
            next.remove(key);
        }
        else
        {
            next.put(key, changed);
        }
        return next;
    }

    static String encode(final Map<String, Contact> contacts)
    {
        final JsonObject root = new JsonObject();
        for (Map.Entry<String, Contact> entry : new TreeMap<>(contacts).entrySet())
        {
            final JsonObject contact = new JsonObject();
            if (entry.getValue().verifiedMs > 0L)
            {
                contact.addProperty(FIELD_VERIFIED_MS, entry.getValue().verifiedMs);
            }
            root.add(entry.getKey(), contact);
        }
        return root.toString();
    }

    /**
     * Anything unreadable is skipped: a damaged value costs the marks, never the screen. A field this version does
     * not keep (the "hours" of older versions) is left out.
     */
    static Map<String, Contact> decode(final String json)
    {
        final Map<String, Contact> out = new HashMap<>();
        if (json == null || json.trim().isEmpty())
        {
            return out;
        }
        try
        {
            final JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject())
            {
                return out;
            }
            for (Map.Entry<String, JsonElement> entry : parsed.getAsJsonObject().entrySet())
            {
                if (!entry.getValue().isJsonObject() || entry.getKey().isEmpty())
                {
                    continue;
                }
                final JsonObject object = entry.getValue().getAsJsonObject();
                long verified = 0L;
                final JsonElement verifiedElement = object.get(FIELD_VERIFIED_MS);
                if (verifiedElement != null && verifiedElement.isJsonPrimitive())
                {
                    try
                    {
                        verified = verifiedElement.getAsLong();
                    }
                    catch (Exception ignored)
                    {
                        verified = 0L;
                    }
                }
                final Contact contact = new Contact(verified);
                if (!contact.isEmpty())
                {
                    out.put(entry.getKey(), contact);
                }
            }
        }
        catch (Exception e)
        {
            return new HashMap<>();
        }
        return out;
    }
}
