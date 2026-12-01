package com.zoffcc.applications.trifa;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.OrientationHelper;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (inbox #46): the tap on a reply's quote brings the quoted message to the middle of the chat and flashes it,
 * as Telegram does and iOS (ChatReplyController.scrollToReplyTarget). smoothScrollToPosition moved the list only until
 * the message touched its edge, and not at all when the message was on screen already, with nothing to show which one
 * it was: the tap seemed to do nothing. A quote whose message the chat does not hold says so under the field.
 */
final class ReplyTargetJump
{
    /** Further than this many rows away, the list first jumps near the message and glides the rest of the way. */
    static final int GLIDE_ROWS = 12;
    /** How long the message glows. */
    static final long FLASH_MS = 1200L;
    /** The glow at its brightest, out of 255: the accent of the quote's bar, faint enough to read through. */
    static final int FLASH_ALPHA = 72;

    private ReplyTargetJump()
    {
    }

    /** Brings the row at {@code position} of {@code list} to its middle and flashes it. */
    static void show(@Nullable final RecyclerView list, final int position)
    {
        if ((list == null) || !(list.getLayoutManager() instanceof LinearLayoutManager)
                || (list.getAdapter() == null) || (position < 0) || (position >= list.getAdapter().getItemCount()))
        {
            return;
        }
        final LinearLayoutManager layout = (LinearLayoutManager) list.getLayoutManager();
        list.stopScroll();
        final int first = layout.findFirstVisibleItemPosition();
        final int last = layout.findLastVisibleItemPosition();
        if ((first != RecyclerView.NO_POSITION) && ((position < first - GLIDE_ROWS) || (position > last + GLIDE_ROWS)))
        {
            // Gliding over hundreds of rows takes seconds: jump to a few rows short of it, on its side.
            final int count = list.getAdapter().getItemCount();
            layout.scrollToPosition(position < first ? Math.min(position + GLIDE_ROWS, count - 1)
                                                     : Math.max(position - GLIDE_ROWS, 0));
            list.post(() -> glide(list, layout, position));
            return;
        }
        glide(list, layout, position);
    }

    /**
     * KHANDAQ (owner, 29.11): whether the list shows its last row (partly): the end of the chat, where its down button
     * goes away and the way back to the replies is done (ReplyReturn). Not the first row shown plus the rows laid out:
     * a list gliding to a message lays out a screen of rows ahead of it on the way (LinearLayoutManager's extra space
     * for a smooth scroll), which stay laid out past the screen once it stops, and a glide that stopped a few rows short
     * of the end counted as the end. An empty list shows no last row, as before.
     */
    static boolean showsTheEnd(@NonNull final LinearLayoutManager layout)
    {
        final int count = layout.getItemCount();
        int last = layout.findLastVisibleItemPosition();
        // KHANDAQ (owner task 4, QA 01.12): the rows folded into the message before them (the other rows of an
        // album, a merged caption) have no height. At the end of the chat they lie on the list's bottom edge, which
        // counts as not shown: an album sent last left its chat "not at the end", with the down button over it and
        // the next message not followed. Laid out with no height, they end the chat as the message they fold into.
        while ((last != RecyclerView.NO_POSITION) && (last < count - 1))
        {
            final View next = layout.findViewByPosition(last + 1);
            if ((next == null) || (next.getHeight() > 0))
            {
                break;
            }
            last++;
        }
        return (count > 0) && (last >= count - 1);
    }

    /** What the chat says when the quoted message is not in it (deleted here, or from before we joined). */
    static void notInChat(@Nullable final Context context)
    {
        if (context != null)
        {
            AirComposerNotice.say(context.getString(R.string.chat_reply_target_missing), false);
        }
    }

    private static void glide(final RecyclerView list, final LinearLayoutManager layout, final int position)
    {
        final Runnable settled = keepFromSpringing(list);
        final LinearSmoothScroller scroller = new LinearSmoothScroller(list.getContext())
        {
            @Override
            public int calculateDtToFit(final int viewStart, final int viewEnd, final int boxStart, final int boxEnd,
                                        final int snapPreference)
            {
                // A message taller than the list shows from its start.
                final int dt = (viewEnd - viewStart) >= (boxEnd - boxStart) ? boxStart - viewStart
                                                                             : ((boxStart + boxEnd) / 2)
                                                                               - ((viewStart + viewEnd) / 2);
                return withinReach(getLayoutManager(), dt);
            }

            @Override
            protected void onStop()
            {
                super.onStop();
                if (list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE)
                {
                    // Nothing to scroll: the message was where it goes, and no settling will come.
                    settled.run();
                }
                // The message is laid out once the scroller stops on it (the last stretch eases out from here).
                list.post(() -> flash(list, position));
            }
        };
        scroller.setTargetPosition(position);
        layout.startSmoothScroll(scroller);
    }

    /**
     * Turns the springing of the list at its ends off until its scroll settles, and gives back what turns it on again
     * (once; a second run does nothing). The glide stops at the end of the list instead: withinReach cannot see that
     * end while the last message is not laid out.
     */
    static Runnable keepFromSpringing(final RecyclerView list)
    {
        final int mode = list.getOverScrollMode();
        if (mode == View.OVER_SCROLL_NEVER)
        {
            return () -> {
            };
        }
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        final boolean[] done = {false};
        final RecyclerView.OnScrollListener[] settling = new RecyclerView.OnScrollListener[1];
        final Runnable springAgain = () -> {
            if (!done[0])
            {
                done[0] = true;
                list.removeOnScrollListener(settling[0]);
                list.setOverScrollMode(mode);
            }
        };
        settling[0] = new RecyclerView.OnScrollListener()
        {
            @Override
            public void onScrollStateChanged(@NonNull final RecyclerView view, final int state)
            {
                // Settled, or stopped by a touch (a stop sets it idle before the scroller hears of it).
                if (state == RecyclerView.SCROLL_STATE_IDLE)
                {
                    springAgain.run();
                }
            }
        };
        list.addOnScrollListener(settling[0]);
        return springAgain;
    }

    /**
     * The shift {@code dt} (positive: the messages move down) cut to what the list can do: a message among the last
     * (or the first) ones of a chat cannot come to the middle, and a scroll asked past the list's end runs into it and
     * the list springs back (the stretch of Android 12 and later) before the message glows.
     */
    static int withinReach(@Nullable final RecyclerView.LayoutManager manager, final int dt)
    {
        if ((manager == null) || !manager.canScrollVertically() || (manager.getItemCount() == 0) || (dt == 0))
        {
            return dt;
        }
        final OrientationHelper edges = OrientationHelper.createVerticalHelper(manager);
        if (dt < 0)
        {
            // Only the last message, once laid out, tells how far the list still goes.
            final View last = manager.findViewByPosition(manager.getItemCount() - 1);
            return last == null ? dt : Math.max(dt, Math.min(0, edges.getEndAfterPadding() - edges.getDecoratedEnd(
                    last)));
        }
        final View first = manager.findViewByPosition(0);
        return first == null ? dt : Math.min(dt, Math.max(0, edges.getStartAfterPadding() - edges.getDecoratedStart(
                first)));
    }

    private static void flash(final RecyclerView list, final int position)
    {
        final RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        if (holder == null)
        {
            return;
        }
        final View row = holder.itemView;
        if ((row.getWidth() <= 0) || (row.getHeight() <= 0))
        {
            return;
        }
        final ColorDrawable glow = new ColorDrawable(ContextCompat.getColor(row.getContext(),
                                                                            R.color.tg_reply_quote_accent));
        glow.setBounds(0, 0, row.getWidth(), row.getHeight());
        glow.setAlpha(0);
        row.getOverlay().add(glow);

        final ValueAnimator animator = ValueAnimator.ofInt(0, FLASH_ALPHA, FLASH_ALPHA, 0);
        final View.OnAttachStateChangeListener[] recycled = new View.OnAttachStateChangeListener[1];
        final Runnable end = () -> {
            row.removeOnAttachStateChangeListener(recycled[0]);
            row.getOverlay().remove(glow);
        };
        // A row scrolled away is reused for another message: the glow goes with it, not onto that message.
        recycled[0] = new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(final View v)
            {
            }

            @Override
            public void onViewDetachedFromWindow(final View v)
            {
                animator.cancel();
                end.run();
            }
        };
        row.addOnAttachStateChangeListener(recycled[0]);
        if (!ValueAnimator.areAnimatorsEnabled())
        {
            // Animations are off: the glow stands still for the same while.
            glow.setAlpha(FLASH_ALPHA);
            row.postDelayed(end, FLASH_MS);
            return;
        }
        animator.setDuration(FLASH_MS);
        animator.addUpdateListener(a -> glow.setAlpha((Integer) a.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter()
        {
            @Override
            public void onAnimationEnd(final Animator animation)
            {
                end.run();
            }
        });
        animator.start();
    }
}
