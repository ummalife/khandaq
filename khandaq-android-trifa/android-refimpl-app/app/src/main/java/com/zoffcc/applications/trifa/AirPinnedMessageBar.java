package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (wave 1, 30.11.2026): the plate "Pinned Message" over the log of a conversation or a group, with the start
 * of the message the chat has pinned (MessagePins). A tap brings the message to the middle of the log and makes it
 * glow, as a tap on a quote does (ReplyTargetJump); the cross unpins it. A message that is gone (deleted here or by
 * its author) unpins itself, and the plate goes: the log asks again after each load and after each change of its
 * rows ({@link #watcher}).
 */
final class AirPinnedMessageBar
{
    /** After a burst of changes of the log, the plate looks once. */
    private static final long SETTLE_MS = 150L;

    /** The log of a chat, as the plate needs it. */
    interface Log
    {
        int count();

        /** The row id of the message at {@code position}, -1 for none. */
        long idAt(int position);

        /** The words of the message {@code id}, from the log or the database; null when it is gone. */
        @Nullable
        String wordsOf(long id);
    }

    private AirPinnedMessageBar()
    {
    }

    /** The plates of the chats on screen show what is pinned now: after Pin or Unpin in the menu of a message. */
    static void refreshShown()
    {
        final MessageListFragment direct = MainActivity.message_list_fragment;
        if (direct != null)
        {
            direct.refresh_pinned_bar();
        }
        final GroupMessageListFragment group = MainActivity.group_message_list_fragment;
        if (group != null)
        {
            group.refresh_pinned_bar();
        }
    }

    /** Shows the pinned message of {@code chatKey} on the plate of {@code screen}, or no plate. Main thread. */
    static void bind(@Nullable final View screen, @Nullable final RecyclerView list, @Nullable final String chatKey,
                     final Log log)
    {
        final View bar = screen == null ? null : screen.findViewById(R.id.air_pinned_bar);
        if (bar == null)
        {
            return;
        }
        final Context context = bar.getContext();
        final SharedPreferences prefs = MessagePins.prefs(context);
        final String[] words = {null};
        final long id = MessagePins.resolve(prefs, chatKey, pinned -> (words[0] = log.wordsOf(pinned)) != null);
        if (id == MessagePins.NONE)
        {
            bar.setVisibility(View.GONE);
            return;
        }
        final String line = oneLine(words[0]);
        final TextView text = bar.findViewById(R.id.air_pinned_text);
        text.setText(line);
        bar.setContentDescription(context.getString(R.string.air_msg_pinned_title) + ". " + line);
        bar.setOnClickListener(v -> {
            final int position = positionOf(log, id);
            if (position >= 0)
            {
                ReplyTargetJump.show(list, position);
            }
            else
            {
                // A search or the paged history leaves it out of the log for now.
                AirComposerNotice.say(context.getString(R.string.air_msg_pinned_not_loaded), false);
            }
        });
        final View close = bar.findViewById(R.id.air_pinned_close);
        close.setOnClickListener(v -> {
            MessagePins.unpin(prefs, chatKey);
            bind(screen, list, chatKey, log);
        });
        bar.setVisibility(View.VISIBLE);
    }

    /** Where the message {@code id} stands in the log, -1 when the log does not hold it. */
    static int positionOf(final Log log, final long id)
    {
        for (int i = 0; i < log.count(); i++)
        {
            if (log.idAt(i) == id)
            {
                return i;
            }
        }
        return -1;
    }

    /** The start of the message on one line: its lines joined by spaces. */
    static String oneLine(@Nullable final String words)
    {
        return words == null ? "" : words.replaceAll("\\s+", " ").trim();
    }

    /** Asks {@code refresh} on the main thread once what changes now has settled. Any thread. */
    static void soon(final Runnable refresh)
    {
        Main.HANDLER.removeCallbacks(refresh);
        Main.HANDLER.postDelayed(refresh, SETTLE_MS);
    }

    /** Asks {@code refresh} once a burst of changes of the log has settled. */
    static RecyclerView.AdapterDataObserver watcher(final Runnable refresh)
    {
        return new RecyclerView.AdapterDataObserver()
        {
            private void settle()
            {
                soon(refresh);
            }

            @Override
            public void onChanged()
            {
                settle();
            }

            @Override
            public void onItemRangeChanged(final int positionStart, final int itemCount)
            {
                settle();
            }

            @Override
            public void onItemRangeInserted(final int positionStart, final int itemCount)
            {
                settle();
            }

            @Override
            public void onItemRangeRemoved(final int positionStart, final int itemCount)
            {
                settle();
            }
        };
    }

    /** The fragment goes: nothing it asked for runs after it. */
    static void forget(final Runnable refresh)
    {
        Main.HANDLER.removeCallbacks(refresh);
    }

    /** The main thread's handler, made at its first use: the pure parts above run in unit tests without a looper. */
    private static final class Main
    {
        static final Handler HANDLER = new Handler(Looper.getMainLooper());
    }
}
