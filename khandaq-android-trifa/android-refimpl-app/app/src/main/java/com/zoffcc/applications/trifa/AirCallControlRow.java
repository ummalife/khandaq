package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (redesign v2, C07): the control row of the call screen, its shown controls in columns of the same width:
 * all of them in one row, or two to a row when the words of large text need it (AirCallStage.controlsInTwoRows,
 * applied by AirCallStageController). The controls keep their order, the reading order of TalkBack too, and start at
 * the right in a right-to-left language.
 */
public final class AirCallControlRow extends ViewGroup
{
    /** 0: every shown control in one row; else so many to a row. */
    private int columns = 0;
    /** Between two rows, px; the controller gives the kit's. */
    private int rowGap = 0;

    public AirCallControlRow(final Context context)
    {
        this(context, null);
    }

    public AirCallControlRow(final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
    }

    void setRowGap(final int rowGap)
    {
        final int wanted = Math.max(0, rowGap);
        if (wanted != this.rowGap)
        {
            this.rowGap = wanted;
            requestLayout();
        }
    }

    /** So many controls to a row, 0 for all in one; lays the row out again only when it changes. */
    void setColumns(final int columns)
    {
        final int wanted = Math.max(0, columns);
        if (wanted != this.columns)
        {
            this.columns = wanted;
            requestLayout();
        }
    }

    int columns()
    {
        return columns;
    }

    private int shownCount()
    {
        int shown = 0;
        for (int i = 0; i < getChildCount(); i++)
        {
            if (getChildAt(i).getVisibility() != View.GONE)
            {
                shown++;
            }
        }
        return shown;
    }

    private int columnsFor(final int shown)
    {
        return (columns <= 0) ? Math.max(1, shown) : Math.max(1, Math.min(columns, shown));
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int inner = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        final int shown = shownCount();
        final int perRow = columnsFor(shown);
        final int cell = inner / perRow;
        int height = getPaddingTop() + getPaddingBottom();
        int rowHeight = 0;
        int index = 0;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            if (child.getVisibility() == View.GONE)
            {
                continue;
            }
            final MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            final int childWidth = Math.max(0, cell - lp.leftMargin - lp.rightMargin);
            child.measure(MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                          getChildMeasureSpec(heightMeasureSpec, getPaddingTop() + getPaddingBottom()
                                                                 + lp.topMargin + lp.bottomMargin,
                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin);
            index++;
            if ((index % perRow == 0) || (index == shown))
            {
                height += rowHeight + ((index > perRow) ? rowGap : 0);
                rowHeight = 0;
            }
        }
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        final int width = r - l;
        final int inner = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        final int shown = shownCount();
        final int perRow = columnsFor(shown);
        final int cell = inner / perRow;
        final boolean rtl = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int top = getPaddingTop();
        int rowHeight = 0;
        int index = 0;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            if (child.getVisibility() == View.GONE)
            {
                continue;
            }
            final MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            final int column = index % perRow;
            if ((column == 0) && (index > 0))
            {
                top += rowHeight + rowGap;
                rowHeight = 0;
            }
            final int cellLeft = rtl ? (width - getPaddingRight() - (column + 1) * cell)
                                     : (getPaddingLeft() + column * cell);
            final int left = cellLeft + lp.leftMargin;
            final int childTop = top + lp.topMargin;
            child.layout(left, childTop, left + child.getMeasuredWidth(), childTop + child.getMeasuredHeight());
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin);
            index++;
        }
    }

    @Override
    public LayoutParams generateLayoutParams(final AttributeSet attrs)
    {
        return new MarginLayoutParams(getContext(), attrs);
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams()
    {
        return new MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected LayoutParams generateLayoutParams(final LayoutParams p)
    {
        return (p instanceof MarginLayoutParams) ? new MarginLayoutParams((MarginLayoutParams) p)
                                                 : new MarginLayoutParams(p);
    }

    @Override
    protected boolean checkLayoutParams(final LayoutParams p)
    {
        return p instanceof MarginLayoutParams;
    }

    @Override
    public boolean shouldDelayChildPressedState()
    {
        return false;
    }
}
