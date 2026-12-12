package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (parity X-2, item A4; docs/DESIGN-spaces.md 7.3): with Erase after 10 wrong tries on, from the seventh wrong
 * try in a row the lock says the tries left after the refusal, and keeps saying them with the wait's words for the
 * whole wait, also when the lock screen shows again during it; before this, Android dropped them as the wait began.
 */
public class LockTriesLeftTest
{
    private static final String WAIT = "Too many tries. Try again in 4:59.";
    private static final String LEFT = "Tries left before everything on this device is erased: 3.";

    @Test
    public void the_wait_carries_the_tries_left_as_a_sentence_of_its_own()
    {
        assertEquals(WAIT + " " + LEFT, PinActivity.withTriesLeft(WAIT, LEFT));
        assertEquals(WAIT, PinActivity.withTriesLeft(WAIT, null));
        assertEquals(WAIT, PinActivity.withTriesLeft(WAIT, ""));
    }

    @Test
    public void the_counter_tells_the_tries_left_for_the_whole_wait()
    {
        final LockTries.Tries tries = new LockTries.Tries(true);
        long at = 1000;
        for (int n = 1; n <= 6; n++)
        {
            tries.attempt(at, false);
            assertEquals("nothing to say before the seventh: " + n, -1, tries.remaining());
            at = tries.until + 1;
        }
        final LockTries.Attempt seventh = tries.attempt(at, false);
        assertEquals(3, seventh.remaining);
        assertEquals("the same as the try said", seventh.remaining, tries.remaining());
        // A try during the wait is refused before it is read and changes nothing.
        tries.attempt(at + 1, false);
        assertEquals(3, tries.remaining());
        final LockTries.Attempt eighth = tries.attempt(tries.until, false);
        assertEquals(2, eighth.remaining);
        assertEquals(2, tries.remaining());
        tries.attempt(tries.until, true);
        assertEquals("a right PIN starts the count again", -1, tries.remaining());
    }

    @Test
    public void without_erasing_there_is_nothing_to_count()
    {
        final LockTries.Tries tries = new LockTries.Tries(false);
        long at = 1000;
        for (int n = 1; n <= 9; n++)
        {
            tries.attempt(at, false);
            at = tries.until + 1;
        }
        assertEquals(-1, tries.remaining());
    }
}
