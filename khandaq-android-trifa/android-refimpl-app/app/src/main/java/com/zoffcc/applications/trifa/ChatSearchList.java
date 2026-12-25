package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.SpannableString;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.LongConsumer;

/**
 * KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"): the messages a search in a
 * conversation found, as a list in the place of the log (R.id.chat_search_list), the newest first. A row is the kit's
 * row of a message found, as the search of the list of chats draws one (air_message_row, AirAdapter.MessageHolder): the
 * tile and the name of who wrote it, the day as the list of chats writes it, and one line of the words the message is
 * found by, each place of the query in the kit's mark (ChatSearchMarks.mark), started shortly before the first place
 * when it stands far in ({@link #line}). The row the steps stand at is on the selected ground. A tap on a row hands its
 * message to the search (ChatSearchSession.goTo), which takes the list away and shows the message in the log.
 */
final class ChatSearchList implements ChatSearchSession.Results
{
    /** A first place that starts more than this many UTF-16 units after the start of the words moves the line. */
    static final int LEAD_FROM = 24;
    /** The line then starts at the first word that begins in this many units before the place. */
    static final int LEAD = 16;
    /** The line holds at most this many units after its start: the row cuts it at its end anyway. */
    static final int MOST = 240;
    /** What stands before a line that does not start where the words do: an ellipsis. */
    static final String CUT = "\u2026";

    /** The line of a row: one line of words, and the places of the query in it, each {start, length}. */
    static final class Line
    {
        final String text;
        final List<int[]> places;
        /** Whether it starts after the start of the words, behind {@link #CUT}. */
        final boolean cut;

        Line(final String text, final List<int[]> places, final boolean cut)
        {
            this.text = text;
            this.places = places;
            this.cut = cut;
        }

        /** The words of the line as the screen reader hears them: without the ellipsis before a cut line. */
        String spoken()
        {
            return cut ? text.substring(CUT.length()) : text;
        }
    }

    private final RecyclerView view;
    private final Rows rows;
    /**
     * What the list stands over (its siblings: the log) and how each stood before: while the list shows they are not
     * drawn and the screen reader does not reach them (a view under another is still in its tree), and they keep their
     * place and their scroll.
     */
    private final List<View> covered = new ArrayList<>();
    private final List<Integer> coveredBefore = new ArrayList<>();

    private ChatSearchList(final RecyclerView view, final LongConsumer onTap)
    {
        this.view = view;
        this.rows = new Rows(onTap);
        view.setLayoutManager(new LinearLayoutManager(view.getContext()));
        view.setAdapter(rows);
    }

    /** The list in {@code root} (chat_search_list); a tap on a row gives {@code onTap} its message's id. */
    @Nullable
    static ChatSearchList in(@Nullable final View root, final LongConsumer onTap)
    {
        final View list = (root == null) ? null : root.findViewById(R.id.chat_search_list);
        return (list instanceof RecyclerView) ? new ChatSearchList((RecyclerView) list, onTap) : null;
    }

    @Override
    public void show(final List<ChatSearchSession.Hit> hits, @Nullable final String query, final long current)
    {
        final boolean opens = view.getVisibility() != View.VISIBLE;
        final boolean newQuery = !TextUtils.equals(query, rows.query);
        rows.set(hits, query, current);
        view.setVisibility(View.VISIBLE);
        if (opens)
        {
            coverSiblings();
        }
        if (opens || newQuery)
        {
            // It opens, and a new query lists anew, with the row the steps stand at in view.
            final int at = rows.indexOf(current);
            view.scrollToPosition(Math.max(at, 0));
        }
    }

    @Override
    public void hide()
    {
        view.setVisibility(View.GONE);
        uncoverSiblings();
    }

