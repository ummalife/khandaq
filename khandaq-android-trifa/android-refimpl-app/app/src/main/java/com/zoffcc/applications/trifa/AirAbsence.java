package com.zoffcc.applications.trifa;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * KHANDAQ (01.12.2026, inbox #104): the chat in front was left (the app in the background, the screen off, another
 * screen over it) and is back: "Unread messages" (AirUnreadMark) stands over the first, as the log shows them, of the
 * rows that came meanwhile, count as unread and are not dated before the leaving. The log goes there when it stood at
 * its end; of a person who reads further up it stays. The rule of every client (design/DESIGN.md, "Unread messages."),
 * with its cases in tools/absence/absence_vectors.json.
 *
 * A phone that was asleep or offline gets what it missed after the return: for a while, and until the person is at
 * work in the chat, that is of the absence as well.
 */
final class AirAbsence
{
    /** How long before the note of the leaving a row that came after it may be dated. */
    static final long SLACK_MS = 2_000L;
    /** How long after the return a phone that was cut off gets what it missed. */
    static final long CATCH_UP_MS = 30_000L;
    /** A phone that slept longer than this meanwhile was cut off. */
    static final long SLEPT_MS = 1_000L;

    /** A row of the log, as {@link #lineOf} weighs it. */
    static final class Row
    {
        /** Its id, which grows as rows are written, wherever they stand. */
        final long id;
        /** The date unread rows are counted by: when it was received. */
        final long dateMs;
        /** Whether it counts as unread: of someone else, and no line of the app. */
        final boolean counts;
        /** The row it counts as: itself, or the one its album stands at. */
        final long entry;

        Row(final long id, final long dateMs, final boolean counts, final long entry)
        {
            this.id = id;
            this.dateMs = dateMs;
            this.counts = counts;
            this.entry = entry;
        }
    }

    /** Where "Unread messages" goes. */
    static final class Line
    {
        /** The entries that came; with none the mark and the log stay as they are. */
        final int count;
        /** The row it stands over, with any. */
        final long entry;
        /** Whether the log goes to it. */
        final boolean moves;

        Line(final int count, final long entry, final boolean moves)
        {
            this.count = count;
            this.entry = entry;
            this.moves = moves;
        }
    }

    /** The newest row of the log as the chat was left. */
    final long lastRow;
    final long leftMs;
    /** Whether the log stood at its end. */
    final boolean atEnd;
    /** How long the phone had slept until then, since it started. */
    private final long sleptMs;
    /** When the chat was in front again; 0 before. */
    long backMs = 0L;
    /** Whether what was missed may still come. */
    boolean catchesUp = false;
    /** Whether the person was at work in the chat since it is back. */
    boolean touched = false;

    AirAbsence(final long lastRow, final long leftMs, final long sleptMs, final boolean atEnd)
    {
        this.lastRow = lastRow;
        this.leftMs = leftMs;
        this.sleptMs = sleptMs;
        this.atEnd = atEnd;
    }

    /** The chat is in front again, the phone having slept {@code sleptNowMs} since it started. */
    void back(final long nowMs, final long sleptNowMs, final boolean offline)
    {
        backMs = nowMs;
        catchesUp = offline || (sleptNowMs - sleptMs > SLEPT_MS);
        touched = false;
    }

    boolean isBack()
    {
        return backMs != 0L;
    }

    /** Whether what comes at {@code nowMs}, after the return, is still of the absence. */
    boolean goesOn(final long nowMs)
    {
        return catchesUp && !touched && (nowMs >= backMs) && (nowMs - backMs <= CATCH_UP_MS);
    }

    /**
     * Where "Unread messages" goes: told at the return, and as a row comes while the absence goes on.
     *
     * @param shown rows of the log in the order it shows them; those from before the leaving may be among them
     */
    static Line lineOf(final List<Row> shown, final AirAbsence absence, final long nowMs)
    {
        final Set<Long> counted = new HashSet<>();
        long first = AirUnreadMark.NONE;
        if ((nowMs == absence.backMs) || absence.goesOn(nowMs))
        {
            for (final Row came : shown)
            {
                if ((came.id <= absence.lastRow) || !came.counts || (came.dateMs < absence.leftMs - SLACK_MS))
                {
                    continue;
                }
                if (counted.isEmpty())
                {
                    first = came.entry;
                }
                counted.add(came.entry);
            }
        }
        return new Line(counted.size(), first, absence.atEnd && !counted.isEmpty());
    }
}
