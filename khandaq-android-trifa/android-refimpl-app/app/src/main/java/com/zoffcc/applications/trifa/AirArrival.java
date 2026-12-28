package com.zoffcc.applications.trifa;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.animation.AnimationUtils;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.function.IntToLongFunction;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (01.12.2026, #102): how what arrives comes into the log of an open conversation whose end is in view
 * (design/DESIGN.md, "Bubbles: the conversation on every client", Motion). Theirs rises 8 and fades in
 * ({@link AirTranscript#applyArrival}). Ours comes out of the field: it starts lower by its own height and the gap to
 * the field, at most 64, cut by the bottom of the log, and fades in as it rises, and the log moves up with it on the
 * same curve. With reduced motion both only fade in. History, a page of it and the first frame never move.
 *
 * <p>The rows are placed before each frame is drawn, by the message they show then: a log laid out again on the way uses
 * its views for other messages. Nothing moves in the layout itself, so what the log is scrolled to, and whether its end
 * shows, are from the first frame what they are at rest.
 */
final class AirArrival implements ViewTreeObserver.OnPreDrawListener, RecyclerView.OnChildAttachStateChangeListener
{
    /** The key of no message. */
    static final long NONE = 0L;

    private final RecyclerView list;
    private final LogLayout layout;
    @Nullable
    private final LogAnimator animator;
    /** The message (its {@link #key}) at a position of the log. */
    private final IntToLongFunction keys;
    private final int[] window = new int[2];

    /** Ours that has just joined the log, until it is laid out. */
    private long awaited = NONE;
    /** The last row that shows in the log before it, and where its bottom stood in the window. */
    private long lastBefore = NONE;
    private float lastBottom = 0f;

    /** Ours on its way; how much lower it and the log start; and what of that is left, from 1 to 0. */
    private long coming = NONE;
    private float ownFrom = 0f;
    private float logFrom = 0f;
    private float left = 0f;
    @Nullable
    private View fading = null;
    @Nullable
    private ValueAnimator motion = null;
    @Nullable
    private ViewTreeObserver observer = null;

    /**
     * The log's layout: while ours comes, what the log moves up from over its top edge is laid out too. KHANDAQ
     * (19.12.2026): and half its height under its bottom edge, so the rows there are laid out and the down button knows
     * exactly how far the end is while it is near (ReplyTargetJump.nearTheEnd), the rows that fold to no height too.
     * KHANDAQ (inbox #254, 28.12.2026): and it knows how high it was at its last layout, so a layout at another
     * height, as the keyboard comes or goes, is told apart ({@link #resized}).
     */
    static final class LogLayout extends LinearLayoutManager
    {
        private int roomAbove = 0;
        /** How high the log was at its last layout, -1 before the first. */
        private int laidOutHeight = -1;

        LogLayout(final Context context)
        {
            super(context);
        }

        @Override
        protected void calculateExtraLayoutSpace(@NonNull final RecyclerView.State state,
                                                 @NonNull final int[] extraLayoutSpace)
        {
            super.calculateExtraLayoutSpace(state, extraLayoutSpace);
            extraLayoutSpace[0] = Math.max(extraLayoutSpace[0], roomAbove);
            extraLayoutSpace[1] = Math.max(extraLayoutSpace[1], getHeight() / 2);
        }

        @Override
        public void onLayoutCompleted(final RecyclerView.State state)
        {
            super.onLayoutCompleted(state);
            laidOutHeight = getHeight();
        }

        /** Whether the log is being laid out at another height than at its last layout. */
        boolean resized()
        {
            return resizedSince(laidOutHeight, getHeight());
        }

        /** Whether a log {@code before} high at its last layout (-1 before the first) is laid out at {@code now}. */
        static boolean resizedSince(final int before, final int now)
        {
            return (before >= 0) && (before != now);
        }
    }

    /**
     * The list's own motion of its rows: for a list that hears of a row that joins it, none for that row and for
     * those it moves, which come in as above. The rest is as before (a row that goes fades, and the log closes over
     * it).
     * <p>
     * KHANDAQ (inbox #254, 28.12.2026): and none in a layout at another height, as the keyboard comes or goes
     * (LogLayout.resized), in both kinds of conversation: every row stands at once where it is laid out, whole,
     * what was on its way for it ends there, and a row that goes goes at once. Before, when a row had changed just
     * then (a receipt), the list drew the rows where they had stood and moved them to their places in 250 ms, and a
     * change of a row on the way began its move again from where it was drawn: the newest rows lagged behind, and on
     * a frame they lay over older ones.
     */
    static final class LogAnimator extends DefaultItemAnimator
    {
        private boolean joining = false;

        @Override
        public boolean animateAdd(final RecyclerView.ViewHolder holder)
        {
            if (resized(holder))
            {
                stand(holder);
            }
            else if (!joining)
            {
                return super.animateAdd(holder);
            }
            dispatchAddFinished(holder);
            return false;
        }

        @Override
        public boolean animateMove(final RecyclerView.ViewHolder holder, final int fromX, final int fromY,
                                   final int toX, final int toY)
        {
            if (resized(holder))
            {
                stand(holder);
            }
            else if (!joining)
            {
                return super.animateMove(holder, fromX, fromY, toX, toY);
            }
            dispatchMoveFinished(holder);
            return false;
        }

        @Override
        public boolean animateRemove(final RecyclerView.ViewHolder holder)
        {
            if (!resized(holder))
            {
                return super.animateRemove(holder);
            }
            stand(holder);
            dispatchRemoveFinished(holder);
            return false;
        }

        /** The row stands where it is laid out, whole, and the list's own motion on its way for it ends. */
        private void stand(final RecyclerView.ViewHolder holder)
        {
            endAnimation(holder);
            holder.itemView.setTranslationY(0f);
            holder.itemView.setAlpha(1f);
        }

        /** Whether the log of {@code holder} is being laid out at another height (LogLayout.resized). */
        private static boolean resized(final RecyclerView.ViewHolder holder)
        {
            final ViewParent parent = holder.itemView.getParent();
            if (!(parent instanceof RecyclerView))
            {
                return false;
            }
            final RecyclerView.LayoutManager layout = ((RecyclerView) parent).getLayoutManager();
            return (layout instanceof LogLayout) && ((LogLayout) layout).resized();
        }
    }

    /** {@code animator} is the list's, null for a list that never hears of one row that joins it. */
    AirArrival(final RecyclerView list, final LogLayout layout, @Nullable final LogAnimator animator,
               final IntToLongFunction keys)
    {
        this.list = list;
        this.layout = layout;
        this.animator = animator;
        this.keys = keys;
    }

    /** What an arrival knows a message by: the rows of the two kinds of conversation have ids of their own. */
    static long key(@Nullable final Message m)
    {
        return m == null || m.id <= 0L ? NONE : m.id;
    }

    static long key(@Nullable final GroupMessage m)
    {
        return m == null || m.id <= 0L ? NONE : -m.id;
    }

    /**
     * The message {@code key} has just joined the log; the list has not laid it out yet. It {@code arrives} when the
     * conversation is open with its end in view and it is no history.
     */
    void joined(final long key, final boolean ours, final boolean arrives)
    {
        if (animator != null)
        {
            animator.joining = true;
        }
        // The first frame of the log never moves.
        final boolean moves = arrives && list.isLaidOut();
        if (moves && ours && !AirUi.reducedMotion())
        {
            awaited = key;
            layout.roomAbove = most();
            noteLast();
        }
        else if (moves)
        {
            AirTranscript.markArrival(key);
        }
        if (animator != null || awaited != NONE)
        {
            watch();
        }
    }

    private int most()
    {
        return list.getResources().getDimensionPixelSize(R.dimen.kq_space_64);
    }

    /** The rows as they were laid out last, and as they stand on the screen. */
    private void noteLast()
    {
        lastBefore = NONE;
        list.getLocationInWindow(window);
        for (int i = list.getChildCount() - 1; i >= 0 && lastBefore == NONE; i--)
        {
            final View row = list.getChildAt(i);
            final int at = list.getChildLayoutPosition(row);
            if (at != RecyclerView.NO_POSITION && row.getHeight() > 0)
            {
                lastBefore = keys.applyAsLong(at);
                lastBottom = window[1] + row.getBottom() + row.getTranslationY();
            }
        }
    }

    // ---- frame by frame ----

    private void watch()
    {
        if (observer == null || !observer.isAlive())
        {
            observer = list.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }
    }

    /** Nothing is on its way: the frames are the list's own again. */
    private void rest()
    {
        if (awaited != NONE || (animator != null && animator.joining))
        {
            return;
        }
        layout.roomAbove = 0;
        if (observer != null && observer.isAlive())
        {
            observer.removeOnPreDrawListener(this);
        }
        observer = null;
    }

    @Override
    public boolean onPreDraw()
    {
        if (animator != null)
        {
            animator.joining = false;
        }
        if (awaited != NONE)
        {
            final long key = awaited;
            awaited = NONE;
            begin(key);
        }
        if (motion == null)
        {
            rest();
        }
        else
        {
            place();
        }
        return true;
    }

    /** Ours is laid out: it sets out from under the field. */
    private void begin(final long key)
    {
        final View row = rowOf(key);
        if (row == null || row.getHeight() <= 0)
        {
            // Out of view, or folded into the row before it: the caption of a photo, an item of an album.
            return;
        }
        if (isFollowed(row))
        {
            // Not the last of the log (a clock that is behind): it comes in where it stands.
            AirTranscript.markArrival(key);
            final AirBubbleRow shown = AirBubbleRow.of(row);
            if (shown != null)
            {
                shown.arrive(key, true);
            }
            return;
        }
        final int most = most();
        ownFrom = Math.min(most, row.getHeight() + Math.max(0, list.getHeight() - row.getBottom()));
        logFrom = Math.max(0f, Math.min(most, movedUp(row)));
        coming = key;
        left = 1f;
        final ValueAnimator before = motion;
        final ValueAnimator now = ValueAnimator.ofFloat(1f, 0f);
        now.setDuration(list.getResources().getInteger(R.integer.kq_dur_layout));
        now.setInterpolator(AnimationUtils.loadInterpolator(list.getContext(), R.interpolator.kq_ease_out));
        now.addUpdateListener(animation -> {
            if (motion == animation)
            {
                left = (float) animation.getAnimatedValue();
                list.invalidate();
            }
        });
        now.addListener(new AnimatorListenerAdapter()
        {
            @Override
            public void onAnimationEnd(final Animator animation)
            {
                if (motion == animation)
                {
                    end();
                }
            }
        });
        motion = now;
        if (before == null)
        {
            list.addOnChildAttachStateChangeListener(this);
        }
        else
        {
            before.cancel();
        }
        now.start();
    }

    /** How much higher the log stands now than it did on the screen before {@code row} joined it. */
    private float movedUp(final View row)
    {
        final View before = rowOf(lastBefore);
        if (before == null)
        {
            return row.getHeight();
        }
        list.getLocationInWindow(window);
        return lastBottom - window[1] - before.getBottom();
    }

    private void place()
    {
        View own = null;
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            final int at = list.getChildAdapterPosition(row);
            if (at == RecyclerView.NO_POSITION)
            {
                // A row that goes: the list's own.
                continue;
            }
            final boolean mine = keys.applyAsLong(at) == coming;
            row.setTranslationY((mine ? ownFrom : logFrom) * left);
            if (mine)
            {
                own = row;
            }
        }
        if (fading != null && fading != own)
        {
            fading.setAlpha(1f);
        }
        fading = own;
        if (own != null)
        {
            own.setAlpha(1f - left);
        }
    }

    private void end()
    {
        motion = null;
        coming = NONE;
        left = 0f;
        for (int i = 0; i < list.getChildCount(); i++)
        {
            list.getChildAt(i).setTranslationY(0f);
        }
        if (fading != null)
        {
            fading.setAlpha(1f);
            fading = null;
        }
        list.removeOnChildAttachStateChangeListener(this);
        rest();
    }

    /** A row that leaves the screen on the way is used again for another message: it takes nothing of this with it. */
    @Override
    public void onChildViewDetachedFromWindow(@NonNull final View view)
    {
        view.setTranslationY(0f);
        if (view == fading)
        {
            view.setAlpha(1f);
            fading = null;
        }
    }

    @Override
    public void onChildViewAttachedToWindow(@NonNull final View view)
    {
        // Placed before it is drawn.
    }

    // ---- the rows on the screen ----

    @Nullable
    private View rowOf(final long key)
    {
        for (int i = list.getChildCount() - 1; i >= 0 && key != NONE; i--)
        {
            final View row = list.getChildAt(i);
            final int at = list.getChildAdapterPosition(row);
            if (at != RecyclerView.NO_POSITION && keys.applyAsLong(at) == key)
            {
                return row;
            }
        }
        return null;
    }

    private boolean isFollowed(final View row)
    {
        final int own = list.getChildAdapterPosition(row);
        for (int i = list.getChildCount() - 1; i >= 0; i--)
        {
            final View other = list.getChildAt(i);
            if (other.getHeight() > 0 && list.getChildAdapterPosition(other) > own)
            {
                return true;
            }
        }
        return false;
    }
}
