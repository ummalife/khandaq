package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (sounds, 29.11): the tones of a one-to-one call (docs/SOUNDS.md, rule 5) on every path the call code takes,
 * recorded from CallTones as the SoundPool would hear them.
 */
public class CallTonesTest
{
    private final List<String> heard = new ArrayList<>();
    private CallTones tones;

    @Before
    public void setUp()
    {
        tones = new CallTones(new CallTones.Player()
        {
            @Override
            public void loop(final SoundPolicy.Sound sound)
            {
                heard.add("loop " + sound);
            }

            @Override
            public void stopLoop()
            {
                heard.add("stop");
            }

            @Override
            public void play(final SoundPolicy.Sound sound)
            {
                heard.add("play " + sound);
            }
        });
    }

    private void assertHeard(final String... expected)
    {
        assertEquals(Arrays.asList(expected), heard);
    }

    @Test
    public void our_call_rings_out_until_answered_then_connects_once_and_ends_once()
    {
        tones.ringingOut();
        tones.connected();
        // The call code says so again on each change of what the other side sends.
        tones.connected();
        tones.ended();
        // reset_values, then close_calling_activity: the end of no call.
        tones.ended();
        tones.screenClosed();
        assertHeard("loop CALL_OUTGOING", "stop", "play CALL_CONNECTED", "stop", "stop", "play CALL_ENDED",
                    "stop", "stop");
    }

    @Test
    public void our_call_declined_cancelled_or_unanswered_stops_ringing_and_ends()
    {
        tones.ringingOut();
        tones.ended();
        assertHeard("loop CALL_OUTGOING", "stop", "play CALL_ENDED");
    }

    @Test
    public void our_call_that_could_not_be_placed_ends_with_call_ended()
    {
        tones.failed();
        assertHeard("stop", "play CALL_ENDED");
    }

    @Test
    public void an_answer_told_before_the_ring_keeps_the_ringback_off()
    {
        tones.connected();
        tones.ringingOut();
        tones.ended();
        assertHeard("stop", "play CALL_CONNECTED", "stop", "play CALL_ENDED");
    }

    @Test
    public void the_call_screen_closing_stops_the_ringback()
    {
        tones.ringingOut();
        tones.screenClosed();
        assertHeard("loop CALL_OUTGOING", "stop");
    }

    @Test
    public void their_call_rings_with_the_phone_and_connects_and_ends_with_our_tones()
    {
        tones.ringingIn();
        tones.connected();
        tones.ended();
        assertHeard("stop", "stop", "play CALL_CONNECTED", "stop", "play CALL_ENDED");
    }

    @Test
    public void their_call_missed_or_declined_ends_without_a_tone()
    {
        tones.ringingIn();
        tones.ended();
        assertHeard("stop", "stop");
    }

    @Test
    public void a_call_of_theirs_after_one_of_ours_whose_end_went_unseen_is_theirs()
    {
        tones.ringingOut();
        tones.ringingIn();
        tones.ended();
        assertHeard("loop CALL_OUTGOING", "stop", "stop");
    }

    @Test
    public void a_call_after_a_connected_one_starts_afresh()
    {
        tones.ringingOut();
        tones.connected();
        tones.ended();
        heard.clear();
        tones.ringingIn();
        tones.ended();
        assertHeard("stop", "stop");
        heard.clear();
        tones.ringingOut();
        tones.connected();
        assertHeard("loop CALL_OUTGOING", "stop", "play CALL_CONNECTED");
    }
}
