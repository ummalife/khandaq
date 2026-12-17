package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (redesign v2, C04; the owner, 16.12.2026): the live wave of a voice recording, drawn from the recorder's own
 * levels (VoiceNoteRecorder.level: MediaRecorder's peak since the last read, no new permission, no second stream),
 * read on the 0.2 s tick the recording timer already has. A level that does not come (paused, stopped) adds no bar,
 * so the wave stands still. Plain values, the same rules as iOS's VoiceRecordingLevels (VoiceRecordingWave.swift):
 * a level is linear in decibels from {@link #FLOOR_DECIBELS} to full scale, the bars are 2 wide and 2 apart, the
 * newest stands at the end edge. VoiceRecordingLevelsTest pins them.
 */
final class VoiceRecordingLevels
{
    /** The quietest level drawn: anything at or under it is a flat bar. */
    static final float FLOOR_DECIBELS = -50f;
    /** The loudest peak MediaRecorder.getMaxAmplitude gives, 16-bit full scale. */
    static final int FULL_SCALE = 32767;
    /** No level: the recording is paused or stopped, and no bar comes. */
    static final float NONE = -1f;

    private VoiceRecordingLevels()
    {
    }

    /**
     * A level in dBFS (0 the loudest) as the height of a bar, 0..1, linear in decibels from {@link #FLOOR_DECIBELS};
     * silence (negative infinity) and a reading that is not a number are 0.
     */
    static float level(final float decibels)
    {
        if (Float.isNaN(decibels))
        {
            return 0f;
        }
        final float clamped = Math.min(0f, Math.max(FLOOR_DECIBELS, decibels));
        return (clamped - FLOOR_DECIBELS) / -FLOOR_DECIBELS;
    }

    /** A peak of MediaRecorder (0..{@link #FULL_SCALE}) as {@link #level(float)} of its dBFS; 0 and less are silence. */
    static float ofAmplitude(final int amplitude)
    {
        if (amplitude <= 0)
        {
            return 0f;
        }
        final double share = Math.min(FULL_SCALE, amplitude) / (double) FULL_SCALE;
        return level((float) (20.0 * Math.log10(share)));
    }

    /** How many bars a width holds, {@code bar} wide with {@code gap} between them; 0 where not even one fits. */
    static int capacity(final float width, final float bar, final float gap)
    {
        if (Float.isNaN(width) || Float.isInfinite(width) || (bar <= 0f) || (gap < 0f) || (width < bar))
        {
            return 0;
        }
        return (int) Math.floor((width + gap) / (bar + gap));
    }

    /** The last levels, oldest first: the newest bar stands at the end edge, the oldest leaves at the start one. */
    static final class Ring
    {
        private float[] levels = new float[0];
        private int count = 0;

        Ring(final int capacity)
        {
            resize(capacity);
        }

        /** A new level, kept within 0..1; the oldest goes once the ring is full. Nothing for {@link #NONE}. */
        void append(final float level)
        {
            if ((levels.length == 0) || (level == NONE))
            {
                return;
            }
            final float kept = Float.isNaN(level) ? 0f : Math.min(1f, Math.max(0f, level));
            if (count == levels.length)
            {
                System.arraycopy(levels, 1, levels, 0, count - 1);
                count--;
            }
            levels[count++] = kept;
        }

        /** A new width: the newest levels stay. */
        void resize(final int capacity)
        {
            final int room = Math.max(0, capacity);
            final float[] next = new float[room];
            final int kept = Math.min(count, room);
            System.arraycopy(levels, count - kept, next, 0, kept);
            levels = next;
            count = kept;
        }

        void clear()
        {
            count = 0;
        }

        int capacity()
        {
            return levels.length;
        }

        int size()
        {
            return count;
        }

        /** The level of bar {@code index}, 0 the oldest. */
        float get(final int index)
        {
            if ((index < 0) || (index >= count))
            {
                throw new IndexOutOfBoundsException("bar " + index + " of " + count);
            }
            return levels[index];
        }
    }
}
