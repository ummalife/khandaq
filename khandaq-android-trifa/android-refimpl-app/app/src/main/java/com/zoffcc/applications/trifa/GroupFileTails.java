package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 11): the tail of a group file's BEGIN as it came
 * (docs/LARGE-FILES.md section 11.3), kept with the file's signature, which covers its hash: the tail that signature
 * was made over, which a record of the file (02 53) carries. In the key/value table (g_opts), in the encrypted
 * database: a poster is a picture of the file. Not in GroupMessage, whose rows every list of messages reads whole.
 *
 * <p>Kept 25 hours: no record goes of a file older than the 24 hours and 5 minutes of a long catch-up (NETWORK.md C6
 * rule 38), and a member serves another member's file only within 24 hours of its sending (rule 7).
 */
final class GroupFileTails
{
    private static final String TAG = "trifa.GroupFileTails";
    /** g_opts key prefix: "kqftail:" + group + "|" + file id; the value "saved seconds:Base64 of the tail". */
    static final String PREFIX = "kqftail:";
    /** keyLike pattern of every row (no "_" or "%" in the prefix). */
    private static final String LIKE = PREFIX + "%";
    static final long KEPT_MS = 25L * 60L * 60L * 1000L;
    /** The rows past KEPT_MS go at most this often, when a tail is kept. */
    static final long PRUNE_EVERY_MS = 60L * 60L * 1000L;

    /** Reads and writes the table; the JVM tests give one of their own. */
    interface Store
    {
        @Nullable
        String get(String key);

        void put(String key, String value);

        void remove(String key);

        /** Every row this class keeps, key to value. */
        Map<String, String> all();
    }

    static final Store G_OPTS = new Store()
    {
        @Override
        public String get(final String key)
        {
            return HelperGeneric.get_g_opts(key);
        }

        @Override
        public void put(final String key, final String value)
        {
            HelperGeneric.set_g_opts(key, value);
        }

        @Override
        public void remove(final String key)
        {
            HelperGeneric.del_g_opts(key);
        }

        @Override
        public Map<String, String> all()
        {
            final Map<String, String> out = new HashMap<>();
            if (orma == null)
            {
                return out;
            }
            for (final TRIFADatabaseGlobalsNew row : orma.selectFromTRIFADatabaseGlobalsNew().keyLike(LIKE).toList())
            {
                out.put(row.key, row.value);
            }
            return out;
        }
    };

    private static final Object LOCK = new Object();
    private static Store store = G_OPTS;
    private static long prunedAtMs = 0L;

    private GroupFileTails()
    {
    }

    static void useForTest(@Nullable final Store testStore)
    {
        synchronized (LOCK)
        {
            store = (testStore != null) ? testStore : G_OPTS;
            prunedAtMs = 0L;
        }
    }

    @Nullable
    static String key(@Nullable final String groupId, @Nullable final String fileIdHex)
    {
        if (groupId == null || groupId.isEmpty() || fileIdHex == null || fileIdHex.isEmpty())
        {
            return null;
        }
        return PREFIX + groupId.toLowerCase(Locale.ROOT) + "|" + fileIdHex.toLowerCase(Locale.ROOT);
    }

    /**
     * Keeps the tail the signature a row of the file keeps now covers. An empty one (a file of one packet, a file
     * without a picture) keeps none, and the one kept before goes: that signature covers none.
     */
    static void keep(@Nullable final String groupId, @Nullable final String fileIdHex, @Nullable final byte[] tail,
                     final long nowMs)
    {
        final String key = key(groupId, fileIdHex);
        if (key == null || tail == null)
        {
            return;
        }
        try
        {
            final Store s;
            synchronized (LOCK)
            {
                s = store;
            }
            if (tail.length == 0)
            {
                // A read first: most files have no tail, and a delete writes the database and its log.
                if (s.get(key) != null)
                {
                    s.remove(key);
                }
                return;
            }
            final boolean prune;
            synchronized (LOCK)
            {
                prune = (nowMs - prunedAtMs) >= PRUNE_EVERY_MS;
                if (prune)
                {
                    prunedAtMs = nowMs;
                }
            }
            if (prune)
            {
                prune(s, nowMs);
            }
            s.put(key, (nowMs / 1000L) + ":" + Base64.getEncoder().encodeToString(tail));
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "keep:EE:" + e.getMessage());
        }
    }

    /** The tail kept of a file, or null. */
    @Nullable
    static byte[] get(@Nullable final String groupId, @Nullable final String fileIdHex)
    {
        final String key = key(groupId, fileIdHex);
        if (key == null)
        {
            return null;
        }
        try
        {
            final Store s;
            synchronized (LOCK)
            {
                s = store;
            }
            final String value = s.get(key);
            final int colon = (value == null) ? -1 : value.indexOf(':');
            return (colon < 0) ? null : Base64.getDecoder().decode(value.substring(colon + 1));
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "get:EE:" + e.getMessage());
            return null;
        }
    }

    static void forget(@Nullable final String groupId, @Nullable final String fileIdHex)
    {
        final String key = key(groupId, fileIdHex);
        if (key == null)
        {
            return;
        }
        try
        {
            final Store s;
            synchronized (LOCK)
            {
                s = store;
            }
            s.remove(key);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "forget:EE:" + e.getMessage());
        }
    }

    /** The tails kept longer than KEPT_MS go, and a row that does not read as one. */
    private static void prune(final Store s, final long nowMs)
    {
        for (final Map.Entry<String, String> row : s.all().entrySet())
        {
            final String key = row.getKey();
            if (key == null || !key.startsWith(PREFIX))
            {
                continue;
            }
            final String value = row.getValue();
            final int colon = (value == null) ? -1 : value.indexOf(':');
            long savedSeconds = -1L;
            if (colon > 0)
            {
                try
                {
                    savedSeconds = Long.parseLong(value.substring(0, colon));
                }
                catch (NumberFormatException ignored)
                {
                    savedSeconds = -1L;
                }
            }
            if (savedSeconds < 0L || (nowMs - savedSeconds * 1000L) > KEPT_MS)
            {
                s.remove(key);
            }
        }
    }
}
