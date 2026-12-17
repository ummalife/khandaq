package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C04; the owner, 16.12.2026): the levels of the live wave of a recording follow the rules iOS's
 * VoiceRecordingLevels has (VoiceRecordingLevelsTests): linear in decibels from -50 to full scale, silence and a
 * reading that is not a number flat, the bars 2 wide and 2 apart, the newest kept when the width changes, no bar for
 * no level. The recorder reads none while paused or stopped.
 */
public class VoiceRecordingLevelsTest
{
    private static final float EPSILON = 1e-4f;

    @Test
    public void a_level_is_linear_in_decibels_from_the_floor()
    {
        assertEquals(-50f, VoiceRecordingLevels.FLOOR_DECIBELS, 0f);
        assertEquals(0f, VoiceRecordingLevels.level(-50f), EPSILON);
        assertEquals(0f, VoiceRecordingLevels.level(-80f), EPSILON);
        assertEquals(0f, VoiceRecordingLevels.level(Float.NEGATIVE_INFINITY), EPSILON);
        assertEquals(0f, VoiceRecordingLevels.level(Float.NaN), EPSILON);
        assertEquals(0.5f, VoiceRecordingLevels.level(-25f), EPSILON);
        assertEquals(1f, VoiceRecordingLevels.level(0f), EPSILON);
        assertEquals(1f, VoiceRecordingLevels.level(6f), EPSILON);
    }

    @Test
    public void a_peak_of_the_recorder_is_its_level_in_dbfs()
    {
        assertEquals(0f, VoiceRecordingLevels.ofAmplitude(0), EPSILON);
        assertEquals(0f, VoiceRecordingLevels.ofAmplitude(-3), EPSILON);
        assertEquals(1f, VoiceRecordingLevels.ofAmplitude(VoiceRecordingLevels.FULL_SCALE), EPSILON);
        assertEquals(1f, VoiceRecordingLevels.ofAmplitude(40000), EPSILON);
        // Half of full scale is -6.02 dBFS.
        assertEquals(1f - 6.0206f / 50f, VoiceRecordingLevels.ofAmplitude(32767 / 2), 1e-3f);
        // A tenth is -20 dBFS, a hundredth -40.
        assertEquals(0.6f, VoiceRecordingLevels.ofAmplitude(3277), 1e-3f);
        assertEquals(0.2f, VoiceRecordingLevels.ofAmplitude(328), 1e-3f);
        // Under the floor (-50 dBFS is about 104) a bar is flat.
        assertEquals(0f, VoiceRecordingLevels.ofAmplitude(50), EPSILON);
    }

    @Test
    public void a_width_holds_bars_two_wide_and_two_apart()
    {
        assertEquals(0, VoiceRecordingLevels.capacity(1f, 2f, 2f));
        assertEquals(1, VoiceRecordingLevels.capacity(2f, 2f, 2f));
        assertEquals(1, VoiceRecordingLevels.capacity(5f, 2f, 2f));
        assertEquals(2, VoiceRecordingLevels.capacity(6f, 2f, 2f));
        assertEquals(25, VoiceRecordingLevels.capacity(100f, 2f, 2f));
        assertEquals(0, VoiceRecordingLevels.capacity(Float.NaN, 2f, 2f));
        assertEquals(0, VoiceRecordingLevels.capacity(Float.POSITIVE_INFINITY, 2f, 2f));
        assertEquals(0, VoiceRecordingLevels.capacity(100f, 0f, 2f));
        assertEquals(0, VoiceRecordingLevels.capacity(100f, 2f, -1f));
    }

    @Test
    public void the_ring_keeps_the_newest_and_no_level_adds_no_bar()
    {
        final VoiceRecordingLevels.Ring ring = new VoiceRecordingLevels.Ring(3);
        ring.append(0.1f);
        ring.append(VoiceRecordingLevels.NONE);
        ring.append(2f);
        ring.append(Float.NaN);
        assertEquals(3, ring.size());
        assertEquals(0.1f, ring.get(0), EPSILON);
        assertEquals(1f, ring.get(1), EPSILON);
        assertEquals(0f, ring.get(2), EPSILON);

        ring.append(0.5f);
        assertEquals(3, ring.size());
        assertEquals(1f, ring.get(0), EPSILON);
        assertEquals(0.5f, ring.get(2), EPSILON);

        ring.resize(2);
        assertEquals(2, ring.capacity());
        assertEquals(0f, ring.get(0), EPSILON);
        assertEquals(0.5f, ring.get(1), EPSILON);
        ring.resize(5);
        assertEquals(2, ring.size());
        assertEquals(0.5f, ring.get(1), EPSILON);

        ring.clear();
        assertEquals(0, ring.size());
        final VoiceRecordingLevels.Ring none = new VoiceRecordingLevels.Ring(0);
        none.append(0.7f);
        assertEquals(0, none.size());
        final VoiceRecordingLevels.Ring negative = new VoiceRecordingLevels.Ring(-4);
        assertEquals(0, negative.capacity());
    }

    @Test
    public void the_recorder_reads_no_level_while_paused_or_stopped()
    {
        final String recorder = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/VoiceNoteRecorder.java"), "synchronized float level()"));
        assertTrue(recorder, recorder.contains("if((recorder==null)||stopped||paused){returnVoiceRecordingLevels.NONE;}"));
        assertTrue(recorder, recorder.contains("returnVoiceRecordingLevels.ofAmplitude(recorder.getMaxAmplitude());"));
    }
}