    /**
     * The log under the list goes from the eye and the screen reader while the list shows (invisible: it keeps its
     * place and its scroll, so a message brought up behind the list stands there when the list goes).
     */
    private void coverSiblings()
    {
        uncoverSiblings();
        if (!(view.getParent() instanceof ViewGroup))
        {
            return;
        }
        final ViewGroup parent = (ViewGroup) view.getParent();
        for (int i = 0; i < parent.getChildCount(); i++)
        {
            final View sibling = parent.getChildAt(i);
            if ((sibling != view) && (sibling.getVisibility() == View.VISIBLE))
            {
                covered.add(sibling);
                coveredBefore.add(sibling.getVisibility());
                sibling.setVisibility(View.INVISIBLE);
            }
        }
    }

    private void uncoverSiblings()
    {
        for (int i = 0; i < covered.size(); i++)
        {
            covered.get(i).setVisibility(coveredBefore.get(i));
        }
        covered.clear();
        coveredBefore.clear();
    }

    /**
     * The line of a row (design/DESIGN.md): {@code words} on one line, their line breaks spaces, from their first
     * character that is no white space; when the first of {@code places} starts more than {@link #LEAD_FROM} after
     * that, from the first word that begins in the {@link #LEAD} before it (the place itself when none does) behind an
     * ellipsis. A word begins after white space. The places that stand whole on the line, moved with it; at most
     * {@link #MOST} units after its start, never half a surrogate pair.
     */
    static Line line(@Nullable final String words, @Nullable final List<int[]> places)
    {
        if (words == null)
        {
            return new Line("", Collections.emptyList(), false);
        }
        final char[] units = words.toCharArray();
        for (int i = 0; i < units.length; i++)
        {
            if (isLineBreak(units[i]))
            {
                units[i] = ' ';
            }
        }
        final String one = new String(units);
        int begin = 0;
        while (begin < one.length())
        {
            final int point = one.codePointAt(begin);
            if (!ChatSearch.isWhiteSpace(point))
            {
                break;
            }
            begin += Character.charCount(point);
        }
        int start = begin;
        boolean cut = false;
        if ((places != null) && !places.isEmpty() && (places.get(0)[0] - begin > LEAD_FROM))
        {
            final int place = places.get(0)[0];
            start = place;
            for (int i = Math.max(begin + 1, place - LEAD); i < place; i++)
            {
                if (wordBegins(one, i))
                {
                    start = i;
                    break;
                }
            }
            cut = true;
        }
        int end = Math.min(one.length(), start + MOST);
        if ((end < one.length()) && (end > start) && Character.isHighSurrogate(one.charAt(end - 1)))
        {
            end--;
        }
        final String prefix = cut ? CUT : "";
        final int shift = prefix.length() - start;
        final List<int[]> shown = new ArrayList<>();
        if (places != null)
        {
            for (final int[] place : places)
            {
                if ((place[0] >= start) && (place[0] + place[1] <= end) && (place[1] > 0))
                {
                    shown.add(new int[]{place[0] + shift, place[1]});
                }
            }
        }
        return new Line(prefix + one.substring(start, end), shown, cut);
    }

    /** A word begins at {@code at}: after white space, with no white space at it. */
    private static boolean wordBegins(final String text, final int at)
    {
        if ((at <= 0) || (at >= text.length()) || Character.isLowSurrogate(text.charAt(at)))
        {
            return false;
        }
        return ChatSearch.isWhiteSpace(text.codePointBefore(at)) && !ChatSearch.isWhiteSpace(text.codePointAt(at));
    }

    private static boolean isLineBreak(final char unit)
    {
        return (unit == '\n') || (unit == '\r') || (unit == '\u000B') || (unit == '\u000C') || (unit == '\u0085')
               || (unit == '\u2028') || (unit == '\u2029');
    }

