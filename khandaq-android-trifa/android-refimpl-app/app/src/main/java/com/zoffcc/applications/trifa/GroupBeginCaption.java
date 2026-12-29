package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the rows of a caption, or of the line of a forward, that came in
 * the fields of its file's BEGIN or record (BeginFields). They are texts of the file's author, written once for the
 * file at its row + 1 + j ms, read, with no notification and no unread of their own, under the proof of the file's
 * row. Each keeps the id of its file in begin_caption; the file's row keeps there the SHA-256, in hex, of the bytes its
 * caption came in. Such a row has no message id: a reply or a reaction to it goes to its file, a delete of its file
 * takes it, a delete of it alone is of this device alone, and no serve of the history sends it.
 */
final class GroupBeginCaption
{
    private GroupBeginCaption()
    {
    }

    static boolean isCaptionRow(@Nullable final Object row)
    {
        return false;
    }

    static boolean namesItsFile(@Nullable final GroupMessage row)
    {
        return false;
    }

    static boolean hasCaption(@Nullable final GroupMessage file)
    {
        return false;
    }

    @Nullable
    static GroupMessage fileOf(@Nullable final GroupMessage row)
    {
        return null;
    }

    static List<GroupMessage> rowsOf(@Nullable final GroupMessage file)
    {
        return Collections.emptyList();
    }

    static void write(@Nullable final GroupMessage file, final long fileRowId,
                      @Nullable final BeginFields.Caption caption)
    {
    }

    static void named(@Nullable final GroupMessage file, @Nullable final byte[] tailSha256)
    {
    }

    static void deleteWith(@Nullable final GroupMessage file)
    {
    }

    static List<Long> rowIdsOf(@Nullable final List<Long> ids)
    {
        return Collections.emptyList();
    }

    static boolean mentionsUs(@Nullable final GroupMessage file)
    {
        return false;
    }
}
