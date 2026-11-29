package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (29.11.2026, P0) — which rows of a group's history are served to a member ({@link NgcHistoryServePolicy}).
 * A record of the history carries no private mark, so a private message served once is a message of the group for
 * every member who gets it.
 */
public class NgcHistoryServePolicyTest
{
    private static final String SELF = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    private static final String MEMBER = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2";

    @Test
    public void a_private_message_of_either_direction_is_never_served()
    {
        final GroupMessage theirs = row(MEMBER, 0);
        theirs.private_message = 1;
        assertFalse(NgcHistoryServePolicy.isServable(theirs));

        final GroupMessage ours = row(SELF, 1);
        ours.private_message = 1;
        ours.sent_privately_to_tox_group_peer_pubkey = MEMBER;
        assertFalse(NgcHistoryServePolicy.isServable(ours));

        // Ours names the member it went to: that alone keeps it here.
        final GroupMessage unmarked = row(SELF, 1);
        unmarked.sent_privately_to_tox_group_peer_pubkey = MEMBER;
        assertFalse(NgcHistoryServePolicy.isServable(unmarked));
    }

    @Test
    public void a_message_of_the_group_received_first_hand_is_served()
    {
        assertTrue(NgcHistoryServePolicy.isServable(row(MEMBER, 0)));
        assertTrue(NgcHistoryServePolicy.isServable(row(SELF, 1)));
        final GroupMessage noRecipient = row(SELF, 1);
        noRecipient.sent_privately_to_tox_group_peer_pubkey = "";
        assertTrue(NgcHistoryServePolicy.isServable(noRecipient));
        // The placeholder of a message that waits is ours only.
        final GroupMessage theirs = row(MEMBER, 0);
        theirs.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        assertTrue(NgcHistoryServePolicy.isServable(theirs));
    }

    @Test
    public void a_second_hand_row_ours_that_waits_and_a_row_without_author_are_not_served()
    {
        final GroupMessage synced = row(MEMBER, 0);
        synced.was_synced = true;
        assertFalse(NgcHistoryServePolicy.isServable(synced));

        final GroupMessage waiting = row(SELF, 1);
        waiting.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        assertFalse(NgcHistoryServePolicy.isServable(waiting));

        assertFalse(NgcHistoryServePolicy.isServable(row("-1", 0)));
        assertFalse(NgcHistoryServePolicy.isServable(row(null, 0)));
        assertFalse(NgcHistoryServePolicy.isServable(null));
    }

    private static GroupMessage row(final String author, final int direction)
    {
        final GroupMessage m = new GroupMessage();
        m.tox_group_peer_pubkey = author;
        m.direction = direction;
        m.private_message = 0;
        m.was_synced = false;
        m.message_id_tox = "0a0b0c0d";
        m.text = "Salam";
        return m;
    }
}