    /**
     * One row of the list, the views of air_message_row: the tile and the name of who wrote {@code hit}, its day, its
     * line with the places of {@code query} marked, on the selected ground while the steps stand at it ({@code current}).
     */
    static void bind(final View row, final ChatSearchSession.Hit hit, @Nullable final String query,
                     final boolean current)
    {
        final Context context = row.getContext();
        final AirTileView tile = row.findViewById(R.id.air_message_tile);
        final TextView title = row.findViewById(R.id.air_message_title);
        final TextView time = row.findViewById(R.id.air_message_time);
        final TextView snippet = row.findViewById(R.id.air_message_snippet);
        final ChatSearchSession.Who who = hit.who;
        final String name = (who == null) ? "" : who.name;
        if (tile != null)
        {
            if ((who != null) && who.ours)
            {
                tile.bind(AirTileView.Kind.ME, who.tileName, 0);
                ChatBubbleUiHelper.show_member_photo(tile, null);
            }
            else
            {
                tile.bind(AirTileView.Kind.PERSON, (who == null) ? "" : who.tileName, (who == null) ? 0 : who.tone);
                ChatBubbleUiHelper.show_member_photo(tile, (who == null) ? null : who.photo);
            }
        }
        if (title != null)
        {
            title.setText(AirAdapter.peopleWords(context, name, KqType.SEMIBOLD));
        }
        final String day = (hit.timeMs > 0L) ? ChatListUiHelper.format_chat_list_time(context, hit.timeMs) : "";
        if (time != null)
        {
            time.setText(day);
            time.setVisibility(day.isEmpty() ? View.GONE : View.VISIBLE);
        }
        final Line line = line(hit.words, ChatSearch.places(query, hit.words));
        if (snippet != null)
        {
            final SpannableString marked = new SpannableString(line.text);
            for (final int[] place : line.places)
            {
                ChatSearchMarks.mark(context, marked, place[0], place[0] + place[1]);
            }
            snippet.setText(marked);
        }
        row.setActivated(current);
        // The screen reader: the name isolated (docs/NAMES.md section 6.2), the words, the day.
        final StringBuilder spoken = new StringBuilder();
        if (!name.isEmpty())
        {
            spoken.append(AirTranscript.spokenName(name));
        }
        final String comma = SpokenJoin.of(context).parts;
        for (final String part : new String[]{line.spoken(), day})
        {
            if (!part.isEmpty())
            {
                spoken.append((spoken.length() > 0) ? comma : "").append(part);
            }
        }
        row.setContentDescription(spoken.toString());
    }

    /** The rows of the list. */
    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final LongConsumer onTap;
        private List<ChatSearchSession.Hit> hits = Collections.emptyList();
        @Nullable
        private String query = null;
        private long current = -1L;

        Rows(final LongConsumer onTap)
        {
            this.onTap = onTap;
            setHasStableIds(true);
        }

        void set(final List<ChatSearchSession.Hit> next, @Nullable final String nextQuery, final long nextCurrent)
        {
            hits = new ArrayList<>(next);
            query = nextQuery;
            current = nextCurrent;
            notifyDataSetChanged();
        }

        int indexOf(final long id)
        {
            for (int i = 0; i < hits.size(); i++)
            {
                if (hits.get(i).id == id)
                {
                    return i;
                }
            }
            return -1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final View row = LayoutInflater.from(parent.getContext()).inflate(R.layout.air_message_row, parent, false);
            final TextView time = row.findViewById(R.id.air_message_time);
            if (time != null)
            {
                time.setFontFeatureSettings("tnum");
            }
            AirAdapter.peopleFace(row.findViewById(R.id.air_message_title), KqType.SEMIBOLD);
            AirAdapter.peopleFace(row.findViewById(R.id.air_message_snippet), KqType.REGULAR);
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final ChatSearchSession.Hit hit = hits.get(position);
            bind(holder.itemView, hit, query, hit.id == current);
            // KHANDAQ (APP-13 a11): TalkBack's focus on the row goes to the message it brings up in the log.
            holder.itemView.setOnClickListener(v -> ReplyTargetJump.follow(v, () -> {
                onTap.accept(hit.id);
                return true;
            }));
        }

        @Override
        public long getItemId(final int position)
        {
            return hits.get(position).id;
        }

        @Override
        public int getItemCount()
        {
            return hits.size();
        }
    }
}
