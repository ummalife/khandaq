package com.zoffcc.applications.trifa;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): a file of a member a tap asked for (Accept, Download
 * again, a file of Khandaq Community) that is given up with nothing of it here says "%1 did not send it again. It may
 * no longer be on their device." on its entry, by the member's name, as the desktop (Air::LargeFiles::tellsNotSent)
 * and iOS say it: they may hold it no more, or be away. One that came in part, or came by itself, says it failed, as
 * before. Kept for this run, until the file is asked for again.
 */
final class GroupFileNotSentAgain
{
    private static final Set<String> GIVEN_UP = ConcurrentHashMap.newKeySet();

    private GroupFileNotSentAgain()
    {
    }

    /** Whether a file given up says its sender did not send it: a tap asked for it, and nothing of it is here. */
    static boolean tells(final boolean askedByTap, final long bytesHere)
    {
        return askedByTap && bytesHere <= 0L;
    }

    /** The file {@code msgIdHash} of the group was given up: a tap asked for it or not, with what was here of it. */
    static void givenUp(final String groupId, final String msgIdHash, final boolean askedByTap, final long bytesHere)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        if (tells(askedByTap, bytesHere))
        {
            GIVEN_UP.add(key(groupId, msgIdHash));
        }
    }

    /** It is asked for again: nothing is said of it until it comes to nothing again. */
    static void askedAgain(final String groupId, final String msgIdHash)
    {
        if (groupId != null && msgIdHash != null)
        {
            GIVEN_UP.remove(key(groupId, msgIdHash));
        }
    }

    static boolean says(final String groupId, final String msgIdHash)
    {
        return groupId != null && msgIdHash != null && GIVEN_UP.contains(key(groupId, msgIdHash));
    }

    private static String key(final String groupId, final String msgIdHash)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHash.toLowerCase(Locale.ROOT);
    }
}
