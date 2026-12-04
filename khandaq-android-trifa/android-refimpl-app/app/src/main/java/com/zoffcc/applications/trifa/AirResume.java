package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * KHANDAQ (inbox #123): where a chat opens again (docs/DESIGN-resume-position.md): the reading place a chat keeps when
 * it is left, where it opens next time, and the button down with the count of the messages of others below. The cases
 * the clients share are tools/resume-position/resume_vectors.json (ResumePlaceVectorsTest). Pure Java, no Android
 * runtime.
 */
final class AirResume
{
    /** The badge of the button down says "99+" past it. */
    static final int COUNT_CAP = 99;

    enum Kind
    {
        MESSAGE,
        DAY,
        SERVICE,
        UNREAD
    }

    /** A row of the log as it stands on the screen, in the log's own units (px), from its top. */
    static final class Row
    {
        final Kind kind;
        /** A message's id; null for a plate or a service line. */
        @Nullable
        final String id;
        final double top;
        final double bottom;

        Row(final Kind kind, @Nullable final String id, final double top, final double bottom)
        {
            this.kind = kind;
            this.id = id;
            this.top = top;
            this.bottom = bottom;
        }
    }

    /** "At the end", or the anchor, how far its top stands below the top of the visible part, and its time. */
    static final class Place
    {
        static final Place END = new Place(true, null, 0, 0L);

        final boolean atEnd;
        @Nullable
        final String anchor;
        final double offset;
        /** The anchor's time in ms, for an anchor that went (section 5); 0 when not known. */
        final long time;

        Place(final boolean atEnd, @Nullable final String anchor, final double offset, final long time)
        {
            this.atEnd = atEnd || anchor == null || anchor.isEmpty();
            this.anchor = this.atEnd ? null : anchor;
            this.offset = this.atEnd ? 0 : offset;
            this.time = this.atEnd ? 0L : time;
        }

        static Place anchor(final String anchor, final double offset, final long time)
        {
            return new Place(false, anchor, offset, time);
        }

        Place withTime(final long anchorTime)
        {
            return atEnd ? this : new Place(false, anchor, offset, anchorTime);
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof Place))
            {
                return false;
            }
            final Place place = (Place) other;
            return atEnd == place.atEnd && Objects.equals(anchor, place.anchor) && offset == place.offset
                   && time == place.time;
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(atEnd, anchor, offset, time);
        }

        @Override
        public String toString()
        {
            return atEnd ? "end" : anchor + " " + offset;
        }
    }

    /** What the chat list knows of a chat when it is opened from its row. */
    static final class RowFacts
    {
        final int unread;
        @Nullable
        final String mentionTarget;
        @Nullable
        final String reactionTarget;

        RowFacts(final int unread, @Nullable final String mentionTarget, @Nullable final String reactionTarget)
        {
            this.unread = unread;
            this.mentionTarget = mentionTarget;
            this.reactionTarget = reactionTarget;
        }
    }

    /** A message the chat holds, by its id and its time in ms, in the order of the log. */
    static final class Held
    {
        final String id;
        final long time;

        Held(final String id, final long time)
        {
            this.id = id;
            this.time = time;
        }
    }

    enum At
    {
        UNREAD,
        MENTION,
        REACTION,
        PLACE,
        END
    }

    static final class OpenAt
    {
        final At at;
        /** The message it opens at (MENTION, REACTION, PLACE); null otherwise. */
        @Nullable
        final String message;
        final double offset;
        /** The kept place goes (the history cleared). */
        final boolean forget;

        OpenAt(final At at, @Nullable final String message, final double offset, final boolean forget)
        {
            this.at = at;
            this.message = message;
            this.offset = offset;
            this.forget = forget;
        }
    }

    /** A message of the log for the button down: whose it is, whether it was seen already, where it stands. */
    static final class Shown
    {
        final String id;
        final boolean ours;
        final boolean seen;
        final double top;
        final double bottom;

        Shown(final String id, final boolean ours, final boolean seen, final double top, final double bottom)
        {
            this.id = id;
            this.ours = ours;
            this.seen = seen;
            this.top = top;
            this.bottom = bottom;
        }
    }

    static final class Button
    {
        final boolean shown;
        final int count;
        final String text;

        Button(final boolean shown, final int count, final String text)
        {
            this.shown = shown;
            this.count = count;
            this.text = text;
        }
    }

    private AirResume()
    {
    }

    /** At least half of the row, or of the log when the row is taller than the log, inside the visible part. */
    static boolean isSeen(final double rowTop, final double rowBottom, final double viewTop, final double viewBottom)
    {
        if (rowBottom <= rowTop || viewBottom <= viewTop)
        {
            return false;
        }
        final double inside = Math.min(rowBottom, viewBottom) - Math.max(rowTop, viewTop);
        return inside * 2 >= Math.min(rowBottom - rowTop, viewBottom - viewTop);
    }

    /**
     * The reading place of the log as it stands: the end while its newest message is seen (an empty log too), else the
     * first message row from the top that is seen, with how far its top stands below the top of the visible part. The
     * time is the caller's to add (Place#withTime).
     */
    static Place place(final List<Row> rows, final double viewTop, final double viewBottom)
    {
        final List<Row> messages = new ArrayList<>();
        for (final Row row : rows)
        {
            if (row.kind == Kind.MESSAGE && row.id != null)
            {
                messages.add(row);
            }
        }
        if (messages.isEmpty())
        {
            return Place.END;
        }
        final Row newest = messages.get(messages.size() - 1);
        if (isSeen(newest.top, newest.bottom, viewTop, viewBottom))
        {
            return Place.END;
        }
        for (final Row row : messages)
        {
            if (isSeen(row.top, row.bottom, viewTop, viewBottom))
            {
                return Place.anchor(row.id, row.top - viewTop, 0L);
            }
        }
        // Nothing seen (the log between two rows): the first message below the top of the visible part.
        Row target = newest;
        for (final Row row : messages)
        {
            if (row.top >= viewTop)
            {
                target = row;
                break;
            }
        }
        return Place.anchor(target.id, target.top - viewTop, 0L);
    }

    /** Where a chat opened from its row stands (sections 4 and 5). */
    static OpenAt openAt(final RowFacts row, @Nullable final Place kept, final List<Held> messages,
                         final boolean cleared)
    {
        if (cleared)
        {
            return new OpenAt(At.END, null, 0, true);
        }
        if (row.unread > 0)
        {
            return new OpenAt(At.UNREAD, null, 0, false);
        }
        if (row.mentionTarget != null && !row.mentionTarget.isEmpty())
        {
            return new OpenAt(At.MENTION, row.mentionTarget, 0, false);
        }
        if (row.reactionTarget != null && !row.reactionTarget.isEmpty())
        {
            return new OpenAt(At.REACTION, row.reactionTarget, 0, false);
        }
        if (kept == null || kept.atEnd || messages.isEmpty())
        {
            return new OpenAt(At.END, null, 0, false);
        }
        for (final Held held : messages)
        {
            if (held.id.equals(kept.anchor))
            {
                return new OpenAt(At.PLACE, held.id, kept.offset, false);
            }
        }
        // The anchor went: the newest message not later than it, the later one of two of the same time.
        Held older = null;
        for (final Held held : messages)
        {
            if (held.time <= kept.time && (older == null || held.time >= older.time))
            {
                older = held;
            }
        }
        if (older == null)
        {
            return new OpenAt(At.END, null, 0, false);
        }
        return new OpenAt(At.PLACE, older.id, kept.offset, false);
    }

    /** The badge's text of a count: "" for none, "99+" past the cap; the caller puts it in the app's digits. */
    static String countText(final int count)
    {
        if (count <= 0)
        {
            return "";
        }
        return count > COUNT_CAP ? COUNT_CAP + "+" : Integer.toString(count);
    }

    /**
     * The button down: shown while the newest message is not seen and the log shows the chat (hidden: Select, a
     * search that filters it, the files alone); its count is the messages of others below the visible part not seen
     * yet.
     */
    static Button button(final List<Shown> messages, final double viewTop, final double viewBottom,
                         final boolean hidden)
    {
        final List<Row> rows = new ArrayList<>(messages.size());
        for (final Shown shown : messages)
        {
            rows.add(new Row(Kind.MESSAGE, shown.id, shown.top, shown.bottom));
        }
        final boolean shown = !hidden && !place(rows, viewTop, viewBottom).atEnd;
        if (!shown)
        {
            return new Button(false, 0, "");
        }
        int count = 0;
        for (final Shown one : messages)
        {
            if (!one.ours && !one.seen && one.top >= viewTop && !isSeen(one.top, one.bottom, viewTop, viewBottom))
            {
                count++;
            }
        }
        return new Button(true, count, countText(count));
    }
}
