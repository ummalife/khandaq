package com.zoffcc.applications.trifa;

import java.util.Locale;

/**
 * KHANDAQ (owner, 30.11): moving within a voice note, an audio file and a video, in plain numbers, one place for all
 * three. A voice note and an audio file play in the same bubble player (VoicePlayerView, vVoicePlayerView, the knob
 * of PlayerVisualizerSeekbar, ChatVoicePlaybackManager); a video plays in MediaViewerActivity under Media3's own bar,
 * which takes its step and its drag rule from here. What is here: the place a point on a bar stands for and back,
 * the place held within the length, TalkBack's and the arrow keys' step of 5 s, what letting go of a dragged bar
 * does to the playback (Scrub), where a start goes on from, and the time the label shows.
 */
public final class MediaSeek
{
    /** A step of TalkBack or of the arrow keys. */
    public static final int STEP_MS = 5000;
    /**
     * How close to its end a note at rest counts as played out: it shows its knob at the start and starts from there.
     * The same for what is shown and for what plays, so the knob does not go back when Play is pressed.
     */
    public static final int AT_END_MS = 400;
    /** What the label says while the length is not known yet: never "0:00". */
    public static final String UNKNOWN_TIME = "--:--";

    private MediaSeek()
    {
    }

    /** The played part, 0 to 1, of a length durationMs at positionMs; 0 while the length is not known. */
    public static float fraction(final long positionMs, final long durationMs)
    {
        if (durationMs <= 0)
        {
            return 0f;
        }
        return clampFraction((float) ((double) positionMs / durationMs));
    }

    /** The place a point at fraction (0 to 1) of a bar stands for in a length durationMs, held at its ends. */
    public static int positionAt(final float fraction, final int durationMs)
    {
        if (durationMs <= 0)
        {
            return 0;
        }
        return Math.round(clampFraction(fraction) * durationMs);
    }

    /** positionMs held within 0 and the length; a length not known yet holds it at 0 and above only. */
    public static int clamp(final long positionMs, final long durationMs)
    {
        long at = Math.max(0L, positionMs);
        if (durationMs > 0)
        {
            at = Math.min(at, durationMs);
        }
        return (int) Math.min(at, Integer.MAX_VALUE);
    }

    /** A step of TalkBack or of the arrow keys from positionMs, forward or back, within a length durationMs. */
    public static int step(final int positionMs, final int durationMs, final boolean forward)
    {
        if (durationMs <= 0)
        {
            return Math.max(0, positionMs);
        }
        return clamp((long) positionMs + (forward ? STEP_MS : -STEP_MS), durationMs);
    }

    /**
     * Whether letting a dragged bar go starts the playback again: it plays on from there when it was playing as the
     * finger took the bar, and it played to its end meanwhile. One that plays goes on from there by itself, and one
     * that was paused or not started stays paused there.
     */
    public static boolean resumes(final boolean playingWhenTaken, final boolean playingNow)
    {
        return playingWhenTaken && !playingNow;
    }

    /** Whether a playback at rest at positionMs of durationMs counts as played out (AT_END_MS). */
    public static boolean atEnd(final long positionMs, final long durationMs)
    {
        return (durationMs > 0) && (positionMs > 0) && ((durationMs - positionMs) <= AT_END_MS);
    }

    /**
     * Where a start goes on from: the place it was paused or put at, held within the length; from the beginning when
     * there is none, or the place counts as played out (atEnd). A length not known yet keeps the place as it is.
     */
    public static int startAt(final long savedMs, final long durationMs)
    {
        if ((savedMs <= 0) || atEnd(savedMs, durationMs))
        {
            return 0;
        }
        return clamp(savedMs, durationMs);
    }

    /**
     * A time as the label shows it: "m:ss", or "h:mm:ss" from an hour on, in the digits of the phone's language as
     * before; below 0 counts as 0.
     */
    public static String time(final long ms)
    {
        final long seconds = Math.max(0L, ms) / 1000L;
        final long s = seconds % 60L;
        final long m = (seconds / 60L) % 60L;
        final long h = seconds / 3600L;
        if (h > 0)
        {
            return String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.getDefault(), "%d:%02d", m, s);
    }

    /** A length as the label shows it: time(durationMs), or UNKNOWN_TIME while it is not known. */
    public static String length(final long durationMs)
    {
        return (durationMs > 0) ? time(durationMs) : UNKNOWN_TIME;
    }

    private static float clampFraction(final float value)
    {
        if (Float.isNaN(value))
        {
            return 0f;
        }
        return Math.max(0f, Math.min(1f, value));
    }

    /**
     * What a finger on a bar does to the playback, from taking it to letting it go: while it is held, the player's
     * ticks keep off the place and the label (the time follows the finger), and once it is let go, the playback goes
     * on as resumes() says. One per bar.
     */
    public static final class Scrub
    {
        private boolean held;
        private boolean playingWhenTaken;

        /** A finger took the bar; playingNow is whether the playback plays at that moment. */
        public void take(final boolean playingNow)
        {
            held = true;
            playingWhenTaken = playingNow;
        }

        /** Whether a finger holds the bar now. */
        public boolean held()
        {
            return held;
        }

        /**
         * The bar was let go at a place (or a tap, TalkBack or a key put it there without a hold): whether the
         * playback starts again from there (resumes). Without a hold, what plays now counts as what played.
         */
        public boolean release(final boolean playingNow)
        {
            final boolean playingBefore = held ? playingWhenTaken : playingNow;
            held = false;
            playingWhenTaken = false;
            return resumes(playingBefore, playingNow);
        }

        /** The bar was let go of without a place: the touch was taken away, or the row went to another file. */
        public void drop()
        {
            held = false;
            playingWhenTaken = false;
        }
    }
}
