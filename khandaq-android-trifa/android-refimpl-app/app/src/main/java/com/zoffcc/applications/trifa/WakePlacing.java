package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (SEC-05, R2 A6; docs/WAKE.md 2.1 P9): what a phone shows of a wake, by the levels of its spaces and the space
 * whose key M opened the wake's preview: the port of place_wake of the reference, held to its vectors "placing"
 * (PushRoutesVectorsTest).
 *
 * <p>Only the running space's M is at hand. The process of the second space knows both levels (the main space's is
 * the device's), so it places a wake by the whole table. The process of the main space knows nothing of a second space
 * and places as if there were none: a wake of the second space while that space is closed looks like the main space's
 * generic one, and shows nothing while the main space is at Off.
 */
final class WakePlacing
{
    /** Whose notification the wake becomes, if any. */
    enum Shows
    {
        NOTHING, MAIN, SECOND, GENERIC_MAIN, GENERIC_SECOND
    }

    static final String MAIN = "main";
    static final String SECOND = "second";

    private WakePlacing()
    {
    }

    /**
     * P9. {@code secondLevel} null: no second space (or, in the main space's process, none known); {@code opensUnder}
     * the space whose M opened the preview, null when the wake has none or none opened it.
     */
    static Shows place(final int mainLevel, final Integer secondLevel, final String opensUnder)
    {
        if (MAIN.equals(opensUnder))
        {
            return (mainLevel == NotifyLevel.OFF) ? Shows.NOTHING : Shows.MAIN;
        }
        if (SECOND.equals(opensUnder))
        {
            return ((secondLevel == null) || (secondLevel == NotifyLevel.OFF)) ? Shows.NOTHING : Shows.SECOND;
        }
        if (secondLevel == null)
        {
            return (mainLevel == NotifyLevel.OFF) ? Shows.NOTHING : Shows.GENERIC_MAIN;
        }
        if ((mainLevel == NotifyLevel.OFF) && (secondLevel == NotifyLevel.OFF))
        {
            return Shows.NOTHING;
        }
        if (mainLevel == NotifyLevel.OFF)
        {
            return Shows.GENERIC_SECOND;
        }
        if (secondLevel == NotifyLevel.OFF)
        {
            return Shows.GENERIC_MAIN;
        }
        return Shows.GENERIC_SECOND;
    }
}
