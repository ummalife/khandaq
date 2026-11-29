package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (sounds, 29.11): the tones of a one-to-one call (docs/SOUNDS.md, rule 5), driven by the call code from any
 * thread. Our call rings out with call_outgoing in a loop until it is answered, declined, cancelled or fails;
 * call_connected plays once when a call connects, on both sides; call_ended plays once when a connected call ends and
 * when our call ends unanswered. A call of theirs rings with the phone's own ringtone (CallingActivity), so nothing
 * here plays for it until it connects, and nothing when we missed or declined it. Which tone plays is SoundPolicy's;
 * this keeps what it needs to know: whose call it is and whether it connected.
 */
final class CallTones
{
    /** Plays the tones; KhandaqSounds plays them through a SoundPool, tests record them. */
    interface Player
    {
        /** Starts {@code sound} in a loop, in place of a loop that plays. */
        void loop(SoundPolicy.Sound sound);

        /** Stops the loop that plays, if one does. */
        void stopLoop();

        /** Plays {@code sound} once. */
        void play(SoundPolicy.Sound sound);
    }

    private final Player player;
    private boolean outgoing = false;
    private boolean connected = false;

    CallTones(final Player player)
    {
        this.player = player;
    }

    /**
     * Our call was placed and rings on the other side; the end of the call before reset what this knew of it. An
     * answer can be told first, when it comes while toxcore places the call: then nothing rings.
     */
    synchronized void ringingOut()
    {
        outgoing = true;
        if (!connected)
        {
            player.loop(SoundPolicy.decide(SoundPolicy.Event.CALL_RINGING_OUT, facts()));
        }
    }

    /** A call of theirs rings here: the phone's ringtone rings it. */
    synchronized void ringingIn()
    {
        player.stopLoop();
        outgoing = false;
        connected = false;
    }

    /** The call connected; the call code says so again on every change of what the other side sends. */
    synchronized void connected()
    {
        final SoundPolicy.Sound sound = SoundPolicy.decide(SoundPolicy.Event.CALL_CONNECTED, facts());
        connected = true;
        player.stopLoop();
        play(sound);
    }

    /** The call ended, on whichever path. Once a call: a second end, or the end of no call, plays nothing. */
    synchronized void ended()
    {
        final SoundPolicy.Sound sound = SoundPolicy.decide(SoundPolicy.Event.CALL_ENDED, facts());
        player.stopLoop();
        outgoing = false;
        connected = false;
        play(sound);
    }

    /** Our call could not be placed: it ends before it rang. */
    synchronized void failed()
    {
        outgoing = true;
        ended();
    }

    /** The call screen closed: no loop outlives it. */
    synchronized void screenClosed()
    {
        player.stopLoop();
    }

    private SoundPolicy.Facts facts()
    {
        return new SoundPolicy.Facts().outgoingCall(outgoing).callConnected(connected);
    }

    private void play(final SoundPolicy.Sound sound)
    {
        if (sound != SoundPolicy.Sound.NONE)
        {
            player.play(sound);
        }
    }
}
