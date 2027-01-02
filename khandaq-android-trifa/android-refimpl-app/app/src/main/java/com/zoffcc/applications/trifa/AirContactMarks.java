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
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import androidx.annotation.Nullable;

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
 *
 * <p>KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): marks that do not read (their database fails the read) are never taken for
 * none, and nothing is written over them. Verify and its undo read them again at once and are refused while they still
 * do not read; a contact removed meanwhile is forgotten once they read; the writer reads them again by itself. A value
 * this version cannot read verifies no one and stays as it is until a change is written, which sets it aside under a
 * key of its own first.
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

    /** KHANDAQ (SYS-08): at most this many contacts removed wait for the marks to read. */
    private static final int FORGETS_MOST = 1000;
    /** KHANDAQ (SYS-08): the longest pause of the writer between two reads again of marks that do not read. */
    private static final long RETRY_LONGEST_MS = 60_000L;
    /**
     * KHANDAQ (SYS-08): the database whose marks did not read, and when (System.nanoTime): a read not asked for by the
     * person waits out HelperGeneric.g_opts_unread_pause_ms after it. Null while they read. Under LOCK, as all below.
     */
    private static Object unreadSource = null;
    private static long unreadAtNs = 0L;
    /** KHANDAQ (SYS-08): a value of the database cacheSource this version cannot read; set aside at the next write. */
    private static String unreadable = null;
    /** KHANDAQ (SYS-08): the contacts (hashed keys) removed while the marks of forgetSource did not read. */
    private static final LinkedHashSet<String> FORGETS = new LinkedHashSet<>();
    private static Object forgetSource = null;
    /** KHANDAQ (SYS-08): the database the writer reads again for, and its next pause. */
    private static Object retrySource = null;
    private static long retryDelayMs = 0L;

    private AirContactMarks()
    {
    }

    // ---- the dossier ----

    /** When the key was verified, 0 when it was not. KHANDAQ (SYS-08): 0 too while the marks do not read. */
    static long verifiedMs(final String publicKey)
    {
        synchronized (LOCK)
        {
            final Map<String, Contact> current = loadedLocked(false);
            final Contact contact = current == null ? null : current.get(hashedKey(publicKey));
            return contact == null ? 0L : contact.verifiedMs;
        }
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): verifiedMs for a backup, read now; marks that do not read throw. */
    static long verifiedMsOrFail(final String publicKey) throws HelperGeneric.GOptsUnread
    {
        synchronized (LOCK)
        {
            final Map<String, Contact> current = loadedLocked(true);
            if (current == null)
            {
                throw new HelperGeneric.GOptsUnread("the marks of verified keys did not read");
            }
            final Contact contact = current.get(hashedKey(publicKey));
            return contact == null ? 0L : contact.verifiedMs;
        }
    }

    /**
     * {@code whenMs} 0 takes the mark back. False when nothing was changed: no key, or no profile open. KHANDAQ
     * (SYS-08): false too when the marks do not read, read again now: nothing is written then.
     */
    static boolean setVerified(final String publicKey, final long whenMs)
    {
        final String key = hashedKey(publicKey);
        if (key.isEmpty())
        {
            return false;
        }
        synchronized (LOCK)
        {
            final Map<String, Contact> current = loadedLocked(true);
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

    /**
     * Forgets everything about a contact, when the contact itself is removed. KHANDAQ (SYS-08): while the marks do not
     * read, the contact is forgotten once they read.
     */
    static void forget(final String publicKey)
    {
        final String key = hashedKey(publicKey);
        boolean save = false;
        synchronized (LOCK)
        {
            final Map<String, Contact> current = loadedLocked(false);
            if (current == null)
            {
                waitForgetLocked(key);
            }
            else if (current.containsKey(key))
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

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): an import over the profile took rows of this store at the start
     * (ImportLeftovers): what was read of them goes, so that nothing writes it back, and they are read again.
     */
    static void forgetRead()
    {
        synchronized (LOCK)
        {
            cache = null;
            cacheSource = null;
        }
        notifyListeners();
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

    /**
     * The marks of the open profile, read the first time; null while no database is open. KHANDAQ (SYS-08): null too
     * while they do not read; nothing is kept for them then, and the next access reads again, one not asked for by the
     * person ({@code now} false) once the pause after the read that failed is over. A read that ends with another
     * database open is one that failed.
     */
    @Nullable
    private static Map<String, Contact> loadedLocked(final boolean now)
    {
        final Object source = TrifaToxService.orma;
        if (source == null)
        {
            return null;
        }
        if (cache != null && cacheSource == source)
        {
            return cache;
        }
        if (!now && unreadSource == source
            && System.nanoTime() - unreadAtNs < TimeUnit.MILLISECONDS.toNanos(HelperGeneric.g_opts_unread_pause_ms))
        {
            return null;
        }
        final String stored;
        try
        {
            stored = HelperGeneric.read_g_opts(OPTS_KEY);
            HelperGeneric.read_g_opts_still_open(source);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            Log.i(TAG, "load: the marks do not read, kept as they are");
            unreadSource = source;
            unreadAtNs = System.nanoTime();
            retryLocked(source);
            return null;
        }
        final boolean wasUnread = unreadSource == source;
        unreadSource = null;
        retrySource = null;
        final boolean readable = readable(stored);
        unreadable = readable ? null : stored;
        final Map<String, Contact> read = decode(stored);
        // A value of an older version holds more than these marks (the hours online): it goes now. One this version
        // cannot read stays as it is until a mark is changed.
        boolean rewrite = readable && stored != null && !stored.trim().isEmpty()
                          && !stored.equals(read.isEmpty() ? null : encode(read));
        if (forgetSource == source)
        {
            for (final String key : FORGETS)
            {
                rewrite |= read.remove(key) != null;
            }
        }
        FORGETS.clear();
        forgetSource = null;
        cache = read;
        cacheSource = source;
        if (rewrite)
        {
            scheduleWrite();
        }
        if (wasUnread)
        {
            notifyListeners();
        }
        return cache;
    }

    /** KHANDAQ (SYS-08): the contact is forgotten once the marks of the open database read. Under LOCK. */
    private static void waitForgetLocked(final String key)
    {
        final Object source = TrifaToxService.orma;
        if (source == null || key.isEmpty())
        {
            return;
        }
        if (forgetSource != source)
        {
            FORGETS.clear();
            forgetSource = source;
        }
        if (FORGETS.size() < FORGETS_MOST)
        {
            FORGETS.add(key);
        }
    }

    /**
     * KHANDAQ (SYS-08): the writer reads the marks of {@code source} again by itself while they do not read and that
     * database is open, after a pause of HelperGeneric.g_opts_unread_pause_ms (1 ms at least), doubled each time, a
     * minute at most. Under LOCK.
     */
    private static void retryLocked(final Object source)
    {
        if (retrySource == source)
        {
            return;
        }
        retrySource = source;
        retryDelayMs = Math.max(1L, HelperGeneric.g_opts_unread_pause_ms);
        planRetryLocked(source);
    }

    private static void planRetryLocked(final Object source)
    {
        final long delay = retryDelayMs;
        retryDelayMs = Math.min(RETRY_LONGEST_MS, delay * 2L);
        writer().schedule(() -> {
            synchronized (LOCK)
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
                if (loadedLocked(true) == null)
                {
                    planRetryLocked(source);
                }
                else
                {
                    retrySource = null;
                }
            }
        }, delay, TimeUnit.MILLISECONDS);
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
        final String aside;
        synchronized (LOCK)
        {
            writePending = false;
            if (cache == null || cacheSource == null || cacheSource != TrifaToxService.orma)
            {
                return;
            }
            source = cacheSource;
            json = cache.isEmpty() ? null : encode(cache);
            aside = unreadable;
            unreadable = null;
        }
        try
        {
            if (TrifaToxService.orma != source)
            {
                return;
            }
            if (aside != null)
            {
                // KHANDAQ (SYS-08): a value this version could not read goes under a key of its own first.
                HelperGeneric.set_g_opts_aside(OPTS_KEY, aside);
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

    /** KHANDAQ (SYS-08): whether this version reads a stored value: none, or a JSON object. */
    static boolean readable(@Nullable final String json)
    {
        if (json == null || json.trim().isEmpty())
        {
            return true;
        }
        try
        {
            return JsonParser.parseString(json).isJsonObject();
        }
        catch (RuntimeException e)
        {
            return false;
        }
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
