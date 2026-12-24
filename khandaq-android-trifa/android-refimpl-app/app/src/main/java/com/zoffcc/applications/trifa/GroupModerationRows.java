package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md sections 6 and 7): the rows of a group's log that an entry takes from this
 * device (rules 30, 31 and 34). GroupModeration.AppPlatform deletes each one as a message whose end came goes
 * (HelperMessageDelete.deleteGroupMessageHere): its files, its transfer and its notification go with it.
 */
final class GroupModerationRows
{
    private static final String TAG = "trifa.ModerationRows";

    /** The red step of the series: the code of this rule comes in the next commit. */
    private static UnsupportedOperationException notYet(final int rule)
    {
        return new UnsupportedOperationException("docs/GROUP-MODERATION.md rule " + rule + " is not here yet");
    }

    private GroupModerationRows()
    {
    }

    /**
     * The rows of the group's log that an entry takes here, ours among them (rule 34), none of a message private to the
     * group:
     * <ul>
     *   <li>a deletion: the message of its key that its anchor names, a text by its id and the author's key that its
     *   row holds, a file by its id and by the key too where its row holds a member's key (rule 30);</li>
     *   <li>a purge: every message of its key, at the moment of the action ({@code moment}), else those whose time as
     *   the chat shows it (MessageClock.shownMs) is at most its {@code at} (rule 31);</li>
     *   <li>a ban or an unban: none, a ban hides nothing (rule 32).</li>
     * </ul>
     */
    static List<GroupMessage> taken(final String groupId, final GroupModerationRules.Entry entry, final boolean moment)
    {
        throw notYet(30);
    }

    /** A key as the rows keep it: in upper case, as most do, and in lower case, as a few ways of the history do. */
    private static Set<String> forms(final String key)
    {
        final Set<String> out = new LinkedHashSet<>();
        out.add(key.toUpperCase(Locale.ROOT));
        out.add(key.toLowerCase(Locale.ROOT));
        return out;
    }

    /** Whether a row holds a member's key: 64 hex digits, not the "-1" of a lookup that failed nor a system line's. */
    private static boolean isKey(final String pubkey)
    {
        return pubkey != null && GroupPhotoBook.id(pubkey.trim()) != null;
    }
}
