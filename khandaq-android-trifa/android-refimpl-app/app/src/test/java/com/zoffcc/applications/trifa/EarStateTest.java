package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): when the sound goes to the earpiece and back (EarState), with a clock
 * and a phone of the test's own: what the phone was asked, in order. The phone at the ear, a far shorter than a quarter
 * of a second, a sensor that says the same reading again and again, headphones, a call, the chat leaving, a recording
 * and the end of the sound.
 */
public class EarStateTest
{
    private TestPhone phone;
    private EarState state;

    @Before
    public void aPhone()
    {
        phone = new TestPhone();
        state = new EarState(phone);
    }

    /** A chat on the screen and a voice note that plays: the sensor is listened to, a moment after the start. */
    private void playingInAChat()
    {
        state.chatShown(true);
        state.sound(true);
        assertEquals(EarState.Mode.WATCHING, state.mode());
        phone.advance(EarState.START_MS + 200L);
    }

    @Test
    public void near_after_far_goes_to_the_ear()
    {
        playingInAChat();
        state.reading(false);
        state.reading(true);
        assertEquals(EarState.Mode.EAR, state.mode());
        assertTrue(state.atTheEar());
        assertEquals(List.of("listen on", "to ear"), phone.calls);
    }

    @Test
    public void a_near_in_the_first_300_ms_does_not_count()
    {
        state.chatShown(true);
        state.sound(true);
        // A finger on the sensor, or a sensor that always says near: its first reading comes as the watch starts.
        phone.advance(EarState.START_MS - 50L);
        state.reading(true);
        phone.advance(5_000L);
        assertEquals("near from the start is no ear", EarState.Mode.WATCHING, state.mode());
        state.reading(true);
        assertEquals("and no later near without a far between", EarState.Mode.WATCHING, state.mode());

        state.reading(false);
        state.reading(true);
        assertEquals("raised after a far, it is", EarState.Mode.EAR, state.mode());
    }

    @Test
    public void far_for_250_ms_pauses_and_gives_the_speaker_back()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        state.reading(false);
        phone.advance(EarState.FAR_MS - 1L);
        assertEquals(EarState.Mode.EAR, state.mode());
        phone.advance(1L);

