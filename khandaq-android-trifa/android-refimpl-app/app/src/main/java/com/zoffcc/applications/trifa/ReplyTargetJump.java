package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.OrientationHelper;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

import java.util.function.BooleanSupplier;

/**
 * KHANDAQ (inbox #46): the tap on a reply's quote brings the quoted message to the middle of the chat and lights it,
 * as Telegram does and iOS (ChatReplyController.scrollToReplyTarget). smoothScrollToPosition moved the list only until
 * the message touched its edge, and not at all when the message was on screen already, with nothing to show which one
 * it was: the tap seemed to do nothing. A quote whose message the chat does not hold says so under the field. Since the
 * bubbles (01.12.2026, #102) the light is the bubble's own selected fill (AirBubbleLayout.light).
 * <p>
 * KHANDAQ (APP-13 a11, docs/SPOKEN.md section 4, "The message the person went to"): a message brought up by a press
 * whose control held TalkBack's focus (follow) takes that focus once it glows. The quote went with its row, and the
 * focus with it to nowhere; Up, Down and the down button stayed, with the message the person asked for unheard.
 */
final class ReplyTargetJump
{
    /** Further than this many rows away, the list first jumps near the message and glides the rest of the way. */
    static final int GLIDE_ROWS = 12;
    /** How long the message is lit. */
    static final long FLASH_MS = 1200L;

    /** KHANDAQ (APP-13 a11): whether TalkBack's focus stood on the control whose press runs now (follow). */
    private static boolean following = false;
    /**
     * The jump whose message is to take TalkBack's focus once it glows: a later jump, followed or not, takes its place,
     * so the glide it stops gives none. Main thread.
     */
    @Nullable
    private static Object giving = null;

    private ReplyTargetJump()
    {
    }

    /**
     * KHANDAQ (APP-13 a11, docs/SPOKEN.md section 4): runs {@code press}, a press of {@code control} that may bring a
     * message up: a quote (ReplyReturn.tap), the down button on the way back to a reply, Up and Down of a search and a
     * row of the list of what it found. Where TalkBack's focus stands on the control, or on a view in it, the message
     * the press brings up (show) takes the focus once it glows. A press with no TalkBack's focus there, a finger's or a
     * keyboard's, moves none; a keyboard's focus is not followed, and nothing is announced. What {@code press} answers.
     */
    static boolean follow(@Nullable final View control, @NonNull final BooleanSupplier press)
    {
        final boolean outer = following;
        following = (control != null) && AirFocusKeep.spokenWithin(control);
        try
        {
            return press.getAsBoolean();
        }
        finally
        {
            following = outer;
        }
    }

    /** KHANDAQ (APP-13 a11): whether a message brought up now takes TalkBack's focus once it glows (follow). */
    static boolean follows()
    {
        return following;
    }

    /**
     * Brings the row at {@code position} of {@code list} to its middle and lights it; within a press that holds
     * TalkBack's focus (follow), the message takes that focus as it lights.
     */
    static void show(@Nullable final RecyclerView list, final int position)
    {
        if ((list == null) || !(list.getLayoutManager() instanceof LinearLayoutManager)
                || (list.getAdapter() == null) || (position < 0) || (position >= list.getAdapter().getItemCount()))
        {
            return;
        }
        final LinearLayoutManager layout = (LinearLayoutManager) list.getLayoutManager();
        // KHANDAQ (APP-13 a11): this jump takes the place of an earlier one, whose glide it stops.
        final Object focus = following ? new Object() : null;
        giving = focus;
        list.stopScroll();
        final int first = layout.findFirstVisibleItemPosition();
        final int last = layout.findLastVisibleItemPosition();
        if ((first != RecyclerView.NO_POSITION) && ((position < first - GLIDE_ROWS) || (position > last + GLIDE_ROWS)))
        {
            // Gliding over hundreds of rows takes seconds: jump to a few rows short of it, on its side.
            final int count = list.getAdapter().getItemCount();
            layout.scrollToPosition(position < first ? Math.min(position + GLIDE_ROWS, count - 1)
                                                     : Math.max(position - GLIDE_ROWS, 0));
            list.post(() -> glide(list, layout, position, focus));
            return;
        }
        glide(list, layout, position, focus);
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

    /**
     * KHANDAQ (19.12.2026, main: the site's chat, shot a little above its end for the photo and the tray, had the down
     * button over the time of its last message): where the down button stays away: the end shows (showsTheEnd), or what
     * is left below the list is less than half its height. It came at any distance from the end, a few pixels too.
     */
    static boolean nearTheEnd(@NonNull final RecyclerView list, @NonNull final LinearLayoutManager layout)
    {
        if (showsTheEnd(layout))
        {
            return true;
        }
        return (layout.getItemCount() > 0) && (restBelow(list, layout) < list.getHeight() / 2);
    }

    /**
     * How far the end of the list is below its bottom edge, in pixels: the last row's when it is laid out, else as the
     * list measures its scroll (the rows laid out stand for the others).
     */
    static int restBelow(@NonNull final RecyclerView list, @NonNull final LinearLayoutManager layout)
    {
        final View last = layout.findViewByPosition(layout.getItemCount() - 1);
        if (last != null)
        {
            return Math.max(0, layout.getDecoratedBottom(last) - (list.getHeight() - list.getPaddingBottom()));
        }
        return Math.max(0, list.computeVerticalScrollRange() - list.computeVerticalScrollOffset()
                           - list.computeVerticalScrollExtent());
    }

    /** What the chat says when the quoted message is not in it (deleted here, or from before we joined). */
    static void notInChat(@Nullable final Context context)
    {
        if (context != null)
        {
            AirComposerNotice.say(context.getString(R.string.chat_reply_target_missing), false);
        }
    }

    private static void glide(final RecyclerView list, final LinearLayoutManager layout, final int position,
                              @Nullable final Object focus)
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
                list.post(() -> flash(list, position, focus));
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
     * the list springs back (the stretch of Android 12 and later) before the message is lit.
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

    /**
     * The message there is lit in the shape of its bubble; one that is folded into the row before it (a caption, an
     * item of an album) in that row's, which shows it. A row scrolled away is used again for another message: its bubble
     * lets go of the light as it goes, so it never falls onto that message. KHANDAQ (APP-13 a11): the jump of a press
     * that held TalkBack's focus ({@code focus}, still the latest) gives it to the entry of the row lit, which speaks
     * for the message (not the date over it), with the chat in front and its log shown.
     */
    private static void flash(final RecyclerView list, final int position, @Nullable final Object focus)
    {
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        for (int at = position - 1; (holder != null) && (holder.itemView.getHeight() <= 0); at--)
        {
            holder = list.findViewHolderForAdapterPosition(at);
        }
        final AirBubbleLayout bubble = (holder == null) ? null : AirMenuHighlightUi.shape(holder.itemView);
        if ((bubble != null) && (bubble.getWidth() > 0) && (bubble.getHeight() > 0))
        {
            bubble.light(FLASH_MS);
        }
        if ((focus == null) || (focus != giving))
        {
            return;
        }
        giving = null;
        final AirBubbleRow entry = (holder == null) ? null : AirBubbleRow.of(holder.itemView);
        final View speaks = (holder == null) ? null : AirFocusKeep.firstRead((entry != null) ? entry : holder.itemView);
        if ((speaks != null) && list.isShown() && AirChatSpeech.open(list))
        {
            speaks.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        }
    }
}
