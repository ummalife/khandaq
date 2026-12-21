package com.zoffcc.applications.trifa;

import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.view.View;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (01.12.2026, inbox #102): a message stands in the selected fill of its bubble while its menu is up
 * (AirMessagePopup), as in Telegram. The adapters of both chats keep {@link Rows}, which of their rows are lit
 * (AirMenuHighlight), and a row is told each time it is bound, so it is the message that is lit and never the view that
 * happens to draw it. The bubble takes the fill in the tap time and gives it back as the menu closes, at once with
 * reduced motion (AirBubbleLayout.setMenuOpen); its ink, its plates and its shape stay, its reactions, its tile and the
 * rest of the row too, and nothing moves for it.
 */
final class AirMenuHighlightUi
{
    private AirMenuHighlightUi()
    {
    }

    /**
     * What of a row its menu lights: the bubble of its message, whatever it holds (an album's bubble holds the album);
     * null for a row without one. Both the fill and what the scrim of the menu leaves out ask here and nowhere else, so
     * they are the same shape: the bubble's, that of the picture which fills it, or the plate under a large emoji.
     */
    @Nullable
    static AirBubbleLayout shape(final View itemView)
    {
        final AirBubbleRow row = AirBubbleRow.of(itemView);
        return (row == null) ? null : row.bubble();
    }

    /** The lit rows of the log {@code list} shows; null when it shows no chat. */
    @Nullable
    static Rows of(@Nullable final RecyclerView list)
    {
        final Object adapter = (list == null) ? null : list.getAdapter();
        if (adapter instanceof MessagelistAdapter)
        {
            return ((MessagelistAdapter) adapter).menu_highlight;
        }
        return (adapter instanceof GroupMessagelistAdapter) ? ((GroupMessagelistAdapter) adapter).menu_highlight : null;
    }

    /**
     * Where a row is lit on screen now, in the coordinates of its window: its shape and what of it shows. Null for a row
     * that is not lit, or that shows nothing (the rows of an album which another one draws).
     */
    @Nullable
    static Cutout seen(final View itemView)
    {
        final AirBubbleLayout bubble = shape(itemView);
        if ((bubble == null) || !bubble.isMenuOpen())
        {
            return null;
        }
        final Rect shown = new Rect();
        final Point at = new Point();
        if (!bubble.getGlobalVisibleRect(shown, at))
        {
            return null;
        }
        final Rect box = new Rect(bubble.groundBox());
        box.offset(at.x, at.y);
        return shown.intersect(box) ? new Cutout(box, shown, bubble.ground().radii()) : null;
    }

    /** What the scrim of a menu leaves out for one bubble: its shape, as much of it as shows. */
    static final class Cutout
    {
        private final Rect box;
        private final Rect shown;
        private final float[] radii;

        Cutout(final Rect box, final Rect shown, final float[] radii)
        {
            this.box = box;
            this.shown = shown;
            this.radii = radii;
        }

        /** The box of the shape, and what of it shows. Read only. */
        Rect shown()
        {
            return shown;
        }

        /** KHANDAQ (inbox #186): the box of the whole shape, shown or not. Read only. */
        Rect box()
        {
            return box;
        }

        /** KHANDAQ (inbox #186): the radii of its corners, as Path takes them. Read only. */
        float[] radii()
        {
            return radii;
        }

        /** The same in the coordinates of another window. */
        Cutout offset(final int dx, final int dy)
        {
            box.offset(dx, dy);
            shown.offset(dx, dy);
            return this;
        }

        /** KHANDAQ (inbox #186): a copy of it in the coordinates of another view; it stays as it is. */
        Cutout moved(final int dx, final int dy)
        {
            return new Cutout(new Rect(box), new Rect(shown), radii).offset(dx, dy);
        }

        /** Adds to {@code out} what of its box lies beside its shape: the tips of its corners. */
        void addTips(final Path out)
        {
            AirBubbleDrawable.addTips(out, box.left, box.top, box.right, box.bottom, radii);
        }

        @Override
        public boolean equals(@Nullable final Object other)
        {
            return (other instanceof Cutout) && box.equals(((Cutout) other).box)
                   && shown.equals(((Cutout) other).shown) && Arrays.equals(radii, ((Cutout) other).radii);
        }

        @Override
        public int hashCode()
        {
            return 31 * (31 * box.hashCode() + shown.hashCode()) + Arrays.hashCode(radii);
        }
    }

    /** The lit rows of one adapter. Main thread. */
    static final class Rows
    {
        private final RecyclerView.Adapter<?> adapter;
        private final List<?> list;
        private final AirMenuHighlight highlight = new AirMenuHighlight();

        Rows(final RecyclerView.Adapter<?> adapter, final List<?> list)
        {
            this.adapter = adapter;
            this.list = list;
        }

        /** The menu of the message of these rows is up: they are lit, and no others. */
        void show(final Collection<Long> rows)
        {
            redraw(highlight.show(rows));
        }

        /** No menu is up any more. */
        void clear()
        {
            redraw(highlight.clear());
        }

        /** Whether the log still holds the row {@code id}. */
        boolean holds(final long id)
        {
            return MediaAlbumUi.positionOf(list, id) >= 0;
        }

        /**
         * KHANDAQ (QA 20.12.2026): the row of {@code id} on the screen of {@code view} now, or null when it is not
         * there. The log binds its rows anew when it changes, so a row seen earlier may stand for another message.
         */
        @Nullable
        View rowOf(final RecyclerView view, final long id)
        {
            final int at = MediaAlbumUi.positionOf(list, id);
            final RecyclerView.ViewHolder holder = (at < 0) ? null : view.findViewHolderForAdapterPosition(at);
            return (holder == null) ? null : holder.itemView;
        }

        void watch(final RecyclerView.AdapterDataObserver changes)
        {
            adapter.registerAdapterDataObserver(changes);
        }

        void unwatch(final RecyclerView.AdapterDataObserver changes)
        {
            adapter.unregisterAdapterDataObserver(changes);
        }

        /** After the row at {@code position} is bound, whole or in part: its bubble is lit, or it is not. */
        void bound(final RecyclerView.ViewHolder holder, final int position)
        {
            final boolean here = (position >= 0) && (position < list.size());
            final AirBubbleLayout bubble = shape(holder.itemView);
            if (bubble != null)
            {
                bubble.setMenuOpen(here && highlight.covers(MediaAlbumUi.idOf(list.get(position))));
            }
        }

        /** The selection's payload: each row says again whether it is lit, and nothing loads its picture again. */
        private void redraw(final Collection<Long> rows)
        {
            for (final long id : rows)
            {
                final int at = MediaAlbumUi.positionOf(list, id);
                if (at >= 0)
                {
                    adapter.notifyItemChanged(at, MessagelistAdapter.PAYLOAD_SELECTION);
                }
            }
        }
    }
}
