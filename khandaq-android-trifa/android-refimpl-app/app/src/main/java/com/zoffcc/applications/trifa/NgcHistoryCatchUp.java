package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (docs/NETWORK.md C6, rules 35 to 40): the long catch-up of a public group's history. A member back after
 * more than 130 minutes away asks for what it missed, up to 24 hours back, and is sent only rows their authors signed,
 * by a member that saw it in the group before them. Its cases are those of the shared vectors (ngc_histsync_vectors.py,
 * catchup-*), which NgcHistoryCatchUpTest runs. Pure static logic, as {@link NgcHistoryRequestPolicy}.
 *
 * <p>Taking a row (rule 38): a row of the history up to 200 minutes old is taken as before; an older one, up to 24
 * hours and 5 minutes, only when its author's signature proves it: a 01 02 whose 02 02 verified before it
 * (NgcSignedHistory.isVerdictPresent), a 02 53 whose signature verifies (GroupFileSignature.recordProof). None older
 * than 130 minutes notifies: a row of the history notifies only within 45 s of its time
 * (NgcHistoryDowngradePolicy.isRecentEnoughToNotify).
 */
final class NgcHistoryCatchUp
{
    /** How old a row of the history is taken whatever proves it. */
    static final long TAKEN_SECONDS = 200L * 60L;
    /** How old a row its author's signature proves is taken: a day, and the 5 minutes since goes back before it. */
    static final long PROVED_TAKEN_SECONDS = 24L * 60L * 60L + 5L * 60L;
    /** How far ahead of our clock a row of the history is taken. */
    static final long AHEAD_SECONDS = 5L * 60L;

    /** A row of the history by its age: dropped. */
    static final int AGE_DROPPED = 0;
    /** Taken. */
    static final int AGE_TAKEN = 1;
    /** Taken only when its author's signature proves it. */
    static final int AGE_PROVED = 2;

    private NgcHistoryCatchUp()
    {
    }

    /** What a row of the history {@code ageSeconds} old (our time less its own, below 0 ahead of us) is: rule 38. */
    static int byAge(final long ageSeconds)
    {
        if (ageSeconds < -AHEAD_SECONDS || ageSeconds > PROVED_TAKEN_SECONDS)
        {
            return AGE_DROPPED;
        }
        return (ageSeconds > TAKEN_SECONDS) ? AGE_PROVED : AGE_TAKEN;
    }
}