        assertEquals(EarState.Mode.OFF, state.mode());
        assertEquals("paused first, then back, the screen not waiting",
                     List.of("listen off", "pause all", "from ear, screen at once"), phone.calls);
    }

    @Test
    public void far_under_250_ms_keeps_the_ear()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        state.reading(false);
        phone.advance(EarState.FAR_MS - 50L);
        state.reading(true);
        phone.advance(10_000L);

        assertEquals(EarState.Mode.EAR, state.mode());
        assertEquals(List.of(), phone.calls);
    }

    /**
     * A sensor that says its reading again every 200 ms, not only when it changes (some phones' do): a far said again
     * is the same far, and the phone leaves the ear 250 ms after the first of it.
     */
    @Test
    public void a_far_said_again_every_200_ms_leaves_the_ear_250_ms_after_the_first()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        state.reading(false);
        phone.advance(200L);
        state.reading(false);
        phone.advance(EarState.FAR_MS - 200L - 1L);
        assertEquals("249 ms after the first far", EarState.Mode.EAR, state.mode());
        phone.advance(1L);
        assertEquals("250 ms after the first far, said again meanwhile", EarState.Mode.OFF, state.mode());
        for (int i = 0; i < 10; i++)
        {
            phone.advance(200L);
            state.reading(false);
        }
        assertEquals("paused once, then back, the screen not waiting",
                     List.of("listen off", "pause all", "from ear, screen at once"), phone.calls);
    }

    /** The same sensor near the ear: the ear comes at the first near, once, and stays while the near is said again. */
    @Test
    public void a_near_said_again_every_200_ms_takes_the_ear_at_the_first_and_keeps_it()
    {
        playingInAChat();
        state.reading(false);
        phone.calls.clear();

        state.reading(true);
        assertEquals("at the first near", EarState.Mode.EAR, state.mode());
        for (int i = 0; i < 25; i++)
        {
            phone.advance(200L);
            state.reading(true);
        }
        assertEquals(EarState.Mode.EAR, state.mode());
        assertEquals("to the ear once, nothing more", List.of("to ear"), phone.calls);
    }

    /** A far said again but shorter than 250 ms is nothing; the next far counts from its own first reading. */
    @Test
    public void a_far_said_again_under_250_ms_keeps_the_ear_and_the_next_counts_from_its_first()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        state.reading(false);
        phone.advance(200L);
        state.reading(false);
        phone.advance(40L);
        for (int i = 0; i < 5; i++)
        {
            state.reading(true);
            phone.advance(200L);
        }
        assertEquals("a far of 240 ms, said twice, then near", EarState.Mode.EAR, state.mode());
        assertEquals(List.of(), phone.calls);

        state.reading(false);
        phone.advance(200L);
        state.reading(false);
        phone.advance(EarState.FAR_MS - 200L - 1L);
        assertEquals("249 ms after the next far's first", EarState.Mode.EAR, state.mode());
        phone.advance(1L);
        assertEquals("250 ms after it", EarState.Mode.OFF, state.mode());
        assertEquals(List.of("listen off", "pause all", "from ear, screen at once"), phone.calls);
    }

    @Test
    public void an_outside_output_keeps_the_speaker()
    {
        phone.outside = true;
        playingInAChat();
        state.reading(false);
        state.reading(true);
        assertEquals(EarState.Mode.WATCHING, state.mode());
        assertFalse(phone.calls.contains("to ear"));
    }

    @Test
    public void an_outside_output_at_the_ear_moves_the_sound_without_a_pause()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        phone.outside = true;
        state.outputsChanged();

        assertEquals(EarState.Mode.WATCHING, state.mode());
        assertEquals("no pause: it goes on in the headphones; the screen waits for the phone to leave the ear",
                     List.of("from ear, screen waits"), phone.calls);
        // Still at the ear with the headphones in: nothing more.
        state.reading(true);
        phone.advance(1_000L);
        assertEquals(List.of("from ear, screen waits"), phone.calls);
    }

    @Test
    public void silence_at_the_ear_gives_the_speaker_back_and_the_screen_waits_for_far()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        state.sound(false);

        assertEquals(EarState.Mode.OFF, state.mode());
        assertEquals(List.of("listen off", "from ear, screen waits"), phone.calls);
    }

    @Test
    public void leaving_the_chat_at_the_ear_pauses()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        state.chatShown(false);

        assertEquals(EarState.Mode.OFF, state.mode());
        assertEquals(List.of("listen off", "pause all", "from ear, screen waits"), phone.calls);
    }

    @Test
    public void a_recording_at_the_ear_gives_the_speaker_back_at_once()
    {
        playingInAChat();
        state.reading(true);
        phone.calls.clear();

        state.recordingStarts();

        assertEquals("at once, not after the focus's settle", EarState.Mode.OFF, state.mode());
        assertEquals(List.of("listen off", "from ear, screen waits"), phone.calls);
        // The settle comes later and finds nothing to do.
        state.sound(false);
        assertEquals(List.of("listen off", "from ear, screen waits"), phone.calls);
    }

    @Test
    public void a_call_keeps_everything()
    {
        phone.busy = true;
        playingInAChat();
        state.reading(false);
        state.reading(true);
        assertEquals(EarState.Mode.WATCHING, state.mode());
        assertEquals(List.of("listen on"), phone.calls);
    }

    @Test
    public void nothing_is_watched_without_sound_or_without_a_chat()
    {
        state.chatShown(true);
        assertEquals("a chat without sound", EarState.Mode.OFF, state.mode());
        state.chatShown(false);
        state.sound(true);
        assertEquals("sound without a chat", EarState.Mode.OFF, state.mode());
        state.reading(true);
        assertEquals(List.of(), phone.calls);

        phone.capable = false;
        state.chatShown(true);
        assertEquals("a phone without the sensor, the earpiece or the screen lock", EarState.Mode.OFF, state.mode());

        phone.capable = true;
        state.chatShown(false);
        state.chatShown(true);
        assertEquals(EarState.Mode.WATCHING, state.mode());
        state.sound(false);
        assertEquals(EarState.Mode.OFF, state.mode());
        assertEquals(List.of("listen on", "listen off"), phone.calls);
    }

    @Test
    public void an_ear_the_phone_cannot_take_keeps_the_speaker_until_raised_again()
    {
        phone.earTaken = false;
        playingInAChat();
        state.reading(true);
        assertEquals(EarState.Mode.WATCHING, state.mode());
        assertEquals(List.of("listen on", "to ear"), phone.calls);
        state.reading(true);
        assertEquals("not asked again while it stays near", List.of("listen on", "to ear"), phone.calls);
    }

    @Test
    public void an_ear_the_audio_refuses_later_keeps_the_speaker_until_raised_again()
    {
        playingInAChat();
        state.reading(false);
        state.reading(true);
        assertEquals(EarState.Mode.EAR, state.mode());

        // The audio said no once the route was tried, or a call of the app's own came meanwhile.
        state.earRefused();

        assertEquals(EarState.Mode.WATCHING, state.mode());
        assertFalse(state.atTheEar());
        state.reading(true);
        assertEquals("a near again without a far is nothing", EarState.Mode.WATCHING, state.mode());
        state.reading(false);
        state.reading(true);
        assertEquals("raised again, it is asked again", EarState.Mode.EAR, state.mode());
        assertEquals(List.of("listen on", "to ear", "to ear"), phone.calls);
    }

    @Test
    public void a_refusal_after_a_far_keeps_no_pause_and_lets_the_next_near_count()
    {
        playingInAChat();
        state.reading(false);
        state.reading(true);
        // Away a moment as the refusal comes: the far that waited pauses nothing, and the next near is asked again.
        state.reading(false);
        state.earRefused();
        phone.advance(EarState.FAR_MS + 50L);
        assertEquals(List.of("listen on", "to ear"), phone.calls);
        assertEquals(EarState.Mode.WATCHING, state.mode());
        state.reading(true);
        assertEquals(EarState.Mode.EAR, state.mode());
        assertEquals(List.of("listen on", "to ear", "to ear"), phone.calls);
    }

    @Test
    public void a_refusal_after_the_ear_was_left_changes_nothing()
    {
        playingInAChat();
        state.reading(false);
        state.reading(true);
        state.reading(false);
        phone.advance(EarState.FAR_MS);
        assertEquals(EarState.Mode.OFF, state.mode());
        phone.calls.clear();

        state.earRefused();

        assertEquals(EarState.Mode.OFF, state.mode());
        assertEquals(List.of(), phone.calls);
    }

    /** The phone the state asks; the tasks run as the clock passes them. */
    private static final class TestPhone implements EarState.Phone
    {
        final List<String> calls = new ArrayList<>();
        final Map<Runnable, Long> due = new LinkedHashMap<>();
        long now = 1_000L;
        boolean capable = true;
        boolean outside;
        boolean busy;
        boolean earTaken = true;

        void advance(final long ms)
        {
            final long until = now + ms;
            while (true)
            {
                Runnable next = null;
                long at = Long.MAX_VALUE;
                for (final Map.Entry<Runnable, Long> e : due.entrySet())
                {
                    if (e.getValue() <= until && e.getValue() < at)
                    {
                        next = e.getKey();
                        at = e.getValue();
                    }
                }
                if (next == null)
                {
                    break;
                }
                due.remove(next);
                now = at;
                next.run();
            }
            now = until;
        }

        @Override
        public long now()
        {
            return now;
        }

        @Override
        public boolean capable()
        {
            return capable;
        }

        @Override
        public boolean outsideOutput()
        {
            return outside;
        }

        @Override
        public boolean busy()
        {
            return busy;
        }

        @Override
        public void listen(final boolean on)
        {
            calls.add(on ? "listen on" : "listen off");
        }

        @Override
        public boolean toEar()
        {
            calls.add("to ear");
            return earTaken;
        }

        @Override
        public void fromEar(final boolean screenWaitsForFar)
        {
            calls.add(screenWaitsForFar ? "from ear, screen waits" : "from ear, screen at once");
        }

        @Override
        public void pauseAll()
        {
            calls.add("pause all");
        }

        @Override
        public void later(final Runnable task, final long delayMs)
        {
            due.put(task, now + delayMs);
        }

        @Override
        public void cancel(final Runnable task)
        {
            for (final Iterator<Runnable> it = due.keySet().iterator(); it.hasNext(); )
            {
                if (it.next() == task)
                {
                    it.remove();
                }
            }
        }
    }
}
