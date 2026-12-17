package com.zoffcc.applications.trifa;

import java.util.TimeZone;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (01.12.2026, #102): the place of a bubble in its run, worked out from its neighbours alone
 * (design/DESIGN.md, "Bubbles: the conversation on every client", Shape). A run is messages one after another by the
 * same author ({@link AirConversationModel#startsRun}) with nothing between them; a day, the unread mark and a service
 * line end it. Inside a run the corners on the author's side that face a neighbour are the inner ones, so a run reads
 * as one shape that opens and closes round, and the bubbles stand closer than two runs do. Pure: the rows only read
 * the answer, and it is worked out again whenever a neighbour comes or goes.
 * <p>
 * KHANDAQ (redesign v2, 16.12.2026, design/DESIGN.md "On the phones"): the corner on the author's side at the bottom
 * of the last bubble of a run, and of a bubble alone, is the tail corner ({@code tail} 4), so the end of a run points
 * at its author; no tail is drawn.
 */
final class AirBubbleRun
{
    /** The radii and the gaps of the contract, in pixels of the screen. */
    static final class Sizes
    {
        /** The corners of a bubble, and the ones that face a neighbour of the run. */
        final int round;
        final int inner;
        /** The corner on the author's side at the bottom of the last bubble of a run (redesign v2). */
        final int tail;
        /** Between the bubbles of a run (and two service lines), and between everything else. */
        final int tight;
        final int apart;

        Sizes(final int round, final int inner, final int tail, final int tight, final int apart)
        {
            this.round = round;
            this.inner = inner;
            this.tail = tail;
            this.tight = tight;
            this.apart = apart;
        }
    }

    /** What a row takes from its neighbours. The corners are by the interface's start and end, so it mirrors by itself. */
    static final class Answer
    {
        /** The bubble above, or below, is of the same run. */
        final boolean joinsAbove;
        final boolean joinsBelow;
        final int topStart;
        final int topEnd;
        final int bottomEnd;
        final int bottomStart;
        final int gapAbove;

        private Answer(final boolean joinsAbove, final boolean joinsBelow, final int topStart, final int topEnd,
                       final int bottomEnd, final int bottomStart, final int gapAbove)
        {
            this.joinsAbove = joinsAbove;
            this.joinsBelow = joinsBelow;
            this.topStart = topStart;
            this.topEnd = topEnd;
            this.bottomEnd = bottomEnd;
            this.bottomStart = bottomStart;
            this.gapAbove = gapAbove;
        }
    }

    private AirBubbleRun()
    {
    }

    /**
     * The answer for {@code entry} between {@code previous} and {@code next}, the rows the list shows before and after
     * it (null for none). {@code markAbove} and {@code markBelow}: the unread mark stands between. {@code ours} stand
     * at the end edge and theirs at the start edge: that side's corners are the ones that turn inner.
     */
    static Answer of(@Nullable final AirConversationModel.RunKey previous, final boolean markAbove,
                     final AirConversationModel.RunKey entry, final boolean markBelow,
                     @Nullable final AirConversationModel.RunKey next, final boolean ours, final TimeZone zone,
                     final Sizes sizes)
    {
        final boolean above = !markAbove && !AirConversationModel.startsRun(entry, previous, zone);
        final boolean below = !markBelow && !AirConversationModel.endsRun(entry, next, zone);
        final int top = above ? sizes.inner : sizes.round;
        // A service line is a plate of its own, round at every corner (AirBubbles.place draws it so anyway).
        final int bottom = below ? sizes.inner : (entry.line ? sizes.round : sizes.tail);
        return new Answer(above, below,
                          ours ? sizes.round : top, ours ? top : sizes.round,
                          ours ? bottom : sizes.round, ours ? sizes.round : bottom,
                          (above || (!markAbove && linesTogether(previous, entry, zone))) ? sizes.tight : sizes.apart);
    }

    /** Service lines one after another, with no day between them, stand as close as the bubbles of a run. */
    private static boolean linesTogether(@Nullable final AirConversationModel.RunKey previous,
                                         final AirConversationModel.RunKey entry, final TimeZone zone)
    {
        return previous != null && previous.line && entry.line
               && AirConversationModel.sameDay(previous.lastMs, entry.dateMs, zone);
    }
}
