package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.LinearLayout;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.drawable.DrawableCompat;

/**
 * KHANDAQ (01.12.2026, #102): the row of a message in a conversation (design/DESIGN.md, "Bubbles: the conversation on
 * every client", Sides and width): the bubble and its reactions (inside it on the phones since the redesign v2, C03;
 * under it with a picture without a caption and a large emoji) at the end edge for ours and at the start edge for
 * theirs, in a column at most the text measure wide and centred past it, the author's tile before it in a group, level
 * with the bottom of the bubble, and the gap above it its run says. It has no ground.
 *
 * <p>In Select a tap anywhere in the row chooses its message, and a chosen one has its check mark at the start edge of
 * the row, theirs after it. Outside Select a press acts on the bubble alone; a swipe to reply, which the list takes, on
 * the whole row. It is the layout_message_container the holders hang their listeners and the spoken sentence on, so it
 * extends LinearLayout; it measures and places its two children, the tile and the body, itself.
 */
public class AirBubbleRow extends LinearLayout
{
    /** Where the bubble stands in the column. */
    enum Side
    {
        /** Theirs. */
        START,
        /** Ours. */
        END,
        /** A service line, which has no side. */
        CENTER
    }

    @Nullable
    private View tile;
    @Nullable
    private View body;
    @Nullable
    private AirBubbleLayout bubble;
    @Nullable
    private AirReactionsLayout reactions;
    private Side side = Side.START;
    private int gapAbove;
    private boolean checked;
    @Nullable
    private Drawable check;

    private int column;
    private int margin;
    private int widest;
    private final Rect bubbleBox = new Rect();

    public AirBubbleRow(final Context context)
    {
        super(context);
    }

    public AirBubbleRow(final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
    }

    public AirBubbleRow(final Context context, @Nullable final AttributeSet attrs, final int defStyleAttr)
    {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onFinishInflate()
    {
        super.onFinishInflate();
        findParts();
    }

    private void findParts()
    {
        tile = null;
        body = null;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            if (child instanceof AirTileView)
            {
                tile = child;
            }
            else if (body == null && child instanceof ViewGroup)
            {
                body = child;
            }
        }
        bubble = bubbleIn(body);
        final View under = body == null ? null : body.findViewById(R.id.reactions_row);
        reactions = under instanceof AirReactionsLayout ? (AirReactionsLayout) under : null;
        // KHANDAQ (redesign v2, C03): on the phones the reactions stand inside the bubble, in its meta, while the meta
        // stands by the body; the meta hands them back here, under the bubble, with a picture without a caption and
        // under a large emoji.
        final AirEntryMetaLayout meta = metaIn(bubble);
        if (meta != null && reactions != null)
        {
            meta.adoptReactions(reactions);
        }
        placeUnder();
    }

