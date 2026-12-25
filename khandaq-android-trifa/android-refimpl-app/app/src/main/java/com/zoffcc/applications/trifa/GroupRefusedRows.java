package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the rows of our texts to a group that toxcore refused as the queue
 * sent them, each with the SHA-256 of its words then. Such a row waits on with its clock: the passes of the group's
 * queue go past it (HelperGroup), and no text of ours waits behind it (GroupWholeSend.queueWaits, restWaits). Its
 * words changed in place (X-9) make it a text the queue sends again.
 *
 * <p>A row is named by its group and its id. Kept in memory only, as a refusal tells nothing of the next start: after
 * a restart the group's first pass tries the row once more, and a text sent before that pass waits behind it. A row
 * is forgotten once it no longer waits (keepOnly, at every pass), and past LIMIT rows the oldest is.
 */
final class GroupRefusedRows
{
    /** The most rows kept; past it the oldest is forgotten, and the group's next pass tries it once more. */
    static final int LIMIT = 256;

    private static final Map<String, byte[]> REFUSED = new LinkedHashMap<String, byte[]>()
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, byte[]> eldest)
        {
            return size() > LIMIT;
        }
    };

    private GroupRefusedRows()
    {
    }

    /** Our waiting row rowId of groupId, which toxcore refused with these words. */
    static void mark(@Nullable final String groupId, final long rowId, @Nullable final String words)
    {
        if ((groupId == null) || (rowId <= 0L) || (words == null))
        {
            return;
        }
        final byte[] sha = sha(words);
        synchronized (REFUSED)
        {
            REFUSED.put(key(groupId, rowId), sha);
        }
    }

    /** Whether toxcore refused this waiting row of ours to groupId with the words it holds now. */
    static boolean refused(@Nullable final String groupId, @Nullable final GroupMessage row)
    {
        if ((groupId == null) || (row == null) || (row.text == null))
        {
            return false;
        }
        final byte[] kept;
        synchronized (REFUSED)
        {
            kept = REFUSED.get(key(groupId, row.id));
        }
        return (kept != null) && Arrays.equals(kept, sha(row.text));
    }

    /** Forgets the rows of groupId that are not among waiting, the rows of ours that wait for it now. */
    static void keepOnly(@Nullable final String groupId, @Nullable final Collection<GroupMessage> waiting)
    {
        if (groupId == null)
        {
            return;
        }
        final String group = groupId.toLowerCase(Locale.ROOT) + "|";
        final Set<String> keep = new HashSet<>();
        if (waiting != null)
        {
            for (final GroupMessage row : waiting)
            {
                keep.add(key(groupId, row.id));
            }
        }
        synchronized (REFUSED)
        {
            final Iterator<String> rows = REFUSED.keySet().iterator();
            while (rows.hasNext())
            {
                final String k = rows.next();
                if (k.startsWith(group) && !keep.contains(k))
                {
                    rows.remove();
                }
            }
        }
    }

    /** Forgets every row, as a start of the app does (GroupWholeSend.useForTest). */
    static void forgetAll()
    {
        synchronized (REFUSED)
        {
            REFUSED.clear();
        }
    }

    private static String key(final String groupId, final long rowId)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + rowId;
    }

    private static byte[] sha(final String words)
    {
        final byte[] bytes = words.getBytes(StandardCharsets.UTF_8);
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        }
        catch (NoSuchAlgorithmException e)
        {
            return bytes;
        }
    }
}
