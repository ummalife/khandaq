package com.zoffcc.applications.trifa;

import java.util.function.LongSupplier;

/**
 * KHANDAQ (task 48): when the Tox profile is saved. A save writes the whole profile: tox_get_savedata, an encryption
 * whose key is derived again for each save, a write and two fsyncs; and toxcore gives the state of a group's members
 * again at each connection. So what toxcore says of a group (a member who comes, goes or takes a name, its connection,
 * its topic, a role, who can join) asks for a save {@link #soon}: it waits {@link #WINDOW_MS} from the first ask for
 * the others, as on iOS. Our own action asked for off the tox thread (HelperGeneric.update_savedata_file_wrapper_async)
 * asks for a save {@link #now}, at the next pass of the tox thread. The tox thread writes both between two of its
 * tox_iterate calls (HelperGeneric.update_savedata_file_wrapper_if_due): a save asks toxcore for the size of its state
 * and then for the state, each under toxcore's lock but not under one, and beside a tox_iterate that grew the state
 * between the two the state is written past the buffer of that size (docs/NETWORK.md rule 20). Whatever save is
 * written takes what waits ({@link #taken}): what was asked for before it is in it.
 *
 * <p>With no tox thread running, before a start or after the end of its loop, a save asked for waits, and the save of
 * the next start takes it (TrifaToxService, on the tox thread before its first tox_iterate); nothing is written for it
 * outside the tox thread, and with no next start it goes with the process. Before the tox thread stops iterating, at
 * the end of its loop and before a long sleep to save the battery, what waits is written once ({@link #takeWaiting}).
 */
final class ToxSaveWindow
{
    /** How long a save asked for soon waits for others (iOS: kOCTToxSaveSoonWindow). */
    static final long WINDOW_MS = 3000L;
    private static final long NONE = Long.MIN_VALUE;

    private final LongSupplier clock;
    /** When the save that waits is due, on {@link #clock}; NONE while none waits. Guarded by this. */
    private long dueAt = NONE;

    /** @param clock milliseconds that never go back (SystemClock.elapsedRealtime) */
    ToxSaveWindow(final LongSupplier clock)
    {
        this.clock = clock;
    }

    /** A save within {@link #WINDOW_MS} of the first ask that waits; asks that come later go into it. */
    synchronized void soon()
    {
        if (dueAt == NONE)
        {
            dueAt = clock.getAsLong() + WINDOW_MS;
        }
    }

    /** A save at the next pass of the tox thread; a save that waits its window is written then too. */
    synchronized void now()
    {
        final long t = clock.getAsLong();
        if ((dueAt == NONE) || (dueAt > t))
        {
            dueAt = t;
        }
    }

    /** A save is written now: what was asked for until now is in it, so nothing waits. */
    synchronized void taken()
    {
        dueAt = NONE;
    }

    /** True once when a save waits and is due: the caller writes it. */
    synchronized boolean takeIfDue()
    {
        if ((dueAt == NONE) || (clock.getAsLong() < dueAt))
        {
            return false;
        }
        dueAt = NONE;
        return true;
    }

    /** True once when a save waits, due or not: the caller writes it. */
    synchronized boolean takeWaiting()
    {
        if (dueAt == NONE)
        {
            return false;
        }
        dueAt = NONE;
        return true;
    }
}