    /** The meta of the bubble's message (air_entry_frame), the first found; null in a bubble without one. */
    @Nullable
    private static AirEntryMetaLayout metaIn(@Nullable final View view)
    {
        if (view instanceof AirEntryMetaLayout)
        {
            return (AirEntryMetaLayout) view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final AirEntryMetaLayout found = metaIn(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    @Nullable
    private static AirBubbleLayout bubbleIn(@Nullable final View view)
    {
        if (view instanceof AirBubbleLayout)
        {
            return (AirBubbleLayout) view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final AirBubbleLayout found = bubbleIn(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** The bubble of the row; null only for a row that has none. */
    @Nullable
    AirBubbleLayout bubble()
    {
        if (bubble == null)
        {
            findParts();
        }
        return bubble;
    }

    /** The row of a message of the conversation; null for any other row. */
    @Nullable
    static AirBubbleRow of(@Nullable final View itemView)
    {
        final View row = itemView == null ? null : itemView.findViewById(R.id.layout_message_container);
        return row instanceof AirBubbleRow ? (AirBubbleRow) row : null;
    }

    void setSide(final Side side)
    {
        if (this.side != side)
        {
            this.side = side;
            placeUnder();
            requestLayout();
        }
    }

    /**
     * The reactions under the bubble stand at its side. Parts found after the side was set, as in a row built in code
     * before it is measured, are placed when they are found.
     */
    private void placeUnder()
    {
        if (body instanceof LinearLayout)
        {
            ((LinearLayout) body).setGravity(gravityOf(side));
        }
        if (reactions != null)
        {
            reactions.setAtEnd(side == Side.END);
        }
    }

    Side side()
    {
        return side;
    }

    private static int gravityOf(final Side side)
    {
        return side == Side.END ? android.view.Gravity.END
                                : side == Side.CENTER ? android.view.Gravity.CENTER_HORIZONTAL : android.view.Gravity.START;
    }

    void setGapAbove(final int gap)
    {
        if (gapAbove != gap)
        {
            gapAbove = gap;
            requestLayout();
        }
    }

    /** Chosen in Select: its check mark at the start edge of the row. */
    void setChecked(final boolean checked)
    {
        if (this.checked != checked)
        {
            this.checked = checked;
            requestLayout();
            invalidate();
        }
    }

    boolean isChecked()
    {
        return checked;
    }

    /**
     * The message of {@code key} comes in, or stands in its place ({@link AirTranscript#applyArrival}): its bubble with
     * what is under it, and its tile with it unless the tile came from the bubble above, which only changes its place.
     */
    void arrive(final long key, final boolean tileToo)
    {
        if (body == null)
        {
            findParts();
        }
        AirTranscript.applyArrival(body, key);
        AirTranscript.applyArrival(tile, tileToo ? key : AirArrival.NONE);
    }

    // ---- measuring ----

    /** The widest a plate in the middle of a log {@code log} wide may be: as the widest bubble beside nothing. */
    static int widestIn(final Resources res, final int log)
    {
        return widestIn(res, AirBubbleWidth.column(log), res.getDimensionPixelSize(R.dimen.air_bubble_margin), 0);
    }

    /** The widest the bubble may be, its reactions too. */
    static int widestIn(final Resources res, final int column, final int margin, final int beside)
    {
        final float density = res.getDisplayMetrics().density;
        final int measure = AirBubbleWidth.inProportion(
                res.getDimensionPixelSize(R.dimen.kq_size_bubble_measure),
                KqType.messagePx(res, KqInterfaceSize.systemPx(res, R.dimen.kq_text_body) * AirTranscript.textFactor()),
                AirBubbleWidth.DEFAULT_MESSAGE_SIZE_DP * density);
        // Message text and the conversation's layout are at the system's text scale, not the interface size.
        return AirBubbleWidth.widest(column, margin, beside, measure, KqInterfaceSize.systemScale(res));
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        if (body == null)
        {
            findParts();
        }
        final Resources res = getResources();
        final int log = MeasureSpec.getSize(widthMeasureSpec);
        column = AirBubbleWidth.column(log);
        margin = res.getDimensionPixelSize(R.dimen.air_bubble_margin);
        widest = widestIn(res, column, margin, checkRoom() + AirTranscript.authorTileRoom(tile));
        int height = gapAbove;
        if (body != null && body.getVisibility() != GONE)
        {
            body.measure(MeasureSpec.makeMeasureSpec(widest, MeasureSpec.AT_MOST),
                         MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            height += body.getMeasuredHeight();
        }
        if (tile != null && tile.getVisibility() != GONE)
        {
            final ViewGroup.LayoutParams params = tile.getLayoutParams();
            tile.measure(MeasureSpec.makeMeasureSpec(Math.max(0, params.width), MeasureSpec.EXACTLY),
                         MeasureSpec.makeMeasureSpec(Math.max(0, params.height), MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(log, resolveSize(height, heightMeasureSpec));
    }

    private int checkSize()
    {
        return getResources().getDimensionPixelSize(R.dimen.kq_size_icon);
    }

    /** The room the check mark takes before a bubble that stands at the start edge. */
    private int checkRoom()
    {
        return checked && side == Side.START ? checkSize() + getResources().getDimensionPixelSize(R.dimen.kq_space_8) : 0;
    }

    // ---- placing ----

    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        bubbleBox.setEmpty();
        if (body == null || body.getVisibility() == GONE)
        {
            return;
        }
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        final int columnLeft = (r - l - column) / 2;
        final int bodyWidth = body.getMeasuredWidth();
        final int tileStart = margin + checkRoom();
        final int start;
        switch (side)
        {
            case END:
                start = column - margin - bodyWidth;
                break;
            case CENTER:
                start = (column - bodyWidth) / 2;
                break;
            case START:
            default:
                start = tileStart + AirTranscript.authorTileRoom(tile);
                break;
        }
        final int left = columnLeft + (rtl ? column - start - bodyWidth : start);
        body.layout(left, gapAbove, left + bodyWidth, gapAbove + body.getMeasuredHeight());
        boxOfBubble();
        if (tile != null && tile.getVisibility() != GONE)
        {
            // Its bottom level with the bottom of the bubble, never with the reactions under it.
            final int tileWidth = tile.getMeasuredWidth();
            final int tileLeft = columnLeft + (rtl ? column - tileStart - tileWidth : tileStart);
            tile.layout(tileLeft, bubbleBox.bottom - tile.getMeasuredHeight(), tileLeft + tileWidth, bubbleBox.bottom);
        }
    }

    private void boxOfBubble()
    {
        final AirBubbleLayout shown = bubble();
        if (shown == null)
        {
            bubbleBox.set(body.getLeft(), body.getTop(), body.getRight(), body.getBottom());
            return;
        }
        int x = 0;
        int y = 0;
        View at = shown;
        while (at != null && at != this)
        {
            x += at.getLeft();
            y += at.getTop();
            final ViewParent parent = at.getParent();
            at = parent instanceof View ? (View) parent : null;
        }
        bubbleBox.set(x, y, x + shown.getWidth(), y + shown.getHeight());
    }

    /** Where the bubble stands in the row. Read only. */
    Rect bubbleBox()
    {
        return bubbleBox;
    }

    // ---- the check mark ----

    @Override
    protected void dispatchDraw(final Canvas canvas)
    {
        super.dispatchDraw(canvas);
        if (!checked)
        {
            return;
        }
        final Drawable mark = check();
        if (mark == null)
        {
            return;
        }
        final int size = checkSize();
        final int columnLeft = (getWidth() - column) / 2;
        final int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? columnLeft + column - margin - size
                                                                      : columnLeft + margin;
        final int top = bubbleBox.top + (bubbleBox.height() - size) / 2;
        mark.setBounds(left, top, left + size, top + size);
        mark.draw(canvas);
    }

    @Nullable
    private Drawable check()
    {
        if (check == null)
        {
            final Drawable icon = AppCompatResources.getDrawable(getContext(), R.drawable.kq_ic_check);
            if (icon != null)
            {
                check = DrawableCompat.wrap(icon.mutate());
                DrawableCompat.setTint(check, AirUi.color(getContext(), R.color.kq_ink));
            }
        }
        return check;
    }

    // ---- the press ----

    /** In Select a tap anywhere in the row chooses its message: no link, quote, reaction or Play in it takes the tap. */
    @Override
    public boolean onInterceptTouchEvent(final MotionEvent event)
    {
        return AirBubbles.choosing(getContext()) || super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(final MotionEvent event)
    {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && !AirBubbles.choosing(getContext())
            && !bubbleBox.contains((int) event.getX(), (int) event.getY()))
        {
            return false;
        }
        return super.onTouchEvent(event);
    }

    // ---- what the rows of the transcript gave their views ----

    @Override
    public void setPadding(final int left, final int top, final int right, final int bottom)
    {
        // The margins are the row's own.
    }

    @Override
    public void setPaddingRelative(final int start, final int top, final int end, final int bottom)
    {
        // The margins are the row's own.
    }

    @Override
    @SuppressWarnings("deprecation")
    public void setBackgroundDrawable(@Nullable final Drawable background)
    {
        // A row has no ground.
    }
}
