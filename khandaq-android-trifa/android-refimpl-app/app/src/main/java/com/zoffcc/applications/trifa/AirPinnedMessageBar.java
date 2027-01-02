package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * KHANDAQ (wave 1, 30.11.2026): the plate "Pinned Message" over the log of a conversation or a group, with the start
 * of the message the chat has pinned (MessagePins). A tap brings the message to the middle of the log and makes it
 * glow, as a tap on a quote does (ReplyTargetJump); the cross unpins it. A message that is gone (deleted here or by
 * its author) unpins itself, and the plate goes: the log asks again after each load and after each change of its
 * rows ({@link #watcher}).
 * <p>
 * KHANDAQ (inbox #110, 04.12.2026): a chat has several pins (MessagePins), as in Telegram (design/DESIGN.md, "Pinned
 * messages"). The plate shows one: the latest when the chat opens, a new one right after Pin. With several its title
 * counts "Pinned Message N of M" in the order they were made; a tap goes to its message and the plate moves on to the
 * pin before it, after the earliest to the latest; the cross unpins the one it shows, and the plate shows the one
 * before.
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

        /**
         * The words of the message {@code id}, from the log or the database; null when it is gone.
         *
         * @throws MessagePins.NotRead when the database did not read it (toListOrFail): nothing is known of it.
         */
        @Nullable
        String wordsOf(long id) throws MessagePins.NotRead;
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

    /**
     * The plate of the chat on screen in plain numbers: which of the chat's pins it shows. It asks {@link #look} each
     * time the pins may have changed; a tap and the cross move it on.
     */
    static final class Plate
    {
        @Nullable
        private String chatKey;
        private long shown = MessagePins.NONE;
        /** The pins it saw when it last looked; null before it looked at this chat. */
        @Nullable
        private List<Long> seen;

        /**
         * The pin it shows now that {@code chatKey} has {@code pins}: the latest when the chat has just opened; one
         * made since it last looked (the latest of them: Pin shows its message at once); else the one it showed while
         * it is pinned; else the latest. {@link MessagePins#NONE} for no pin.
         */
        long look(@Nullable final String chatKey, final List<Long> pins)
        {
            final boolean sameChat = chatKey != null && chatKey.equals(this.chatKey);
            this.chatKey = chatKey;
            shown = shownAfter(pins, sameChat ? seen : null, shown);
            seen = new ArrayList<>(pins);
            return shown;
        }

        /** A tap: the pin it showed is the one to go to; it shows the one before it, the latest after the earliest. */
        long tap(final List<Long> pins)
        {
            final long tapped = shown;
            shown = before(pins, tapped);
            return tapped;
        }

        /** The cross: the pin it showed is the one to unpin; it shows the one before it, nothing after the last. */
        long cross(final List<Long> pins)
        {
            final long crossed = shown;
            final long next = before(pins, crossed);
            shown = next == crossed ? MessagePins.NONE : next;
            final List<Long> left = new ArrayList<>(pins);
            left.remove(crossed);
            seen = left;
            return crossed;
        }

        long shown()
        {
            return shown;
        }

        /** N of "Pinned Message N of M": where the pin it shows stands in the order they were made, from 1. */
        int number(final List<Long> pins)
        {
            return pins.indexOf(shown) + 1;
        }
    }

    /** Shows a pinned message of {@code chatKey} on the plate of {@code screen}, or no plate. Main thread. */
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
        Object kept = bar.getTag(R.id.air_pinned_bar);
        if (!(kept instanceof Plate))
        {
            kept = new Plate();
            bar.setTag(R.id.air_pinned_bar, kept);
        }
        final Plate plate = (Plate) kept;
        // The loaded rows answer for the pins they hold; the database for the others.
        final Set<Long> loaded = new HashSet<>();
        for (int i = 0; i < log.count(); i++)
        {
            loaded.add(log.idAt(i));
        }
        final List<Long> pins = MessagePins.resolve(prefs, chatKey,
                                                    pinned -> loaded.contains(pinned) || log.wordsOf(pinned) != null);
        final long id = plate.look(chatKey, pins);
        final String words = id == MessagePins.NONE ? null : wordsOrNone(log, id);
        if (words == null)
        {
            bar.setVisibility(View.GONE);
            return;
        }
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): the words as drawn, without the emoji the rules hide.
        final String line = oneLine(KhandaqEmojiShown.line(context, words));
        final String title = pins.size() <= 1
                             ? context.getString(R.string.air_msg_pinned_title)
                             : AirUi.localDigits(context, context.getString(R.string.air_msg_pinned_count_format,
                                                                            plate.number(pins), pins.size()));
        final TextView heading = bar.findViewById(R.id.air_pinned_title);
        heading.setText(title);
        final TextView text = bar.findViewById(R.id.air_pinned_text);
        text.setText(line);
        arrange(bar.findViewById(R.id.air_pinned_words), text,
                KqInterfaceSize.systemScale(context.getResources()) >= AirTranscript.TILE_COLUMN_FONT_SCALE);
        bar.setContentDescription(title + SpokenJoin.of(context).sentences + line);
        bar.setOnClickListener(v -> {
            final int position = positionOf(log, plate.tap(pins));
            if (position >= 0)
            {
                ReplyTargetJump.show(list, position);
            }
            else
            {
                // A search or the paged history leaves it out of the log for now.
                AirComposerNotice.say(context.getString(R.string.air_msg_pinned_not_loaded), false);
            }
            bind(screen, list, chatKey, log);
        });
        final View close = bar.findViewById(R.id.air_pinned_close);
        close.setOnClickListener(v -> {
            MessagePins.unpin(prefs, chatKey, plate.cross(pins));
            bind(screen, list, chatKey, log);
        });
        bar.setVisibility(View.VISIBLE);
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1): the words of {@code id}; none while the database does not read it. */
    @Nullable
    private static String wordsOrNone(final Log log, final long id)
    {
        try
        {
            return log.wordsOf(id);
        }
        catch (MessagePins.NotRead e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (redesign v2, C03/C06): the title and the words on one line, the words taking what the title leaves, as
     * the kit's pinned line; at the large text sizes ({@code stacked}) the words under the title, where the kit's line
     * wraps, so they are never squeezed out. Only what changes is set again.
     */
    static void arrange(@Nullable final LinearLayout words, @Nullable final TextView text, final boolean stacked)
    {
        if ((words == null) || (text == null))
        {
            return;
        }
        final int orientation = stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
        if (words.getOrientation() == orientation)
        {
            return;
        }
        words.setOrientation(orientation);
        text.setLayoutParams(stacked ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                     ViewGroup.LayoutParams.WRAP_CONTENT)
                                     : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** The pin a plate shows once the pins are {@code pins}: see {@link Plate#look}; {@code seen} null: just opened. */
    static long shownAfter(final List<Long> pins, @Nullable final List<Long> seen, final long shown)
    {
        if (pins.isEmpty())
        {
            return MessagePins.NONE;
        }
        if (seen != null)
        {
            for (int i = pins.size() - 1; i >= 0; i--)
            {
                if (!seen.contains(pins.get(i)))
                {
                    return pins.get(i);
                }
            }
            if (pins.contains(shown))
            {
                return shown;
            }
        }
        return pins.get(pins.size() - 1);
    }

    /** The pin before {@code id} in the order they were made; the latest after the earliest. */
    static long before(final List<Long> pins, final long id)
    {
        if (pins.isEmpty())
        {
            return MessagePins.NONE;
        }
        final int at = pins.indexOf(id);
        return at > 0 ? pins.get(at - 1) : pins.get(pins.size() - 1);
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
