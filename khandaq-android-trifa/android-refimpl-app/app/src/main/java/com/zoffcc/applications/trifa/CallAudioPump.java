package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (calls, 30.11): moves a 1:1 call's received audio out of the JNI ring as soon as it is there, 10 ms at a
 * time, and on to the native playout that the speaker pulls from (NativeAudio.PushPCM16).
 * <p>
 * The pump does not keep the speaker's time any more and never makes audio up: a read that is not whole yet is left
 * for the next round, and what the speaker needs meanwhile the native playout gives it (silence after a fade, never an
 * earlier piece).
 */
final class CallAudioPump
{
    /** what one read asks for; senders' frames (20, 40, 60 ms) are whole multiples of it */
    static final int CHUNK_MS = 10;
    /** a pump that was held up catches up by at most this much in one round; the native playout bounds the rest */
    static final int MAX_CHUNKS_PER_ROUND = 30;

    /**
     * Pieces of audio the call's receive callback has had from the JNI ring. The reads run on the pump's thread and
     * call that callback before they return, so a read that left this unchanged handed nothing on.
     */
    static volatile long chunksHandedOn = 0;

    interface Source
    {
        /** Reads {@code ms} of audio and hands it to the call's receive callback; -1 when not that much is there. */
        int read(int ms);
    }

    private CallAudioPump()
    {
    }

    /** Called by the call's receive callback for every piece of audio it gets. */
    static void handedOn()
    {
        chunksHandedOn++;
    }

    /** Reads whole chunks until there is no whole chunk left; returns how many were handed on. */
    static int drain(final Source source)
    {
        int chunks = 0;
        while (chunks < MAX_CHUNKS_PER_ROUND)
        {
            final long before = chunksHandedOn;
            if ((source.read(CHUNK_MS) == -1) || (chunksHandedOn == before))
            {
                break;
            }
            chunks++;
        }
        return chunks;
    }
}
