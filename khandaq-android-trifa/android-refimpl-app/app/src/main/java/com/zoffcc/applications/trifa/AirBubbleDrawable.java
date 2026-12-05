package com.zoffcc.applications.trifa;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

/**
 * KHANDAQ (01.12.2026, #102): the ground of every bubble of a conversation (design/DESIGN.md, "Bubbles: the
 * conversation on every client"): a fill in the shape of four corner radii, given by the interface's start and end and
 * mirrored with it, each at most half of the bubble's height. While its message is chosen, or its menu is open, or it
 * is lit, as much of the selected fill stands in for the fill as {@link #setSelected} says. Neither a border nor a
 * shadow. The path and the colour are worked out when something changes, never while drawing.
 */
final class AirBubbleDrawable extends Drawable
{
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();
    /** As Path takes them: top left, top right, bottom right, bottom left, two each. */
    private final float[] radii = new float[8];
    private float topStart;
    private float topEnd;
    private float bottomEnd;
    private float bottomStart;
    private int fill = Color.TRANSPARENT;
    private int selectedFill = Color.TRANSPARENT;
    private float selected;
    private int alpha = 255;
    private boolean shaped;

    AirBubbleDrawable()
    {
        paint.setStyle(Paint.Style.FILL);
        colour();
    }

    /** The corners, in pixels, by the interface's start and end. */
    void setCorners(final float topStart, final float topEnd, final float bottomEnd, final float bottomStart)
    {
        if (this.topStart == topStart && this.topEnd == topEnd && this.bottomEnd == bottomEnd
            && this.bottomStart == bottomStart)
        {
            return;
        }
        this.topStart = topStart;
        this.topEnd = topEnd;
        this.bottomEnd = bottomEnd;
        this.bottomStart = bottomStart;
        reshape();
    }

    /** The fill at rest and the selected one. */
    void setFills(final int fill, final int selectedFill)
    {
        if (this.fill != fill || this.selectedFill != selectedFill)
        {
            this.fill = fill;
            this.selectedFill = selectedFill;
            colour();
            invalidateSelf();
        }
    }

    /** How much of the selected fill shows: 0 at rest, 1 chosen. */
    void setSelected(final float amount)
    {
        final float now = Math.max(0f, Math.min(1f, amount));
        if (selected != now)
        {
            selected = now;
            colour();
            invalidateSelf();
        }
    }

    float selected()
    {
        return selected;
    }

    /** The colour it draws now. */
    int color()
    {
        return paint.getColor();
    }

    /** The shape it draws, in its own bounds. Read only. */
    Path shape()
    {
        shapeUp();
        return path;
    }

    private void reshape()
    {
        shaped = false;
        invalidateSelf();
    }

    private void colour()
    {
        final int blend = selected <= 0f ? fill : selected >= 1f ? selectedFill
                                                                 : blend(fill, selectedFill, selected);
        paint.setColor(alpha == 255 ? blend : ColorUtils.setAlphaComponent(blend, Color.alpha(blend) * alpha / 255));
    }

    /** From nothing the selected fill comes in by its opacity alone: a transparent black would grey it on the way. */
    private static int blend(final int from, final int to, final float amount)
    {
        return ColorUtils.blendARGB(Color.alpha(from) == 0 ? ColorUtils.setAlphaComponent(to, 0) : from, to, amount);
    }

    private void shapeUp()
    {
        if (shaped)
        {
            return;
        }
        shaped = true;
        box.set(getBounds());
        final boolean mirrored = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        final float most = box.height() / 2f;
        put(0, Math.min(mirrored ? topEnd : topStart, most));
        put(2, Math.min(mirrored ? topStart : topEnd, most));
        put(4, Math.min(mirrored ? bottomStart : bottomEnd, most));
        put(6, Math.min(mirrored ? bottomEnd : bottomStart, most));
        path.reset();
        path.addRoundRect(box, radii, Path.Direction.CW);
    }

    private void put(final int at, final float radius)
    {
        radii[at] = radius;
        radii[at + 1] = radius;
    }

    /** The corners asked for, by the interface's start and end: top start, top end, bottom end, bottom start. */
    float[] corners()
    {
        return new float[]{topStart, topEnd, bottomEnd, bottomStart};
    }

    /** The radii it draws with, as Path takes them. */
    float[] radii()
    {
        shapeUp();
        return radii.clone();
    }

    /**
     * Adds to {@code out} what of the box between the four edges lies beside a shape of {@code radii}: the tips of its
     * corners. A round rectangle of four different corners neither clips nor leaves out with a smooth edge, so its tips
     * are drawn over.
     */
    static void addTips(final Path out, final float left, final float top, final float right, final float bottom,
                        final float[] radii)
    {
        tip(out, left, top, radii[0], 1f, 1f);
        tip(out, right, top, radii[2], -1f, 1f);
        tip(out, right, bottom, radii[4], -1f, -1f);
        tip(out, left, bottom, radii[6], 1f, -1f);
    }

    /** The corner at x, y, the shape lying {@code right} and {@code down} of it, between its tip and the round of it. */
    private static void tip(final Path out, final float x, final float y, final float radius, final float right,
                            final float down)
    {
        if (radius <= 0f)
        {
            return;
        }
        final float farX = x + right * 2f * radius;
        final float farY = y + down * 2f * radius;
        out.moveTo(x, y);
        out.lineTo(x + right * radius, y);
        // From the point on the horizontal side to the one on the vertical side.
        out.arcTo(Math.min(x, farX), Math.min(y, farY), Math.max(x, farX), Math.max(y, farY), down > 0f ? 270f : 90f,
                  right * down > 0f ? -90f : 90f, false);
        out.close();
    }

    @Override
    public void draw(@NonNull final Canvas canvas)
    {
        if (Color.alpha(paint.getColor()) == 0)
        {
            return;
        }
        shapeUp();
        canvas.drawPath(path, paint);
    }

    @Override
    protected void onBoundsChange(@NonNull final Rect bounds)
    {
        shaped = false;
    }

    @Override
    public boolean onLayoutDirectionChanged(final int layoutDirection)
    {
        reshape();
        return true;
    }

    @Override
    public void setAlpha(final int alpha)
    {
        if (this.alpha != alpha)
        {
            this.alpha = alpha;
            colour();
            invalidateSelf();
        }
    }

    @Override
    public int getAlpha()
    {
        return alpha;
    }

    @Override
    public void setColorFilter(@Nullable final ColorFilter colorFilter)
    {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity()
    {
        return PixelFormat.TRANSLUCENT;
    }
}
