package com.zoffcc.applications.trifa;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.TRIFAGlobals.global_self_connection_status;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (testers' ideas, 0.2.67): a chat opened with unread messages opens at the first of them, under
 * "Unread messages", and no longer at its end. iOS draws the same mark (ChatMovableDateCell, the transcript's
 * unread mark). The words stand in the middle of the log, as a day does (01.12.2026, #102), over that message;
 * since the redesign v2 as the kit draws a day, 12 medium in ink-2 with no plate. The message stands in the middle of the log when it fits, as iOS scrolls to it, and the jump button takes
 * the person on to the latest as before.
 * The mark stays where it is until the chat is left: messages that come in while it is open do not move it,
 * and a screen made again (a new theme or text size) keeps it. A chat that was left and is back has it over the
 * first message that came meanwhile (AirAbsence).
 *
 * What was unread is read before the chat clears it (is_new is reset on every open and resume and never drawn
 * in a row): as the chat opens, and once more as it is first in front. The first row of the log
 * among those carries the mark, so the order of the log (a group sorts by the later of sent and received) and
 * rows the log leaves out cannot misplace it. The mark is this decoration, drawn above that row, so no row
 * layout and no adapter position changes; TalkBack hears it once, as the chat opens there.
 */
final class AirUnreadMark extends RecyclerView.ItemDecoration
{
    static final long NONE = -1L;
    private static final String STATE_CHAT = "air_unread_mark_chat";
    private static final String STATE_ROW = "air_unread_mark_row";
    /** Layouts of the window to wait for the row the log opens at, before giving up on it. */
    private static final int LAYOUT_TRIES = 4;

    /** The id of the message at a position of the log; {@link #NONE} where there is none. */
    interface Rows
    {
        long idAt(int position);
    }

    /** The messages of the log written after the one with this id, in its order, as AirAbsence weighs them. */
    interface Entries
    {
        List<AirAbsence.Row> after(long lastRow);
    }

    private final Rows rows;
    private final Entries entries;
    /** What was unread when the chat opened, until a load of the log finds the first of it. */
    private Set<Long> unread = null;
    /** The message the mark stands over. */
    private long anchorId = NONE;
    /** KHANDAQ (01.12.2026, inbox #104): the last time the chat was left with its log in it; null for none. */
    private AirAbsence absence = null;
    /** Where the mark went for it; null until it has one. */
    private AirAbsence.Line line = null;
    /** Whether the log was loaded since the chat is in front. */
    private boolean loaded = false;

    private TextView label = null;
    /** The widest the words may be, as they were last laid out for. */
    private int labelWidest = -1;
    private int labelDirection = -1;

    AirUnreadMark(final Rows rows, final Entries entries)
    {
        this.rows = rows;
        this.entries = entries;
    }

    // ---- what was unread ----

    /** The unread messages of a conversation with one person, by id. Read before the chat clears them. */
    static Set<Long> unreadOfFriend(final String friendPubkey)
    {
        final Set<Long> ids = new HashSet<>();
        if ((orma == null) || (friendPubkey == null))
        {
            return ids;
        }
        try
        {
            // KHANDAQ (task 48, PWR-03): by index_unread_on_Message, the unread rows of the person, not those of every
            // chat, as the chat list's count (Message.is_newUnread).
            for (final Message m : orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).
                    is_newUnread().directionEq(0).toList())
            {
                // KHANDAQ (task 31): a message past its end is no unread message.
                if (m != null && !AutoDeleteFriend.hidden(m))
                {
                    ids.add(m.id);
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return ids;
    }

    /** The unread messages of a group, by id. Read before the chat clears them. */
    static Set<Long> unreadOfGroup(final String groupIdentifier)
    {
        return unreadOfGroup(groupIdentifier, ForumTopicPlace.GROUP);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the same for one place of the group, General or a topic:
     * the unread rows of the group read as above, those that stand in the place kept; every one for the group and its
     * feed.
     */
    static Set<Long> unreadOfGroup(final String groupIdentifier, final ForumTopicPlace place)
    {
        final Set<Long> ids = new HashSet<>();
        if ((orma == null) || (groupIdentifier == null))
        {
            return ids;
        }
        try
        {
            // KHANDAQ (task 48, PWR-03): by index_unread_on_GroupMessage, the unread rows of the group, not those of
            // every chat (GroupMessage.is_newUnread), as above.
            for (final GroupMessage m : orma.selectFromGroupMessage().
                    group_identifierEq(groupIdentifier.toLowerCase()).is_newUnread().directionEq(0).toList())
            {
                if ((m != null) && place.shows(m.forum_topic))
                {
                    ids.add(m.id);
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return ids;
    }

    /** Keeps what was unread as the chat opened, while it has no mark yet; back, it is AirAbsence's to say. */
    void capture(final Collection<Long> unreadIds)
    {
        if ((anchorId != NONE) || (unread != null) || (absence != null) || (unreadIds == null) || unreadIds.isEmpty())
        {
            return;
        }
        unread = new HashSet<>(unreadIds);
    }

    /**
     * After a load of a log of {@code count} rows: the first row that was unread takes the mark. Once per
     * capture; its position, or -1 when there is nothing to mark.
     */
    int resolve(final int count)
    {
        if (unread == null)
        {
            return -1;
        }
        final int position = firstUnreadPosition(rows, count, unread);
        unread = null;
        if (position >= 0)
        {
            anchorId = rows.idAt(position);
            absence = null;
        }
        return position;
    }

    /**
     * After a load of the log: puts the mark over the first row that was unread, or that came while the chat was
     * away, and opens the log there, then runs {@code after} (null for nothing) once the log stands there. True
     * when it did.
     */
    boolean place(final RecyclerView list, final Runnable after)
    {
        if ((list == null) || (list.getAdapter() == null))
        {
            return false;
        }
        // The first load since the chat is in front tells what came until then.
        final long nowMs = (!loaded && (absence != null)) ? absence.backMs : System.currentTimeMillis();
        loaded = true;
        final int count = list.getAdapter().getItemCount();
        final long before = anchorId;
        final int position = resolve(count);
        return show(list, (position >= 0) ? position : resolveAbsence(count, nowMs), before, after);
    }

    /**
     * KHANDAQ (01.12.2026, inbox #104): after a row joined the log of a chat that is back: the same, while the phone
     * gets what it missed. True when the log stays at its mark, and does not follow the row to its end.
     */
    boolean follow(final RecyclerView list, final Runnable after)
    {
        final long nowMs = System.currentTimeMillis();
        if (!loaded || (absence == null) || !absence.goesOn(nowMs) || (list == null) || (list.getAdapter() == null))
        {
            return false;
        }
        final long before = anchorId;
        return show(list, resolveAbsence(list.getAdapter().getItemCount(), nowMs), before, after);
    }

    private boolean show(final RecyclerView list, final int position, final long before, final Runnable after)
    {
        if (anchorId != before)
        {
            list.invalidateItemDecorations();
            runsAround(list, before);
            runsAround(list, anchorId);
        }
        if (position < 0)
        {
            return false;
        }
        openAt(list, position, anchorId != before, after);
        return true;
    }

    /** KHANDAQ (01.12.2026, #102): a run ends at the mark over the row {@code id}, and is whole where the mark stood. */
    private void runsAround(final RecyclerView list, final long id)
    {
        final int position = (id == NONE) ? -1 : firstUnreadPosition(rows, list.getAdapter().getItemCount(),
                                                                     Collections.singleton(id));
        if (position >= 0)
        {
            AirBubbles.marked(list.getAdapter(), list.getContext(), position);
        }
    }

    // ---- the chat left and back (KHANDAQ, 01.12.2026, inbox #104) ----

    /** The chat in front is left; with its files or a search in it ({@code log} false) it takes no mark, as before. */
    void left(final RecyclerView list, final boolean log, final boolean atEnd)
    {
        absence = null;
        if (log && (list != null) && (list.getAdapter() != null))
        {
            left(list.getAdapter().getItemCount(), atEnd, System.currentTimeMillis(), sleptMs());
        }
    }

    /** With {@code count} rows in its log. */
    void left(final int count, final boolean atEnd, final long nowMs, final long sleptMs)
    {
        long lastRow = NONE;
        for (int position = 0; position < count; position++)
        {
            lastRow = Math.max(lastRow, rows.idAt(position));
        }
        absence = new AirAbsence(lastRow, nowMs, sleptMs, atEnd);
        line = null;
    }

    /** The chat is in front again; the load of the log that follows marks what came meanwhile. */
    void back()
    {
        back(System.currentTimeMillis(), sleptMs(), global_self_connection_status == TOX_CONNECTION_NONE.value);
    }

    void back(final long nowMs, final long sleptMs, final boolean offline)
    {
        loaded = false;
        if (absence != null)
        {
            absence.back(nowMs, sleptMs, offline);
        }
    }

    /** The person is at work in the chat: what comes from here on is seen as it comes. */
    void touched()
    {
        if (absence != null)
        {
            absence.touched = true;
        }
    }

    /** The person touched the screen of the chat in front, or typed. */
    static void personAtWork()
    {
        final MessageListFragment chat = MainActivity.message_list_fragment;
        if ((chat != null) && (chat.unread_mark != null))
        {
            chat.unread_mark.touched();
        }
        final GroupMessageListFragment group = MainActivity.group_message_list_fragment;
        if ((group != null) && (group.unread_mark != null))
        {
            group.unread_mark.touched();
        }
    }

    /** How long the phone has slept since it started. */
    private static long sleptMs()
    {
        return SystemClock.elapsedRealtime() - SystemClock.uptimeMillis();
    }

    /**
     * With {@code count} rows in the log of a chat that is back, at {@code nowMs} (the first load of the log: as it
     * came back): the first row of the absence takes the mark, once. Where the log goes, or stays while the phone
     * gets what it missed; -1 when it does neither.
     */
    int resolveAbsence(final int count, final long nowMs)
    {
        if ((absence == null) || !absence.isBack())
        {
            return -1;
        }
        if (line == null)
        {
            final AirAbsence.Line found = AirAbsence.lineOf(entries.after(absence.lastRow), absence, nowMs);
            if (found.count == 0)
            {
                return -1;
            }
            line = found;
            anchorId = found.entry;
        }
        else if (!absence.goesOn(nowMs))
        {
            return -1;
        }
        // Touched between the return and this load, the log of a chat that is back stays where the person has it.
        return (line.moves && !absence.touched) ? firstUnreadPosition(rows, count, Collections.singleton(anchorId))
                                                : -1;
    }

    long anchorId()
    {
        return anchorId;
    }

    /** The first position of the log whose message was unread; -1 for none. */
    static int firstUnreadPosition(final Rows rows, final int count, final Set<Long> unread)
    {
        if ((rows == null) || (unread == null) || unread.isEmpty())
        {
            return -1;
        }
        for (int position = 0; position < count; position++)
        {
            if (unread.contains(rows.idAt(position)))
            {
                return position;
            }
        }
        return -1;
    }

    /** Where the top of the opened row goes in a log {@code room} high: its middle in the middle, or the top. */
    static int openedTop(final int room, final int rowHeight)
    {
        return Math.max(0, (room - rowHeight) / 2);
    }

    // ---- a screen made again ----

    void save(final Bundle state, final String chat)
    {
        if ((state != null) && (chat != null) && (anchorId != NONE))
        {
            state.putString(STATE_CHAT, chat);
            state.putLong(STATE_ROW, anchorId);
        }
    }

    /** The mark of the same chat, kept by {@link #save} when its screen was made again. */
    void restore(final Bundle state, final String chat)
    {
        if ((state == null) || (chat == null) || (anchorId != NONE))
        {
            return;
        }
        if (chat.equalsIgnoreCase(state.getString(STATE_CHAT)))
        {
            anchorId = state.getLong(STATE_ROW, NONE);
        }
    }

    // ---- the log ----

    private void openAt(final RecyclerView list, final int position, final boolean announce, final Runnable after)
    {
        final RecyclerView.LayoutManager manager = list.getLayoutManager();
        if (!(manager instanceof LinearLayoutManager))
        {
            return;
        }
        ((LinearLayoutManager) manager).scrollToPositionWithOffset(position, 0);
        // The next layout brings the row in; once it is done, the row is centred, found by its message, since a
        // reload in between can move it.
        list.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener()
        {
            private int tries = 0;

            @Override
            public void onGlobalLayout()
            {
                final View row = rowOf(list);
                if ((row == null) && (++tries < LAYOUT_TRIES))
                {
                    return;
                }
                list.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (row == null)
                {
                    return;
                }
                final int room = list.getHeight() - list.getPaddingTop() - list.getPaddingBottom();
                final int top = manager.getDecoratedTop(row);
                final int target = list.getPaddingTop() + openedTop(room, manager.getDecoratedMeasuredHeight(row));
                // KHANDAQ (01.12.2026, inbox #104): touched meanwhile, the log of a chat that is back stays.
                if ((top != target) && ((absence == null) || !absence.touched))
                {
                    list.scrollBy(0, top - target);
                }
                if (announce)
                {
                    // SEC-01 (docs/DESIGN-spaces.md 7.1): not over a lock coming over the chat; once it goes.
                    ToastGate.say(list, list.getContext().getString(R.string.air_unread_mark));
                }
                if (after != null)
                {
                    after.run();
                }
            }
        });
    }

    /** The row on screen that carries the mark, or null. */
    private View rowOf(final RecyclerView list)
    {
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View child = list.getChildAt(i);
            if (carries(list, child))
            {
                return child;
            }
        }
        return null;
    }

    private boolean carries(final RecyclerView list, final View row)
    {
        if (anchorId == NONE)
        {
            return false;
        }
        final int position = list.getChildAdapterPosition(row);
        return (position != RecyclerView.NO_POSITION) && (rows.idAt(position) == anchorId);
    }

    // ---- the mark ----

    @Override
    public void getItemOffsets(@NonNull final Rect outRect, @NonNull final View view, @NonNull final RecyclerView parent,
                               @NonNull final RecyclerView.State state)
    {
        outRect.setEmpty();
        if (!carries(parent, view))
        {
            return;
        }
        final TextView mark = label(parent);
        if (mark != null)
        {
            // The space over the words; the one under them is the row's own.
            outRect.top = parent.getResources().getDimensionPixelSize(R.dimen.kq_space_8) + mark.getMeasuredHeight();
        }
    }

    @Override
    public void onDraw(@NonNull final Canvas canvas, @NonNull final RecyclerView parent,
                       @NonNull final RecyclerView.State state)
    {
        if (anchorId == NONE)
        {
            return;
        }
        for (int i = 0; i < parent.getChildCount(); i++)
        {
            final View row = parent.getChildAt(i);
            if (!carries(parent, row))
            {
                continue;
            }
            final TextView mark = label(parent);
            if (mark == null)
            {
                continue;
            }
            final RecyclerView.LayoutParams params = (RecyclerView.LayoutParams) row.getLayoutParams();
            // Above the row, moving with it up and down; a swipe to reply moves the row alone, as on iOS.
            final float top = row.getTop() - params.topMargin - mark.getMeasuredHeight() + row.getTranslationY();
            final int width = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
            final int saved = canvas.save();
            canvas.translate(parent.getPaddingLeft() + (width - mark.getWidth()) / 2, top);
            if (row.getAlpha() < 1f)
            {
                canvas.saveLayerAlpha(0f, 0f, mark.getWidth(), mark.getHeight(), Math.round(row.getAlpha() * 255f));
            }
            mark.draw(canvas);
            canvas.restoreToCount(saved);
        }
    }

    /** The words, at most as wide as the widest bubble of the log. */
    private TextView label(final RecyclerView parent)
    {
        if (label == null)
        {
            label = (TextView) LayoutInflater.from(parent.getContext()).inflate(R.layout.air_unread_mark, parent, false);
        }
        int width = parent.getWidth();
        if (width <= 0)
        {
            width = parent.getMeasuredWidth();
        }
        width -= parent.getPaddingLeft() + parent.getPaddingRight();
        if (width <= 0)
        {
            return null;
        }
        final int widest = AirBubbleRow.widestIn(parent.getResources(), width);
        final int direction = parent.getLayoutDirection();
        if ((widest != labelWidest) || (direction != labelDirection))
        {
            label.setLayoutDirection(direction);
            label.measure(View.MeasureSpec.makeMeasureSpec(widest, View.MeasureSpec.AT_MOST),
                          View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            label.layout(0, 0, label.getMeasuredWidth(), label.getMeasuredHeight());
            labelWidest = widest;
            labelDirection = direction;
        }
        return label;
    }
}
