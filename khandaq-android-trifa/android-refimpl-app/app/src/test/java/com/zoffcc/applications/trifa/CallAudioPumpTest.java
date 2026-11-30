package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (calls, 30.11): the 1:1 call's pump empties the JNI ring into the native playout in 10 ms pieces and never
 * makes audio up. The playout itself is checked in C by scripts/check-android-call-audio.py.
 */
public class CallAudioPumpTest
{
    /** A JNI ring holding {@code ready} whole 10 ms chunks. */
    private static final class Ring implements CallAudioPump.Source
    {
        int ready;
        int reads;
        int askedMs = -1;
        boolean handsOn = true;

        @Override
        public int read(int ms)
        {
            reads++;
            if ((askedMs != -1) && (askedMs != ms))
            {
                askedMs = Integer.MIN_VALUE;
            }
            else
            {
                askedMs = ms;
            }
            if (ready == 0)
            {
                return -1;
            }
            ready--;
            if (handsOn)
            {
                CallAudioPump.handedOn();
            }
            return 0;
        }
    }

    private Ring ring;

    @Before
    public void setUp()
    {
        ring = new Ring();
    }

    @Test
    public void everyWholeChunkGoesOnInTenMillisecondPieces()
    {
        ring.ready = 4; // a 40 ms frame from an Android sender
        assertEquals(4, CallAudioPump.drain(ring));
        assertEquals(0, ring.ready);
        assertEquals(5, ring.reads); // the fifth read found no whole chunk and ended the round
        assertEquals(CallAudioPump.CHUNK_MS, ring.askedMs);
    }

    @Test
    public void nothingThereMeansOneReadAndNoAudioMadeUp()
    {
        assertEquals(0, CallAudioPump.drain(ring));
        assertEquals(1, ring.reads);
    }

    @Test
    public void aHeldUpPumpCatchesUpInBoundedRounds()
    {
        ring.ready = 75;
        assertEquals(CallAudioPump.MAX_CHUNKS_PER_ROUND, CallAudioPump.drain(ring));
        assertEquals(CallAudioPump.MAX_CHUNKS_PER_ROUND, CallAudioPump.drain(ring));
        assertEquals(15, CallAudioPump.drain(ring));
        assertEquals(0, ring.ready);
    }

    @Test
    public void aReadThatHandsNothingOnEndsTheRound()
    {
        // before the call's buffers are set up a read returns without handing audio on: the pump must not spin
        ring.ready = 5;
        ring.handsOn = false;
        assertEquals(0, CallAudioPump.drain(ring));
        assertEquals(1, ring.reads);
    }
}
