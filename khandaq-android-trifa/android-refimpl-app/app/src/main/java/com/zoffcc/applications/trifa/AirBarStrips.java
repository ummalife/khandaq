package com.zoffcc.applications.trifa;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (redesign v2, C02): the ground of a view of the main screen that fits the system windows (its root, or
 * AppCompat's frame around it), edge to edge (Android 16 for an app that targets it, where Window.setStatusBarColor
 * and setNavigationBarColor paint nothing). The one given the bars takes them as its padding: the strip under the
 * status bar at the top and the strip under the navigation bar at the bottom, where only its ground shows: the top
 * strip takes the colour of the bar under it, the rest the colour of what stands over the navigation bar (the tab bar or
 * the page). Before edge to edge the window keeps the bars out of both, which then have no such padding, and the
 * window's own colours paint them. KHANDAQ (task 56, level 4): the content frame of a page (AirScreenActivity) takes
 * it too on a person's bars, the status bar on the bar of its header and the rest on its ground.
 */
final class AirBarStrips extends Drawable
{
    private final View host;
    private final Paint top = new Paint();
    private final Paint bottom = new Paint();

    AirBarStrips(@NonNull final View host, @ColorInt final int statusBar, @ColorInt final int navigationBar)
    {
        this.host = host;
        top.setStyle(Paint.Style.FILL);
        bottom.setStyle(Paint.Style.FILL);
        top.setColor(statusBar);
        bottom.setColor(navigationBar);
    }

    /** The colours of the two strips; a change draws them again. */
    void setColours(@ColorInt final int statusBar, @ColorInt final int navigationBar)
    {
        if (top.getColor() == statusBar && bottom.getColor() == navigationBar)
        {
            return;
        }
        top.setColor(statusBar);
        bottom.setColor(navigationBar);
        invalidateSelf();
    }

    @ColorInt
    int statusBar()
    {
        return top.getColor();
    }

    @ColorInt
    int navigationBar()
    {
        return bottom.getColor();
    }

    @Override
    public void draw(@NonNull final Canvas canvas)
    {
        final Rect bounds = getBounds();
        // The padding the root takes for the status bar, read as it is drawn: a turn of the phone changes it.
        final int split = Math.min(bounds.bottom, bounds.top + Math.max(0, host.getPaddingTop()));
        if (split > bounds.top)
        {
            canvas.drawRect(bounds.left, bounds.top, bounds.right, split, top);
        }
        if (bounds.bottom > split)
        {
            canvas.drawRect(bounds.left, split, bounds.right, bounds.bottom, bottom);
        }
    }

    @Override
    public void setAlpha(final int alpha)
    {
        top.setAlpha(alpha);
        bottom.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable final ColorFilter colorFilter)
    {
        top.setColorFilter(colorFilter);
        bottom.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity()
    {
        return PixelFormat.OPAQUE;
    }
}
