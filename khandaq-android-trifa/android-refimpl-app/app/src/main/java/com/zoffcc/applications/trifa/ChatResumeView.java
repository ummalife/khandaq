package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * KHANDAQ (inbox #123): what the two message lists do round AirResume (docs/DESIGN-resume-position.md): the reading
 * place read off the rows laid out when the chat is left, the log placed there when it is opened again, and the new
 * messages of others that came below while the end was not in view, for the count of the button down. Main thread.
 */
final class ChatResumeView
{
    /** The rows of a message list, by their place in its adapter. */
    interface Rows
    {
        int count();

        /** The message's row id at a place, 0 for none. */
        long idAt(int position);

        /** The message's time in the order of the log, in ms. */
        long timeAt(int position);

        /** A service line, which is no anchor. */
        boolean serviceAt(int position);
    }

    /** The messages of others that came below while the end was not in view, by row id. */
    private final Set<Long> newBelow = new HashSet<>();
    /** Select is on in the chat shown (ToolbarActionMode). */
    private static boolean selecting = false;

    static boolean selecting()
    {
        return selecting;
    }

    /** Select begins or ends: the down button of the chat shown hides or comes back (section 6). */
    static void setSelecting(final boolean on)
    {
        if (selecting == on)
        {
            return;
        }
        selecting = on;
        final MessageListFragment direct = MainActivity.message_list_fragment;
        if (direct != null)
        {
            direct.resume_refresh();
        }
        final GroupMessageListFragment group = MainActivity.group_message_list_fragment;
        if (group != null)
        {
            group.resume_refresh();
        }
    }

    /**
     * The down button hides while the log shows something else than the chat (Select, a search that filters it, the
     * files alone), and comes back above the end once it shows the chat again; at the end its own fade has it.
     */
    static void placeButton(@Nullable final View button, final boolean atEnd, final boolean hidden)
    {
        if (button == null)
        {
            return;
        }
        if (hidden)
        {
            if (button.getVisibility() == View.VISIBLE)
            {
                button.setVisibility(View.INVISIBLE);
            }
            return;
        }
        if (!atEnd && (button.getVisibility() != View.VISIBLE))
        {
            button.setScaleX(1f);
            button.setScaleY(1f);
            button.setVisibility(View.VISIBLE);
        }
    }

    /**
     * The reading place of the list as it is laid out: the end while its last row shows, else the first message row at
     * least half in view, its offset in dp. Rows with no height (the other items of an album) are no anchor.
     */
    static AirResume.Place placeOf(final RecyclerView list, final LinearLayoutManager layout, final Rows rows)
    {
        final int count = rows.count();
        if ((count <= 0) || ReplyTargetJump.showsTheEnd(layout))
        {
            return AirResume.Place.END;
        }
        final float density = list.getResources().getDisplayMetrics().density;
        final int viewTop = list.getPaddingTop();
        final int viewBottom = list.getHeight() - list.getPaddingBottom();
        final List<AirResume.Row> shown = new ArrayList<>();
        final List<Long> times = new ArrayList<>();
        for (int i = 0; i < layout.getChildCount(); i++)
        {
            final View child = layout.getChildAt(i);
            final int position = (child == null) ? RecyclerView.NO_POSITION : layout.getPosition(child);
            if ((position == RecyclerView.NO_POSITION) || (position >= count))
            {
                continue;
            }
            final long id = rows.idAt(position);
            final int top = layout.getDecoratedTop(child);
            final int bottom = layout.getDecoratedBottom(child);
            if ((id <= 0L) || (bottom <= top))
            {
                continue;
            }
            shown.add(new AirResume.Row(rows.serviceAt(position) ? AirResume.Kind.SERVICE : AirResume.Kind.MESSAGE,
                                        Long.toString(id), top / density, bottom / density));
            times.add(rows.timeAt(position));
        }
        // The last message of the chat stands below what the list shows: the log is not at its end.
        final double below = 2.0 * (viewBottom - viewTop) / density + 1;
        shown.add(new AirResume.Row(AirResume.Kind.MESSAGE, "", below, below + 1));
        final AirResume.Place place = AirResume.place(shown, viewTop / density, viewBottom / density);
        if (place.atEnd)
        {
            return AirResume.Place.END;
        }
        for (int i = 0; i < shown.size() - 1; i++)
        {
            if (shown.get(i).id.equals(place.anchor))
            {
                return place.withTime(times.get(i));
            }
        }
        return AirResume.Place.END;
    }

    /**
     * Places the list at the chat's kept place (sections 4 and 5): its anchor, or the newest message not later than
     * it, at the offset kept, with no motion. False when the chat stands at its end: nothing kept, or nothing of it
     * left, which forgets it.
     */
    static boolean restore(final RecyclerView list, final LinearLayoutManager layout, final Rows rows,
                           final SharedPreferences prefs, @Nullable final String chatKey)
    {
        final AirResume.Place kept = ChatResumeStore.read(prefs, chatKey);
        final int count = rows.count();
        if (kept.atEnd || (count <= 0))
        {
            return false;
        }
        final List<AirResume.Held> held = new ArrayList<>(count);
        final List<Integer> positions = new ArrayList<>(count);
        for (int position = 0; position < count; position++)
        {
            final long id = rows.idAt(position);
            if ((id > 0L) && !rows.serviceAt(position))
            {
                held.add(new AirResume.Held(Long.toString(id), rows.timeAt(position)));
                positions.add(position);
            }
        }
        final AirResume.OpenAt open = AirResume.openAt(new AirResume.RowFacts(0, null, null), kept, held, false);
        if (open.at != AirResume.At.PLACE)
        {
            ChatResumeStore.write(prefs, chatKey, AirResume.Place.END);
            return false;
        }
        int position = RecyclerView.NO_POSITION;
        for (int i = 0; i < held.size(); i++)
        {
            if (held.get(i).id.equals(open.message))
            {
                position = positions.get(i);
                break;
            }
        }
        if (position == RecyclerView.NO_POSITION)
        {
            return false;
        }
        final float density = list.getResources().getDisplayMetrics().density;
        layout.scrollToPositionWithOffset(position, Math.round((float) (open.offset * density)));
        return true;
    }

    /** A message of others came while the end was not in view. */
    void came(final long id)
    {
        if (id > 0L)
        {
            newBelow.add(id);
        }
    }

    /** The end is in view, or the chat was opened again (R2: opening reads it all): nothing is new below. */
    void clear()
    {
        newBelow.clear();
    }

    int count()
    {
        return newBelow.size();
    }

    /** The new ones now at least half in view are no more; true when the count changed. */
    boolean seen(final RecyclerView list, final LinearLayoutManager layout, final Rows rows)
    {
        if (newBelow.isEmpty())
        {
            return false;
        }
        final int viewTop = list.getPaddingTop();
        final int viewBottom = list.getHeight() - list.getPaddingBottom();
        final int count = rows.count();
        boolean changed = false;
        for (int i = 0; i < layout.getChildCount(); i++)
        {
            final View child = layout.getChildAt(i);
            final int position = (child == null) ? RecyclerView.NO_POSITION : layout.getPosition(child);
            if ((position == RecyclerView.NO_POSITION) || (position >= count))
            {
                continue;
            }
            final long id = rows.idAt(position);
            if (newBelow.contains(id) && AirResume.isSeen(layout.getDecoratedTop(child),
                                                           layout.getDecoratedBottom(child), viewTop, viewBottom))
            {
                newBelow.remove(id);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * The badge over the button down and what the button says (section 6): the count of the new messages below,
     * none on the way back to a reply, which the button goes to first and whose words show_way_back gives.
     */
    void show(@Nullable final View button, @Nullable final TextView badge, final boolean wayBack,
              final boolean buttonShown)
    {
        final int count = wayBack ? 0 : newBelow.size();
        if ((button != null) && !wayBack)
        {
            button.setContentDescription(
                    (count > 0) ? button.getContext().getString(R.string.air_chat_jump_latest_new,
                                                                AirUi.countText(button.getContext(), count))
                                : button.getContext().getString(R.string.air_chat_jump_latest));
        }
        if (badge != null)
        {
            final boolean shows = buttonShown && (count > 0);
            if (shows)
            {
                badge.setText(AirUi.countText(badge.getContext(), count));
            }
            badge.setVisibility(shows ? View.VISIBLE : View.GONE);
        }
    }
}
