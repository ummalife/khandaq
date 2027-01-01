package com.zoffcc.applications.trifa;

import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the rows of a caption, or of the line of a forward, that came in
 * the fields of its file's BEGIN or record (BeginFields). They are texts of the file's author at the file's row + 1 + j
 * ms, read, with no notification and no unread of their own. Each keeps in begin_caption the id of its file's row here,
 * which no other row has, where a file id can be that of two members' rows; the file's row keeps there the SHA-256, in
 * hex, of the bytes its caption came in. Only its author proves a caption: by the author's own BEGIN or record of the
 * file, or by the author's signature over the tail it came in. Rows the author proves take the proof of the file's
 * row, from the time it has one; rows nothing proves name nobody. Each row comes from the member whose BEGIN or record
 * brought it, from no member for a BEGIN whose sender's key is not known. A caption is written once for a file, but a
 * caption its author proves takes the place of one nothing proved, in one write; nothing takes the place of one its
 * author proved. Such a row has no message id: a reply or a reaction to it goes to its file, a delete of its file takes
 * it, a delete of it alone is of this device alone, and no serve of the history sends it.
 */
final class GroupBeginCaption
{
    private static final String TAG = "trifa.GroupBeginCapt";

    private GroupBeginCaption()
    {
    }

    /** Whether {@code row} is a row of a group's caption that came in the fields of its file. */
    static boolean isCaptionRow(@Nullable final Object row)
    {
        if (!(row instanceof GroupMessage))
        {
            return false;
        }
        final GroupMessage m = (GroupMessage) row;
        return (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value) && (m.begin_caption != null)
               && !m.begin_caption.isEmpty();
    }

    /** Whether {@code row} is such a row that names the row of its file, for a reaction that goes to the file. */
    static boolean namesItsFile(@Nullable final GroupMessage row)
    {
        return isCaptionRow(row) && (fileRowIdOf(row) > 0L);
    }

    /** The id of the row of the file of the row of a caption, or -1. */
    private static long fileRowIdOf(final GroupMessage row)
    {
        try
        {
            return Long.parseLong(row.begin_caption);
        }
        catch (NumberFormatException e)
        {
            return -1L;
        }
    }

    /** Whether the row of a file has its caption written from its fields. */
    static boolean hasCaption(@Nullable final GroupMessage file)
    {
        return (file != null) && (file.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value) && (file.begin_caption != null)
               && !file.begin_caption.isEmpty();
    }

    /**
     * KHANDAQ (GRP-37, docs/PROFILE-BACKUP.md 4.7): whether a backup writes and restores the way the caption of a file
     * of ours took (captionWay, captionOf), and the tail the caption of a member's file came in and the file of that
     * member a row of it names (captionTail, captionOf): the switch of the fields (GroupCaptionFields.sendOn), asked
     * here, so that no class of the backup names the class that keeps the bytes of a caption, which are in no backup.
     */
    static boolean wayOn()
    {
        return GroupCaptionFields.sendOn;
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): whether {@code row} is a row of a caption of ours
     * that names {@code file}, a file of ours of its group, and did not go with it, as resolveGroupOutgoing stands such
     * a row (MessageStatusHelper): the file's row keeps no hash of bytes its caption went in. False with the switch off
     * (GroupCaptionFields.sendOn), for any other row, for a caption in the fields of its file, for a member's and for a
     * row that names another file.
     */
    static boolean notSentWith(@Nullable final GroupMessage file, @Nullable final Object row)
    {
        if (!GroupCaptionFields.sendOn || (file == null) || (file.direction != 1)
            || (file.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value) || (file.group_identifier == null)
            || !isCaptionRow(row))
        {
            return false;
        }
        final GroupMessage m = (GroupMessage) row;
        return (m.direction == 1) && (fileRowIdOf(m) == file.id) && file.group_identifier.equalsIgnoreCase(
                m.group_identifier) && sameAuthor(file, m) && !hasCaption(file);
    }

