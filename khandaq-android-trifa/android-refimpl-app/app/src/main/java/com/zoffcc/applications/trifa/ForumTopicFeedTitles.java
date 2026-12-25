package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import com.zoffcc.applications.sorm.GroupMessage;

import org.khandaq.messenger.R;

import java.util.LinkedHashMap;
import java.util.Map;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, decision 3): the feed of a group with topics (Show as messages)
 * draws the title of a place over each run of its messages: a topic's title, or General's word. A line of this
 * device (a member joined, a timer) stands in no run: it neither begins one nor ends one. The title is drawn above the
 * row, over the unread mark when both stand there, and TalkBack hears it with the row ({@link #spoken}).
 */
final class ForumTopicFeedTitles extends RecyclerView.ItemDecoration
{
    /** The rows of the log, by position. */
    interface Rows
    {
        @Nullable
        GroupMessage at(int position);
    }

    /** How far back a row looks for the row its run would go on from. */
    private static final int LOOK_BACK = 64;
    /** The labels measured, by their words. */
    private static final int KEPT_LABELS = 16;

    private final Context context;
    private final Rows rows;
    private final Map<String, TextView> labels = new LinkedHashMap<String, TextView>(KEPT_LABELS, 0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, TextView> eldest)
        {
            return size() > KEPT_LABELS;
        }
    };
    private int labelsWidest = -1;
    private int labelsDirection = -1;

    ForumTopicFeedTitles(final Context context, final Rows rows)
    {
        this.context = context;
        this.rows = rows;
    }

    /** The title over the row at {@code position}: its place's, where a run of its place begins; null for none. */
    @Nullable
    String titleAt(final int position)
    {
        final GroupMessage m = (position < 0) ? null : rows.at(position);
        if ((m == null) || standsInNoRun(m))
        {
            return null;
        }
        final String place = ForumTopicScreens.placeKey(m.forum_topic);
        for (int p = position - 1, looked = 0; (p >= 0) && (looked < LOOK_BACK); p--, looked++)
        {
            final GroupMessage before = rows.at(p);
            if ((before == null) || standsInNoRun(before))
            {
                continue;
            }
            if (place.equals(ForumTopicScreens.placeKey(before.forum_topic)))
            {
                return null;
            }
            break;
        }
        return titleOf(m);
    }

    /** A line of this device: it has no place of its own among the topics (rule 33 counts it as General's). */
    static boolean standsInNoRun(final GroupMessage m)
    {
        return TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey);
    }

    private String titleOf(final GroupMessage m)
    {
        if (!ForumTopicRules.isTopicId(m.forum_topic))
        {
            return context.getString(R.string.forum_topic_general);
        }
        final String title = ForumTopicScreens.titleOfRow(context, m);
        return (title != null) ? title : ForumTopicScreens.title(context, null);
    }

    /**
     * After the adapter bound the row at {@code position}, in full or in part: the sentence its row speaks begins with
     * the title over it, as the feed draws it, once. A row that speaks its parts one by one (no sentence of its own) is
     * left as it is.
     */
    static void spoken(@Nullable final ForumTopicFeedTitles titles, final View itemView, final int position)
    {
        if (titles == null)
        {
            return;
        }
        final String title = titles.titleAt(position);
        final View container = itemView.findViewById(R.id.layout_message_container);
        final CharSequence sentence = (container == null) ? null : container.getContentDescription();
        if ((title == null) || (sentence == null) || (sentence.length() == 0))
        {
            return;
        }
        final String said = spokenWith(title, SpokenJoin.of(itemView.getContext()).sentences, sentence);
        if (said != null)
        {
            container.setContentDescription(said);
        }
    }

    /** The sentence of a row with the title before it; null when it begins with it already (a part bound again). */
    @Nullable
    static String spokenWith(final String title, final String join, final CharSequence sentence)
    {
        final String head = NameRules.isolate(title) + join;
        final String said = sentence.toString();
        return said.startsWith(head) ? null : head + said;
    }

    @Override
    public void getItemOffsets(@NonNull final Rect outRect, @NonNull final View view,
                               @NonNull final RecyclerView parent, @NonNull final RecyclerView.State state)
    {
        outRect.setEmpty();
        final String title = titleAt(parent.getChildAdapterPosition(view));
        final TextView label = (title == null) ? null : label(parent, title);
        if (label != null)
        {
            outRect.top = parent.getResources().getDimensionPixelSize(R.dimen.kq_space_8) + label.getMeasuredHeight();
        }
    }

    @Override
    public void onDraw(@NonNull final Canvas canvas, @NonNull final RecyclerView parent,
                       @NonNull final RecyclerView.State state)
    {
        final RecyclerView.LayoutManager manager = parent.getLayoutManager();
        if (manager == null)
        {
            return;
        }
        final int space = parent.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        for (int i = 0; i < parent.getChildCount(); i++)
        {
            final View row = parent.getChildAt(i);
            final String title = titleAt(parent.getChildAdapterPosition(row));
            final TextView label = (title == null) ? null : label(parent, title);
            if (label == null)
            {
                continue;
            }
            final RecyclerView.LayoutParams params = (RecyclerView.LayoutParams) row.getLayoutParams();
            // At the top of the room over the row, which holds the unread mark under the title when it stands there.
            final float top = row.getTop() - params.topMargin - manager.getTopDecorationHeight(row) + space
                              + row.getTranslationY();
            final int width = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
            final int saved = canvas.save();
            canvas.translate(parent.getPaddingLeft() + (width - label.getWidth()) / 2f, top);
            if (row.getAlpha() < 1f)
            {
                canvas.saveLayerAlpha(0f, 0f, label.getWidth(), label.getHeight(), Math.round(row.getAlpha() * 255f));
            }
            label.draw(canvas);
            canvas.restoreToCount(saved);
        }
    }

    /** The words of a title, at most as wide as the widest bubble of the log, on one line. */
    @Nullable
    private TextView label(final RecyclerView parent, final String title)
    {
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
        if ((widest != labelsWidest) || (direction != labelsDirection))
        {
            labels.clear();
            labelsWidest = widest;
            labelsDirection = direction;
        }
        TextView label = labels.get(title);
        if (label == null)
        {
            label = (TextView) LayoutInflater.from(parent.getContext()).inflate(R.layout.air_forum_topic_title, parent,
                                                                                false);
            label.setText(title);
            label.setLayoutDirection(direction);
            label.measure(View.MeasureSpec.makeMeasureSpec(widest, View.MeasureSpec.AT_MOST),
                          View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            label.layout(0, 0, label.getMeasuredWidth(), label.getMeasuredHeight());
            labels.put(title, label);
        }
        return label;
    }

    /** What is held for the group's topics was read (again): the titles are measured again. Main thread. */
    void titlesChanged(@Nullable final RecyclerView list)
    {
        labels.clear();
        if (list != null)
        {
            list.invalidateItemDecorations();
        }
    }
}
