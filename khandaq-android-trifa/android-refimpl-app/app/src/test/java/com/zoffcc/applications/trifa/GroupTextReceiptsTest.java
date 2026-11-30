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
    private static final String WORDS = "Is the lesson at five?";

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

    // ---- task #53: the live copy names a row kept as "Author not confirmed" ----

    @Test
    public void the_authors_live_copy_names_a_text_the_history_kept_unnamed()
    {
        assertTrue(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, ID, WORDS, false));
        // The keys and the id whatever their case.
        assertTrue(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR.toLowerCase(Locale.ROOT),
                                                      ID.toUpperCase(Locale.ROOT), WORDS, false));
    }

    @Test
    public void a_live_copy_of_another_sender_another_id_or_other_words_names_nothing()
    {
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), OTHER_AUTHOR, ID, WORDS, false));
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, "0a000021", WORDS, false));
        // The words exactly: not their case, not a space more.
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, ID, WORDS.toLowerCase(Locale.ROOT), false));
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, ID, WORDS + " ", false));
    }

    @Test
    public void only_a_members_text_kept_unnamed_takes_the_name()
    {
        final GroupMessage named = unnamed();
        named.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        assertFalse(GroupTextReceipts.liveCopyNamesRow(named, AUTHOR, ID, WORDS, false));

        final GroupMessage cameLive = unnamed();
        cameLive.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        assertFalse(GroupTextReceipts.liveCopyNamesRow(cameLive, AUTHOR, ID, WORDS, false));

        final GroupMessage ours = unnamed();
        ours.direction = 1;
        assertFalse(GroupTextReceipts.liveCopyNamesRow(ours, AUTHOR, ID, WORDS, false));

        final GroupMessage file = unnamed();
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        assertFalse(GroupTextReceipts.liveCopyNamesRow(file, AUTHOR, ID, WORDS, false));
    }

    @Test
    public void without_a_row_a_sender_an_id_or_words_nothing_is_named()
    {
        assertFalse(GroupTextReceipts.liveCopyNamesRow(null, AUTHOR, ID, WORDS, false));
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), null, ID, WORDS, false));
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, null, WORDS, false));
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, ID, null, false));
        final GroupMessage keyless = unnamed();
        keyless.tox_group_peer_pubkey = null;
        assertFalse(GroupTextReceipts.liveCopyNamesRow(keyless, AUTHOR, ID, WORDS, false));
    }

    @Test
    public void a_live_copy_under_a_key_that_was_ours_names_nothing()
    {
        // As on iOS: a peer with a key we have had in the group, now or before, is no other member. Asked first, so it
        // holds for a copy that would name the row otherwise.
        assertTrue(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, ID, WORDS, false));
        assertFalse(GroupTextReceipts.liveCopyNamesRow(unnamed(), AUTHOR, ID, WORDS, true));
    }

    @Test
    public void a_live_copy_with_the_id_0_names_nothing()
    {
        // 0 is no message's own id (iOS: never 0): two texts with the same words and the id 0 are not one text.
        final GroupMessage zero = unnamed();
        zero.message_id_tox = "00000000";
        assertFalse(GroupTextReceipts.liveCopyNamesRow(zero, AUTHOR, "00000000", WORDS, false));

        assertFalse(GroupTextReceipts.hasMessageId(null));
        assertFalse(GroupTextReceipts.hasMessageId(""));
        assertFalse(GroupTextReceipts.hasMessageId("00000000"));
        assertTrue(GroupTextReceipts.hasMessageId("00000001"));
        assertTrue(GroupTextReceipts.hasMessageId(ID));
    }

    /** A member's text the history brought and kept without its author's name. */
    private static GroupMessage unnamed()
    {
        final GroupMessage m = kept(true, 0);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = WORDS;
        return m;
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