    /** The row of the file whose caption {@code row} is, of its group and its author, or null. */
    @Nullable
    static GroupMessage fileOf(@Nullable final GroupMessage row)
    {
        if (!namesItsFile(row) || (row.group_identifier == null))
        {
            return null;
        }
        try
        {
            final List<GroupMessage> found = orma.selectFromGroupMessage().idEq(fileRowIdOf(row)).toList();
            if (found != null)
            {
                for (final GroupMessage file : found)
                {
                    if ((file.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                        && row.group_identifier.equalsIgnoreCase(file.group_identifier) && sameAuthor(file, row))
                    {
                        return file;
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "fileOf:EE:" + e.getMessage());
        }
        return null;
    }

    private static boolean sameAuthor(final GroupMessage file, final GroupMessage row)
    {
        return (file.tox_group_peer_pubkey != null) && file.tox_group_peer_pubkey.equalsIgnoreCase(
                row.tox_group_peer_pubkey);
    }

    /** The rows of the caption of the file {@code file}, the first first; none for another row. */
    static List<GroupMessage> rowsOf(@Nullable final GroupMessage file)
    {
        if ((file == null) || (file.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value) || (file.id < 1L)
            || (file.group_identifier == null))
        {
            return Collections.emptyList();
        }
        final List<GroupMessage> rows = new ArrayList<>();
        try
        {
            final List<GroupMessage> found = orma.selectFromGroupMessage().
                    begin_captionEq(Long.toString(file.id)).
                    orderBySent_timestampAsc().
                    toList();
            if (found != null)
            {
                for (final GroupMessage row : found)
                {
                    if (isCaptionRow(row) && file.group_identifier.equalsIgnoreCase(row.group_identifier)
                        && sameAuthor(file, row))
                    {
                        rows.add(row);
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "rowsOf:EE:" + e.getMessage());
        }
        return rows;
    }

    /**
     * The caption in the fields of a BEGIN from the member of {@code fromKey}, null when its key is not known, for the
     * row of its file, {@code file} stored as {@code fileRowId} (write).
     */
    static void fromBegin(@Nullable final GroupMessage file, final long fileRowId,
                          @Nullable final BeginFields.Caption caption, @Nullable final String fromKey)
    {
        write(file, fileRowId, caption, fromKey, false);
    }

    /**
     * The caption in the fields of the tail of a record from the member of {@code fromKey}, for the row of its file,
     * {@code file} stored as {@code fileRowId}; {@code signed} when the author's signature over that tail proves the
     * record (write).
     */
    static void fromRecord(@Nullable final GroupMessage file, final long fileRowId,
                           @Nullable final BeginFields.Caption caption, @Nullable final String fromKey,
                           final boolean signed)
    {
        write(file, fileRowId, caption, fromKey, signed);
    }

    /**
     * Writes the rows of {@code caption}, from the member of {@code fromKey}, for the row of its file, {@code file}
     * stored as {@code fileRowId}: each message a text of the file's author at the file's row + 1 + j ms, read. Its
     * author proves it when {@code fromKey} is the author's, when {@code signed}, or when the file's row keeps the
     * author's signature over the tail it came in; its rows take then the proof of the file's row, else they name
     * nobody. Once for a file: the same caption again, proved, names the rows written before (name); another takes the
     * place of the rows when it is proved and they are not (replace). The file's row keeps the hash of the bytes the
     * caption came in, and {@code file} its id.
     */
    private static void write(@Nullable final GroupMessage file, final long fileRowId,
                              @Nullable final BeginFields.Caption caption, @Nullable final String fromKey,
                              final boolean signed)
    {
        try
        {
            if ((caption == null) || (fileRowId < 1L) || (file == null)
                || (file.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value) || (file.group_identifier == null)
                || (file.tox_group_peer_pubkey == null))
            {
                return;
            }
            file.id = fileRowId;
            final String mark = NgcHskStore.toHex(caption.sourceSha256);
            final boolean byItsAuthor = file.tox_group_peer_pubkey.equalsIgnoreCase(fromKey);
            final boolean proved = signed || byItsAuthor || signs(file, mark);
            if (mark.equalsIgnoreCase(file.begin_caption))
            {
                if (proved)
                {
                    name(file, caption.sourceSha256, byItsAuthor);
                }
                return;
            }
            final List<GroupMessage> rows = rowsOf(file);
            if ((hasCaption(file) || !rows.isEmpty()) && (!proved || provedStored(file, rows)))
            {
                // A write of this caption cut short before its mark wrote these rows: the mark ends it.
                if (proved && says(rows, caption))
                {
                    mark(file, mark);
                }
                return;
            }
            replace(file, rows, caption, mark,
                    proved ? file.TRIFA_SYNC_TYPE : TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, fromKey);
        }
        catch (Exception e)
        {
            Log.i(TAG, "write:EE:" + e.getMessage());
        }
    }

    /** Whether the row of {@code file} keeps its author's signature over a tail of the hash {@code mark}. */
    private static boolean signs(final GroupMessage file, @Nullable final String mark)
    {
        return (mark != null) && GroupFileRecordServer.keepsSignature(file) && mark.equalsIgnoreCase(
                file.file_tail_sha256);
    }

    /**
     * Whether the author of the row of {@code file} proves {@code caption}, the caption in the fields of a BEGIN from
     * the member of {@code fromKey}, null when its key is not known: the BEGIN is the author's own, or the row keeps
     * the author's signature over the tail it came in.
     */
    static boolean provedBy(@Nullable final GroupMessage file, @Nullable final BeginFields.Caption caption,
                            @Nullable final String fromKey)
    {
        return (file != null) && (caption != null) && (file.tox_group_peer_pubkey != null)
               && (file.tox_group_peer_pubkey.equalsIgnoreCase(fromKey)
                   || signs(file, NgcHskStore.toHex(caption.sourceSha256)));
    }

    /**
     * Whether its author proved the caption the row of {@code file} has, of the rows {@code rows}: by a signature the
     * row keeps over its tail, or each row named, or from the author.
     */
    private static boolean provedStored(final GroupMessage file, final List<GroupMessage> rows)
    {
        if (signs(file, file.begin_caption))
        {
            return true;
        }
        for (final GroupMessage row : rows)
        {
            if ((row.TRIFA_SYNC_TYPE == TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value)
                && !file.tox_group_peer_pubkey.equalsIgnoreCase(row.tox_group_peer_pubkey_syncer_01))
            {
                return false;
            }
        }
        return !rows.isEmpty();
    }

    /** Whether the rows {@code rows} say the messages of {@code caption}, in their order. */
    private static boolean says(final List<GroupMessage> rows, final BeginFields.Caption caption)
    {
        if (rows.size() != caption.messages.size())
        {
            return false;
        }
        for (int j = 0; j < rows.size(); j++)
        {
            if (!new String(caption.messages.get(j), StandardCharsets.UTF_8).equals(rows.get(j).text))
            {
                return false;
            }
        }
        return true;
    }

    /** The row of {@code file} keeps the hash {@code mark} of the bytes its caption came in. */
    private static void mark(final GroupMessage file, final String mark)
    {
        file.begin_caption = mark;
        orma.updateGroupMessage().idEq(file.id).begin_caption(mark).execute();
    }

    /**
     * The rows of {@code caption}, of the proof {@code syncType} and from the member of {@code fromKey}, in place of
     * {@code rows}, the rows of the caption the row of {@code file} has, and its mark, in one write: a transaction of
     * the app's connection, when there is one, under its lock (OrmaDatabase.orma_global_writeLock), the new rows first,
     * then the rows that go, each remembered first for the replies to it (HelperReply), the mark last. Nothing is
     * undone, as other statements of the connection may run in it: a write cut short keeps what it did, and the next
     * BEGIN or record of the file ends it.
     */
    private static void replace(final GroupMessage file, final List<GroupMessage> rows,
                                final BeginFields.Caption caption, final String mark, final int syncType,
                                @Nullable final String fromKey) throws Exception
    {
        final boolean viewing = (MainActivity.group_message_list_activity != null)
                                && file.group_identifier.equalsIgnoreCase(
                MainActivity.group_message_list_activity.get_current_group_id());
        OrmaDatabase.orma_global_writeLock.lock();
        try
        {
            final Connection connection = OrmaDatabase.sqldb;
            final boolean auto = (connection != null) && connection.getAutoCommit();
            if (auto)
            {
                connection.setAutoCommit(false);
            }
            try
            {
                for (int j = 0; j < caption.messages.size(); j++)
                {
                    HelperGroup.insert_into_group_message_db(
                            rowOf(file, j, caption.messages.get(j), syncType, fromKey), viewing && rows.isEmpty());
                }
                for (final GroupMessage row : rows)
                {
                    HelperReply.rememberDeletedReplyTarget(row);
                    orma.deleteFromGroupMessage().idEq(row.id).execute();
                    ChatBadgeBook.groupMessageGone(file.group_identifier, row.id);
                }
                mark(file, mark);
            }
            finally
            {
                if (auto)
                {
                    connection.setAutoCommit(true);
                }
            }
        }
        finally
        {
            OrmaDatabase.orma_global_writeLock.unlock();
        }
        if (!rows.isEmpty())
        {
            AirRepository.onGroupMessageDeleted(file.group_identifier);
            if (viewing && (MainActivity.group_message_list_fragment != null))
            {
                MainActivity.group_message_list_fragment.update_all_messages_async();
            }
        }
    }

    private static GroupMessage rowOf(final GroupMessage file, final int j, final byte[] message, final int syncType,
                                      @Nullable final String fromKey)
    {
        final GroupMessage m = new GroupMessage();
        m.message_id_tox = "";
        m.group_identifier = file.group_identifier;
        m.tox_group_peer_pubkey = file.tox_group_peer_pubkey;
        m.tox_group_peer_role = file.tox_group_peer_role;
        m.private_message = 0;
        m.tox_group_peername = file.tox_group_peername;
        m.direction = file.direction;
        m.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_NORMAL.value;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = BeginFields.rowMs(file.sent_timestamp, j);
        m.rcvd_timestamp = BeginFields.rowMs(file.rcvd_timestamp, j);
        m.read = true;
        m.is_new = false;
        m.text = new String(message, StandardCharsets.UTF_8);
        m.was_synced = file.was_synced;
        m.TRIFA_SYNC_TYPE = syncType;
        m.sync_confirmations = file.sync_confirmations;
        m.tox_group_peer_pubkey_syncer_01 = fromKey;
        m.begin_caption = Long.toString(file.id);
        return m;
    }

    /**
     * A record its author's signature proves named the row of {@code file}, over a tail of the hash
     * {@code signedTailSha256}: the rows of its caption take the proof the file's row has now when they came in a tail
     * of that hash, and keep the member that relayed them.
     */
    static void named(@Nullable final GroupMessage file, @Nullable final byte[] signedTailSha256)
    {
        name(file, signedTailSha256, false);
    }

    /**
     * The author's own BEGIN named the row of {@code file}, with a tail of the hash {@code tailSha256}: the rows of its
     * caption take the proof the file's row has now when they came in a tail of that hash, and the author is then the
     * member they came from.
     */
    static void namedByItsAuthor(@Nullable final GroupMessage file, @Nullable final byte[] tailSha256)
    {
        name(file, tailSha256, true);
    }

    /**
     * The row of {@code file} names its author now: the rows of its caption its author proved, by the signature the
     * row keeps over the tail they came in or by coming from the author, take the proof the row has; the rows another
     * member brought that nothing proved keep theirs.
     */
    static void onFileNamed(@Nullable final GroupMessage file)
    {
        try
        {
            if ((file == null) || (file.tox_group_peer_pubkey == null))
            {
                return;
            }
            final boolean signed = signs(file, file.begin_caption);
            for (final GroupMessage row : rowsOf(file))
            {
                final boolean proved = signed || file.tox_group_peer_pubkey.equalsIgnoreCase(
                        row.tox_group_peer_pubkey_syncer_01);
                if (!proved || (row.TRIFA_SYNC_TYPE == file.TRIFA_SYNC_TYPE))
                {
                    continue;
                }
                row.TRIFA_SYNC_TYPE = file.TRIFA_SYNC_TYPE;
                orma.updateGroupMessage().idEq(row.id).TRIFA_SYNC_TYPE(row.TRIFA_SYNC_TYPE).execute();
                HelperGroup.update_group_message_in_list(row);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "onFileNamed:EE:" + e.getMessage());
        }
    }

    private static void name(@Nullable final GroupMessage file, @Nullable final byte[] tailSha256,
                             final boolean byItsAuthor)
    {
        try
        {
            if (!hasCaption(file) || (tailSha256 == null)
                || !file.begin_caption.equalsIgnoreCase(NgcHskStore.toHex(tailSha256)))
            {
                return;
            }
            for (final GroupMessage row : rowsOf(file))
            {
                final boolean relayer = byItsAuthor && !file.tox_group_peer_pubkey.equalsIgnoreCase(
                        row.tox_group_peer_pubkey_syncer_01);
                if ((row.TRIFA_SYNC_TYPE == file.TRIFA_SYNC_TYPE) && !relayer)
                {
                    continue;
                }
                row.TRIFA_SYNC_TYPE = file.TRIFA_SYNC_TYPE;
                final GroupMessage update = orma.updateGroupMessage().idEq(row.id).
                        TRIFA_SYNC_TYPE(row.TRIFA_SYNC_TYPE);
                if (relayer)
                {
                    row.tox_group_peer_pubkey_syncer_01 = file.tox_group_peer_pubkey;
                    update.tox_group_peer_pubkey_syncer_01(row.tox_group_peer_pubkey_syncer_01);
                }
                update.execute();
                HelperGroup.update_group_message_in_list(row);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "named:EE:" + e.getMessage());
        }
    }

    /** The rows of the caption of the file {@code file}, deleted here with it, as its row went. */
    static void deleteWith(@Nullable final GroupMessage file)
    {
        for (final GroupMessage row : rowsOf(file))
        {
            HelperMessageDelete.deleteGroupMessageHere(row);
        }
    }

    /** The ids of the rows of the captions of the files among the rows {@code ids}, but those among them. */
    static List<Long> rowIdsOf(@Nullable final List<Long> ids)
    {
        if ((ids == null) || ids.isEmpty())
        {
            return Collections.emptyList();
        }
        final Set<Long> chosen = new HashSet<>(ids);
        final List<Long> out = new ArrayList<>();
        try
        {
            for (final Long id : ids)
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
                if ((rows == null) || rows.isEmpty())
                {
                    continue;
                }
                for (final GroupMessage row : rowsOf(rows.get(0)))
                {
                    if (chosen.add(row.id))
                    {
                        out.add(row.id);
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "rowIdsOf:EE:" + e.getMessage());
        }
        return out;
    }

    /** Whether the caption of the file {@code file} mentions us (GroupMentionHelper.isSelfMentioned). */
    static boolean mentionsUs(@Nullable final GroupMessage file)
    {
        if (!hasCaption(file))
        {
            return false;
        }
        for (final GroupMessage row : rowsOf(file))
        {
            if (GroupMentionHelper.isSelfMentioned(row.text, file.group_identifier))
            {
                return true;
            }
        }
        return false;
    }
}
