package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption of a group file of ours, and the line of a forward
 * of it, in the fields of the file's BEGIN, in a group where the first sight decides for the file
 * (DESIGN-ngc-signed-history-sync.md section 12 rule 7).
 * <p>
 * Behind a switch of the build ({@link #SEND}), off until the readers of iOS and the desktop are in the stores; with
 * it off, a caption goes there as section 12 rule 7 says it goes now.
 * <p>
 * The way of a caption is taken once, as its file's first BEGIN is made ({@link #begin}), and every BEGIN of the file
 * after it goes that way. The file's row keeps it in begin_caption: "" for a caption that goes as texts of the group,
 * for a file with none and for one that did not go; else the SHA-256, in hex, of the bytes its caption went in, kept
 * for every BEGIN after it ({@link #PREFIX}). Each row of a caption in the fields, and of one that did not go, keeps
 * the id of its file's row there and has no message id of its own: no flush of the group, no Retry and no serve sends
 * it.
 * <p>
 * A file of ours from before this device first ran with the switch on ({@link #since}) goes as before: its caption as
 * texts and every BEGIN of it with no fields, as one of its BEGINs may have gone already.
 */
final class GroupCaptionFields
{
    private static final String TAG = "trifa.GroupCaptionFld";

    /** The build switch of the caption in the fields of a BEGIN of ours: a constant of the build, not a setting. */
    static final boolean SEND = false;
    /** SEND, which only the tests change, for their own process. */
    static volatile boolean sendOn = SEND;
    /** The key of the time of {@link #since} in the profile's rows. */
    static final String SINCE_KEY = "kqfcap_since";
    /**
     * g_opts key prefix of the bytes the caption of our file goes in, kept from its first BEGIN for every BEGIN of it
     * after: this prefix and the id of the file's row; the value, Base64 of the tail of v1 or of the bytes of a BEGIN
     * of v2 after its first 355.
     */
    static final String PREFIX = "kqfcap:";
    /** The most kept bytes of rows gone that one start sweeps (start). */
    static final int SWEPT_AT_MOST = 1000;
    /** The first key after every key of PREFIX: its last character, the next one. */
    private static final String PREFIX_END = PREFIX.substring(0, PREFIX.length() - 1)
                                             + (char) (PREFIX.charAt(PREFIX.length() - 1) + 1);
    /** The bytes kept of a row go with the row, found by the key of the table: one statement, a ';' in its body. */
    static final String TRIGGER_SQL = "CREATE TRIGGER IF NOT EXISTS `GroupCaptionFields_of_GroupMessage` AFTER DELETE"
                                      + " ON `GroupMessage` BEGIN DELETE FROM `TRIFADatabaseGlobalsNew` WHERE `key` = '"
                                      + PREFIX + "' || OLD.`id`; END";
    /** The bytes kept of a file's row, over any kept before. */
    static final String KEEP_SQL = "INSERT OR REPLACE INTO `TRIFADatabaseGlobalsNew` (`key`, `value`) VALUES (?, ?)";
    /** How many bytes kept a file's row has, 0 or 1, by the key of the table. */
    static final String KEPT_SQL = "SELECT count(*) FROM `TRIFADatabaseGlobalsNew` WHERE `key` = ?";
    /** At most SWEPT_AT_MOST kept bytes of no file of ours that is there, by the range of the key of the table. */
    static final String SWEEP_SQL = "DELETE FROM `TRIFADatabaseGlobalsNew` WHERE `key` IN (SELECT `key` FROM"
                                    + " `TRIFADatabaseGlobalsNew` WHERE `key` >= '" + PREFIX + "' AND `key` < '"
                                    + PREFIX_END + "' AND NOT EXISTS (SELECT 1 FROM `GroupMessage` WHERE"
                                    + " `GroupMessage`.`id` = CAST(substr(`key`, " + (PREFIX.length() + 1)
                                    + ") AS INTEGER) AND `direction` = 1 AND `TRIFA_MESSAGE_TYPE` = ?) LIMIT "
                                    + SWEPT_AT_MOST + ")";
    /**
     * The way of a caption with rows changes rows that wait: it is taken between two passes of its group's flush
     * (HelperGroup.run_with_pending_flush), never during one, asked again this often, this far apart, while one runs.
     */
    static final int BETWEEN_PASSES_TRIES = 120;
    static final long BETWEEN_PASSES_PAUSE_MS = 25L;
    /** One way taken at a time: two BEGINs of a file made at once both go the way the first one took. */
    private static final Object WAY = new Object();

    private GroupCaptionFields()
    {
    }

    /** The trigger that deletes the bytes kept of our file with its row, whichever way the row goes, where missing. */
    static void setTriggers()
    {
        if (OrmaDatabase.run_update_with_args(TRIGGER_SQL) < 0)
        {
            Log.i(TAG, "trigger:EE");
        }
    }

    /**
     * At each start of a profile, before anything is deleted: the trigger, and the bytes kept of rows that went without
     * it swept, at most SWEPT_AT_MOST; with the switch on, the time this device first ran with it kept (since).
     */
    static void start()
    {
        setTriggers();
        OrmaDatabase.run_update_with_args(SWEEP_SQL, TRIFA_MSG_FILE.value);
        if (sendOn)
        {
            keepSince();
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, One way a file): when this device first ran with the switch
     * on, in Unix seconds, kept once in the profile's {@code rows} under {@link #SINCE_KEY}: {@code nowSeconds},
     * written, when none is kept. A file of ours of an earlier time goes as before. 0 without a profile.
     */
    static synchronized long since(final GroupMessageTombstones.Rows rows, final long nowSeconds)
    {
        if (!rows.ready())
        {
            return 0L;
        }
        final long kept = GroupFileHolderServe.secondsOf(rows.get(SINCE_KEY));
        if (kept > 0L)
        {
            return kept;
        }
        rows.put(SINCE_KEY, Long.toString(nowSeconds));
        return nowSeconds;
    }

    /** {@link #since} of the open profile, now: at each start of a profile with the switch on, and as a file asks. */
    static long keepSince()
    {
        return since(HelperMessageDelete.G_OPTS_ROWS, System.currentTimeMillis() / 1000L);
    }

    /**
     * The BEGIN of our file {@code g} of {@code version}, {@code head} its bytes before its tail (v1) or before its
     * fields (v2), as NgcGroupFileTransfer.beginPacketFor makes every BEGIN of ours (v1 by withTail). With the switch
     * off, as before: a BEGIN of v1 with the tail of its picture (NgcGroupFileTransfer.withPictureTail), one of v2 as
     * it is. With it on, the first BEGIN of the file takes the way of its caption, and each BEGIN goes as the way taken
     * says: with the bytes kept from the first, when their SHA-256 is the one the file's row keeps, or with none of
     * them; a file from before the switch whose row keeps a hash and none of its bytes, as a restore leaves it, with
     * none of them (restoredWithout). Null when no BEGIN goes: the row cannot be read, its kept bytes are other bytes
     * or, for a file not from before, gone, or the way could not be written whole. On the thread of the send: it reads
     * the database and the file.
     */
    @Nullable
    static byte[] begin(final GroupMessage g, final byte[] head, final byte version)
    {
        if (!sendOn)
        {
            return plain(g, head, version);
        }
        try
        {
            GroupMessage file = ourFile(g);
            if ((file != null) && (file.begin_caption == null))
            {
                synchronized (WAY)
                {
                    file = ourFile(g);
                    if ((file != null) && (file.begin_caption == null))
                    {
                        return firstBegin(file, head, version);
                    }
                }
            }
            return (file == null) ? null : wayTaken(file, head, version);
        }
        catch (Exception e)
        {
            Log.i(TAG, "begin:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): {@code dates}, the dates of the rows of the caption
     * of our file {@code msgIdHash} in the group {@code groupId}, written now at the file's offer while rule 7 holds
     * for it (OutgoingAttachmentQueue.GroupCaption), after the first BEGIN of the file went without them: they take the
     * mark of a caption that did not go, and go nowhere. They stay held (GroupCaptionHold): a pass of the group's flush
     * that read them before they took it leaves them. True when so; false with the switch off, for a file with no row
     * of ours, for one with no BEGIN yet, and for one from before the switch (since).
     */
    static boolean wentWithout(@Nullable final String groupId, @Nullable final String msgIdHash,
                               final List<Long> dates)
    {
        if (!sendOn || (groupId == null) || (msgIdHash == null))
        {
            return false;
        }
        try
        {
            final GroupMessage file = HelperGroup.find_group_message_by_msg_id_hash(groupId, msgIdHash);
            if (!isOurFile(file) || (file.begin_caption == null) || fromBefore(file))
            {
                return false;
            }
            final String fileId = Long.toString(file.id);
            for (final long at : dates)
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage().
                        group_identifierEq(groupId.toLowerCase(Locale.ROOT)).
                        sent_timestampEq(at).
                        directionEq(1).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                        toList();
                if (rows == null)
                {
                    continue;
                }
                for (final GroupMessage row : rows)
                {
                    orma.updateGroupMessage().idEq(row.id).begin_caption(fileId).message_id_tox("").execute();
                }
            }
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "wentWithout:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): whether a caption of {@code messages}, each a
     * message of the group as it goes, has room in the fields of a BEGIN of {@code version}, as the way of a caption
     * takes them (takeWay): a field of at most 14 messages, which in a tail of v1 leaves its poster 0 bytes or more.
     */
    static boolean hasRoom(@Nullable final List<byte[]> messages, final byte version)
    {
        final byte[] field = BeginFields.captionField(messages);
        if (field == null)
        {
            return false;
        }
        return (version == NgcGroupFileTransfer.VERSION_V1)
               ? (BeginFields.posterRoom(field) >= 0)
               : (BeginFields.BEGIN_V2_LENGTH + field.length <= BeginFields.BEGIN_V2_MAX_BYTES);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): whether {@code caption}, of a send to a group in the
     * topic {@code topic} (null for none), has room in the fields of the first BEGIN of its file of {@code version}, in
     * the rows a send writes it in (MediaSendPreviewHelper.groupCaptionMessages); true for none, and when it cannot be
     * weighed.
     */
    static boolean captionHasRoom(@Nullable final String caption, @Nullable final String topic, final byte version)
    {
        try
        {
            final List<byte[]> messages = MediaSendPreviewHelper.groupCaptionMessages(caption, topic);
            return messages.isEmpty() || hasRoom(messages, version);
        }
        catch (Exception e)
        {
            Log.i(TAG, "captionHasRoom:EE:" + e.getMessage());
            return true;
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): the version of the first BEGIN the preview of a
     * send weighs a caption by, for its last item at {@code address}, of {@code bytes}, 0 or less while unread: v1 for
     * a video the camera recorded for a chat here (VideoShrink.recordedHere), which the send fits into the box of
     * Camera quality first, and while the size is unread; else the version its size makes.
     */
    static byte previewVersion(@Nullable final String address, final long bytes)
    {
        return ((bytes > 0L) && !VideoShrink.recordedHere(address)) ? NgcGroupFileTransfer.versionOf(bytes)
                                                                     : NgcGroupFileTransfer.VERSION_V1;
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long; docs/LONG-TEXTS.md 7.6 rule 2): whether
     * {@code newText} in place of the words of {@code row}, a row of the caption of our file whose first BEGIN is still
     * to go, leaves the caption with the words of its other rows no room in the fields of that BEGIN, where rule 7
     * decides for the file (GroupFileHolderServe.OwnSend.holds) and the caption takes its way there (takeWay). False
     * with the switch off, for any other row, for a file from before the switch (since), and when it cannot be read.
     * Off the main thread: it reads the database.
     */
    static boolean editHasNoRoom(final long groupNumber, @Nullable final GroupMessage row,
                                 @Nullable final String newText)
    {
        if (!sendOn || (row == null) || (newText == null))
        {
            return false;
        }
        try
        {
            final GroupMessage file = GroupCaptionRows.fileOf(row);
            if (!isOurFile(file) || (file.begin_caption != null) || fromBefore(file)
                || !GroupFileHolderServe.ownSend(file).holds(groupNumber))
            {
                return false;
            }
            final List<GroupMessage> rows = captionRows(file);
            if (goesAsTexts(rows, Long.toString(file.id)))
            {
                return false;
            }
            final List<byte[]> messages = new ArrayList<>(rows.size());
            for (final GroupMessage m : rows)
            {
                final String words = (m.id == row.id) ? newText : m.text;
                messages.add((words == null) ? new byte[0] : words.getBytes(StandardCharsets.UTF_8));
            }
            return !hasRoom(messages, NgcGroupFileTransfer.versionOf(file.filesize));
        }
        catch (Exception e)
        {
            Log.i(TAG, "editHasNoRoom:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, One way a file): whether {@code row}, a row that waits of the
     * caption of our file {@code file} and no longer waits for its offer (OutgoingAttachmentQueue.captionWaitsFor),
     * stays with the file and goes as no text of the group: where rule 7 decides for the file
     * (GroupFileHolderServe.OwnSend.holds) and its first BEGIN is still to go. It takes the mark of a caption that did
     * not go, the id of the file's row and no message id of its own, and wakes nobody of its own; the first BEGIN of
     * the file, by Send again, takes it in its fields (takeWay). False with the switch off, for no file of ours, for
     * one from before the switch (since) and for one whose caption took its way; true, and it waits, when it cannot be
     * read or written. In a pass of the group's flush, so no way is taken meanwhile.
     */
    static boolean stays(final long groupNumber, @Nullable final GroupMessage file, final GroupMessage row)
    {
        if (!sendOn || !isOurFile(file) || (file.begin_caption != null))
        {
            return false;
        }
        try
        {
            if (fromBefore(file) || !GroupFileHolderServe.ownSend(file).holds(groupNumber))
            {
                return false;
            }
            orma.updateGroupMessage().idEq(row.id).begin_caption(Long.toString(file.id)).message_id_tox("").execute();
            // It wakes nobody of its own: the wake of its file goes (section 11.4, Wakes).
            GroupCaptionHold.takeWake(row.group_identifier, row.sent_timestamp);
            // The open chat and the list of chats draw it again, as a text that went (HelperGroup.pending_part_went).
            final List<GroupMessage> now = orma.selectFromGroupMessage().idEq(row.id).toList();
            if ((now != null) && !now.isEmpty())
            {
                HelperGroup.update_group_message_in_list(now.get(0));
            }
            HelperFriend.refresh_chat_list_group_row_wrapper(row.group_identifier.toLowerCase(Locale.ENGLISH));
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "stays:EE:" + e.getMessage());
            return true;
        }
    }

    /** The BEGIN of the way of its caption the row {@code file} keeps. */
    @Nullable
    private static byte[] wayTaken(final GroupMessage file, final byte[] head, final byte version)
    {
        if (file.begin_caption.isEmpty() || restoredWithout(file))
        {
            return plain(file, head, version);
        }
        final byte[] kept = kept(file);
        return (kept == null) ? null : join(head, kept);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, One way a file): whether {@code file}, a file of ours from
     * before the switch (fromBefore), keeps a hash of the bytes its caption went in and none of those bytes, as a
     * restore leaves each such file (docs/PROFILE-BACKUP.md 4.7): no backup carries them. Its BEGIN goes with no
     * fields, as that of a file from before goes; one of a later time sends none without its bytes (kept). Throws when
     * the bytes kept cannot be counted.
     */
    private static boolean restoredWithout(final GroupMessage file)
    {
        if (!fromBefore(file))
        {
            return false;
        }
        final List<Object[]> found = OrmaDatabase.run_query_rows_with_args(KEPT_SQL, 1, PREFIX + file.id);
        if ((found.size() != 1) || !(found.get(0)[0] instanceof Number))
        {
            throw new IllegalStateException("the bytes kept of a file do not read");
        }
        return ((Number) found.get(0)[0]).longValue() == 0L;
    }

    /**
     * The first BEGIN of {@code file}, whose row has no way of its caption yet, under WAY. For a file from before the
     * switch (since), and where rule 7 does not decide for the file (GroupFileHolderServe.OwnSend.holds), its caption
     * goes as texts, as before, and the file keeps that way (asTexts); else the way is taken by the rows of its
     * caption, between two passes of its group's flush (takeWay).
     */
    @Nullable
    private static byte[] firstBegin(final GroupMessage file, final byte[] head, final byte version)
    {
        if (fromBefore(file) || !GroupFileHolderServe.ownSend(file).holds(
                HelperGroup.tox_group_by_groupid__wrapper(file.group_identifier)))
        {
            return asTexts(file) ? plain(file, head, version) : null;
        }
        final byte[][] begin = new byte[1][];
        for (int i = 0; i < BETWEEN_PASSES_TRIES; i++)
        {
            if (HelperGroup.run_with_pending_flush(file.group_identifier,
                                                   () -> begin[0] = takeWay(file, head, version)))
            {
                return begin[0];
            }
            try
            {
                Thread.sleep(BETWEEN_PASSES_PAUSE_MS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        Log.i(TAG, "firstBegin:the flush of the group ran on");
        return null;
    }

    /**
     * The way of texts for the caption of {@code file}, whose row has no way of its caption yet: rows of it that stayed
     * with the file (stays), or keep the mark of a write of its way cut short (wayWritten), wait again, drawn so, and a
     * pass of the group's flush sends them; then the file's row keeps "". True when it does, read back.
     */
    private static boolean asTexts(final GroupMessage file)
    {
        final String fileId = Long.toString(file.id);
        boolean waitAgain = false;
        for (final GroupMessage row : captionRows(file))
        {
            if (fileId.equals(row.begin_caption) && "".equals(row.message_id_tox))
            {
                orma.updateGroupMessage().idEq(row.id).begin_caption(null)
                    .message_id_tox(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX).execute();
                final List<GroupMessage> now = orma.selectFromGroupMessage().idEq(row.id).toList();
                if ((now != null) && !now.isEmpty())
                {
                    HelperGroup.update_group_message_in_list(now.get(0));
                }
                waitAgain = true;
            }
        }
        final boolean marked = fileMarked(file, "");
        if (waitAgain)
        {
            HelperFriend.refresh_chat_list_group_row_wrapper(file.group_identifier.toLowerCase(Locale.ENGLISH));
            HelperGroup.schedule_pending_group_message_flush(file.group_identifier);
        }
        return marked;
    }

    /**
     * Whether our file {@code file} is from before this device first ran with the switch on ({@link #since}), by the
     * time rule 7 weighs it by (GroupFileHolderServe.ownTs); so too while that time cannot be read.
     */
    private static boolean fromBefore(final GroupMessage file)
    {
        final long since = keepSince();
        return (since <= 0L) || (GroupFileHolderServe.ownTs(file) < since);
    }

    /**
     * The way of the caption of {@code file} by its rows as they are now: none, or one of which a row went as a text,
     * and it goes as texts, the rows that stayed with the file too (asTexts), with no fields; else its messages in the
     * fields of this BEGIN, the poster of a tail of v1 within what they leave, or, with no room for them, nowhere, and
     * its file goes without them.
     */
    @Nullable
    private static byte[] takeWay(final GroupMessage file, final byte[] head, final byte version)
    {
        final List<GroupMessage> rows = captionRows(file);
        final String fileId = Long.toString(file.id);
        if (goesAsTexts(rows, fileId))
        {
            return asTexts(file) ? plain(file, head, version) : null;
        }
        final List<byte[]> messages = new ArrayList<>(rows.size());
        for (final GroupMessage row : rows)
        {
            messages.add((row.text == null) ? new byte[0] : row.text.getBytes(StandardCharsets.UTF_8));
        }
        final byte[] field = BeginFields.captionField(messages);
        final byte[] kept;
        if (version == NgcGroupFileTransfer.VERSION_V1)
        {
            kept = tailWith(file, field);
        }
        else
        {
            kept = (BeginFields.withField(head, field) == null) ? null : field;
        }
        if (kept == null)
        {
            return wayWritten(file, rows, null) ? plain(file, head, version) : null;
        }
        return wayWritten(file, rows, kept) ? join(head, kept) : null;
    }

    /**
     * Whether a caption of {@code rows}, those of the file whose row has the id {@code fileId}, goes as texts
     * (asTexts): none, or one of which a row went as a text; else each of them waits, or keeps the mark a write of its
     * way cut short gave it (stays, wayWritten).
     */
    private static boolean goesAsTexts(final List<GroupMessage> rows, final String fileId)
    {
        boolean asTexts = rows.isEmpty();
        for (final GroupMessage row : rows)
        {
            final boolean waits = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(row.message_id_tox)
                                  && (row.begin_caption == null);
            final boolean taken = fileId.equals(row.begin_caption) && "".equals(row.message_id_tox);
            asTexts = asTexts || (!waits && !taken);
        }
        return asTexts;
    }

    /**
     * The tail of v1 of {@code file} with {@code field} after it: the tail of its picture with its poster within what
     * the field leaves, or one of kind 00 for a file with no picture and one whose picture cannot be read; null with no
     * room for the field.
     */
    @Nullable
    private static byte[] tailWith(final GroupMessage file, @Nullable final byte[] field)
    {
        final int room = BeginFields.posterRoom(field);
        if (room < 0)
        {
            return null;
        }
        final byte[] picture = BeginTailPictures.tailOf(file, room);
        if (picture == null)
        {
            return BeginTail.writeWithFields(LargeFileRules.TheirFileKind.FILE, 0, 0, 0L, null, field);
        }
        final byte[] tail = join(picture, field);
        return (tail.length <= BeginFields.TAIL_MAX_BYTES) ? tail : null;
    }

    /**
     * The way of the caption of {@code file} in one write, with {@code kept} the bytes its caption goes in, or null for
     * a caption that did not go: a transaction of the app's connection under its lock (orma_global_writeLock), the
     * kept bytes first, then the marks of the rows, read back, and the mark of the file's row last, read back once
     * written. Nothing is undone, as other statements of the connection may run in it (GroupBeginCaption.replace): a
     * write cut short keeps what it did, and the next BEGIN of the file takes the way again. Then the rows leave the
     * holds of their batch (GroupCaptionHold), as no pass of the flush runs meanwhile. True when the file's row keeps
     * its mark.
     */
    private static boolean wayWritten(final GroupMessage file, final List<GroupMessage> rows,
                                      @Nullable final byte[] kept)
    {
        final String mark = (kept == null) ? "" : NgcHskStore.toHex(NgcHistSig.sha256Public(kept));
        final String fileId = Long.toString(file.id);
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
                if ((kept != null) && (OrmaDatabase.run_update_with_args(
                        KEEP_SQL, PREFIX + file.id, Base64.getEncoder().encodeToString(kept)) < 1))
                {
                    return false;
                }
                for (final GroupMessage row : rows)
                {
                    orma.updateGroupMessage().idEq(row.id).begin_caption(fileId).message_id_tox("").execute();
                }
                if (!allMarked(rows, fileId))
                {
                    return false;
                }
                orma.updateGroupMessage().idEq(file.id).begin_caption(mark).execute();
            }
            finally
            {
                if (auto)
                {
                    connection.setAutoCommit(true);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "wayWritten:EE:" + e.getMessage());
            return false;
        }
        finally
        {
            OrmaDatabase.orma_global_writeLock.unlock();
        }
        final GroupMessage now = ourFile(file);
        if ((now == null) || !mark.equals(now.begin_caption))
        {
            return false;
        }
        for (final GroupMessage row : rows)
        {
            GroupCaptionHold.drop(file.group_identifier, row.sent_timestamp);
        }
        return true;
    }

    /** Whether each of {@code rows} keeps the id of its file's row, {@code fileId}, and no message id of its own. */
    private static boolean allMarked(final List<GroupMessage> rows, final String fileId)
    {
        final Set<Long> marked = new HashSet<>();
        final List<GroupMessage> found = orma.selectFromGroupMessage().begin_captionEq(fileId).toList();
        if (found != null)
        {
            for (final GroupMessage m : found)
            {
                if ("".equals(m.message_id_tox))
                {
                    marked.add(m.id);
                }
            }
        }
        for (final GroupMessage row : rows)
        {
            if (!marked.contains(row.id))
            {
                return false;
            }
        }
        return true;
    }

    /** The row of {@code file} keeps {@code mark}, read back. */
    private static boolean fileMarked(final GroupMessage file, final String mark)
    {
        orma.updateGroupMessage().idEq(file.id).begin_caption(mark).execute();
        final GroupMessage now = ourFile(file);
        return (now != null) && mark.equals(now.begin_caption);
    }

    /**
     * The rows of the caption of {@code file} as the database dates them (GroupCaptionRows): of the rows of ours of its
     * group from its time to FILE_BEFORE_MAX_MS after it, read by the index of their time, those after it.
     */
    private static List<GroupMessage> captionRows(final GroupMessage file)
    {
        final List<GroupMessage> near = orma.selectFromGroupMessage().
                group_identifierDatedEq(file.group_identifier).
                sent_timestampDatedBetween(file.sent_timestamp - 1L,
                                           file.sent_timestamp + GroupCaptionRows.FILE_BEFORE_MAX_MS + 1L).
                orderBySent_timestampAsc().
                orderByIdAsc().
                toList();
        final List<GroupMessage> ours = new ArrayList<>();
        int at = -1;
        if (near != null)
        {
            for (final GroupMessage m : near)
            {
                if ((m != null) && (m.direction == 1))
                {
                    if (m.id == file.id)
                    {
                        at = ours.size();
                    }
                    ours.add(m);
                }
            }
        }
        return GroupCaptionRows.captionRowsAfter(ours, at);
    }

    /** The bytes kept for the BEGINs of {@code file}, when their SHA-256 is the one its row keeps; else null. */
    @Nullable
    private static byte[] kept(final GroupMessage file)
    {
        final String value = HelperGeneric.get_g_opts(PREFIX + file.id);
        if (value == null)
        {
            return null;
        }
        final byte[] bytes;
        try
        {
            bytes = Base64.getDecoder().decode(value);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
        return NgcHskStore.toHex(NgcHistSig.sha256Public(bytes)).equalsIgnoreCase(file.begin_caption) ? bytes : null;
    }

    /** The BEGIN as it was before the level: v1 with the tail of the picture of {@code g}, v2 as it is. */
    private static byte[] plain(final GroupMessage g, final byte[] head, final byte version)
    {
        return (version == NgcGroupFileTransfer.VERSION_V1) ? NgcGroupFileTransfer.withPictureTail(head, g) : head;
    }

    /** The row of {@code g} as it is stored now, when it is a file of ours; else null. */
    @Nullable
    private static GroupMessage ourFile(final GroupMessage g)
    {
        final List<GroupMessage> found = orma.selectFromGroupMessage().idEq(g.id).toList();
        final GroupMessage file = ((found == null) || found.isEmpty()) ? null : found.get(0);
        return isOurFile(file) ? file : null;
    }

    private static boolean isOurFile(@Nullable final GroupMessage m)
    {
        return (m != null) && (m.direction == 1) && (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
               && (m.group_identifier != null);
    }

    private static byte[] join(final byte[] a, final byte[] b)
    {
        final byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
