package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (redesign v2, C04; the owner, 16.12.2026): the live wave of a voice recording in the recording bar, the
 * kit's .mm-wave: bars {@link VoiceRecordingLevels} lays out, 2 wide and 2 apart, in the action colour, each as tall
 * as its level (a flat bar as tall as it is wide), the newest at the end edge (the start edge in a right-to-left
 * interface). It draws only when a level comes ({@link #add}): nothing moves while the recording is paused, nothing
 * runs once the bar is hidden, and nothing is eased, so reduced motion has nothing to shorten. It is no accessibility
 * node: the timer beside it is the spoken state. Where it holds fewer than {@link #LEAST_BARS} bars (a very narrow
 * screen, the largest text) the bar shows its still dot instead ({@link #hasRoom}).
 */
final class VoiceRecordingWaveView extends View
{
    /** Fewer bars than this say nothing: the still dot stands in for the wave. */
    static final int LEAST_BARS = 8;

    private final VoiceRecordingLevels.Ring ring = new VoiceRecordingLevels.Ring(0);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();
    private final float barWidth;
    private final float gap;
    @Nullable
    private Runnable roomChanged = null;

    public VoiceRecordingWaveView(final Context context)
    {
        this(context, null);
    }

    public VoiceRecordingWaveView(final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
        final Resources res = context.getResources();
        barWidth = res.getDimension(R.dimen.kq_space_2);
        gap = res.getDimension(R.dimen.kq_space_2);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(AirUi.color(context, R.color.kq_accent));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Called when the wave gains or loses its room ({@link #hasRoom}), after a layout. Main thread. */
    void setOnRoomChanged(@Nullable final Runnable changed)
    {
        roomChanged = changed;
    }

    /** Whether the wave holds {@link #LEAST_BARS} bars or more. */
    boolean hasRoom()
    {
        return ring.capacity() >= LEAST_BARS;
    }

    /** A level of the recorder, 0..1; {@link VoiceRecordingLevels#NONE} adds no bar. Main thread. */
    void add(final float level)
    {
        if (level == VoiceRecordingLevels.NONE)
        {
            return;
        }
        ring.append(level);
        if (isShown())
        {
            invalidate();
        }
    }

    /** A new recording starts from no bar. */
    void clear()
    {
        ring.clear();
        invalidate();
    }

    @Override
    protected void onSizeChanged(final int w, final int h, final int oldw, final int oldh)
    {
        super.onSizeChanged(w, h, oldw, oldh);
        final boolean had = hasRoom();
        ring.resize(VoiceRecordingLevels.capacity(w - getPaddingLeft() - getPaddingRight(), barWidth, gap));
        if ((had != hasRoom()) && (roomChanged != null))
        {
            // Not within this layout pass: the dot's visibility asks for another.
            post(roomChanged);
        }
    }

    @Override
    protected void onDraw(final Canvas canvas)
    {
        final int count = ring.size();
        if ((count == 0) || !hasRoom())
        {
            return;
        }
        final float top = getPaddingTop();
        final float height = getHeight() - top - getPaddingBottom();
        final float middle = top + height / 2f;
        final float step = barWidth + gap;
        final float radius = barWidth / 2f;
        final boolean rightToLeft = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        for (int i = 0; i < count; i++)
        {
            // The newest, the last of the ring, stands at the end edge.
            final int fromEnd = count - 1 - i;
            final float tall = Math.max(barWidth, ring.get(i) * height);
            final float x = rightToLeft ? getPaddingLeft() + fromEnd * step
                                        : getWidth() - getPaddingRight() - barWidth - fromEnd * step;
            bar.set(x, middle - tall / 2f, x + barWidth, middle + tall / 2f);
            canvas.drawRoundRect(bar, radius, radius, paint);
        }
    }
}
