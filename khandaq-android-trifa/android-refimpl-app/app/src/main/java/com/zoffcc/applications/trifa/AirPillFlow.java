package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C02; DIFFS.md W3, main's decision 17.12.2026): the filter tabs of the list as the kit lays them
 * out. While they fit they stand in one row across the width, the first at its start and the last at its end, the
 * spare width shared between them, as they did. With the phone's largest text they take as many rows as they need,
 * none cut and none scrolled out of sight, each row spread to its ends the same way, a row of one at its start
 * (the kit's "Requests 1" on a second row). At least 8 apart; mirrored right to left.
 */
final class AirPillFlow extends ViewGroup
{
    private final int gap;

    AirPillFlow(@NonNull final Context context)
    {
        this(context, null);
    }

    public AirPillFlow(@NonNull final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
        gap = context.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
    }

    /**
     * Where each of {@code widths} starts from the start edge of a {@code room} wide, row by row, {@code gap} apart at
     * least: {[row, x], ...}. A row spreads its pieces to its ends; a row of one stands at the start.
     */
    @NonNull
    static int[][] places(@NonNull final int[] widths, final int room, final int gap)
    {
        final int[][] out = new int[widths.length][2];
        int row = 0;
        int first = 0;
        while (first < widths.length)
        {
            int last = first;
            int used = widths[first];
            while (last + 1 < widths.length && used + gap + widths[last + 1] <= room)
            {
                last++;
                used += gap + widths[last];
            }
            final int count = last - first + 1;
            int sum = 0;
            for (int i = first; i <= last; i++)
            {
                sum += widths[i];
            }
            final int spare = count > 1 ? Math.max(0, room - sum) : 0;
            int x = 0;
            for (int i = first; i <= last; i++)
            {
                out[i][0] = row;
                // The spare width shared between the pieces, its remainder to the first gaps.
                out[i][1] = x;
                if (count > 1)
                {
                    final int k = i - first;
                    x += widths[i] + Math.max(gap, spare / (count - 1) + (k < spare % (count - 1) ? 1 : 0));
                }
            }
            first = last + 1;
            row++;
        }
        return out;
    }

    private int[] measuredWidths()
    {
        final int[] widths = new int[getChildCount()];
        for (int i = 0; i < widths.length; i++)
        {
            final View child = getChildAt(i);
            widths[i] = child.getVisibility() == GONE ? 0 : child.getMeasuredWidth();
        }
        return widths;
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final int sides = getPaddingLeft() + getPaddingRight();
        final boolean unbounded = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED;
        final int room = unbounded ? Integer.MAX_VALUE / 2 : Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - sides);
        // Each as its layout params ask, a tab at most the row's width.
        for (int i = 0; i < getChildCount(); i++)
        {
            measureChild(getChildAt(i), widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        }
        final int[] widths = measuredWidths();
        final int[][] places = places(widths, room, gap);
        final int[] rowHeights = rowHeights(places);
        int height = getPaddingTop() + getPaddingBottom();
        for (final int rowHeight : rowHeights)
        {
            height += rowHeight;
        }
        int natural = sides;
        for (int i = 0; i < widths.length; i++)
        {
            natural += widths[i] + (i > 0 ? gap : 0);
        }
        setMeasuredDimension(unbounded ? natural : MeasureSpec.getSize(widthMeasureSpec),
                             resolveSize(height, heightMeasureSpec));
    }

    private int[] rowHeights(final int[][] places)
    {
        final int rows = places.length == 0 ? 0 : places[places.length - 1][0] + 1;
        final int[] heights = new int[rows];
        for (int i = 0; i < places.length; i++)
        {
            final View child = getChildAt(i);
            if (child.getVisibility() != GONE)
            {
                heights[places[i][0]] = Math.max(heights[places[i][0]], child.getMeasuredHeight());
            }
        }
        return heights;
    }

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        final int room = getWidth() - getPaddingLeft() - getPaddingRight();
        final int[][] places = places(measuredWidths(), room, gap);
        final int[] rowHeights = rowHeights(places);
        final int[] rowTops = new int[rowHeights.length];
        for (int row = 1; row < rowTops.length; row++)
        {
            rowTops[row] = rowTops[row - 1] + rowHeights[row - 1];
        }
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            if (child.getVisibility() == GONE)
            {
                continue;
            }
            final int w = child.getMeasuredWidth();
            final int h = child.getMeasuredHeight();
            final int x = places[i][1];
            final int left = rtl ? getPaddingLeft() + room - x - w : getPaddingLeft() + x;
            // Centred in the height of its row.
            final int top = getPaddingTop() + rowTops[places[i][0]] + (rowHeights[places[i][0]] - h) / 2;
            child.layout(left, top, left + w, top + h);
        }
    }
}
