package com.zoffcc.applications.trifa;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * KHANDAQ (inbox #105): the keys gone from one group, each with the time of its mark (docs/MEMBERS.md, "When a gone key
 * is back").
 *
 * <p>A mark ended with a join alone. A member whose join this device missed (it came before the database was open, or
 * after a leave notice that no exit followed) stayed out of the list and the numbers for good, though toxcore listed it
 * and its texts came in. Now a live text of the key and its place in toxcore's list end it too.
 *
 * <p>Pure: the caller keeps it and says what time it is. The stored row has the keys alone, as before
 * (GroupPeerKeys.encodeDepartures), so a mark read from it has no time: it is older than any wait here.
 */
final class GroupDepartures
{
    /** A removal leaves a moment in which toxcore still hands over what that peer sent. */
    static final long LIVE_TEXT_AFTER_MS = 10_000L;

    private static final long NO_TIME = 0L;

    private final Map<String, Long> markedAtMs = new ConcurrentHashMap<>();

    /** @param stored the keys as GroupPeerKeys.decodeDepartures reads them */
    GroupDepartures(final Collection<String> stored)
    {
        for (final String key : stored)
        {
            markedAtMs.put(slot(key), NO_TIME);
        }
    }

    private static String slot(final String publicKey)
    {
        return publicKey.toLowerCase(Locale.ROOT);
    }

    boolean contains(final String publicKey)
    {
        return markedAtMs.containsKey(slot(publicKey));
    }

    boolean isEmpty()
    {
        return markedAtMs.isEmpty();
    }

    /** The marked keys, lower case, as they are stored. */
    Set<String> keys()
    {
        return markedAtMs.keySet();
    }

    /**
     * The member left or was removed. An exit marks anew what its notice marked: it is the later of the two.
     *
     * @return true when the key was not marked yet
     */
    boolean mark(final String publicKey, final long nowMs)
    {
        return markedAtMs.put(slot(publicKey), nowMs) == null;
    }

    /** toxcore's join of the key: it is in the group again. False when it was not marked. */
    boolean clear(final String publicKey)
    {
        return markedAtMs.remove(slot(publicKey)) != null;
    }

    /**
     * A live text, public or private, came from the key: it is in the group again, if the mark is
     * {@link #LIVE_TEXT_AFTER_MS} old or more (or of a clock that was moved back since).
     *
     * @return true when the key is back
     */
    boolean liveText(final String publicKey, final long nowMs)
    {
        final Long at = markedAtMs.get(slot(publicKey));
        if (at == null || (nowMs >= at && nowMs - at < LIVE_TEXT_AFTER_MS))
        {
            return false;
        }
        return markedAtMs.remove(slot(publicKey), at);
    }

    /**
     * toxcore lists the key, confirmed: it is in the group again, unless its mark waits for an exit
     * (GroupPeerKeys.goneKeys) or was made after the list was read: toxcore listed it then and may not now.
     *
     * @param waiting    the mark waits for an exit, asked before the list was read
     * @param listedAtMs when that was asked
     * @return true when the key is back
     */
    boolean listed(final String publicKey, final boolean waiting, final long listedAtMs, final long nowMs)
    {
        final Long at = markedAtMs.get(slot(publicKey));
        if (at == null || waiting || (at >= listedAtMs && at <= nowMs))
        {
            return false;
        }
        return markedAtMs.remove(slot(publicKey), at);
    }

    /** Drops the marks of the keys that are not in {@code keep} (lower case); false when all are. */
    boolean retain(final Collection<String> keep)
    {
        return markedAtMs.keySet().retainAll(keep);
    }
}
