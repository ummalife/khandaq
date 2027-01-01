package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;
import org.robolectric.shadows.ShadowChoreographer;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (01.12.2026, #102): rows of a conversation for the tests: a message of one line in its bubble, as the row
 * layouts have it, without the app's resources. At 1dp to 1px, in a context of {@link BubbleTokens}.
 */
final class BubbleRows
{
    static final int FILL = 0xFFD9EFEA;
    static final int SELECTED = 0xFFC3E3DB;
    static final int GROUND = 0xFFF4F5F8;
    static final int SCRIM = 0x420A0C10;
    /** The margin of the log on a phone: air_bubble_margin, the kit's spacing.chat (redesign v2; it was 8). */
    static final int MARGIN = 12;
    /** The words of a message, and their bubble at the margin of the log. */
    static final int WORDS_WIDTH = 100;
    static final int WORDS_HEIGHT = 20;
    static final Rect BUBBLE = new Rect(MARGIN, 0, MARGIN + WORDS_WIDTH + 2 * AirBubbleLayout.SIDE_DP,
                                        WORDS_HEIGHT + 2 * AirBubbleLayout.VERTICAL_DP);
    /** A frame of the screen. */
    private static final Duration FRAME = Duration.ofMillis(16);

    private BubbleRows()
    {
    }

    /** The words of a message. */
    private static final class Words extends View
    {
        Words(final Context context)
        {
            super(context);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            setMeasuredDimension(WORDS_WIDTH, WORDS_HEIGHT);
        }
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** A row of a list, {@code height} high, with a message in its bubble. */
    static FrameLayout row(final Context context, final int height)
    {
        final FrameLayout row = new FrameLayout(context);
        row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        final AirBubbleRow entry = new AirBubbleRow(context);
        entry.setId(R.id.layout_message_container);
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        final AirBubbleLayout bubble = new AirBubbleLayout(context);
        bubble.setLook(AirBubbleLayout.Kind.BUBBLE, FILL, SELECTED, GROUND, SCRIM);
        bubble.setCorners(16f, 16f, 16f, 6f);
        bubble.addView(new Words(context), wrap());
        body.addView(bubble, wrap());
        entry.addView(body, wrap());
        row.addView(entry, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    static AirBubbleLayout bubble(final View row)
    {
        return ((AirBubbleRow) ((ViewGroup) row).getChildAt(0)).bubble();
    }

    /** The system's "remove animations", off and on. A test that turns the motion off turns it on again. */
    static void motion(final boolean on)
    {
        ReflectionHelpers.callStaticMethod(ValueAnimator.class, "setDurationScale",
                                           ReflectionHelpers.ClassParameter.from(float.class, on ? 1f : 0f));
    }

    /** As many frames of the screen as asked, 16 ms each, on the clock of {@link #framesOnTheClock}. */
    static void frames(final int count)
    {
        if (!ShadowChoreographer.isPaused() || !FRAME.equals(ShadowChoreographer.getFrameDelay()))
        {
            // Robolectric's own choreographer moves the clock as far as an animation asks, and a test sees its end.
            throw new IllegalStateException("frames() needs framesOnTheClock() before the screen is built");
        }
        for (int i = 0; i < count; i++)
        {
            shadowOf(Looper.getMainLooper()).idleFor(FRAME);
        }
    }

    /**
     * The screen draws a frame every 16 ms of the clock that {@link #frames} moves, as a phone does, so that a test
     * sees an animation on its way. Left as it is, Robolectric's choreographer moves the clock by itself for each
     * frame asked for, and an animation runs to its end within one frame. Robolectric puts it back after each test.
     * KHANDAQ (01.01.2027, APP-13): it does not put back the clock of animations (AnimationUtils), which a thread keeps
     * for itself and never turns back: within a frame it gives the later of the frame's time and the last time it gave
     * outside a frame. As Robolectric's clock starts at 100 ms again for each test, a test before that read that clock
     * late left it ahead of this one's, and each frame here read that same time until this test's clock passed it: a
     * glide of a list stood still (ReplyCaptionLightTest after LinkCardSpokenTest and NewContactVerdictSpokenTest in
     * one JVM, the clock left at 6501 ms). A test on the clock of frames starts with that clock new.
     */
    static void framesOnTheClock()
    {
        ShadowChoreographer.setPaused(true);
        ShadowChoreographer.setFrameDelay(FRAME);
        ReflectionHelpers.<ThreadLocal<?>>getStaticField(AnimationUtils.class, "sAnimationState").remove();
    }
}
