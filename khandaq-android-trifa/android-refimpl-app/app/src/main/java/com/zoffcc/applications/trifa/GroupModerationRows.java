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
        final List<GroupMessage> out = new ArrayList<>();
        final String g = GroupPhotoBook.id(groupId);
        if (g == null || orma == null)
        {
            return out;
        }
        final String key = entry.keyHex();
        try
        {
            if (entry.kind() == GroupModerationRules.KIND_DELETION
                && entry.anchorKind() == GroupModerationRules.ANCHOR_TEXT)
            {
                // The id as the row keeps it: 8 hex digits in lower case, as the 01 42 of a text names it. The rows of
                // that id are read through its index alone (GroupMessage.group_identifierWithIdEq).
                final String id = String.format(Locale.ROOT, "%08x", entry.textId());
                for (final String form : forms(key))
                {
                    for (final GroupMessage m : orma.selectFromGroupMessage().group_identifierWithIdEq(g)
                                                    .tox_group_peer_pubkeyWithIdEq(form).message_id_toxEq(id)
                                                    .toList())
                    {
                        if (m.private_message == 0)
                        {
                            out.add(m);
                        }
                    }
                }
            }
            else if (entry.kind() == GroupModerationRules.KIND_DELETION
                     && entry.anchorKind() == GroupModerationRules.ANCHOR_FILE)
            {
                for (final GroupMessage m : orma.selectFromGroupMessage().group_identifierEq(g)
                                                .msg_id_hashEq(entry.anchorHex()).toList())
                {
                    if (m.private_message == 0 && (!isKey(m.tox_group_peer_pubkey)
                                                   || key.equalsIgnoreCase(m.tox_group_peer_pubkey.trim())))
                    {
                        out.add(m);
                    }
                }
            }
            else if (entry.kind() == GroupModerationRules.KIND_PURGE)
            {
                for (final String form : forms(key))
                {
                    for (final GroupMessage m : orma.selectFromGroupMessage().group_identifierEq(g)
                                                    .tox_group_peer_pubkeyEq(form).toList())
                    {
                        if (m.private_message == 0 && (moment || Long.compareUnsigned(
                                MessageClock.shownMs(m) / 1000L, entry.at()) <= 0))
                        {
                            out.add(m);
                        }
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "taken:EE:" + e.getMessage());
        }
        return out;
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
