package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * KHANDAQ (task 19 B, 03.12.2026): what a conversation does with its marks of the chat list
 * (docs/DESIGN-chatlist-badges.md): a message seen on the screen leaves them (§1), at most every 250 ms and once more as
 * the conversation goes off the screen (§8); the two round buttons over its down button go to the first message of
 * their kind in the log, with its count, and a long press offers Mark all as read (§5); a chat opened with nothing
 * unread stands at its first mention, else at its first new reaction (§4). Main thread only.
 */
final class ChatBadgeJumps implements ChatBadgeBook.Listener
{
    /** How long a look at the rows on the screen waits, so that a scroll writes once (§8). */
    static final long SEEN_DELAY_MS = 250L;
    /** Marks whose message the log no longer holds that one tap drops before it gives up. */
    static final int TRIES = 8;

    /** The log of the conversation, as the buttons need it. */
    interface Rows
    {
        int count();

        /** The key of the message at {@code position} (ChatBadgeBook.entryOf its row id); null for none. */
        @Nullable
        String entryAt(int position);
    }

    /** The two buttons as the screen shows them. */
    interface Buttons
    {
        /** The button of {@code kind} shows {@code count} (none: it hides), the reaction one {@code emoji}. */
        void show(ChatBadges.Kind kind, int count, String emoji);

        /** A tap and a long press on the button of {@code kind} go to {@code jumps}. */
        void wire(ChatBadgeJumps jumps);
    }

    /** Where the conversation is. */
    interface State
    {
        /** In front and not covered by another screen (MSG-16); a menu or a sheet over it does not count. */
        boolean onScreen();

        /** The log holds the whole chat: not a search, not its files alone. */
        boolean logWhole();
    }

    /** How a message is brought to the middle and lit: as a tap on a quote does. A test puts its own. */
    interface Jump
    {
        void show(RecyclerView list, int position);
    }

    static Jump jump = ReplyTargetJump::show;

    private static final CopyOnWriteArrayList<ChatBadgeJumps> LIVE = new CopyOnWriteArrayList<>();
    /** Select is on: the buttons hide (§5). */
    private static boolean selecting = false;

    final String chat;
    private final RecyclerView list;
    private final Rows rows;
    private final State state;
    private final Buttons buttons;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable look = () -> {
        lookPending = false;
        checkSeen(false);
        update();
    };
    private boolean lookPending = false;
    /** The log was loaded once: before it, the buttons wait, so that a mark of a message on the screen never shows. */
    private boolean ready = false;
    /** The marks seen by this look are being written: what the book tells of them asks for no other look. */
    private boolean looking = false;
    /** The counts the buttons show now: a hidden one stays hidden while a look is due (see update). */
    private int reactionsShown = 0;
    private int mentionsShown = 0;
    private final RecyclerView.OnScrollListener scrolled = new RecyclerView.OnScrollListener()
    {
        @Override
        public void onScrolled(@NonNull final RecyclerView recyclerView, final int dx, final int dy)
        {
            schedule();
        }
    };
    private final View.OnLayoutChangeListener laidOut =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> schedule();

    ChatBadgeJumps(final String chat, final RecyclerView list, final Rows rows, final State state,
                   final Buttons buttons)
    {
        this.chat = chat;
        this.list = list;
        this.rows = rows;
        this.state = state;
        this.buttons = buttons;
    }

    /**
     * The buttons of the conversation on {@code screen} (which holds air_badge_jumps), for {@code chat} as the book
     * keys it; null when the screen has none.
     */
    @Nullable
    static ChatBadgeJumps attach(@Nullable final View screen, final String chat, @Nullable final RecyclerView list,
                                 final Rows rows, final State state)
    {
        if (screen == null || list == null || screen.findViewById(R.id.air_badge_jumps) == null)
        {
            return null;
        }
        return start(new ChatBadgeJumps(chat, list, rows, state, new ScreenButtons(screen)));
    }

    /** The buttons start hearing the list, the book and Select. */
    static ChatBadgeJumps start(final ChatBadgeJumps jumps)
    {
        jumps.buttons.wire(jumps);
        jumps.list.addOnScrollListener(jumps.scrolled);
        jumps.list.addOnLayoutChangeListener(jumps.laidOut);
        ChatBadgeBook.addListener(jumps);
        LIVE.add(jumps);
        jumps.update();
        return jumps;
    }

