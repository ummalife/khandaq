package com.zoffcc.applications.trifa;

import android.graphics.Rect;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (redesign v2, C05): the kit's media gap (kq_spacing_media_gap, 3) between the thumbnails of a grid of one
 * cell per span, across and down, nothing at its outer edges; every column keeps the same width, and the start and
 * the end are mirrored in a right-to-left layout. The attachment sheet's recent media take it (MediaGridAdapter).
 */
final class MediaGridGaps extends RecyclerView.ItemDecoration
{
    private final int gap;

    MediaGridGaps(final int gap)
    {
        this.gap = gap;
    }

    /**
     * What column {@code column} of {@code columns} gives up at its start and at its end, so that two neighbours
     * stand {@code gap} apart and every column the same width.
     */
    static int[] across(final int column, final int columns, final int gap)
    {
        return new int[]{column * gap / columns, gap - (column + 1) * gap / columns};
    }

    @Override
    public void getItemOffsets(@NonNull final Rect outRect, @NonNull final View view, @NonNull final RecyclerView parent,
                               @NonNull final RecyclerView.State state)
    {
        final int position = parent.getChildAdapterPosition(view);
        final RecyclerView.LayoutManager layout = parent.getLayoutManager();
        if ((position < 0) || !(layout instanceof GridLayoutManager))
        {
            outRect.set(0, 0, 0, 0);
            return;
        }
        final int columns = Math.max(1, ((GridLayoutManager) layout).getSpanCount());
        final int[] sides = across(position % columns, columns, gap);
        final boolean rtl = parent.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        outRect.set(rtl ? sides[1] : sides[0], (position >= columns) ? gap : 0, rtl ? sides[0] : sides[1], 0);
    }
}
