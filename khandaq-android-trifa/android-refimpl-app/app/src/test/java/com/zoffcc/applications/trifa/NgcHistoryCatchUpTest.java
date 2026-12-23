package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NETWORK.md C6): the long catch-up of a public group's history, case by case as the shared vectors write
 * it (ngc_histsync_vectors.py, catchup-*). GroupRelayedHistoryTest and GroupFileRecordClientTest run its rows through
 * the receive paths of the app.
 */
public class NgcHistoryCatchUpTest
{
    private static final long MINUTE = 60L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;
    private static final long NOW_MS = 1_798_027_200_000L;

    /** catchup-take: whether its author's signature proves the row, its age in seconds, and what comes of it. */
    private static final Object[][] TAKE = {
            {"catchup-take-fresh", false, 130L * MINUTE, "take"},
            {"catchup-take-200-minutes", false, 200L * MINUTE, "take, silent"},
            {"catchup-take-201-minutes", false, 200L * MINUTE + 1L, "drop"},
            {"catchup-take-proved", true, 200L * MINUTE + 1L, "take, silent"},
            {"catchup-take-proved-day", true, DAY + 5L * MINUTE, "take, silent"},
            {"catchup-take-proved-past", true, DAY + 5L * MINUTE + 1L, "drop"},
            {"catchup-take-record-proved", true, 23L * HOUR, "take, silent"},
            {"catchup-take-record-unproved", false, 200L * MINUTE + 1L, "drop"},
            {"catchup-take-ahead", true, -5L * MINUTE, "take"},
            {"catchup-take-further-ahead", true, -5L * MINUTE - 1L, "drop"},
    };

    @Test
    public void a_client_takes_a_row_by_its_age_and_its_proof_as_the_take_cases_say()
    {
        for (final Object[] c : TAKE)
        {
            assertEquals((String) c[0], c[3], taken((Boolean) c[1], (Long) c[2]));
        }
    }

    @Test
    public void no_row_of_the_history_older_than_130_minutes_notifies()
    {
        // A row of the history notifies within 45 s of its time only, far inside the 130 minutes.
        assertTrue(AirBandRule.LATE_DELIVERY_MS < TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK * 1000L);
        assertFalse(NgcHistoryDowngradePolicy.isRecentEnoughToNotify(NOW_MS - (130L * MINUTE + 1L) * 1000L, NOW_MS));
        assertFalse(NgcHistoryDowngradePolicy.isRecentEnoughToNotify(NOW_MS - 23L * HOUR * 1000L, NOW_MS));
    }

    /** What the receive paths make of a row: by its age (NgcHistoryCatchUp.byAge), then by its proof. */
    private static String taken(final boolean proved, final long ageSeconds)
    {
        final int byAge = NgcHistoryCatchUp.byAge(ageSeconds);
        if (byAge == NgcHistoryCatchUp.AGE_DROPPED || (byAge == NgcHistoryCatchUp.AGE_PROVED && !proved))
        {
            return "drop";
        }
        return (ageSeconds > TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK) ? "take, silent" : "take";
    }
}
