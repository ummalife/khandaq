package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.6 rule 2): the rows of the caption of a file of ours to a
 * group, told by their dates: the first row of a caption 1 ms after the row of its file, each next row 1 ms after the
 * one before (MediaSendPreviewHelper.captionFirstTimestamp), gone or waiting, and a text written after them, 7.1 says,
 * at least 1 ms after the last. A caption goes with its file in messages of its own and is never a whole, so a row of
 * it that waits changes in place within one message of the group (HelperMessageEdit.isGroupCaptionInPlaceEditTooLong).
 * Not handled: a text of ours dated 1 ms after the last row of a caption is taken for one, and a caption whose file has
 * no row (dated when it was written) is told only by the edit opened on its picture.
 */
final class GroupCaptionRows
{
    private static final String TAG = "trifa.GroupCaptionRows";
    /** From a file of ours to the first row of its caption, and from a row of it to the next (7.1). */
    static final long ROW_GAP_MS = 1L;
    /** How far before a row its file is looked for: more rows than a caption of a file has. */
    static final long FILE_BEFORE_MAX_MS = 512L;

    private GroupCaptionRows()
    {
    }

    /**
     * Of {@code ours}, rows of ours of one group in the order of their sent times, the rows of the caption of the file
     * at {@code at}: from the row after it on, each a text of ours to all the group 1 ms after the row before it, the
     * file first. Empty when the row at {@code at} is not a file of ours.
     */
    static List<GroupMessage> captionRowsAfter(@Nullable final List<GroupMessage> ours, final int at)
    {
        final GroupMessage file = ((ours != null) && (at >= 0) && (at < ours.size())) ? ours.get(at) : null;
        if (!isFileOfOurs(file))
        {
            return new ArrayList<>();
        }
        return ChatCaptionHelper.caption_rows_after(ours, at, (before, row) -> (row != null) && (row.direction == 1)
                && (row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value) && (row.private_message == 0)
                && (row.sent_timestamp - before.sent_timestamp == ROW_GAP_MS));
    }

    /**
     * Whether {@code row}, a text of ours to a group, is a row of the caption of a file of ours, as the database dates
     * them: of the rows of ours of the group sent up to FILE_BEFORE_MAX_MS before it, read by the index of their
     * time as ForumTopicPlaces reads the rows near a time (task 48), not every row of the group, it is one of those
     * of the last file of ours before it. It reads the database: never on the main thread. False when it cannot
     * tell.
     */
    static boolean isCaptionRow(@Nullable final GroupMessage row)
    {
        return fileOf(row) != null;
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the row of the file of ours whose caption
     * {@code row} is a row of, read as {@link #isCaptionRow} reads it; null for any other row, and when it cannot tell.
     * It reads the database: never on the main thread.
     */
    @Nullable
    static GroupMessage fileOf(@Nullable final GroupMessage row)
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if ((db == null) || (row == null) || (row.direction != 1) || (row.TRIFA_MESSAGE_TYPE
                                                                       != TRIFA_MSG_TYPE_TEXT.value)
            || (row.private_message != 0) || (row.group_identifier == null))
        {
            return null;
        }
        try
        {
            final List<GroupMessage> near = db.selectFromGroupMessage().group_identifierDatedEq(row.group_identifier)
                                              .sent_timestampDatedBetween(row.sent_timestamp - FILE_BEFORE_MAX_MS - 1L,
                                                                          row.sent_timestamp + 1L)
                                              .orderBySent_timestampAsc().orderByIdAsc().toList();
            if (near == null)
            {
                return null;
            }
            final List<GroupMessage> ours = new ArrayList<>();
            for (final GroupMessage m : near)
            {
                if ((m != null) && (m.direction == 1))
                {
                    ours.add(m);
                }
            }
            int file = -1;
            for (int i = 0; i < ours.size(); i++)
            {
                final GroupMessage m = ours.get(i);
                if (m.id == row.id)
                {
                    break;
                }
                if (isFileOfOurs(m))
                {
                    file = i;
                }
            }
            for (final GroupMessage caption : captionRowsAfter(ours, file))
            {
                if (caption.id == row.id)
                {
                    return ours.get(file);
                }
            }
            return null;
        }
        catch (Exception e)
        {
            Log.i(TAG, "fileOf:EE:" + e.getMessage());
            return null;
        }
    }

    private static boolean isFileOfOurs(@Nullable final GroupMessage m)
    {
        return (m != null) && (m.direction == 1) && (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2, 7.7): whether the edit open in the field of a group changes a
     * row of a caption, for the counter under the field. Opened on its picture, it is one at once; else a read of its
     * own tells it off the main thread, once for a row, and its answer is taken on the main thread while the same edit
     * is open, dropped once it closed or another took its place. Until it answers, it is not one, and the Save holds
     * the limit itself (HelperMessageEdit.saveGroupEdit). On the main thread, but for its read.
     */
    static final class OfOpenEdit
    {
        private final Runnable redraw;
        private final Executor main;
        private final CoalescedRead reads;
        /** The row the read is for: written on the main thread, read on the read's. */
        @Nullable
        private volatile GroupMessage asked;
        /** The row a read was asked for and has not answered yet, or -1. */
        private long askedFor = -1L;
        /** The row the answer is of, or -1, and the answer. */
        private long knownFor = -1L;
        private boolean known;

        OfOpenEdit(final Runnable redraw)
        {
            this(redraw, null, new Handler(Looper.getMainLooper())::post);
        }

        /** {@code reader} null: the thread the screens read on (CoalescedRead), with a read of its own on it. */
        OfOpenEdit(final Runnable redraw, @Nullable final Executor reader, final Executor main)
        {
            this.redraw = redraw;
            this.main = main;
            this.reads = (reader == null) ? new CoalescedRead(this::read) : new CoalescedRead(this::read, reader);
        }

        /** Whether the open edit keeps one message of the group; the first time for a row, its read is asked. */
        boolean keepsOneMessage()
        {
            if (ChatReplyPreviewController.isCaptionEditActive())
            {
                return true;
            }
            final GroupMessage open = ChatReplyPreviewController.peekEditGroup();
            if (open == null)
            {
                return false;
            }
            if (knownFor == open.id)
            {
                return known;
            }
            if (askedFor != open.id)
            {
                askedFor = open.id;
                asked = open;
                reads.request(true);
            }
            return false;
        }

        private void read(final boolean whole)
        {
            final GroupMessage row = asked;
            if (row == null)
            {
                return;
            }
            final boolean caption = isCaptionRow(row);
            main.execute(() -> take(row.id, caption));
        }

        private void take(final long rowId, final boolean caption)
        {
            if (askedFor == rowId)
            {
                askedFor = -1L;
            }
            final GroupMessage open = ChatReplyPreviewController.peekEditGroup();
            if ((open == null) || (open.id != rowId))
            {
                return;
            }
            knownFor = rowId;
            known = caption;
            redraw.run();
        }
    }
}
