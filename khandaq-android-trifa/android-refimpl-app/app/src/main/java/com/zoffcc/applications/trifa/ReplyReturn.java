package com.zoffcc.applications.trifa;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayDeque;

/**
 * KHANDAQ (owner, 29.11): back to the reply, as in Telegram and on the desktop (#302). Every jump a tap on a reply's
 * quote makes leaves the reply on a way back, and the chat's down button goes back to the latest reply first, brought
 * to the middle and flashed as the quoted message was (ReplyTargetJump); with none left it goes to the end of the
 * chat, as before. The chat forgets the way at its end, on a send, and with itself (each chat has its own).
 * <p>
 * A reply is kept by its message's key (ReplySwipeCallback.messageKey), which outlives a reload of the list, with the
 * row it had as a hint. Main thread only.
 */
final class ReplyReturn
{
    /** As far back as the way goes: past it, the oldest reply drops off. */
    static final int MAX_STEPS = 100;

    /** The key of the message at a row of the list (ReplySwipeCallback.Trigger.messageKeyAt); null for none. */
    interface Keys
    {
        @Nullable
        Object keyAt(int position);
    }

    /** A reply on the way back: its message's key, and the row it had then. */
    private static final class Step
    {
        final Object key;
        final int position;

        Step(final Object key, final int position)
        {
            this.key = key;
            this.position = position;
        }
    }

    /** A tap on a quote while it is made: the quote and what it names. */
    private static final class Tap
    {
        final View quote;
        final MessageReplyHelper.ReplyMeta meta;

        Tap(final View quote, final MessageReplyHelper.ReplyMeta meta)
        {
            this.quote = quote;
            this.meta = meta;
        }
    }

    /** The tap being made, for the chat it reaches to see which reply it comes from (tappedRow); null between taps. */
    @Nullable
    private static Tap tapping = null;

    /** The latest reply last. */
    private final ArrayDeque<Step> steps = new ArrayDeque<>();

    /**
     * The tap on the quote of a reply (ChatBubbleUiHelper.bind_reply_quote): {@code jump} goes to the quoted message,
     * and the chat it reaches can tell the reply the tap comes from (tappedRow) while it does.
     */
    static void tap(@NonNull final View quote, @NonNull final MessageReplyHelper.ReplyMeta meta,
                    @NonNull final ChatBubbleUiHelper.ReplyQuoteClickListener jump)
    {
        final Tap outer = tapping;
        tapping = new Tap(quote, meta);
        try
        {
            // KHANDAQ (APP-13 a11): TalkBack's focus on the quote goes to the message it brings up (ReplyTargetJump).
            ReplyTargetJump.follow(quote, () -> {
                jump.onReplyQuoteClicked(meta);
                return true;
            });
        }
        finally
        {
            tapping = outer;
        }
    }

    /**
     * The row of {@code list} whose quote's tap is going to {@code meta}'s message now; NO_POSITION for a jump no tap
     * on this list makes.
     */
    static int tappedRow(@NonNull final RecyclerView list, @Nullable final MessageReplyHelper.ReplyMeta meta)
    {
        final Tap now = tapping;
        if ((now == null) || (meta == null) || (now.meta != meta))
        {
            return RecyclerView.NO_POSITION;
        }
        final RecyclerView.ViewHolder row = list.findContainingViewHolder(now.quote);
        return (row == null) ? RecyclerView.NO_POSITION : row.getBindingAdapterPosition();
    }

    /** A jump left the reply with this key, at this row; a second jump from the same reply leaves it once. */
    void leave(@Nullable final Object key, final int position)
    {
        if (key == null)
        {
            return;
        }
        final Step last = steps.peekLast();
        if ((last != null) && last.key.equals(key))
        {
            steps.removeLast();
        }
        steps.addLast(new Step(key, position));
        while (steps.size() > MAX_STEPS)
        {
            steps.removeFirst();
        }
    }

    /** True while there is a reply to go back to. */
    boolean hasWayBack()
    {
        return !steps.isEmpty();
    }

    /**
     * The row of the latest reply on the way back that the list of {@code count} rows still holds, taken off the way
     * with the replies gone from the list meanwhile (deleted); NO_POSITION once the way is empty.
     */
    int back(@NonNull final Keys keys, final int count)
    {
        final ReplySwipeCallback.Trigger rows = new ReplySwipeCallback.Trigger()
        {
            @Override
            public Object messageKeyAt(final int position)
            {
                return keys.keyAt(position);
            }

            @Override
            public void onReply(final int position)
            {
            }
        };
        while (!steps.isEmpty())
        {
            final Step step = steps.removeLast();
            final int position = ReplySwipeCallback.positionOf(step.key, step.position, count, rows);
            if (position != RecyclerView.NO_POSITION)
            {
                return position;
            }
        }
        return RecyclerView.NO_POSITION;
    }

    /** The way back is forgotten. */
    void clear()
    {
        steps.clear();
    }
}
