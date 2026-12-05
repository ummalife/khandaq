package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (05.12.2026, K-01, docs/DESIGN-history-new-members.md rule 28): a text another member relays names its
 * author only once something proves it, whoever the author is. The live check of 5 December found an iPhone naming the
 * texts a desktop relayed for another desktop; Android's text path named them too (ACCEPT_LEGACY rendered as the
 * claimed author), while its files, the desktop and now iOS do not.
 */
public class GroupTextAttributionTest
{
    private static final int NAMED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
    private static final int UNNAMED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;

    /** An author who never announced a signing key, relayed by another member: the name is the relayer's claim. */
    @Test
    public void aTextOfAnAuthorWithoutASigningKeyRelayedByAnotherMemberIsUnattributed()
    {
        assertEquals(UNNAMED, GroupTextAttribution.syncTypeOfRelayedText(
                NgcHistoryDowngradePolicy.Decision.ACCEPT_LEGACY, false));
    }

    /** What proves the author names the row: the author relaying it, or a signature over this copy. */
    @Test
    public void theAuthorsOwnCopyOrASignatureNamesTheText()
    {
        assertEquals(NAMED, GroupTextAttribution.syncTypeOfRelayedText(
                NgcHistoryDowngradePolicy.Decision.ACCEPT_LEGACY, true));
        assertEquals(NAMED, GroupTextAttribution.syncTypeOfRelayedText(
                NgcHistoryDowngradePolicy.Decision.ACCEPT_VERIFIED, false));
        assertEquals(NAMED, GroupTextAttribution.syncTypeOfRelayedText(
                NgcHistoryDowngradePolicy.Decision.ACCEPT_KEY_STALE, true));
    }

    /** As before: a stale key or a row nobody proved, relayed by another member, names nobody. */
    @Test
    public void aStaleKeyOrARowNobodyProvedStaysUnattributed()
    {
        assertEquals(UNNAMED, GroupTextAttribution.syncTypeOfRelayedText(
                NgcHistoryDowngradePolicy.Decision.ACCEPT_KEY_STALE, false));
        assertEquals(UNNAMED, GroupTextAttribution.syncTypeOfRelayedText(
                NgcHistoryDowngradePolicy.Decision.REJECT_DOWNGRADE, false));
    }

    /** The shared policy keeps its table: it still renders a legacy author as claimed; the text path no longer asks it. */
    @Test
    public void theSharedPolicyIsUnchangedAndTheTextPathAsksTheRule()
    {
        assertTrue(NgcHistoryDowngradePolicy.rendersAsClaimedAuthor(NgcHistoryDowngradePolicy.Decision.ACCEPT_LEGACY,
                                                                    false));
        final String path = bare(body(read("src/main/java/com/zoffcc/applications/trifa/HelperGroup.java"),
                                      "static void handle_incoming_sync_group_message("));
        assertTrue(path.contains("finalintsync_type_for_row=GroupTextAttribution.syncTypeOfRelayedText("
                                 + "downgrade_decision,syncer_is_author);"));
        assertFalse(path.contains("sync_type_for_row=NgcHistoryDowngradePolicy.rendersAsClaimedAuthor("));
    }
}
