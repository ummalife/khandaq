package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewOutlineProvider;

/**
 * KHANDAQ (task 26): the progress ring of a circle (docs/VIDEO-MESSAGES.md sections 1 and 5), in {@code accent}, 3 wide,
 * from the top clockwise as it fills: a minute while it records, the length while it plays. Mirrored in no
 * direction: a ring fills the same way in both. It draws nothing at 0.
 */
final class CircleRingView extends View
{
    static final float STROKE_DP = 3f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private float share;

    CircleRingView(final Context context)
    {
        super(context);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStrokeWidth(STROKE_DP * context.getResources().getDisplayMetrics().density);
        // The accent of the theme comes with setColor (the tile's and the recording's restyle).
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setColor(final int color)
    {
        paint.setColor(color);
        invalidate();
    }

    /** How much of the ring shows, 0 to 1. */
    void setShare(final float value)
    {
        final float clamped = Math.max(0f, Math.min(1f, value));
        if (clamped != share)
        {
            share = clamped;
            invalidate();
        }
    }

    float share()
    {
        return share;
    }

    float strokeWidth()
    {
        return paint.getStrokeWidth();
    }

    @Override
    protected void onDraw(final Canvas canvas)
    {
        if (share <= 0f)
        {
            return;
        }
        final float half = paint.getStrokeWidth() / 2f;
        box.set(half, half, getWidth() - half, getHeight() - half);
        canvas.drawArc(box, -90f, 360f * share, false, paint);
    }

    /** An outline that cuts a view round: the circle's picture. */
    static final ViewOutlineProvider ROUND = new ViewOutlineProvider()
    {
        @Override
        public void getOutline(final View view, final Outline outline)
        {
            outline.setOval(0, 0, view.getWidth(), view.getHeight());
        }
    };
}
