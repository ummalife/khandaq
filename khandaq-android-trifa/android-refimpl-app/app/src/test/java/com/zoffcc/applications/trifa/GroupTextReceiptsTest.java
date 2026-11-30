package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (K-01, inbox #72, 30.11.2026): the rule for the delivery receipt of a group's text, GroupTextReceipts. The
 * receive paths that ask it run as they are in GroupRelayedHistoryTest.
 */
public class GroupTextReceiptsTest
{
    private static final String GROUP = repeat("5c");
    private static final String OTHER_GROUP = repeat("5d");
    private static final String AUTHOR = repeat("A1");
    private static final String OTHER_AUTHOR = repeat("B2");
    private static final String ID = "0a000020";

    @Before
    public void setUp()
    {
        GroupTextReceipts.resetForTest();
    }

    @After
    public void tearDown()
    {
        GroupTextReceipts.resetForTest();
    }

    @Test
    public void a_text_of_the_history_gets_it_only_when_it_is_stored_now_under_its_authors_name()
    {
        assertTrue(GroupTextReceipts.forHistoryCopy(true, true));
        // A row named by nobody ("Author not confirmed").
        assertFalse(GroupTextReceipts.forHistoryCopy(true, false));
        // A copy that stored nothing: kept already, deleted here, past the budget.
        assertFalse(GroupTextReceipts.forHistoryCopy(false, true));
        assertFalse(GroupTextReceipts.forHistoryCopy(false, false));
    }

    @Test
    public void the_live_copy_of_a_row_the_history_brought_gets_it_once()
    {
        final GroupMessage row = kept(true, 0);
        assertTrue(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, ID));
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, ID));
        // The same text, whatever the case of its keys and its id.
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP.toUpperCase(Locale.ROOT), AUTHOR.toLowerCase(Locale.ROOT),
                                                  ID.toUpperCase(Locale.ROOT)));
        // Another id, another sender, another group: each gets its own.
        assertTrue(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, "0a000021"));
        assertTrue(GroupTextReceipts.forLiveCopy(row, GROUP, OTHER_AUTHOR, ID));
        assertTrue(GroupTextReceipts.forLiveCopy(row, OTHER_GROUP, AUTHOR, ID));
    }

    @Test
    public void the_live_copy_of_a_row_that_came_live_or_of_our_own_gets_none()
    {
        // A row that came live had its receipt when it was stored.
        assertFalse(GroupTextReceipts.forLiveCopy(kept(false, 0), GROUP, AUTHOR, ID));
        // Ours.
        assertFalse(GroupTextReceipts.forLiveCopy(kept(true, 1), GROUP, AUTHOR, ID));
        assertFalse(GroupTextReceipts.forLiveCopy(kept(false, 1), GROUP, AUTHOR, ID));
        assertFalse(GroupTextReceipts.forLiveCopy(null, GROUP, AUTHOR, ID));
        // None of them counted: the row the history brought still gets it.
        assertTrue(GroupTextReceipts.forLiveCopy(kept(true, 0), GROUP, AUTHOR, ID));
    }

    @Test
    public void without_a_group_a_sender_or_an_id_there_is_none()
    {
        final GroupMessage row = kept(true, 0);
        assertFalse(GroupTextReceipts.forLiveCopy(row, null, AUTHOR, ID));
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP, null, ID));
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, null));
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, ""));
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, "0a0"));
        // None of them counted.
        assertTrue(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, ID));
    }

    @Test
    public void a_run_remembers_the_newest_live_copies_and_forgets_the_oldest()
    {
        final GroupMessage row = kept(true, 0);
        for (int i = 0; i <= GroupTextReceipts.LIVE_CONFIRMED_LIMIT; i++)
        {
            assertTrue(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, id(i)));
        }
        // One more than the limit went in: the first is forgotten, the others are not.
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, id(GroupTextReceipts.LIVE_CONFIRMED_LIMIT)));
        assertFalse(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, id(1)));
        assertTrue(GroupTextReceipts.forLiveCopy(row, GROUP, AUTHOR, id(0)));
    }

    private static GroupMessage kept(final boolean fromHistory, final int direction)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = AUTHOR;
        m.message_id_tox = ID;
        m.direction = direction;
        m.was_synced = fromHistory;
        m.TRIFA_SYNC_TYPE = fromHistory ? TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value
                                        : TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        return m;
    }

    private static String id(final int n)
    {
        return String.format(Locale.ROOT, "%08x", n);
    }

    private static String repeat(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString();
    }
}