    /** The conversation went: nothing is heard any more. */
    void detach()
    {
        handler.removeCallbacks(look);
        lookPending = false;
        list.removeOnScrollListener(scrolled);
        list.removeOnLayoutChangeListener(laidOut);
        ChatBadgeBook.removeListener(this);
        LIVE.remove(this);
    }

    /** Select went on or off, in whichever conversation is in front. */
    static void setSelecting(final boolean on)
    {
        if (selecting == on)
        {
            return;
        }
        selecting = on;
        for (final ChatBadgeJumps jumps : LIVE)
        {
            jumps.update();
        }
    }

    @Override
    public void onChatBadgesChanged(final String changed)
    {
        if (chat.equals(changed))
        {
            if (!looking)
            {
                schedule();
            }
            update();
        }
    }

    /** The buttons show what the chat holds now. */
    void update()
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        final ChatBadges.Summary summary = book == null ? ChatBadges.Summary.NONE : book.summary(chat);
        final boolean shown = ready && !selecting && state.logWhole();
        // A button that is hidden stays hidden while a look at the screen is due: a mark of a message already on the
        // screen goes within 250 ms and never flashes a button.
        reactionsShown = shown && !(lookPending && reactionsShown == 0) ? summary.reactions : 0;
        mentionsShown = shown && !(lookPending && mentionsShown == 0) ? summary.mentions : 0;
        buttons.show(ChatBadges.Kind.REACTION, reactionsShown, summary.emoji);
        buttons.show(ChatBadges.Kind.MENTION, mentionsShown, "");
    }

    /** The log of the conversation was loaded (again): the buttons show what is left once a look is made. */
    void loaded()
    {
        ready = true;
        schedule();
        update();
    }

    /** A look at the rows on the screen, once the scroll or the layout settles. */
    void schedule()
    {
        if (lookPending || !state.onScreen())
        {
            return;
        }
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null || book.summary(chat).isEmpty())
        {
            return;
        }
        lookPending = true;
        handler.postDelayed(look, SEEN_DELAY_MS);
    }

    /** The conversation goes off the screen: a look that was due is made now, as it stood. */
    void leaving()
    {
        if (!lookPending)
        {
            return;
        }
        handler.removeCallbacks(look);
        lookPending = false;
        checkSeen(true);
        update();
    }

    /**
     * The rows on the screen whose message holds a mark leave the marks, in one write. A row folded into the one
     * before it (the other items of an album, with no height) is seen with it. {@code due}: a look that was asked for
     * while the conversation was on the screen.
     */
    void checkSeen(final boolean due)
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null || (!due && !state.onScreen()) || !state.logWhole() || book.summary(chat).isEmpty())
        {
            return;
        }
        final int viewTop = 0;
        final int viewBottom = list.getHeight();
        final List<String> seen = new ArrayList<>();
        boolean lastSeen = false;
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View child = list.getChildAt(i);
            final int position = list.getChildAdapterPosition(child);
            if (position == RecyclerView.NO_POSITION)
            {
                continue;
            }
            final int shift = Math.round(child.getTranslationY());
            final int top = child.getTop() + shift;
            final int bottom = child.getBottom() + shift;
            final boolean rowSeen;
            if (bottom <= top)
            {
                rowSeen = lastSeen;
            }
            else
            {
                rowSeen = ChatBadges.rowSeen(top, bottom, viewTop, viewBottom, true);
                lastSeen = rowSeen;
            }
            if (!rowSeen)
            {
                continue;
            }
            final String entry = rows.entryAt(position);
            if (entry != null && book.holds(chat, entry) && !seen.contains(entry))
            {
                seen.add(entry);
            }
        }
        if (!seen.isEmpty())
        {
            looking = true;
            try
            {
                book.seen(chat, seen);
            }
            finally
            {
                looking = false;
            }
        }
    }

    /**
     * The first message of {@code kind} in the log comes to the middle and is lit (ReplyTargetJump); a mark whose
     * message the log no longer holds goes, and the next is tried. True when one was shown.
     */
    boolean showNext(final ChatBadges.Kind kind)
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null)
        {
            return false;
        }
        for (int tries = 0; tries < TRIES; tries++)
        {
            final String target = book.summary(chat).target(kind);
            if (target.isEmpty())
            {
                return false;
            }
            final int position = positionOf(target);
            if (position >= 0)
            {
                jump.show(list, position);
                return true;
            }
            if (!state.logWhole())
            {
                // A search or the files alone leave it out for now: the mark stays.
                return false;
            }
            book.drop(chat, target);
        }
        return false;
    }

    /**
     * A chat opened from its row with nothing unread stands at its first unread mention, else at its first new
     * reaction (§4); true when it moved.
     */
    boolean showFirst()
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null || !state.logWhole())
        {
            return false;
        }
        final ChatBadges.Summary summary = book.summary(chat);
        switch (ChatBadges.openAt(0, summary.mentions > 0, summary.reactions > 0))
        {
            case MENTION:
                return showNext(ChatBadges.Kind.MENTION);
            case REACTION:
                return showNext(ChatBadges.Kind.REACTION);
            case UNREAD:
            case END:
            default:
                return false;
        }
    }

    /**
     * KHANDAQ (inbox #123): whether showFirst leads the chat just opened to a mark (a mention, a reaction) rather than
     * leaving it to the kept place (DESIGN-resume-position.md section 4).
     */
    boolean leadsOnOpen()
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null || !state.logWhole())
        {
            return false;
        }
        final ChatBadges.Summary summary = book.summary(chat);
        final ChatBadges.OpenAt at = ChatBadges.openAt(0, summary.mentions > 0, summary.reactions > 0);
        return (at == ChatBadges.OpenAt.MENTION) || (at == ChatBadges.OpenAt.REACTION);
    }

    /** Mark all as read of one button: the marks of that kind go from the chat (§5, decision D4). */
    void markRead(final ChatBadges.Kind kind)
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book != null)
        {
            book.clear(chat, kind);
        }
    }


    private int positionOf(final String entry)
    {
        final int count = rows.count();
        for (int position = 0; position < count; position++)
        {
            if (entry.equals(rows.entryAt(position)))
            {
                return position;
            }
        }
        return -1;
    }

    /** The buttons of air_badge_jumps on a screen. */
    static final class ScreenButtons implements Buttons
    {
        private final View reactionButton;
        private final TextView reactionGlyph;
        private final TextView reactionCount;
        private final View mentionButton;
        private final TextView mentionCount;

        ScreenButtons(final View screen)
        {
            reactionButton = screen.findViewById(R.id.air_badge_jump_reaction);
            reactionGlyph = screen.findViewById(R.id.air_badge_jump_reaction_glyph);
            reactionCount = screen.findViewById(R.id.air_badge_jump_reaction_count);
            mentionButton = screen.findViewById(R.id.air_badge_jump_mention);
            mentionCount = screen.findViewById(R.id.air_badge_jump_mention_count);
        }

        @Override
        public void show(final ChatBadges.Kind kind, final int count, final String emoji)
        {
            final boolean mention = kind == ChatBadges.Kind.MENTION;
            final View button = mention ? mentionButton : reactionButton;
            final boolean visible = count > 0;
            button.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (!visible)
            {
                return;
            }
            if (!mention && !emoji.equals(reactionGlyph.getText().toString()))
            {
                reactionGlyph.setText(emoji);
            }
            final Context context = button.getContext();
            (mention ? mentionCount : reactionCount).setText(AirUi.countText(context, count));
            button.setContentDescription(context.getString(mention ? R.string.air_badge_next_mention
                                                                   : R.string.air_badge_next_reaction, count));
        }

        @Override
        public void wire(final ChatBadgeJumps jumps)
        {
            reactionButton.setOnClickListener(v -> jumps.showNext(ChatBadges.Kind.REACTION));
            mentionButton.setOnClickListener(v -> jumps.showNext(ChatBadges.Kind.MENTION));
            reactionButton.setOnLongClickListener(v -> offerMarkRead(v, jumps, ChatBadges.Kind.REACTION));
            mentionButton.setOnLongClickListener(v -> offerMarkRead(v, jumps, ChatBadges.Kind.MENTION));
        }

        private static boolean offerMarkRead(final View anchor, final ChatBadgeJumps jumps,
                                             final ChatBadges.Kind kind)
        {
            final PopupMenu menu = new PopupMenu(anchor.getContext(), anchor);
            menu.getMenu().add(R.string.air_badge_mark_all_read).setOnMenuItemClickListener(item -> {
                jumps.markRead(kind);
                return true;
            });
            menu.show();
            return true;
        }
    }
}
