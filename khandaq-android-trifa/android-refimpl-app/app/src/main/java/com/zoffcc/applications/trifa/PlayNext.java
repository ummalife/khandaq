package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.List;

/**
 * KHANDAQ (task 29, docs/PLAY-NEXT.md): voice notes and circles that play one after another, the rule in plain values,
 * a port of tools/play-next/build_play_next_vectors.py held to every vector of play_next_vectors.json
 * (PlayNextVectorsTest). When a voice note or a circle that a person started plays to its end on its own, the next one
 * below in the same conversation starts by itself: which ends go on (goesOn), what follows the one that ended
 * (nextStep), the wait for bytes that come by themselves (afterWait), the log that follows the next one (follow) and
 * the speed each one plays at (speedOf). PlayNextChain does it with the app's two players.
 */
final class PlayNext
{
    /** The longest the chain waits for the bytes of a next one that come by themselves. */
    static final long WAIT_MS = 30_000L;
    /**
     * An end reached when less than this was left after a seek by hand is the hand's end, not the file's own (the same
     * last 400 ms count as played out at rest, MediaSeek.AT_END_MS).
     */
    static final long HAND_SEEK_TAIL_MS = 400L;
    /** The speed a circle plays at: a circle has no speed of its own (docs/VIDEO-MESSAGES.md section 5). */
    static final float CIRCLE_SPEED = 1.0f;

    /** How the one that played stopped. */
    enum How
    {
        END, PAUSE, STOP, ERROR, CALL, AUDIO, OUTPUT, LEFT, BACKGROUND, RECORD, DELETED, FILTERED
    }

    /** What a message of the log is. */
    enum Kind
    {
        VOICE, CIRCLE, VIDEO, AUDIO, PHOTO, FILE, TEXT, SERVICE;

        boolean chained()
        {
            return this == VOICE || this == CIRCLE;
        }
    }

    /** Where a message's bytes are: here whole, coming by themselves, waiting for a tap, stopped or failed. */
    enum Bytes
    {
        HERE, COMING, TAP, STOPPED
    }

    /** What follows the one that ended. */
    enum Step
    {
        PLAY, WAIT, END
    }

    /** A message of the log as the rule sees it. */
    static final class Row
    {
        final long id;
        final Kind kind;
        final boolean ours;
        final Bytes bytes;
        /** A message of a member hidden in a group (GRP-09). */
        final boolean hidden;
        /** A message deleted since. */
        final boolean deleted;

        Row(final long id, final Kind kind, final boolean ours, final Bytes bytes, final boolean hidden,
            final boolean deleted)
        {
            this.id = id;
            this.kind = kind;
            this.ours = ours;
            this.bytes = bytes;
            this.hidden = hidden;
            this.deleted = deleted;
        }
    }

    /** What follows, and the message it concerns (none: NO_MESSAGE). */
    static final class Next
    {
        static final long NO_MESSAGE = Long.MIN_VALUE;
        final Step step;
        final long message;
        /** Its place in the log, or -1 when it concerns none. */
        final int index;

        Next(final Step step, final long message, final int index)
        {
            this.step = step;
            this.message = message;
            this.index = index;
        }
    }

    /** How the wait for a next one's bytes ends: it plays, or the chain ends, at atMs from the end before. */
    static final class Waited
    {
        final boolean plays;
        final long atMs;

        Waited(final boolean plays, final long atMs)
        {
            this.plays = plays;
            this.atMs = atMs;
        }
    }

    /** The log at the moment the next one starts: whether it moves, to which top, animated, and whether it plays. */
    static final class Follow
    {
        final boolean move;
        /** The new top of the visible part; meaningful only when it moves. */
        final int top;
        final boolean animate;
        final boolean plays;

        Follow(final boolean move, final int top, final boolean animate, final boolean plays)
        {
            this.move = move;
            this.top = top;
            this.animate = animate;
            this.plays = plays;
        }
    }

    private PlayNext()
    {
    }

    /**
     * The next one is looked for only when the one that played reached the end of its file by playing, the last seek by
     * hand (null for none) left at least HAND_SEEK_TAIL_MS to play, and the conversation stayed open all the while.
     */
    static boolean goesOn(final How how, @Nullable final Long seekLeftMs, final boolean stayedOpen)
    {
        if (how != How.END)
        {
            return false;
        }
        if (seekLeftMs != null && seekLeftMs < HAND_SEEK_TAIL_MS)
        {
            return false;
        }
        return stayedOpen;
    }

