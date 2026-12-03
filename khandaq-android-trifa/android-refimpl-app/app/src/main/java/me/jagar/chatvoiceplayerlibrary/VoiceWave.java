package me.jagar.chatvoiceplayerlibrary;

/**
 * KHANDAQ (inbox #134): the wave of a voice note in plain numbers, the one iOS (ChatVoiceWave, VoiceWaveformView) and
 * the desktop (AirVoiceWave) draw. A note carries no samples of its sound, so the bars are a fixed pseudo-wave, the
 * same for every note: 44 bars, 0.25 to 0.95 of the wave's height, round, in the middle of its height, 2 dp apart. A
 * wave too narrow for all of them at their thinnest (1.5 dp) shows as many as fit; a wider one makes them thicker.
 * <p>
 * It was drawn from the bytes of the file before: an m4a's header, the zeros of its padding and its compressed sound,
 * which came out as noise with a flat stretch in it, over the whole width of the bubble.
 */
final class VoiceWave
{
    /** The bars of a whole wave. */
    static final int MOST = 44;
    /** The thinnest a bar is, in dp: the strong stroke of the design (kq_stroke_strong). */
    static final float THINNEST_DP = 1.5f;
    /** Between two bars, in dp (kq_space_2). */
    static final float GAP_DP = 2f;
    /** The lowest a bar is, in dp (kq_space_2). */
    static final float LOWEST_DP = 2f;

    private VoiceWave()
    {
    }

    /** The height of bar {@code index}, as a part of the wave's height: 0.25 to 0.95. */
    static float height(final int index)
    {
        final double a = Math.sin(index * 1.3);
        final double b = Math.sin(index * 0.7 + 1.1);
        return (float) (0.25 + 0.7 * Math.abs(a * 0.6 + b * 0.4));
    }

    /** How many bars a wave {@code width} wide shows: as many as fit at their thinnest, 44 at most, 1 at least. */
    static int bars(final float width, final float thinnest, final float gap)
    {
        if (width <= 0f)
        {
            return 0;
        }
        return Math.min(MOST, Math.max(1, (int) Math.floor((width + gap) / (thinnest + gap))));
    }

    /** How thick each of {@code count} bars is on a wave {@code width} wide: they fill it, but not under thinnest. */
    static float barWidth(final float width, final int count, final float thinnest, final float gap)
    {
        if (count <= 0)
        {
            return 0f;
        }
        return Math.max(thinnest, (width - gap * (count - 1)) / count);
    }
}
