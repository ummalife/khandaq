package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C08): the kit's id-focus over the camera of Scan QR: the four corners of a rounded square,
 * 9% in from each side of the window, each corner reaching 22% of the square's side, in the fixed white of what is
 * drawn over media. A picture only: TalkBack leaves it out (the hint under the window says what to do).
 */
final class AirScanFocusView extends View
{
    /** How far in from each side of the window the square stands (the kit's inset 9%). */
    static final float INSET = 0.09f;
    /** How far each corner reaches along a side of the square (the kit's clip at 22%). */
    static final float CORNER = 0.22f;

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF square = new RectF();
    private final float radius;

    public AirScanFocusView(final Context context)
    {
        this(context, null);
    }

    public AirScanFocusView(final Context context, final AttributeSet attrs)
    {
        super(context, attrs);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(getResources().getDimension(R.dimen.air_scan_focus_stroke));
        stroke.setColor(AirUi.color(context, R.color.kq_fixed_white));
        radius = getResources().getDimension(R.dimen.kq_radius_hero_disc);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** The square of the corners in a window of {@code width} by {@code height}, inside the stroke. */
    static void squareIn(final float width, final float height, final float strokeWidth, final RectF out)
    {
        final float side = Math.min(width, height);
        final float inset = side * INSET + strokeWidth / 2f;
        final float left = (width - side) / 2f + inset;
        final float top = (height - side) / 2f + inset;
        final float inner = side - 2f * inset;
        out.set(left, top, left + inner, top + inner);
    }

    @Override
    protected void onDraw(final Canvas canvas)
    {
        super.onDraw(canvas);
        squareIn(getWidth(), getHeight(), stroke.getStrokeWidth(), square);
        if (square.width() <= 0f)
        {
            return;
        }
        // The rounded square drawn four times, each time only within one corner's reach.
        final float reach = square.width() * CORNER + stroke.getStrokeWidth();
        final float pad = stroke.getStrokeWidth();
        drawCorner(canvas, square.left - pad, square.top - pad, square.left + reach, square.top + reach);
        drawCorner(canvas, square.right - reach, square.top - pad, square.right + pad, square.top + reach);
        drawCorner(canvas, square.left - pad, square.bottom - reach, square.left + reach, square.bottom + pad);
        drawCorner(canvas, square.right - reach, square.bottom - reach, square.right + pad, square.bottom + pad);
    }

    private void drawCorner(final Canvas canvas, final float left, final float top, final float right,
                            final float bottom)
    {
        final int saved = canvas.save();
        canvas.clipRect(left, top, right, bottom);
        canvas.drawRoundRect(square, radius, radius, stroke);
        canvas.restoreToCount(saved);
    }
}
