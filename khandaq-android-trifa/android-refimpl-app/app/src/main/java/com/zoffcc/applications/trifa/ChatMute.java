package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (sounds v2, 30.11): muting a chat for a time or for good (docs/SOUNDS.md, rule 11). A chat keeps
 * {@code muted_until}, a Unix time in seconds: 0 is not muted, FOREVER and anything above it is muted for good, and
 * a chat is muted at {@code now} when {@code now < muted_until}. Nothing runs when a time runs out: every decision
 * reads the field with the clock of the moment. Plain Java, so that the unit tests cover every rule.
 */
final class ChatMute
{
    /** Muted for good: the largest 32-bit value, as every client stores it. */
    static final long FOREVER = 2147483647L;

    /** The fixed times of the menu, in its order: 1 hour, 8 hours, 12 hours, 1 day, 3 days. */
    static final long[] FOR_SECONDS = {3600L, 28800L, 43200L, 86400L, 259200L};

    /** A picked time further ahead than this counts as Forever. */
    static final long YEAR_SECONDS = 365L * 86400L;

    /** What {@link #picked} gives for a time not later than now. */
    static final long REFUSED = -1L;

    private ChatMute()
    {
    }

    /** The clock every decision reads, in seconds. */
    static long nowSec()
    {
        return System.currentTimeMillis() / 1000L;
    }

    /** Whether a chat is muted at {@code nowSec}. */
    static boolean isMuted(final long mutedUntil, final long nowSec)
    {
        return (mutedUntil >= FOREVER) || (nowSec < mutedUntil);
    }

    /** Muted now, on the clock of the moment. */
    static boolean isMutedNow(final long mutedUntil)
    {
        return isMuted(mutedUntil, nowSec());
    }

    /** Muted for good: the old switch "Mute", and what the old field still says. */
    static boolean isForever(final long mutedUntil)
    {
        return mutedUntil >= FOREVER;
    }

    /**
     * Whether a message is held back: the chat is muted and a mention of us does not break it. A mention breaks a mute
     * for a time and for good, but not in Khandaq Community (KhandaqCommunity.mentionBreaksMute).
     */
    static boolean holdsBack(final long mutedUntil, final long nowSec, final boolean mentionsUs,
                             final boolean community)
    {
        return isMuted(mutedUntil, nowSec) && !(mentionsUs && !community);
    }

    /** One of the fixed times: now plus its seconds. */
    static long forTime(final long seconds, final long nowSec)
    {
        return nowSec + seconds;
    }

    /**
     * "Until a date and time": REFUSED for a time not later than now, FOREVER for one more than a year ahead, else the
     * time itself.
     */
    static long picked(final long pickedSec, final long nowSec)
    {
        if (pickedSec <= nowSec)
        {
            return REFUSED;
        }
        if (pickedSec - nowSec > YEAR_SECONDS)
        {
            return FOREVER;
        }
        return pickedSec;
    }

    /**
     * When a screen that shows mutes must look again: the earliest time still ahead that is not Forever, 0 when there
     * is none.
     */
    static long nextChange(final long nowSec, final Iterable<Long> mutedUntils)
    {
        long next = 0L;
        for (final Long until : mutedUntils)
        {
            if ((until != null) && (until > nowSec) && (until < FOREVER) && ((next == 0L) || (until < next)))
            {
                next = until;
            }
        }
        return next;
    }
}
