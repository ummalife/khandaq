package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

/**
 * KHANDAQ (29.11.2026, P0) — which rows of a group's history this phone serves to a member who asks for it
 * ({@code HelperGroup.sync_group_message_history}).
 *
 * <p>A record of the history carries no private mark: whoever gets one stores it as a message of the group, and
 * every member it is served on to reads it. So a private message of a group, ours to a member or a member's to us,
 * is never served, whatever its row says of it: {@code private_message} is set on both, and ours also names the
 * member it went to. The serve's query leaves private rows out as well; this is the check of the row itself.
 */
final class NgcHistoryServePolicy
{
    private NgcHistoryServePolicy()
    {
    }

    /**
     * Whether the row may go to a member in the group's history: a message of the group, first-hand, with its
     * author, and sent.
     * <ul>
     *   <li>Never a private message, of either direction.</li>
     *   <li>Never a second-hand row (audit F-6, round 5): a {@code was_synced} row reached us through history sync,
     *       and the author on it is an unsigned claim of whoever synced it. Served on, we would corroborate that claim
     *       to the rest of the group and bump the row's confirmations on every receiver, which turns a one-hop
     *       injection into history the whole group agrees on.</li>
     *   <li>Never our message that still waits to go out (0.2.56): it has the PENDING placeholder for its id, and a
     *       member served it then kept it under the placeholder and again under its real id.</li>
     *   <li>Never a row without its author ("-1").</li>
     *   <li>Never a row of a caption that came in the fields of its file's BEGIN or record (GRP-37,
     *       docs/LARGE-FILES.md section 11.4): it has no message id, and its file carries it.</li>
     * </ul>
     */
    static boolean isServable(final GroupMessage gm)
    {
        if (gm == null)
        {
            return false;
        }
        if (gm.private_message != 0)
        {
            return false;
        }
        if ((gm.sent_privately_to_tox_group_peer_pubkey != null) && (!gm.sent_privately_to_tox_group_peer_pubkey.isEmpty()))
        {
            return false;
        }
        if (gm.was_synced)
        {
            return false;
        }
        if ((gm.direction == 1) && HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(gm.message_id_tox))
        {
            return false;
        }
        if (GroupBeginCaption.isCaptionRow(gm))
        {
            return false;
        }
        return (gm.tox_group_peer_pubkey != null) && (!gm.tox_group_peer_pubkey.equalsIgnoreCase("-1"));
    }
}
