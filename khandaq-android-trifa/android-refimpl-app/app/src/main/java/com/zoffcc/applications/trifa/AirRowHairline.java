package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, shared): the kit's rule between two rows of a list (.row+.row): a hairline in the line colour
 * over each row but the first, so none stands over the first row or after the last. It takes its own height between
 * the rows, as the kit's border does. {@code insetStart} keeps it that far from the start edge (0 for the kit's rows,
 * which rule the whole width), on the right in a right-to-left layout.
 */
final class AirRowHairline extends RecyclerView.ItemDecoration
{
    private final Paint paint = new Paint();
    private final int height;
    private final int insetStart;

    AirRowHairline(final Context context)
    {
        this(context, 0);
    }

    AirRowHairline(final Context context, final int insetStart)
    {
        this(AirUi.color(context, R.color.kq_line),
             context.getResources().getDimensionPixelSize(R.dimen.kq_stroke_hairline), insetStart);
    }

    /** The rule in {@code colour}, {@code height} pixels high, {@code insetStart} from the start edge. */
    AirRowHairline(@ColorInt final int colour, final int height, final int insetStart)
    {
        paint.setColor(colour);
        paint.setStyle(Paint.Style.FILL);
        this.height = height;
        this.insetStart = insetStart;
    }

    @Override
    public void getItemOffsets(@NonNull final Rect outRect, @NonNull final View view,
                               @NonNull final RecyclerView parent, @NonNull final RecyclerView.State state)
    {
        outRect.set(0, ruled(parent, view) ? height : 0, 0, 0);
    }

    @Override
    public void onDraw(@NonNull final Canvas canvas, @NonNull final RecyclerView parent,
                       @NonNull final RecyclerView.State state)
    {
        final boolean rtl = parent.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        final int left = parent.getPaddingLeft() + (rtl ? 0 : insetStart);
        final int right = parent.getWidth() - parent.getPaddingRight() - (rtl ? insetStart : 0);
        for (int i = 0; i < parent.getChildCount(); i++)
        {
            final View row = parent.getChildAt(i);
            if (!ruled(parent, row))
            {
                continue;
            }
            final int top = row.getTop() + Math.round(row.getTranslationY());
            canvas.drawRect(left, top - height, right, top, paint);
        }
    }

    /** Every row but the first of the list (and none on its way out, which has no position). */
    private static boolean ruled(final RecyclerView parent, final View row)
    {
        return parent.getChildAdapterPosition(row) > 0;
    }
}
