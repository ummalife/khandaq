package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.util.Log;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md "Text and its meta", The history of an edit): a tap on the "edited"
 * mark of a text or of a caption opens a sheet from below (AirSheet) titled Edit history: the words as they are now,
 * then the versions this device kept of them (EditHistoryBook), the newest first, each under its moment; the first
 * words say Original before theirs. A line says where versions in between went past the bounds, and another ends a list
 * whose first words were not kept: the message was edited before this version of the app. The words are those the
 * bubble shows, drawn as the reader of a long text draws them (AirLongTextActivity), whole; a long press copies them.
 *
 * <p>The sheet shows nothing of a message that is gone: the row is read as it opens, and it closes when its message is
 * deleted, here or by its author ({@link #messageGone}).
 */
final class AirEditHistory
{
    private static final String TAG = "trifa.AirEditHistory";

    /** The message and its versions are read off the main thread, one sheet after another. */
    private static final Executor READER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "AirEditHistory");
        thread.setDaemon(true);
        return thread;
    });

    /** The sheet open now, set on the main thread; null for none. */
    @Nullable
    private static volatile Open open = null;

    /** A sheet that is open, and the row of its message (EditHistoryBook.PERSON or GROUP). */
    private static final class Open
    {
        final int kind;
        final long rowId;
        final WeakReference<AirSheet> sheet;

        Open(final int kind, final long rowId, final AirSheet sheet)
        {
            this.kind = kind;
            this.rowId = rowId;
            this.sheet = new WeakReference<>(sheet);
        }
    }

    private AirEditHistory()
    {
    }

    // ---- what the sheet says ----

    enum LineKind
    {
        /** The words now, under the moment of the last edit. */
        NOW,
        /** Words an edit replaced, under the moment they were written. */
        VERSION,
        /** The first words: Original and their moment. */
        ORIGINAL,
        /** Here versions went past the bounds (EditHistoryBook.MOST_VERSIONS and MOST_BYTES). */
        GAP,
        /** The first words were not kept on this device. */
        NOT_KEPT
    }

    /** A line of the sheet: its words and their moment, none for {@link LineKind#GAP} and {@link LineKind#NOT_KEPT}. */
    static final class Line
    {
        final LineKind kind;
        final String words;
        final long atMs;

        Line(final LineKind kind, final String words, final long atMs)
        {
            this.kind = kind;
            this.words = words;
            this.atMs = atMs;
        }

        private static Line said(final LineKind kind)
        {
            return new Line(kind, "", 0L);
        }

        @Override
        public String toString()
        {
            return words.isEmpty() ? kind.name() : kind + " " + words;
        }
    }

    /**
     * The lines of a message of {@code kind} that holds {@code now} since {@code nowAtMs}: these words, then
     * {@code versions}, the newest first as EditHistoryBook reads them; a GAP between two whose places are not next to
     * each other, and NOT_KEPT at the end unless the last one is the first words.
     */
    static List<Line> lines(final int kind, @Nullable final String now, final long nowAtMs,
                            final List<EditHistoryBook.Version> versions)
    {
        final List<Line> lines = new ArrayList<>();
        lines.add(new Line(LineKind.NOW, shownWords(kind, now), nowAtMs));
        EditHistoryBook.Version above = null;
        for (final EditHistoryBook.Version version : versions)
        {
            if ((above != null) && (version.seq < above.seq - 1L))
            {
                lines.add(Line.said(LineKind.GAP));
            }
            lines.add(new Line(version.first ? LineKind.ORIGINAL : LineKind.VERSION,
                               shownWords(kind, version.text), version.writtenMs));
            above = version;
        }
        if ((above == null) || !above.first)
        {
            lines.add(Line.said(LineKind.NOT_KEPT));
        }
        return lines;
    }

    /**
     * What the bubble shows of words as they are stored: no header of a reply, no block of mentions, no line of a
     * forward; a place by its coordinates, as a search finds it (ChatSearchWords).
     */
    static String shownWords(final int kind, @Nullable final String stored)
    {
        final String body = (kind == EditHistoryBook.GROUP) ? GroupMentionHelper.parse(stored).bodyText
                                                            : MessageReplyHelper.parse(stored).bodyText;
        final double[] place = HelperLocationMessage.parse(body);
        return (place != null) ? HelperLocationMessage.coordinatesText(place[0], place[1]) : AirForward.words(body);
    }

    /** Whether the mark of a person's message (Saved Messages among them) opens its history: an edited text. */
    static boolean hasHistory(@Nullable final Message m)
    {
        return (m != null) && (m.id > 0L) && m.edited && (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
               && !AutoDeleteFriend.isLine(m) && !HelperMessageEdit.isLocalCallLogRow(m);
    }

    /** As {@link #hasHistory(Message)}, of a message of a group. */
    static boolean hasHistory(@Nullable final GroupMessage gm)
    {
        return (gm != null) && (gm.id > 0L) && gm.edited && (gm.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
               && !AutoDeleteGroup.isLine(gm) && !HelperMessageDelete.isDeletedGroupRow(gm);
    }

    /** The person's message of row {@code rowId} while it is there and has a history; else null. */
    @Nullable
    private static Message message(final long rowId)
    {
        final List<Message> rows = TrifaToxService.orma.selectFromMessage().idEq(rowId).toList();
        return ((rows != null) && !rows.isEmpty() && hasHistory(rows.get(0))) ? rows.get(0) : null;
    }

    /** As {@link #message}, a message of a group. */
    @Nullable
    private static GroupMessage groupMessage(final long rowId)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(rowId).toList();
        return ((rows != null) && !rows.isEmpty() && hasHistory(rows.get(0))) ? rows.get(0) : null;
    }

    /**
     * The lines of the message of row {@code rowId} of {@code kind} as the database has it now; null for one that is
     * gone or has no history. Off the main thread.
     */
    @Nullable
    static List<Line> read(final int kind, final long rowId)
    {
        try
        {
            final String now;
            final long nowAtMs;
            if (kind == EditHistoryBook.GROUP)
            {
                final GroupMessage gm = groupMessage(rowId);
                if (gm == null)
                {
                    return null;
                }
                now = gm.text;
                nowAtMs = gm.edited_timestamp * 1000L;
            }
            else
            {
                final Message m = message(rowId);
                if (m == null)
                {
                    return null;
                }
                now = m.text;
                nowAtMs = m.edited_timestamp * 1000L;
            }
            return lines(kind, now, nowAtMs, EditHistoryBook.versions(kind, rowId));
        }
        catch (Exception e)
        {
            Log.i(TAG, "read:EE:" + e.getMessage());
            return null;
        }
    }

    // ---- the mark ----

    /** The mark of an entry of a chat with a person, whose bubble is {@code row}, for its message {@code m}. */
    static void bindMark(@Nullable final TextView mark, @Nullable final View row, @Nullable final Message m)
    {
        bindMark(mark, row, EditHistoryBook.PERSON, hasHistory(m) ? m.id : 0L);
    }

    /** As above, of an entry of a group. */
    static void bindMark(@Nullable final TextView mark, @Nullable final View row, @Nullable final GroupMessage gm)
    {
        bindMark(mark, row, EditHistoryBook.GROUP, hasHistory(gm) ? gm.id : 0L);
    }

    /**
     * The mark of the entry {@code itemView} of a file or an album, for its {@code caption}: the text that is shown as
     * it, a Message or a GroupMessage, or null.
     */
    static void bindCaption(final View itemView, @Nullable final Object caption)
    {
        final TextView mark = itemView.findViewById(R.id.air_entry_edited);
        final View row = itemView.findViewById(R.id.layout_message_container);
        if (caption instanceof GroupMessage)
        {
            bindMark(mark, row, (GroupMessage) caption);
        }
        else
        {
            bindMark(mark, row, (Message) caption);
        }
    }

    /**
     * A tap on {@code mark} opens the history of the message of row {@code rowId} of {@code kind}, a long press is the
     * message's, and TalkBack reaches it as a button; with no row (0) it is words only, as in an entry of a message
     * that was never edited, whose view of the list may have shown an edited one before.
     */
    private static void bindMark(@Nullable final TextView mark, @Nullable final View row, final int kind,
                                 final long rowId)
    {
        if (mark == null)
        {
            return;
        }
        final boolean opens = rowId > 0L;
        mark.setOnClickListener(opens ? v -> open(v.getContext(), kind, rowId) : null);
        // Always taken, as over the author's name (AirTranscript.bindAuthorTap): a long press the row declines must not
        // become a tap when the finger lifts.
        mark.setOnLongClickListener(opens && (row != null) ? v -> {
            row.performLongClick();
            return true;
        } : null);
        mark.setClickable(opens);
        mark.setLongClickable(opens && (row != null));
        mark.setImportantForAccessibility(opens ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                                : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (opens)
        {
            AirUi.markAsButton(mark, mark.getContext().getString(R.string.air_edit_history_title));
        }
        else
        {
            mark.setAccessibilityDelegate(null);
        }
    }

    /**
     * Where a touch that comes down at {@code x}, {@code y} of {@code row}, the row of a message, goes when that is in
     * the target of its mark: the mark's box grown to size-target-android and kept within the row ({@link #grow}).
     * Null when it is not there, when the mark opens nothing, and where another piece of the row takes a tap of its
     * own ({@link #takerAt}).
     */
    @Nullable
    static TouchDelegate targetAt(final ViewGroup row, final int x, final int y)
    {
        final View mark = row.findViewById(R.id.air_entry_edited);
        if ((mark == null) || !mark.isShown() || !mark.isClickable())
        {
            return null;
        }
        final Rect box = new Rect(0, 0, mark.getWidth(), mark.getHeight());
        row.offsetDescendantRectToMyCoords(mark, box);
        grow(box, row.getResources().getDimensionPixelSize(R.dimen.kq_size_target_android), row.getWidth(),
             row.getHeight());
        if (!box.contains(x, y))
        {
            return null;
        }
        final View taker = takerAt(row, x, y, mark);
        return ((taker == null) || (taker == mark)) ? new TouchDelegate(box, mark) : null;
    }

    /**
     * {@code box} grown around its middle to {@code target} each way it is smaller, then moved into the row of
     * {@code width} by {@code height}, and cut by it only where the row itself is smaller.
     */
    static void grow(final Rect box, final int target, final int width, final int height)
    {
        final int wider = Math.max(0, target - box.width());
        final int taller = Math.max(0, target - box.height());
        box.left -= wider / 2;
        box.right += wider - wider / 2;
        box.top -= taller / 2;
        box.bottom += taller - taller / 2;
        box.offset(Math.min(0, width - box.right), Math.min(0, height - box.bottom));
        box.offset(Math.max(0, -box.left), Math.max(0, -box.top));
        box.right = Math.min(box.right, width);
        box.bottom = Math.min(box.bottom, height);
    }

    /**
     * The piece under {@code x}, {@code y} of {@code parent} that takes a tap of its own, {@code mark} among them; null
     * for none. The words of the message and of its caption take every touch for the message, so they count only on a
     * link.
     */
    @Nullable
    private static View takerAt(final ViewGroup parent, final int x, final int y, final View mark)
    {
        for (int i = parent.getChildCount() - 1; i >= 0; i--)
        {
            final View child = parent.getChildAt(i);
            final int inX = x + parent.getScrollX() - child.getLeft();
            final int inY = y + parent.getScrollY() - child.getTop();
            if ((child.getVisibility() != View.VISIBLE) || (inX < 0) || (inY < 0) || (inX >= child.getWidth())
                || (inY >= child.getHeight()))
            {
                continue;
            }
            final View inner = (child instanceof ViewGroup) ? takerAt((ViewGroup) child, inX, inY, mark) : null;
            if (inner != null)
            {
                return inner;
            }
            final boolean words = (child.getId() == R.id.m_text) || (child.getId() == R.id.ft_caption_text);
            if (words ? linkAt((TextView) child, inX, inY) : (child.isClickable() || child.isLongClickable()))
            {
                return child;
            }
        }
        return null;
    }

    /** Whether a link of {@code text} is at {@code x}, {@code y} of it: on its words, not past the end of the line. */
    static boolean linkAt(final TextView text, final int x, final int y)
    {
        final Layout layout = text.getLayout();
        if ((layout == null) || !(text.getText() instanceof Spanned))
        {
            return false;
        }
        final int inX = x - text.getTotalPaddingLeft() + text.getScrollX();
        final int inY = y - text.getTotalPaddingTop() + text.getScrollY();
        final int line = layout.getLineForVertical(inY);
        if ((inY < 0) || (inY >= layout.getHeight()) || (inX < layout.getLineLeft(line))
            || (inX > layout.getLineRight(line)))
        {
            return false;
        }
        final int at = layout.getOffsetForHorizontal(line, inX);
        return ((Spanned) text.getText()).getSpans(at, at, ClickableSpan.class).length > 0;
    }

    // ---- the sheet ----

    /** Opens the history of the message of row {@code rowId} of {@code kind} over the screen of {@code context}. */
    static void open(final Context context, final int kind, final long rowId)
    {
        READER.execute(() -> {
            final List<Line> lines = read(kind, rowId);
            if (lines != null)
            {
                final List<Row> rows = rows(context, lines);
                new Handler(Looper.getMainLooper()).post(() -> show(context, kind, rowId, rows));
            }
        });
    }

    /** A row of the list: the moment of a line, or what the line says; or a piece of its words ({@link #piece}). */
    static final class Row
    {
        final Line line;
        @Nullable
        final String piece;

        Row(final Line line, @Nullable final String piece)
        {
            this.line = line;
            this.piece = piece;
        }
    }

    /**
     * The lines as the list lays them out: words as the bubble draws them, without the emoji the rules hide (task 27,
     * docs/DESIGN-emoji.md), in the pieces of the reader, so that only those on the screen are laid out.
     */
    static List<Row> rows(final Context context, final List<Line> lines)
    {
        final List<Row> rows = new ArrayList<>();
        for (final Line line : lines)
        {
            rows.add(new Row(line, null));
            for (final String piece : AirLongText.pieces(KhandaqEmojiShown.line(context, line.words)))
            {
                rows.add(new Row(line, piece));
            }
        }
        return rows;
    }

    /** The sheet itself, on the main thread: its title, then the rows; null when it cannot open or one is open. */
    @Nullable
    static AirSheet show(final Context context, final int kind, final long rowId, final List<Row> rows)
    {
        final Open before = open;
        final AirSheet up = (before == null) ? null : before.sheet.get();
        if ((up != null) && up.dialog.isShowing())
        {
            // A second tap before the sheet of the first one came.
            return null;
        }
        final AirSheet sheet = AirSheet.create(context, context.getString(R.string.air_edit_history_title), null);
        if (sheet == null)
        {
            return null;
        }
        final RecyclerView list = new RecyclerView(sheet.context);
        list.setLayoutManager(new LinearLayoutManager(sheet.context));
        list.setAdapter(new Rows(sheet.context, rows));
        sheet.add(list, R.dimen.kq_space_8);
        final Open now = new Open(kind, rowId, sheet);
        sheet.dialog.setOnDismissListener(d -> {
            if (open == now)
            {
                open = null;
            }
        });
        if (!sheet.show())
        {
            return null;
        }
        open = now;
        // Its message may have gone between the reading and now.
        closeIfGone(now);
        return sheet;
    }

    /**
     * A message was deleted here, by its author or at the end of its auto-delete timer (AirRepository, from any
     * thread): the sheet that shows it closes.
     */
    static void messageGone()
    {
        final Open now = open;
        if (now != null)
        {
            closeIfGone(now);
        }
    }

    private static void closeIfGone(final Open shown)
    {
        READER.execute(() -> {
            if (stands(shown.kind, shown.rowId))
            {
                return;
            }
            new Handler(Looper.getMainLooper()).post(() -> {
                final AirSheet sheet = shown.sheet.get();
                if (sheet != null)
                {
                    sheet.dismiss();
                }
            });
        });
    }

    private static boolean stands(final int kind, final long rowId)
    {
        try
        {
            return (kind == EditHistoryBook.GROUP) ? (groupMessage(rowId) != null) : (message(rowId) != null);
        }
        catch (Exception e)
        {
            Log.i(TAG, "stands:EE:" + e.getMessage());
            return false;
        }
    }

    /** The rows of the sheet: a moment, or what a line says, in caption and ink-2; the words as the reader's. */
    static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private static final int SAID = 0;
        private static final int WORDS = 1;

        private final Context context;
        private final List<Row> rows;
        private final Locale locale;
        private final AirMessageMenu.Words moments;
        private final long nowMs = System.currentTimeMillis();

        Rows(final Context context, final List<Row> rows)
        {
            this.context = context;
            this.rows = rows;
            locale = AirUi.locale(context);
            moments = AirMessagePopup.momentWords(context, locale);
        }

        @Override
        public int getItemCount()
        {
            return rows.size();
        }

        @Override
        public int getItemViewType(final int position)
        {
            return (rows.get(position).piece == null) ? SAID : WORDS;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            if (viewType == WORDS)
            {
                return new RecyclerView.ViewHolder(AirLongTextActivity.pieceView(context))
                {
                };
            }
            final TextView said = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
            said.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerView.ViewHolder(said)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final Row row = rows.get(position);
            if (row.piece == null)
            {
                final Resources res = context.getResources();
                holder.itemView.setPadding(0, (position == 0) ? 0 : res.getDimensionPixelSize(R.dimen.kq_space_16), 0,
                                           res.getDimensionPixelSize(R.dimen.kq_space_4));
                ((TextView) holder.itemView).setText(said(row.line));
                return;
            }
            final EmojiTextViewLinks text = (EmojiTextViewLinks) holder.itemView;
            text.formatNextWords(null);
            text.setAutoLinkText(row.piece);
            text.setOnLongClickListener(v -> {
                AirMessagePopup.copy(v.getContext(), row.line.words, R.string.text_copied_to_clipboard);
                return true;
            });
            ViewCompat.replaceAccessibilityAction(text, AccessibilityActionCompat.ACTION_LONG_CLICK,
                                                  context.getString(R.string.air_msg_copy_text), null);
        }

        /** The moment of a line, after Original for the first words; or what the line says. */
        private String said(final Line line)
        {
            switch (line.kind)
            {
                case GAP:
                    return context.getString(R.string.air_edit_history_gap);
                case NOT_KEPT:
                    return context.getString(R.string.air_edit_history_not_kept);
                case ORIGINAL:
                    return context.getString(R.string.air_edit_history_original, moment(line.atMs));
                case NOW:
                case VERSION:
                default:
                    return moment(line.atMs);
            }
        }

        private String moment(final long atMs)
        {
            return AirUi.localDigits(context, AirMessageMenu.momentText(atMs, nowMs, TimeZone.getDefault(), locale,
                                                                        moments));
        }
    }
}