    /**
     * What follows the message that ended: the first voice note or circle below it in the log, passing over every other
     * kind, a message of a hidden member and one deleted since. Its bytes here: play it; coming by themselves: wait for
     * them; waiting for a tap or stopped: the chain ends there. Nothing below, or the one that ended gone: it ends.
     */
    static Next nextStep(final List<Row> log, final long ended)
    {
        int at = -1;
        for (int i = 0; i < log.size(); i++)
        {
            if (log.get(i).id == ended)
            {
                at = i;
                break;
            }
        }
        if (at < 0)
        {
            return new Next(Step.END, Next.NO_MESSAGE, -1);
        }
        for (int i = at + 1; i < log.size(); i++)
        {
            final Row row = log.get(i);
            if (row.hidden || row.deleted || !row.kind.chained())
            {
                continue;
            }
            switch (row.bytes)
            {
                case HERE:
                    return new Next(Step.PLAY, row.id, i);
                case COMING:
                    return new Next(Step.WAIT, row.id, i);
                default:
                    return new Next(Step.END, row.id, i);
            }
        }
        return new Next(Step.END, Next.NO_MESSAGE, -1);
    }

    /**
     * The wait for a next one whose bytes come by themselves, times from the end of the one before: it plays when they
     * are whole within WAIT_MS, unless the download stopped or something that ends the chain came first (at the same
     * moment, the end wins); null: none.
     */
    static Waited afterWait(@Nullable final Long wholeAtMs, @Nullable final Long stoppedAtMs,
                            @Nullable final Long eventAtMs)
    {
        long endAt = WAIT_MS;
        boolean beforeCuts = true;
        for (final Long cut : new Long[]{stoppedAtMs, eventAtMs})
        {
            if (cut != null)
            {
                endAt = Math.min(endAt, cut);
                beforeCuts &= (wholeAtMs != null) && (wholeAtMs < cut);
            }
        }
        if (wholeAtMs != null && wholeAtMs <= WAIT_MS && beforeCuts)
        {
            return new Waited(true, wholeAtMs);
        }
        return new Waited(false, endAt);
    }

    /**
     * At least half of the row, or of the visible part when the row is taller, inside the visible part
     * (docs/DESIGN-chatlist-badges.md section 1).
     */
    static boolean isSeen(final int top, final int bottom, final int viewTop, final int viewBottom)
    {
        if (bottom <= top || viewBottom <= viewTop)
        {
            return false;
        }
        final long inside = (long) Math.min(bottom, viewBottom) - Math.max(top, viewTop);
        return inside * 2 >= Math.min((long) bottom - top, (long) viewBottom - viewTop);
    }

    /** The row stands whole in the visible part, or covers it when it is taller. */
    static boolean isWholeInView(final int top, final int bottom, final int viewTop, final int viewBottom)
    {
        if (bottom - top >= viewBottom - viewTop)
        {
            return top <= viewTop && bottom >= viewBottom;
        }
        return top >= viewTop && bottom <= viewBottom;
    }

    /**
     * The log at the moment the next one starts, in the log's own units growing downwards. It follows only when the one
     * that ended was seen when it ended and the person is not scrolling it: then it moves the least that puts the next
     * one whole in the visible part (its top at the top when it is taller); animated unless the system asks for reduced
     * motion. A voice note plays wherever it stands; a circle plays only when at least half of it is on the screen,
     * else the chain ends at it. The list itself never goes past its ends.
     */
    static Follow follow(final int viewTop, final int viewBottom, final int endedTop, final int endedBottom,
                         final int nextTop, final int nextBottom, final Kind kind, final boolean byHand,
                         final boolean reduceMotion)
    {
        final int height = viewBottom - viewTop;
        int top = viewTop;
        final boolean near = isSeen(endedTop, endedBottom, viewTop, viewBottom) && !byHand;
        boolean move = false;
        if (near && !isWholeInView(nextTop, nextBottom, viewTop, viewBottom))
        {
            final int wanted = (nextBottom - nextTop >= height || nextTop < viewTop) ? nextTop : nextBottom - height;
            if (wanted != top)
            {
                move = true;
                top = wanted;
            }
        }
        final boolean plays = kind == Kind.VOICE || isSeen(nextTop, nextBottom, top, top + height);
        return new Follow(move, top, move && !reduceMotion, plays);
    }

    /**
     * The speed a message of a chain plays at: a voice note at the voice notes' speed (the speed the one before it
     * ended at, a change by the person on the way kept), a circle at CIRCLE_SPEED.
     */
    static float speedOf(final Kind kind, final float voiceSpeed)
    {
        return kind == Kind.CIRCLE ? CIRCLE_SPEED : voiceSpeed;
    }
}
