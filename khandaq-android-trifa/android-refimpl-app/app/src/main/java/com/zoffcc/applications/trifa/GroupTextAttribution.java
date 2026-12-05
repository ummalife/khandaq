package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (05.12.2026, K-01, docs/DESIGN-history-new-members.md rule 28): who a text of the history is named for when
 * it is stored, one rule on every client. A text another member relays names its author only once something proves
 * it: a signature over exactly this copy (ACCEPT_VERIFIED), or the author handing it over themselves, which the
 * transport authenticated. Until then it is kept without the name (TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED), whoever
 * the author is, also an author who never announced a signing key (ACCEPT_LEGACY: an older client, or the desktop,
 * which signs nothing): the name the relaying member put on it is all there is. The author's own copy that comes later
 * names the row where it stands (HelperGroup). The shared policy (NgcHistoryDowngradePolicy) and its truth table stay
 * as they are: this asks it what proves the author, not what it would render.
 */
final class GroupTextAttribution
{
    private GroupTextAttribution()
    {
    }

    /** The sync type a relayed text is stored with, for the decision of the K-01 gate and who relayed it. */
    static int syncTypeOfRelayedText(final NgcHistoryDowngradePolicy.Decision decision, final boolean syncerIsAuthor)
    {
        return NgcHistoryDowngradePolicy.rendersAsClaimedAuthor(decision, syncerIsAuthor)
               && NgcHistoryDowngradePolicy.provesAuthor(decision, syncerIsAuthor)
               ? TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value
               : TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
    }
}
