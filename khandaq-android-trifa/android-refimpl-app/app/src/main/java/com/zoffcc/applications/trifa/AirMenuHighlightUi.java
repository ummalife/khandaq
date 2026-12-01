package com.zoffcc.applications.trifa;

import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;

import org.khandaq.messenger.R;

import java.util.Collection;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (01.12.2026, inbox #102): a message stands in the selected tint while its menu is up (AirMessagePopup), as
 * in Telegram. The adapters of both chats keep {@link Rows}, which of their rows are lit (AirMenuHighlight), and a row
 * gets its ground each time it is bound, so it is the message that is lit and never the view that happens to draw it.
 * The tint comes and goes at once: there is no motion to leave out with reduced motion. It is a ground, behind the
 * words, as every row of the design that is selected has it; nothing of the row moves for it.
 */
final class AirMenuHighlightUi
{
    private AirMenuHighlightUi()
    {
    }

    /**
     * The rectangle a row lights while its menu is up: that of the view returned, null for a row with nothing to light.
     * Now it is the whole entry, from edge to edge of the log and from its top to its bottom, whatever the entry holds
     * (an album's entry holds the album), without the day over it. Both the ground and what the scrim of the menu
     * leaves out ask here and nowhere else, so a bubble takes the entry's place with this one line.
     */
    @Nullable
    static View rectangle(final View itemView)
    {
        return itemView.findViewById(R.id.layout_message_container);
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
     * Where a row is lit on screen now, in the coordinates of its window: what shows of its rectangle. False for a row
     * that is not lit, or that shows nothing (the rows of an album which another one draws).
     */
    static boolean seen(final View itemView, final Rect out)
    {
        final View view = (itemView.getTag(R.id.air_menu_ground) instanceof Ground) ? rectangle(itemView) : null;
        return (view != null) && view.getGlobalVisibleRect(out);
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

        void watch(final RecyclerView.AdapterDataObserver changes)
        {
            adapter.registerAdapterDataObserver(changes);
        }

        void unwatch(final RecyclerView.AdapterDataObserver changes)
        {
            adapter.unregisterAdapterDataObserver(changes);
        }

        /** After the row at {@code position} is bound, whole or in part: the tint over its ground, or that ground. */
        void bound(final RecyclerView.ViewHolder holder, final int position)
        {
            final boolean here = (position >= 0) && (position < list.size());
            ground(holder.itemView, here && highlight.covers(MediaAlbumUi.idOf(list.get(position))));
        }

        /** The selection's payload: each row says again what ground is its own, and nothing loads its picture again. */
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

    // ---- the ground ----

    /** The tint on a row, and the row's own ground that it stands in place of. */
    private static final class Ground
    {
        final Drawable tint;
        @Nullable
        final Drawable own;

        Ground(final Drawable tint, @Nullable final Drawable own)
        {
            this.tint = tint;
            this.own = own;
        }
    }

    /**
     * The tint on the row, or its own ground again: the one its bind just gave it, and for a holder whose bind gives
     * none (a file that moves) the one it had before, also when the holder draws another message by now.
     */
    private static void ground(final View itemView, final boolean lit)
    {
        final Object tag = itemView.getTag(R.id.air_menu_ground);
        final Ground put = (tag instanceof Ground) ? (Ground) tag : null;
        final View view = (lit || (put != null)) ? rectangle(itemView) : null;
        if (view == null)
        {
            return;
        }
        final boolean stands = (put != null) && (view.getBackground() == put.tint);
        if (lit && !stands)
        {
            final Drawable own = view.getBackground();
            // A drawable, not a plain colour: setBackgroundColor of a bind recolours a plain colour in place.
            view.setBackgroundResource(R.drawable.air_bg_entry_menu);
            itemView.setTag(R.id.air_menu_ground, new Ground(view.getBackground(), own));
        }
        else if (!lit)
        {
            itemView.setTag(R.id.air_menu_ground, null);
            if (stands)
            {
                view.setBackground(put.own);
            }
        }
    }
}
