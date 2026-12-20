package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.View;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.Arrays;
import java.util.TimeZone;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (01.12.2026, #102): the bubbles of the two conversations (design/DESIGN.md, "Bubbles: the conversation on
 * every client"). It reads the neighbours of a row from its log, has {@link AirBubbleRun} answer the corners and the gap
 * above, and puts the answer on the row after every bind, whole or in part: the holders never work out where a row
 * stands. The rows the log leaves out or folds into the one before them (connection noise, the rows of an album behind
 * its anchor, the text a photo shows as its caption) are no neighbours; they only carry on the time of the row that
 * shows them.
 */
final class AirBubbles
{
    /** Hidden rows passed over while looking for a neighbour; past this many there is none. */
    static final int LOOK = 20;

    private static AirBubbleRun.Sizes sizes = null;
    private static float sizesDensity = -1f;

    private AirBubbles()
    {
    }

    // ---- the rows of a log ----

    /** The rows of a log, as the runs read them. */
    abstract static class Rows
    {
        abstract int count();

        /** The id of the message at {@code at}. */
        abstract long id(int at);

        /** The row shows a message of its own: neither left out nor folded into the one before it. */
        abstract boolean stands(int at);

        /** Who wrote it and when; null where there is no message. */
        @Nullable
        abstract AirConversationModel.RunKey key(int at);
    }

    private static final class DirectRows extends Rows
    {
        private final Context context;
        private final MessagelistAdapter adapter;

        DirectRows(final Context context, final MessagelistAdapter adapter)
        {
            this.context = context;
            this.adapter = adapter;
        }

        @Override
        int count()
        {
            return adapter.getItemCount();
        }

        @Override
        long id(final int at)
        {
            final Message m = adapter.getMessageAtPosition(at);
            return m == null ? AirUnreadMark.NONE : m.id;
        }

        @Override
        boolean stands(final int at)
        {
            final Message m = adapter.getMessageAtPosition(at);
            // KHANDAQ (15.12.2026, inbox #171): nor does the line of a forwarded file, which its file draws.
            return m != null && !adapter.album_index.hides(m.id) && !adapter.line_index.hides(m.id)
                   && !isCaption(at, m);
        }

        /** A text the row of the photo or the video before it shows as its caption (ChatCaptionHelper). */
        private boolean isCaption(final int at, final Message m)
        {
            final Message file = adapter.getMessageAtPosition(at - 1);
            return file != null && file.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value
                   && ChatCaptionHelper.is_merged_caption(context, Arrays.asList(file, m), 1, adapter.album_index);
        }

        @Override
        AirConversationModel.RunKey key(final int at)
        {
            final Message m = adapter.getMessageAtPosition(at);
            return m == null ? null : AirTranscript.directRunKey(m);
        }
    }

    private static final class GroupRows extends Rows
    {
        private final Context context;
        private final GroupMessagelistAdapter adapter;

        GroupRows(final Context context, final GroupMessagelistAdapter adapter)
        {
            this.context = context;
            this.adapter = adapter;
        }

        @Override
        int count()
        {
            return adapter.getItemCount();
        }

        @Override
        long id(final int at)
        {
            final GroupMessage m = adapter.getMessageAtPosition(at);
            return m == null ? AirUnreadMark.NONE : m.id;
        }

        @Override
        boolean stands(final int at)
        {
            final GroupMessage m = adapter.getMessageAtPosition(at);
            return m != null && GroupMessageLayoutHelper.isRenderableMessage(null, m)
                   && !adapter.album_index.hides(m.id) && !adapter.line_index.hides(m.id) && !isCaption(at, m);
        }

        /** A text the row of the photo or the video before it shows as its caption (ChatCaptionHelper). */
        private boolean isCaption(final int at, final GroupMessage m)
        {
            final GroupMessage file = adapter.getMessageAtPosition(at - 1);
            return file != null && file.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value
                   && ChatCaptionHelper.is_merged_group_caption(context, Arrays.asList(file, m), 1,
                                                                adapter.album_index);
        }

        @Override
        AirConversationModel.RunKey key(final int at)
        {
            final GroupMessage m = adapter.getMessageAtPosition(at);
            return m == null ? null : AirTranscript.groupRunKey(m);
        }
    }

    // ---- the place of a row in its run ----

    /**
     * The row at {@code position}, of the message {@code entry} tells of, in its run: between the rows the log shows
     * around it, with the unread mark over the message {@code mark} ({@link AirUnreadMark#NONE} for none).
     */
    static AirBubbleRun.Answer answer(final Rows rows, final int position, final AirConversationModel.RunKey entry,
                                      final boolean ours, final long mark, final TimeZone zone,
                                      final AirBubbleRun.Sizes sizes)
    {
        boolean markAbove = mark != AirUnreadMark.NONE && mark == rows.id(position);
        AirConversationModel.RunKey previous = null;
        AirConversationModel.RunKey folded = null;
        for (int i = position - 1, looked = 0; i >= 0 && looked < LOOK; i--, looked++)
        {
            final AirConversationModel.RunKey key = rows.key(i);
            if (rows.stands(i))
            {
                previous = key;
                break;
            }
            // A mark over a row that does not show stands over the next one that does.
            markAbove |= mark != AirUnreadMark.NONE && mark == rows.id(i);
            if (folded == null)
            {
                folded = key;
            }
        }
        if (carriesOn(previous, folded))
        {
            previous = previous.until(folded.lastMs);
        }
        boolean markBelow = false;
        AirConversationModel.RunKey next = null;
        AirConversationModel.RunKey whole = entry;
        for (int i = position + 1, looked = 0; i < rows.count() && looked < LOOK; i++, looked++)
        {
            final AirConversationModel.RunKey key = rows.key(i);
            markBelow |= mark != AirUnreadMark.NONE && mark == rows.id(i);
            if (rows.stands(i))
            {
                next = key;
                break;
            }
            if (carriesOn(entry, key))
            {
                whole = whole.until(key.lastMs);
            }
        }
        return AirBubbleRun.of(previous, markAbove, whole, markBelow, next, ours, zone, sizes);
    }

    /** Whether the hidden row {@code folded} tells of the message before it: its caption, an item of its album. */
    private static boolean carriesOn(@Nullable final AirConversationModel.RunKey row,
                                     @Nullable final AirConversationModel.RunKey folded)
    {
        return row != null && folded != null && !row.line && !folded.line && folded.author.equals(row.author)
               && folded.lastMs > row.lastMs;
    }

    /** The place of a message of the conversation with one person; alone when the log does not hold it there. */
    static AirBubbleRun.Answer direct(final MessagelistAdapter adapter, final Context context, final Message m,
                                      final int position)
    {
        final AirConversationModel.RunKey entry = AirTranscript.directRunKey(m);
        final boolean ours = AirTranscript.ours(m);
        final Message here = adapter.getMessageAtPosition(position);
        if (here == null || here.id != m.id)
        {
            // Bound off the list (a stale position): a run of its own rather than corners that join nothing.
            return AirBubbleRun.of(null, false, entry, false, null, ours, TimeZone.getDefault(), sizes(context));
        }
        final MessageListFragment fragment = MainActivity.message_list_fragment;
        final long mark = fragment == null || fragment.adapter != adapter || fragment.unread_mark == null
                          ? AirUnreadMark.NONE : fragment.unread_mark.anchorId();
        return answer(new DirectRows(context, adapter), position, entry, ours, mark, TimeZone.getDefault(),
                      sizes(context));
    }

    /** The place of a message of a group; alone when the log does not hold it there. */
    static AirBubbleRun.Answer group(final GroupMessagelistAdapter adapter, final Context context,
                                     final GroupMessage m, final int position)
    {
        final AirConversationModel.RunKey entry = AirTranscript.groupRunKey(m);
        final boolean ours = AirTranscript.ours(m);
        final GroupMessage here = adapter.getMessageAtPosition(position);
        if (here == null || here.id != m.id)
        {
            // Bound off the list (a stale position): its name and its tile show rather than hide wrongly.
            return AirBubbleRun.of(null, false, entry, false, null, ours, TimeZone.getDefault(), sizes(context));
        }
        final GroupMessageListFragment fragment = MainActivity.group_message_list_fragment;
        final long mark = fragment == null || fragment.adapter != adapter || fragment.unread_mark == null
                          ? AirUnreadMark.NONE : fragment.unread_mark.anchorId();
        return answer(new GroupRows(context, adapter), position, entry, ours, mark, TimeZone.getDefault(),
                      sizes(context));
    }

    /** The radii and the gaps in pixels, read once for a density. */
    private static AirBubbleRun.Sizes sizes(final Context context)
    {
        final Resources res = context.getResources();
        final float density = res.getDisplayMetrics().density;
        if (sizes == null || sizesDensity != density)
        {
            // Redesign v2 on the phones: 16 outside, 4 at the author's bottom corner and inside a run (it was 6).
            final int tail = res.getDimensionPixelSize(R.dimen.kq_radius_tail);
            sizes = new AirBubbleRun.Sizes(res.getDimensionPixelSize(R.dimen.kq_radius_bubble), tail, tail,
                                           res.getDimensionPixelSize(R.dimen.kq_spacing_related),
                                           res.getDimensionPixelSize(R.dimen.kq_spacing_between));
            sizesDensity = density;
        }
        return sizes;
    }

    // ---- after a bind ----

    /** After a bind of a row of the conversation with one person, whole or in part. */
    static void boundDirect(final MessagelistAdapter adapter, final View itemView, @Nullable final Message m,
                            final int position)
    {
        final AirBubbleRow row = m == null ? null : AirBubbleRow.of(itemView);
        if (row == null)
        {
            return;
        }
        place(itemView, row, direct(adapter, itemView.getContext(), m, position));
        row.arrive(AirArrival.key(m), true);
        setChosen(row, choosing(itemView.getContext()) && MainActivity.selected_messages.contains(m.id));
    }

    /** After a bind of a row of a group, whole or in part: its author's name and tile go by its run too. */
    static void boundGroup(final GroupMessagelistAdapter adapter, final View itemView, @Nullable final GroupMessage m,
                           final int position)
    {
        final AirBubbleRow row = m == null ? null : AirBubbleRow.of(itemView);
        if (row == null)
        {
            return;
        }
        final AirBubbleRun.Answer answer = group(adapter, itemView.getContext(), m, position);
        place(itemView, row, answer);
        AirTranscript.showAuthor(AirTranscript.authorOf(itemView), !answer.joinsAbove);
        AirTranscript.placeAuthorTile(AirTranscript.tileOf(itemView), m, !answer.joinsBelow);
        row.arrive(AirArrival.key(m), !answer.joinsAbove);
        setChosen(row, choosing(itemView.getContext()) && MainActivity.selected_group_messages.contains(m.id));
    }

    private static void place(final View itemView, final AirBubbleRow row, final AirBubbleRun.Answer answer)
    {
        row.setGapAbove(answer.gapAbove);
        final AirBubbleLayout bubble = row.bubble();
        if (bubble == null)
        {
            return;
        }
        if (bubble.kind() == AirBubbleLayout.Kind.BUBBLE)
        {
            bubble.setCorners(answer.topStart, answer.topEnd, answer.bottomEnd, answer.bottomStart);
        }
        else
        {
            final int round = sizes(itemView.getContext()).round;
            bubble.setCorners(round, round, round, round);
        }
        if (itemView.isLongClickable())
        {
            // A press beside the bubble is no press on the message (AirBubbleRow): it gives no feedback either.
            itemView.setOnLongClickListener(BESIDE);
        }
    }

    private static final View.OnLongClickListener BESIDE = v -> false;

    /**
     * KHANDAQ (task 16, part 3): a message drawn outside a log (the preview of the text settings and of Your colours, a
     * theme card) stands as one with no run around it: every corner round (AirBubbleRun). Without it no corner was
     * set and the bubble stood square.
     */
    static void placeAlone(final View itemView)
    {
        placeAlone(itemView, sizes(itemView.getContext()).round);
    }

    /** {@link #placeAlone(View)} with the radius of a bubble in pixels. */
    static void placeAlone(final View itemView, final int round)
    {
        final AirBubbleRow row = AirBubbleRow.of(itemView);
        final AirBubbleLayout bubble = row == null ? null : row.bubble();
        if (bubble != null)
        {
            bubble.setCorners(round, round, round, round);
        }
    }

    // ---- the choice ----

    /** Whether the messages of the conversation {@code context} is in are being chosen: its selection bar is up. */
    static boolean choosing(@Nullable final Context context)
    {
        Context at = context;
        while (at instanceof ContextWrapper)
        {
            if (at instanceof MessageListActivity)
            {
                return MessageListActivity.amode != null;
            }
            if (at instanceof GroupMessageListActivity)
            {
                return GroupMessageListActivity.amode != null;
            }
            at = ((ContextWrapper) at).getBaseContext();
        }
        return false;
    }

    /**
     * A chosen message, pressed at {@code view} of its row: its bubble takes the selected fill and its row the check
     * mark. The row has no ground. KHANDAQ (20.12.2026, C03 Select): the row learns here, on each bind and each pick,
     * whether Select lasts: while it does the row keeps the room of its round mark, picked or not (AirBubbleRow).
     */
    static void setChosen(@Nullable final View view, final boolean chosen)
    {
        View at = view;
        while (at != null && !(at instanceof AirBubbleRow))
        {
            at = at.getParent() instanceof View ? (View) at.getParent() : null;
        }
        if (at == null)
        {
            return;
        }
        final AirBubbleRow row = (AirBubbleRow) at;
        row.setChoosing(choosing(row.getContext()));
        row.setChecked(chosen);
        final AirBubbleLayout bubble = row.bubble();
        if (bubble != null)
        {
            bubble.setChosen(chosen);
        }
    }

    // ---- a neighbour that came, went or changed ----

    /**
     * A message came, changed or went between the rows {@code above} and {@code below}, which are told of it with their
     * captions (notify_caption_state). Where one of them shows no message of its own, the nearest row past it that does
     * draws its place in its run again.
     */
    static void neighboursChanged(final MessagelistAdapter adapter, final Context context, final int above,
                                  final int below)
    {
        neighboursChanged(adapter, new DirectRows(context, adapter), above, below);
    }

    static void neighboursChanged(final GroupMessagelistAdapter adapter, final Context context, final int above,
                                  final int below)
    {
        neighboursChanged(adapter, new GroupRows(context, adapter), above, below);
    }

    /** The unread mark stands over the row at {@code position} now: the run before it ends there and one starts. */
    static void marked(@Nullable final RecyclerView.Adapter<?> adapter, final Context context, final int position)
    {
        final Rows rows;
        if (adapter instanceof MessagelistAdapter)
        {
            rows = new DirectRows(context, (MessagelistAdapter) adapter);
        }
        else if (adapter instanceof GroupMessagelistAdapter)
        {
            rows = new GroupRows(context, (GroupMessagelistAdapter) adapter);
        }
        else
        {
            return;
        }
        if (position > 0)
        {
            adapter.notifyItemChanged(position - 1, MessagelistAdapter.PAYLOAD_CAPTION);
        }
        adapter.notifyItemChanged(position, MessagelistAdapter.PAYLOAD_CAPTION);
        neighboursChanged(adapter, rows, position - 1, position);
    }

    private static void neighboursChanged(final RecyclerView.Adapter<?> adapter, final Rows rows, final int above,
                                          final int below)
    {
        final int count = rows.count();
        for (int i = above, looked = 0; i >= 0 && i < count && looked < LOOK; i--, looked++)
        {
            if (rows.stands(i))
            {
                if (i != above)
                {
                    adapter.notifyItemChanged(i, MessagelistAdapter.PAYLOAD_CAPTION);
                }
                break;
            }
        }
        for (int i = below, looked = 0; i >= 0 && i < count && looked < LOOK; i++, looked++)
        {
            if (rows.stands(i))
            {
                if (i != below)
                {
                    adapter.notifyItemChanged(i, MessagelistAdapter.PAYLOAD_CAPTION);
                }
                break;
            }
        }
    }
}
