package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.AnimationUtils;
import android.widget.LinearLayout;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;

/**
 * KHANDAQ (01.12.2026, #102): the row of a message in a conversation (design/DESIGN.md, "Bubbles: the conversation on
 * every client", Sides and width): the bubble and its reactions (inside it on the phones since the redesign v2, C03;
 * under it with a picture without a caption and a large emoji) at the end edge for ours and at the start edge for
 * theirs, in a column at most the text measure wide and centred past it, the author's tile before it in a group, level
 * with the bottom of the bubble, and the gap above it its run says. It has no ground.
 *
 * <p>In Select a tap anywhere in the row chooses its message. KHANDAQ (20.12.2026, C03 Select, as on iOS): while Select
 * lasts every row but a service line has its round mark at the start edge of the row, a ring, filled once its message
 * is picked, and theirs stand after it from the moment Select begins, so that a pick moves no bubble. Outside Select a
 * press acts on the bubble alone; a swipe to reply, which the list takes, on the whole row. It is the
 * layout_message_container the holders hang their listeners and the spoken sentence on, so it extends LinearLayout; it
 * measures and places its two children, the tile and the body, itself.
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
    private boolean choosing;
    private boolean checked;
    /** How far the round mark has come in: 0 none, 1 in its place with its room kept. */
    private float markShown;
    @Nullable
    private ValueAnimator markMotion;
    @Nullable
    private Drawable ring;
    @Nullable
    private Drawable disc;
    @Nullable
    private Drawable tick;

    private int column;
    private int margin;
    private int widest;
    private final Rect bubbleBox = new Rect();
    /** Where a touch goes that came down in the target of the "edited" mark; null for every other touch. */
    @Nullable
    private TouchDelegate markTarget;
    /** KHANDAQ (MSG-45): what a double tap on the message does (AirQuickReaction); null while it does nothing. */
    @Nullable
    private AirQuickReaction.Taps quickTaps;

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

    /** KHANDAQ (21.12.2026): a file under way in the row is drawn at once when the chat comes back (EntryRefresh). */
    @Override
    protected void onWindowVisibilityChanged(final int visibility)
    {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE)
        {
            EntryRefresh.windowShown(this);
        }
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

    /** The message itself: its bubble and the reactions under it, not the gap above it; null for a row without one. */
    @Nullable
    View message()
    {
        if (body == null)
        {
            findParts();
        }
        return body;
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

    /** Chosen in Select: its round mark is filled. It moves nothing: the room of the mark is Select's. */
    void setChecked(final boolean checked)
    {
        if (this.checked != checked)
        {
            this.checked = checked;
            invalidate();
        }
    }

    boolean isChecked()
    {
        return checked;
    }

    /**
     * Select begins or ends. While it lasts every row but a service line keeps the room of the round mark at its start
     * edge, picked or not: theirs stand after it, and ours is never so wide that it runs under it. The room comes and
     * goes once, in the layout time, the bubble of theirs moving aside with it and the mark coming in from the edge; at
     * once with reduced motion and in a row that is not on the screen.
     */
    void setChoosing(final boolean choosing)
    {
        if (this.choosing == choosing)
        {
            return;
        }
        this.choosing = choosing;
        if (markMotion != null)
        {
            markMotion.cancel();
            markMotion = null;
        }
        final float target = choosing ? 1f : 0f;
        if (AirUi.reducedMotion() || !isAttachedToWindow() || !isLaidOut())
        {
            markShown = target;
        }
        else
        {
            final ValueAnimator motion = ValueAnimator.ofFloat(markShown, target);
            motion.setDuration(getResources().getInteger(R.integer.kq_dur_layout));
            motion.setInterpolator(AnimationUtils.loadInterpolator(getContext(), R.interpolator.kq_ease_standard));
            motion.addUpdateListener(at -> {
                markShown = (float) at.getAnimatedValue();
                invalidate();
            });
            markMotion = motion;
            motion.start();
        }
        requestLayout();
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow()
    {
        // A row off the screen is where Select left it.
        if (markMotion != null)
        {
            markMotion.cancel();
            markMotion = null;
        }
        markShown = choosing ? 1f : 0f;
        // KHANDAQ (MSG-45): a tap held for a double tap opens nothing once its row is off the screen.
        if (quickTaps != null)
        {
            quickTaps.forget(this);
        }
        super.onDetachedFromWindow();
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

    /** The round mark is the list's (CNT-07): a badge wide. */
    private int checkSize()
    {
        return getResources().getDimensionPixelSize(R.dimen.kq_size_badge);
    }

    /** The room the round mark keeps at the start edge while Select lasts, on every row but a service line. */
    private int checkRoom()
    {
        return choosing && side != Side.CENTER ? markRoom() : 0;
    }

    /** The mark and the gap after it, as the list moves its rows aside for its marks. */
    private int markRoom()
    {
        return checkSize() + getResources().getDimensionPixelSize(R.dimen.kq_space_12);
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

    // ---- the round mark ----

    @Override
    protected void dispatchDraw(final Canvas canvas)
    {
        super.dispatchDraw(canvas);
        if (markShown <= 0f || side == Side.CENTER || bubbleBox.isEmpty())
        {
            return;
        }
        final int size = checkSize();
        final int columnLeft = (getWidth() - column) / 2;
        // It comes in from the start edge with its room, and goes out so.
        final int away = Math.round((1f - markShown) * markRoom());
        final int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? columnLeft + column - margin - size + away
                                                                      : columnLeft + margin - away;
        final int top = bubbleBox.top + (bubbleBox.height() - size) / 2;
        final int alpha = Math.round(255f * markShown);
        drawMark(canvas, ground(), left, top, size, alpha);
        if (checked)
        {
            drawMark(canvas, tick(), left, top, size, alpha);
        }
    }

    private static void drawMark(final Canvas canvas, @Nullable final Drawable mark, final int left, final int top,
                                 final int size, final int alpha)
    {
        if (mark != null)
        {
            mark.setBounds(left, top, left + size, top + size);
            mark.setAlpha(alpha);
            mark.draw(canvas);
        }
    }

    /** The ground of the mark: the ring, or switch-on once picked, as the list's and the forward picker's are. */
    private Drawable ground()
    {
        if (checked)
        {
            if (disc == null)
            {
                disc = AirUi.roundCheckGround(getContext(), true);
            }
            return disc;
        }
        if (ring == null)
        {
            ring = AirUi.roundCheckGround(getContext(), false);
        }
        return ring;
    }

    @Nullable
    private Drawable tick()
    {
        if (tick == null)
        {
            final Drawable icon = ContextCompat.getDrawable(getContext(), R.drawable.kq_ic_check);
            if (icon != null)
            {
                tick = DrawableCompat.wrap(icon.mutate());
                DrawableCompat.setTintList(tick, AirUi.roundCheckInk(getContext()));
            }
        }
        return tick;
    }

    /** While the room of the mark comes or goes, the bubble of theirs and its tile are drawn on their way to it. */
    @Override
    protected boolean drawChild(final Canvas canvas, final View child, final long drawingTime)
    {
        final float shift = shift();
        if (shift == 0f)
        {
            return super.drawChild(canvas, child, drawingTime);
        }
        final int saved = canvas.save();
        canvas.translate(shift, 0f);
        final boolean more = super.drawChild(canvas, child, drawingTime);
        canvas.restoreToCount(saved);
        return more;
    }

    /** How far from their place the bubble of theirs and its tile are drawn: they stand there at once. */
    private float shift()
    {
        if (side != Side.START)
        {
            return 0f;
        }
        final float away = (markShown - (choosing ? 1f : 0f)) * markRoom();
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -away : away;
    }

    // ---- what TalkBack hears ----

    @Override
    public void onInitializeAccessibilityNodeInfo(final AccessibilityNodeInfo info)
    {
        super.onInitializeAccessibilityNodeInfo(info);
        if (choosing && side != Side.CENTER)
        {
            // As a chat chosen in the list (CNT-07): checkable, and checked once picked; the bar of Select says how
            // many are picked ("Selected: 2"), a polite live region.
            info.setCheckable(true);
            info.setChecked(checked);
        }
        // KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 2.6): the double-tap reaction, the first action of the
        // message, in place of the gesture a screen reader takes for its own.
        AirQuickReaction.addAction(this, info);
    }

    @Override
    public boolean performAccessibilityAction(final int action, @Nullable final Bundle arguments)
    {
        return AirQuickReaction.performAction(this, action) || super.performAccessibilityAction(action, arguments);
    }

    // ---- the double tap ----

    /** KHANDAQ (MSG-45): what a double tap on the message does from now on; null for nothing. */
    void setQuickTaps(@Nullable final AirQuickReaction.Taps taps)
    {
        if ((quickTaps != null) && (quickTaps != taps))
        {
            quickTaps.forget(this);
        }
        quickTaps = taps;
    }

    @Nullable
    AirQuickReaction.Taps quickTaps()
    {
        return quickTaps;
    }

    // ---- the press ----

    /**
     * KHANDAQ (inbox #185): a touch that comes down in the target of the "edited" mark is the mark's until it lifts
     * (AirEditHistory.targetAt). The row hands it over itself: the words around the mark take every touch on them, so a
     * delegate of the row (View.setTouchDelegate), asked after its children, would never hear of it. In Select a tap
     * there chooses the message, as anywhere in the row.
     */
    @Override
    public boolean dispatchTouchEvent(final MotionEvent event)
    {
        // KHANDAQ (MSG-45): the double tap sees every touch first; the lift of a tap it holds reaches the parts as a
        // cancel (AirQuickReaction.Taps.observe).
        final MotionEvent seen = (quickTaps == null) ? event : quickTaps.observe(this, event);
        try
        {
            return dispatchSeen(seen);
        }
        finally
        {
            if (seen != event)
            {
                seen.recycle();
            }
        }
    }

    private boolean dispatchSeen(final MotionEvent event)
    {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
        {
            markTarget = AirBubbles.choosing(getContext())
                         ? null : AirEditHistory.targetAt(this, (int) event.getX(), (int) event.getY());
        }
        if (markTarget == null)
        {
            return super.dispatchTouchEvent(event);
        }
        // A copy: the delegate moves the event it is given to the middle of the mark.
        final MotionEvent handed = MotionEvent.obtain(event);
        try
        {
            return markTarget.onTouchEvent(handed);
        }
        finally
        {
            handed.recycle();
        }
    }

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
