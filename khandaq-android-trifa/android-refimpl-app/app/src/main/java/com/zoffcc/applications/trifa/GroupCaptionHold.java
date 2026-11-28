package com.zoffcc.applications.trifa;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * KHANDAQ (inbox #47): the rows of our captions that are written before they may go. The caption of a batch of files
 * goes to the group right after its file's offer (OutgoingAttachmentQueue, #44), but its rows are written when the
 * batch is staged, waiting to go (the PENDING id of a text that waits for its group), so it stands under its photo on
 * this side at once. The group's flush of waiting messages (HelperGroup) leaves a held row; the offer releases it and
 * flushes, and that send wakes the members away, as a caption sent at once did (a text that waited wakes nobody when
 * it goes).
 *
 * <p>A row is named by its group and its date: the hold is taken before the row is written, so no flush finds it
 * written and not yet held. Kept in memory only: after a restart a caption goes with its group's next flush, without
 * waiting for its file, rather than not at all.
 */
final class GroupCaptionHold
{
    private static final Set<String> HELD = ConcurrentHashMap.newKeySet();
    /** Released rows whose send still wakes the members away. */
    private static final Set<String> WAKES = ConcurrentHashMap.newKeySet();

    private GroupCaptionHold()
    {
    }

    /** Holds our row of {@code groupId} dated {@code sentTimestamp} until {@link #release}. */
    static void hold(final String groupId, final long sentTimestamp)
    {
        if (groupId != null)
        {
            HELD.add(key(groupId, sentTimestamp));
        }
    }

    /** Lets the held row go with the group's next flush, which wakes the members away when it sends it. */
    static void release(final String groupId, final long sentTimestamp)
    {
        if (groupId != null)
        {
            final String key = key(groupId, sentTimestamp);
            if (HELD.remove(key))
            {
                WAKES.add(key);
            }
        }
    }

    /** Forgets the row: it was not written. */
    static void drop(final String groupId, final long sentTimestamp)
    {
        if (groupId != null)
        {
            final String key = key(groupId, sentTimestamp);
            HELD.remove(key);
            WAKES.remove(key);
        }
    }

    /** True while our waiting row of {@code groupId} dated {@code sentTimestamp} is a caption held for its file. */
    static boolean holds(final String groupId, final long sentTimestamp)
    {
        return (groupId != null) && HELD.contains(key(groupId, sentTimestamp));
    }

    /**
     * True once for a released caption row, as it is sent: that send wakes the members away (or wakes them at once
     * when the row has to wait again, as a text sent now does), and a later send of the row wakes nobody.
     */
    static boolean takeWake(final String groupId, final long sentTimestamp)
    {
        return (groupId != null) && WAKES.remove(key(groupId, sentTimestamp));
    }

    private static String key(final String groupId, final long sentTimestamp)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + sentTimestamp;
    }
}
