package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import org.khandaq.messenger.R;

import java.util.function.BooleanSupplier;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (accessibility A-02, docs/MEDIA-BOX.md section 7): how a photo or a video alone in its bubble opens. A finger
 * keeps its gestures, read here as before (tester feedback): a tap opens the media, or chooses its message while
 * messages are being chosen; a long press is the long press of its row, which holds the message and opens its menu.
 * Every other way in comes through the picture's own click and long click and does the same: TalkBack's double tap
 * and its double tap and hold, Switch Access, a keyboard's Enter and its long press. Before, the picture had only a
 * touch listener that took every touch: a click that came another way did nothing, as a clickable view answers it with
 * no listener, and the picture had no name.
 */
final class MediaTap implements View.OnTouchListener
{
    private final BooleanSupplier selecting;
    @Nullable
    private final Runnable open;
    @Nullable
    private final View selectionTarget;
    private final GestureDetector gestures;

    /**
     * @param selecting       whether messages are being chosen now, asked at each tap
     * @param open            what opens the media; null opens nothing
     * @param selectionTarget the view of the message's row whose click chooses it and whose long click opens its menu
     */
    MediaTap(final Context context, final BooleanSupplier selecting, @Nullable final Runnable open,
             @Nullable final View selectionTarget)
    {
        this.selecting = selecting;
        this.open = open;
        this.selectionTarget = selectionTarget;
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener()
        {
            @Override
            public boolean onSingleTapUp(final MotionEvent e)
            {
                tap();
                return true;
            }

            @Override
            public void onLongPress(final MotionEvent e)
            {
                longPress();
            }
        });
    }

    /** A tap: while messages are being chosen it chooses this one, or lets it go; else it opens the media. */
    void tap()
    {
        if ((selectionTarget != null) && selecting.getAsBoolean())
        {
            selectionTarget.performClick();
        }
        else if (open != null)
        {
            open.run();
        }
    }

    /** A long press: the long click of the message's row, its menu; whether the row took it. */
    boolean longPress()
    {
        return (selectionTarget != null) && selectionTarget.performLongClick();
    }

    /** A finger's touch, all of it: the picture's own click never runs from one, so a tap opens once. */
    @Override
    public boolean onTouch(final View v, final MotionEvent event)
    {
        gestures.onTouchEvent(event);
        return true;
    }

    /**
     * Puts {@code taps} on {@code picture} for a finger and for every other way in, said as {@code name} ("Photo" or
     * "Video"). With null it takes off the touch, the click, the long click and the name an earlier bind of a recycled
     * row put there for another message; what the row puts after it (the first action of a box before its bytes,
     * AirFileEntry.showBefore) stays.
     */
    static void set(@Nullable final View picture, @Nullable final MediaTap taps, @Nullable final CharSequence name)
    {
        if (picture == null)
        {
            return;
        }
        picture.setOnTouchListener(taps);
        if (taps == null)
        {
            picture.setOnClickListener(null);
            picture.setOnLongClickListener(null);
            picture.setLongClickable(false);
            picture.setContentDescription(null);
            AirQuickReaction.mark(picture, null);
            return;
        }
        ring(picture);
        picture.setOnClickListener(v -> taps.tap());
        picture.setOnLongClickListener(v -> taps.longPress());
        picture.setContentDescription(name);
        // KHANDAQ (MSG-45): a picture that opens; its tap waits for a double tap where the line takes one.
        AirQuickReaction.mark(picture, QuickReaction.Part.PICTURE);
    }

    /**
     * KHANDAQ (accessibility, docs/MEDIA-BOX.md section 7, rule 5): where the focus of a keyboard, Switch Access or a
     * D-pad stands on a picture that is a button, the kit's focus ring shows it (kq_stroke_focus in kq_focus), in the
     * picture's own corners (AirBubbleLayout.PICTURE_RADIUS_DP), so the bubble's cut leaves it whole; nothing at rest.
     * Put on once: a foreground the picture has already stays. Before, the picture showed no focus at all.
     */
    static void ring(@Nullable final View picture)
    {
        if ((picture == null) || (picture.getForeground() != null))
        {
            return;
        }
        final Resources res = picture.getResources();
        picture.setForeground(focusRing(res.getDimensionPixelSize(R.dimen.kq_stroke_focus),
                                        AirUi.color(picture.getContext(), R.color.kq_focus),
                                        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                                                                  AirBubbleLayout.PICTURE_RADIUS_DP,
                                                                  res.getDisplayMetrics())));
    }

    /** The ring of {@link #ring}: a stroke {@code width} wide in {@code color} round corners of {@code radius}. */
    static Drawable focusRing(final int width, @ColorInt final int color, final float radius)
    {
        final GradientDrawable ring = new GradientDrawable();
        ring.setStroke(width, color);
        ring.setCornerRadius(radius);
        final StateListDrawable focus = new StateListDrawable();
        focus.addState(new int[]{android.R.attr.state_focused}, ring);
        return focus;
    }
}
