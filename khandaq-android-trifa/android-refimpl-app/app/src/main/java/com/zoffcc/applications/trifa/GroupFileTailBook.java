package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 5 and 11): the tail of a member's file row that
 * keeps its author's signature, the tail of a BEGIN of the file (docs/LARGE-FILES.md section 11.3) whose SHA-256 is the
 * row's file_tail_sha256. It is kept as long as the row lives, so the row is drawn with its shape, its length and its
 * poster after the app starts again too. Table {@link #TABLE}, added by step 10263 of the database, a row of it named
 * by its row in GroupMessage. Not in GroupMessage itself, whose rows every read of a chat's log takes whole: a tail
 * holds up to 12,303 bytes. A trigger of the database deletes a tail with its row, whichever way the row goes; the
 * step sets it, each start sets it again where it is missing (a table a later step rebuilds loses its own) and sweeps
 * the tails of rows gone without it, as EditHistoryBook does. Never sent, and not in the profile backup, which carries
 * no signature.
 * <p>
 * Such a row is drawn only with a tail of the hash its author signed, the one it keeps (BeginTail.drawn), never with
 * the tail of a BEGIN of this run: a member's BEGIN of the file with another tail changes neither its shape nor its
 * poster.
 * <p>
 * GroupFileTails is another store: the tail that a record this device serves carries, kept 25 hours. Nothing is drawn
 * from it.
 * <p>
 * A row of the history whose record proved nothing keeps a tail here the same way (GroupFileRecordClient.rowOf): the
 * tail its record brought, or a BEGIN of the file brought, whose SHA-256 is the hash that record said. That hash is
 * the record's word, not a proof: such a row keeps no signature, so it is no source of its file
 * (GroupFileSources.sourced), no holder serves it (GroupFileHolderServe), and no record of it goes from this device
 * (F-6). Its tail is for its drawing alone.
 */
final class GroupFileTailBook
{
    private static final String TAG = "trifa.GroupFileTailBook";

    static final String TABLE = "GroupFileTail";
    /** The most rows of a read of a log that get their tails at once, the newest first: half of what a run keeps. */
    static final int MOST_A_READ = BeginTail.KEPT / 2;

    /** Step 10263 of the database: the table, empty (one statement for run_multi_sql). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`message_id` INTEGER PRIMARY KEY,"
                                     + " `tail` TEXT NOT NULL)";
    /** The tail of a row goes with its row: one statement, for the body of a trigger holds a ';'. */
    static final String TRIGGER_SQL = "CREATE TRIGGER IF NOT EXISTS `" + TABLE + "_of_GroupMessage` AFTER DELETE ON"
                                      + " `GroupMessage` BEGIN DELETE FROM `" + TABLE + "` WHERE `message_id` ="
                                      + " OLD.`id`; END";
    /** A row's tail (Base64), over the one it kept. */
    static final String KEEP_SQL = "INSERT OR REPLACE INTO `" + TABLE + "` (`message_id`, `tail`) VALUES (?, ?)";
    static final String FORGET_SQL = "DELETE FROM `" + TABLE + "` WHERE `message_id` = ?";
    static final String ALL_GONE_SQL = "DELETE FROM `" + TABLE + "`";
    /** The tails whose row went by a way the trigger did not see. */
    static final String PRUNE_SQL = "DELETE FROM `" + TABLE + "` WHERE NOT EXISTS (SELECT 1 FROM `GroupMessage` WHERE"
                                    + " `GroupMessage`.`id` = `" + TABLE + "`.`message_id`)";
    /** The tails GroupFileTails keeps, by its key: step 10263 copies those of rows that keep their signed hash. */
    static final String SERVED_SQL = "SELECT `key`, `value` FROM `TRIFADatabaseGlobalsNew` WHERE `key` LIKE '"
                                     + GroupFileTails.PREFIX + "%'";
    /** A tail to each member's row of its file in its group whose signature covers its hash. */
    static final String COPY_SQL = "INSERT OR REPLACE INTO `" + TABLE + "` (`message_id`, `tail`) SELECT `id`, ? FROM"
                                   + " `GroupMessage` WHERE `group_identifier` = ? AND `msg_id_hash` = ? AND"
                                   + " `direction` = 0 AND `TRIFA_MESSAGE_TYPE` = ? AND `file_tail_sha256` = ?"
                                   + " COLLATE NOCASE";

    private GroupFileTailBook()
    {
    }

    /** The trigger that deletes the tail of a row with its row, where it is missing. */
    static void setTriggers()
    {
        if (OrmaDatabase.run_update_with_args(TRIGGER_SQL) < 0)
        {
            Log.i(TAG, "trigger:EE");
        }
    }

    /** At each start of a profile, before anything is deleted: the trigger, and the tails of gone rows swept. */
    static void start()
    {
        setTriggers();
        OrmaDatabase.run_update_with_args(PRUNE_SQL);
    }

    /** A profile imported over this one: every tail goes with every row. */
    static void everythingGone()
    {
        OrmaDatabase.run_update_with_args(ALL_GONE_SQL);
    }

    /**
     * Rules 5 and 11: {@code row}, a member's file that keeps a hash of its tail (the one its author's signature
     * covers, or the one a record that proved nothing said), keeps {@code tail}, a tail of a BEGIN of its file, when
     * its SHA-256 is that hash. An empty tail, any other tail, a row of ours or one without such a hash keeps nothing.
     */
    static void keep(@Nullable final GroupMessage row, @Nullable final byte[] tail)
    {
        if (signedTail(row, tail))
        {
            put(row.id, tail);
            forDrawing(row, tail);
        }
    }

    /**
     * Rule 5: as {@link #keep}, but nothing is written while the row keeps a tail of its hash already: what a BEGIN of
     * the file brings, whoever sends it and whether or not the file comes, to a row whose record withheld it.
     * Whether its entry is to be drawn again: the row kept no such tail, or this run had none of that hash for it.
     */
    static boolean keepUnlessKept(@Nullable final GroupMessage row, @Nullable final byte[] tail)
    {
        if (!signedTail(row, tail))
        {
            return false;
        }
        boolean kept = false;
        if (!signedTail(row, tailOf(row.id)))
        {
            put(row.id, tail);
            kept = true;
        }
        return forDrawing(row, tail) || kept;
    }

    /**
     * Rule 5: the entry of {@code row}, a member's file that keeps a hash of its tail, is drawn with {@code tail}
     * from now on in this run when its SHA-256 is that hash (BeginTail.keepSigned), also before the row is stored.
     * Whether this run had no tail of that hash for it before.
     */
    static boolean forDrawing(@Nullable final GroupMessage row, @Nullable final byte[] tail)
    {
        if (!signsTail(row, tail) || row.msg_id_hash == null || row.msg_id_hash.length() != 64)
        {
            return false;
        }
        final BeginTail.Tail read = BeginTail.ofRecord(NgcHskStore.fromHex(row.msg_id_hash),
                                                       nameOf(row).getBytes(StandardCharsets.UTF_8), tail);
        if (read == null)
        {
            return false;
        }
        final boolean drawnBefore = BeginTail.signed(row.msg_id_hash, row.file_tail_sha256) != null;
        BeginTail.keepSigned(row.msg_id_hash, row.file_tail_sha256, read);
        return !drawnBefore;
    }

    /** The row keeps no signature any more, or its author's BEGIN says it has no tail: its tail goes. */
    static void forget(@Nullable final GroupMessage row)
    {
        if (row != null && row.id > 0)
        {
            OrmaDatabase.run_update_with_args(FORGET_SQL, row.id);
        }
    }

    /** The tail the row of {@code rowId} keeps, or null. */
    @Nullable
    static byte[] tailOf(final long rowId)
    {
        return tailsOf(Collections.singletonList(rowId)).get(rowId);
    }

    /**
     * Rule 5, on the worker that reads a chat's log, before its entries are drawn: each member's row of a photo or a
     * video in {@code rows} (the log, the oldest first) that keeps a hash of its tail and has no tail of that hash
     * for this run yet gets the tail it keeps, read as its record's would be (forDrawing). At most
     * {@link #MOST_A_READ}, the newest first, in one read. The tails of BEGINs of this run (BeginTail.theirs) stay as
     * they are, for the rows without such a hash.
     */
    static void forRun(@Nullable final List<GroupMessage> rows)
    {
        if (rows == null || rows.isEmpty())
        {
            return;
        }
        final List<GroupMessage> wanting = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0 && wanting.size() < MOST_A_READ; i--)
        {
            final GroupMessage row = rows.get(i);
            if (wantsTail(row))
            {
                wanting.add(row);
            }
        }
        if (wanting.isEmpty())
        {
            return;
        }
        final List<Long> ids = new ArrayList<>(wanting.size());
        for (final GroupMessage row : wanting)
        {
            ids.add(row.id);
        }
        final Map<Long, byte[]> tails = tailsOf(ids);
        // The oldest first: a run keeps its newest tails the longest.
        for (int i = wanting.size() - 1; i >= 0; i--)
        {
            final GroupMessage row = wanting.get(i);
            final byte[] tail = tails.get(row.id);
            if (signedTail(row, tail))
            {
                forDrawing(row, tail);
            }
        }
    }

    /**
     * Step 10263: the tails GroupFileTails keeps (25 hours) are copied, each to every member's row of its file in its
     * group whose signature covers its hash; GroupFileTails stays as it is. Run in the step, as its statements are.
     */
    static void fromServedTails()
    {
        for (final Object[] kept : OrmaDatabase.run_query_rows_with_args(SERVED_SQL, 2))
        {
            if (!(kept[0] instanceof String) || !(kept[1] instanceof String))
            {
                continue;
            }
            final String key = ((String) kept[0]).substring(GroupFileTails.PREFIX.length());
            final String value = (String) kept[1];
            final int bar = key.indexOf('|');
            final int colon = value.indexOf(':');
            if (bar <= 0 || bar == key.length() - 1 || colon < 0)
            {
                continue;
            }
            final byte[] tail;
            try
            {
                tail = Base64.getDecoder().decode(value.substring(colon + 1));
            }
            catch (IllegalArgumentException e)
            {
                continue;
            }
            if (tail.length == 0)
            {
                continue;
            }
            OrmaDatabase.run_update_with_args(COPY_SQL, Base64.getEncoder().encodeToString(tail),
                                              key.substring(0, bar).toLowerCase(Locale.ROOT),
                                              key.substring(bar + 1).toUpperCase(Locale.ROOT),
                                              TRIFA_MSG_FILE.value, NgcHskStore.toHex(NgcHistSig.sha256Public(tail)));
        }
    }

    // =============================================================================================

    /** Whether the row is a stored member's file that keeps a hash of a tail, and {@code tail} has that hash. */
    private static boolean signedTail(@Nullable final GroupMessage row, @Nullable final byte[] tail)
    {
        return row != null && row.id > 0 && signsTail(row, tail);
    }

    /** As signedTail, the row stored or not. */
    private static boolean signsTail(@Nullable final GroupMessage row, @Nullable final byte[] tail)
    {
        return row != null && row.direction == 0 && row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value && tail != null
               && tail.length > 0 && row.file_tail_sha256 != null
               && row.file_tail_sha256.equalsIgnoreCase(NgcHskStore.toHex(NgcHistSig.sha256Public(tail)));
    }

    /** A member's photo or video that keeps a hash of a tail, with no tail of that hash for this run. */
    private static boolean wantsTail(final GroupMessage row)
    {
        return row != null && row.id > 0 && row.direction == 0 && row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value
               && row.file_tail_sha256 != null && !row.file_tail_sha256.isEmpty() && row.msg_id_hash != null
               && row.msg_id_hash.length() == 64
               && LargeFileRules.kindBeforeBytes(nameOf(row)) != LargeFileRules.TheirFileKind.FILE
               && BeginTail.signed(row.msg_id_hash, row.file_tail_sha256) == null;
    }

    /** The name the row's file came with, else the one it is kept under. */
    private static String nameOf(final GroupMessage row)
    {
        return (row.file_name_came != null && !row.file_name_came.isEmpty()) ? row.file_name_came
                                                                             : String.valueOf(row.file_name);
    }

    private static void put(final long rowId, final byte[] tail)
    {
        if (OrmaDatabase.run_update_with_args(KEEP_SQL, rowId, Base64.getEncoder().encodeToString(tail)) < 0)
        {
            Log.i(TAG, "keep:EE:" + rowId);
        }
    }

    /** The tails kept of these rows, by row id; a row without one is not in it. */
    private static Map<Long, byte[]> tailsOf(final List<Long> rowIds)
    {
        final Map<Long, byte[]> out = new HashMap<>();
        if (rowIds.isEmpty())
        {
            return out;
        }
        final StringBuilder sql = new StringBuilder("SELECT `message_id`, `tail` FROM `" + TABLE
                                                    + "` WHERE `message_id` IN (");
        for (int i = 0; i < rowIds.size(); i++)
        {
            sql.append(i == 0 ? "?" : ", ?");
        }
        sql.append(')');
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(sql.toString(), 2, rowIds.toArray()))
        {
            if ((row[0] instanceof Number) && (row[1] instanceof String))
            {
                try
                {
                    out.put(((Number) row[0]).longValue(), Base64.getDecoder().decode((String) row[1]));
                }
                catch (IllegalArgumentException e)
                {
                    Log.i(TAG, "read:EE:" + row[0]);
                }
            }
        }
        return out;
    }
}
