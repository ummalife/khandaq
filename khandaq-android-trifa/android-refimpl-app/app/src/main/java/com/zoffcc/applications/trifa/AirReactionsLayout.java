package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (01.12.2026, #102): the reactions under a bubble (design/DESIGN.md, "Bubbles: the conversation on every
 * client", Replies, forwards, reactions): chips 4 apart, wrapping within the width the row gives them, the widest
 * bubble's; each line starts at the start edge for theirs and ends at the end edge for ours. It takes the width its
 * lines need, so the row stands it at the bubble's own edge.
 *
 * <p>KHANDAQ (redesign v2, C03): on the phones the chips stand inside the bubble, one more piece of its meta before the
 * time (AirEntryMetaLayout.adoptReactions), as the kit's .km-heart; there a chip that holds no reaction of ours is on
 * field-fill (the kit's subtle), which the bubble's own colour would hide ({@link #setInside}).
 */
public class AirReactionsLayout extends ViewGroup
{
    private boolean atEnd;
    /** Inside a bubble (AirEntryMetaLayout), not under it. */
    private boolean inside;
    /** The height of the last line of chips, as measured: the meta centres it on the line of the time. */
    private int lastLine;

    public AirReactionsLayout(final Context context)
    {
        super(context);
    }

    public AirReactionsLayout(final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
    }

    public AirReactionsLayout(final Context context, @Nullable final AttributeSet attrs, final int defStyleAttr)
    {
        super(context, attrs, defStyleAttr);
    }

    /** Ours end at the end edge, theirs start at the start edge. */
    void setAtEnd(final boolean atEnd)
    {
        if (this.atEnd != atEnd)
        {
            this.atEnd = atEnd;
            requestLayout();
        }
    }

    /**
     * Inside a bubble or under it: a chip that holds no reaction of ours is on field-fill inside and on the colour of
     * their bubbles under it; one that holds ours keeps the tint (AirTranscript.styleReactionChip).
     */
    void setInside(final boolean inside)
    {
        if (this.inside != inside)
        {
            this.inside = inside;
            for (int i = 0; i < getChildCount(); i++)
            {
                ground(getChildAt(i));
            }
        }
    }

    boolean inside()
    {
        return inside;
    }

    /** The height of the last line of chips, as last measured; 0 with none. */
    int lastLineHeight()
    {
        return lastLine;
    }

    @Override
    public void onViewAdded(final View child)
    {
        super.onViewAdded(child);
        ground(child);
    }

    /** The ground of a chip of theirs where the chips stand; ours keep theirs. */
    private void ground(final View chip)
    {
        final Object own = chip.getTag(R.id.air_reaction_own);
        if (!(own instanceof Boolean) || (Boolean) own)
        {
            return;
        }
        chip.setBackgroundResource(inside ? R.drawable.air_bg_reaction_inside : R.drawable.air_bg_reaction);
    }

    private int gap()
    {
        return getResources().getDimensionPixelSize(R.dimen.kq_space_4);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final int mode = MeasureSpec.getMode(widthMeasureSpec);
        final int room = mode == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE / 2 : MeasureSpec.getSize(widthMeasureSpec);
        final int chipWidth = MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST);
        final int chipHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        final int gap = gap();
        int widest = 0;
        int width = 0;
        int height = 0;
        int line = 0;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View chip = getChildAt(i);
            if (chip.getVisibility() == GONE)
            {
                continue;
            }
            chip.measure(chipWidth, chipHeight);
            if (width > 0 && width + gap + chip.getMeasuredWidth() > room)
            {
                height += line + gap;
                width = 0;
                line = 0;
            }
            width += (width > 0 ? gap : 0) + chip.getMeasuredWidth();
            widest = Math.max(widest, width);
            line = Math.max(line, chip.getMeasuredHeight());
        }
        lastLine = line;
        setMeasuredDimension(resolveSize(widest, widthMeasureSpec), resolveSize(height + line, heightMeasureSpec));
    }

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        final int room = r - l;
        final int gap = gap();
        int top = 0;
        int from = 0;
        while (from < getChildCount())
        {
            // A line: the chips [from, to) and what they take.
            int to = from;
            int width = 0;
            int height = 0;
            for (; to < getChildCount(); to++)
            {
                final View chip = getChildAt(to);
                if (chip.getVisibility() == GONE)
                {
                    continue;
                }
                if (width > 0 && width + gap + chip.getMeasuredWidth() > room)
                {
                    break;
                }
                width += (width > 0 ? gap : 0) + chip.getMeasuredWidth();
                height = Math.max(height, chip.getMeasuredHeight());
            }
            placeLine(from, to, atEnd ? room - width : 0, top, height, room, gap);
            if (height > 0)
            {
                top += height + gap;
            }
            from = to;
        }
    }

    /** The chips [from, to) one after another from {@code start}, {@code room} wide in the reading direction. */
    private void placeLine(final int from, final int to, final int start, final int top, final int height,
                           final int room, final int gap)
    {
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int at = start;
        for (int i = from; i < to; i++)
        {
            final View chip = getChildAt(i);
            if (chip.getVisibility() == GONE)
            {
                continue;
            }
            final int width = chip.getMeasuredWidth();
            final int left = rtl ? room - at - width : at;
            final int y = top + (height - chip.getMeasuredHeight()) / 2;
            chip.layout(left, y, left + width, y + chip.getMeasuredHeight());
            at += width + gap;
        }
    }
}
