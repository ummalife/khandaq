package me.jagar.chatvoiceplayerlibrary;

/**
 * KHANDAQ (29.11): the knob on a voice note's wave, as in WhatsApp, in plain numbers: where it stands for a place in
 * the note, which place a finger points at, how it moves on between the player's ticks, how big it is, when a touch
 * takes it, and what letting it go does to the playback. PlayerVisualizerSeekbar draws it and takes the touches.
 */
final class VoiceKnob
{
    /** The knob at rest, in dp: a dot in the colour of the played part. */
    static final float REST_DP = 12f;
    /** The knob under the finger, in dp. */
    static final float HELD_DP = 18f;
    /** How wide a touch takes the knob, in dp: a finger's width around it. */
    static final float TARGET_DP = 48f;
    /** How long the knob takes to grow under the finger, or to shrink back. */
    static final long GROW_MS = 120L;
    /** A step of TalkBack or of the arrow keys. */
    static final int STEP_MS = 5000;
    /** How far past the last tick the knob runs on by itself, should the next tick be late. */
    static final long AHEAD_MS = 1000L;
    /** The part of the touch slop a finger moves sideways on the knob to take it, ahead of the list and the row. */
    static final float GRAB_SLOP_PART = 0.25f;
    /** KHANDAQ (#82): how long after the knob put the note somewhere the player's old place is not shown. */
    static final long SEEK_GUARD_MS = 1500L;
    /** KHANDAQ (#82): how far a player's place may be off, its own lag and the seek's landing, and still be right. */
    static final long SLACK_MS = 250L;

    private VoiceKnob()
    {
    }

    /** The played part, 0 to 1, of a note durationMs long at positionMs; 0 while its length is not known. */
    static float fraction(final long positionMs, final long durationMs)
    {
        if (durationMs <= 0)
        {
            return 0f;
        }
        return clamp((float) ((double) positionMs / durationMs), 0f, 1f);
    }

    /**
     * Where the knob's centre stands on a wave width wide: its path runs between an inset at either end, so the knob
     * shows whole at the start and at the end; a wave narrower than two insets holds the knob in its middle.
     */
    static float centreX(final float fraction, final float width, final float inset)
    {
        final float edge = edge(width, inset);
        return edge + clamp(fraction, 0f, 1f) * (width - 2f * edge);
    }

    /** The place in a note durationMs long under a finger at x on the knob's path. */
    static int positionAt(final float x, final float width, final float inset, final int durationMs)
    {
        if (durationMs <= 0)
        {
            return 0;
        }
        final float edge = edge(width, inset);
        final float path = width - 2f * edge;
        if (path <= 0f)
        {
            return 0;
        }
        return Math.round(clamp((x - edge) / path, 0f, 1f) * durationMs);
    }

    /**
     * Where the playback is at nowMs, a tick having said positionMs at tickAtMs: while the note plays, on by the time
     * since at its speed (the time stretched by 1.5x or 2x), at most AHEAD_MS of it, and never past the end.
     */
    static long playedAt(final long positionMs, final long tickAtMs, final long nowMs, final float speed,
                         final long durationMs, final boolean playing)
    {
        long at = positionMs;
        if (playing && (nowMs > tickAtMs))
        {
            at += (long) (Math.min(nowMs - tickAtMs, AHEAD_MS) * Math.max(0f, speed));
        }
        if (durationMs > 0)
        {
            at = Math.min(at, durationMs);
        }
        return Math.max(0L, at);
    }

    /**
     * KHANDAQ (#82): whether the knob of a note that played and plays on waits where it stands, at shownMs, for a tick
     * that says positionMs behind it. Moving on by itself between the ticks, the knob runs ahead of a player that is
     * late: one that starts, or seeks, or has its audio come out later. The knob went back to each such tick and on
     * again, back and forth; it now waits for the note to come up. A tick further behind than the knob can run ahead
     * of it (trailMs) is the note going back, and the knob goes there, as it does for a note that stops.
     */
    static boolean waits(final long shownMs, final long positionMs, final boolean played, final boolean plays,
                         final float speed)
    {
        return played && plays && (positionMs < shownMs) && ((shownMs - positionMs) <= trailMs(speed));
    }

    /** KHANDAQ (#82): how far the knob of a note that plays can run ahead of its player: AHEAD_MS at its speed. */
    static long trailMs(final float speed)
    {
        return (long) (AHEAD_MS * Math.max(1f, speed)) + SLACK_MS;
    }

    /**
     * KHANDAQ (#82): whether a tick of a note that played as the knob put it at targetMs, sinceMs ago, and that plays
     * still, says the player's old place: one behind the target, or past where the note can be by now. A player says
     * it for a moment while it seeks, on some phones, and the knob went back there and then on to the target. A tick
     * of a note stopped or started meanwhile is not old, nor any tick after SEEK_GUARD_MS.
     */
    static boolean oldPlace(final long positionMs, final long targetMs, final long sinceMs, final float speed,
                            final boolean playedThen, final boolean playsNow)
    {
        if (!playedThen || !playsNow || (sinceMs < 0) || (sinceMs > SEEK_GUARD_MS))
        {
            return false;
        }
        return (positionMs < (targetMs - SLACK_MS))
               || (positionMs > (targetMs + (long) (sinceMs * Math.max(1f, speed)) + SLACK_MS));
    }

    /** Whether a touch at x lands on the knob standing at knobX, within half the target either way. */
    static boolean onKnob(final float x, final float knobX, final float halfTarget)
    {
        return Math.abs(x - knobX) <= halfTarget;
    }

    /** Whether a finger that came down on the knob and moved by dx and dy takes it: sideways, by slop at least. */
    static boolean grabs(final float dx, final float dy, final float slop)
    {
        return (Math.abs(dx) >= slop) && (Math.abs(dx) >= Math.abs(dy));
    }

    /** How grown the knob is at nowMs, 0 at rest and 1 under the finger, going from `from` to `to` since sinceMs. */
    static float growth(final float from, final float to, final long sinceMs, final long nowMs)
    {
        final float done = clamp((float) (nowMs - sinceMs) / GROW_MS, 0f, 1f);
        // exactly `to` once done: the view draws frames until the knob is there
        return (done >= 1f) ? to : from + (to - from) * done;
    }

    /** The knob's diameter in dp for a growth of 0 to 1. */
    static float diameterDp(final float growth)
    {
        return REST_DP + (HELD_DP - REST_DP) * clamp(growth, 0f, 1f);
    }

    /** A step from positionMs, forward or back, within a note durationMs long. */
    static int step(final int positionMs, final int durationMs, final boolean forward)
    {
        if (durationMs <= 0)
        {
            return Math.max(0, positionMs);
        }
        final long to = (long) positionMs + (forward ? STEP_MS : -STEP_MS);
        return (int) Math.max(0L, Math.min(durationMs, to));
    }

    /**
     * Whether letting the knob go starts the note again: it plays on from the knob when it was playing as the finger
     * took the knob, and it played to its end meanwhile. A note that plays goes on from there by itself, and one that
     * was not playing waits there.
     */
    static boolean resumes(final boolean playingWhenTaken, final boolean playingNow)
    {
        return playingWhenTaken && !playingNow;
    }

    private static float edge(final float width, final float inset)
    {
        return Math.max(0f, Math.min(inset, width / 2f));
    }

    private static float clamp(final float value, final float min, final float max)
    {
        if (Float.isNaN(value))
        {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
