package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md "Text and its meta", The history of an edit): the words each edit
 * of a message replaced, kept on this device as an edit of ours goes and one of theirs comes; never sent, and not in
 * the profile backup. Table {@link #TABLE}, added empty by step 10258 of the database: a row is one earlier version of
 * a message, named by its row in Message ({@link #PERSON}: a chat with a person, Saved Messages among them) or in
 * GroupMessage ({@link #GROUP}), with the words it held as they were stored (the markup of a reply or of mentions
 * included), the moment they were written and whether they were its first words. A trigger of the database deletes
 * the versions of a message with its row, whichever way the row goes; each start sets the triggers again (a table a
 * later step rebuilds would lose its own) and sweeps the versions of any message gone.
 */
final class EditHistoryBook
{
    private static final String TAG = "trifa.EditHistoryBook";

    static final String TABLE = "EditHistory";
    /** A version of a message of a chat with a person (its row in Message). */
    static final int PERSON = 0;
    /** A version of a message of a group (its row in GroupMessage). */
    static final int GROUP = 1;

    /** Step 10258 of the database: the table, empty, and its index (two statements for run_multi_sql). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`id` INTEGER PRIMARY KEY AUTOINCREMENT,"
                                     + " `kind` INTEGER NOT NULL, `message_id` INTEGER NOT NULL, `text` TEXT NOT NULL,"
                                     + " `written_ms` INTEGER NOT NULL, `first` INTEGER NOT NULL DEFAULT 0);"
                                     + "CREATE INDEX IF NOT EXISTS `index_message_on_" + TABLE + "` ON `" + TABLE
                                     + "` (`kind`, `message_id`)";
    /** The versions of a message go with its row: one statement each, for the body of a trigger holds a ';'. */
    static final String[] TRIGGERS_SQL = {
            "CREATE TRIGGER IF NOT EXISTS `" + TABLE + "_of_Message` AFTER DELETE ON `Message` BEGIN DELETE FROM `"
            + TABLE + "` WHERE `kind` = " + PERSON + " AND `message_id` = OLD.`id`; END",
            "CREATE TRIGGER IF NOT EXISTS `" + TABLE + "_of_GroupMessage` AFTER DELETE ON `GroupMessage` BEGIN DELETE"
            + " FROM `" + TABLE + "` WHERE `kind` = " + GROUP + " AND `message_id` = OLD.`id`; END"};
    static final String KEEP_SQL = "INSERT INTO `" + TABLE + "` (`kind`, `message_id`, `text`, `written_ms`, `first`)"
                                   + " VALUES (?, ?, ?, ?, ?)";
    static final String VERSIONS_SQL = "SELECT `text`, `written_ms`, `first` FROM `" + TABLE
                                       + "` WHERE `kind` = ? AND `message_id` = ? ORDER BY `written_ms` DESC, `id` DESC";
    /** The versions whose message went by a way the triggers did not see. */
    static final String[] PRUNE_SQL = {
            "DELETE FROM `" + TABLE + "` WHERE `kind` = " + PERSON + " AND NOT EXISTS (SELECT 1 FROM `Message` WHERE"
            + " `Message`.`id` = `" + TABLE + "`.`message_id`)",
            "DELETE FROM `" + TABLE + "` WHERE `kind` = " + GROUP + " AND NOT EXISTS (SELECT 1 FROM `GroupMessage`"
            + " WHERE `GroupMessage`.`id` = `" + TABLE + "`.`message_id`)"};

    private EditHistoryBook()
    {
    }

    /** One earlier version of a message: its words as they were stored, when they were written, whether first. */
    static final class Version
    {
        final String text;
        final long writtenMs;
        final boolean first;

        Version(final String text, final long writtenMs, final boolean first)
        {
            this.text = text;
            this.writtenMs = writtenMs;
            this.first = first;
        }
    }

    /**
     * An edit replaces the words of a person's message {@code m} (as stored now) by {@code next}: they are kept, with
     * the moment they were written, unless the edit leaves them as they were. Called before the row takes the edit.
     */
    static void replacing(@Nullable final Message m, @Nullable final String next)
    {
        if (m != null)
        {
            keep(PERSON, m.id, m.text, m.edited ? m.edited_timestamp * 1000L : firstMs(m), !m.edited, next);
        }
    }

    /** As {@link #replacing(Message, String)} for a message of a group. */
    static void replacing(@Nullable final GroupMessage gm, @Nullable final String next)
    {
        if (gm != null)
        {
            keep(GROUP, gm.id, gm.text, gm.edited ? gm.edited_timestamp * 1000L : firstMs(gm), !gm.edited, next);
        }
    }

    /** The moment the bubble of a person's message dates it by (docs/MESSAGE-TIME-AND-EDITS.md section 2.4). */
    static long firstMs(final Message m)
    {
        return MessageClock.shownMs(m.direction == 1, m.sent_timestamp, m.rcvd_timestamp);
    }

    /** The moment the bubble of a message of a group dates it by. */
    static long firstMs(final GroupMessage gm)
    {
        return HelperGeneric.group_message_time_ms(gm, gm.direction == 1);
    }

    /**
     * Keeps {@code words}, written at {@code writtenMs} ({@code first}: the message's first words), as a version of the
     * message of row {@code messageId} of {@code kind}; nothing for no words or when {@code next} says the same.
     */
    static void keep(final int kind, final long messageId, @Nullable final String words, final long writtenMs,
                     final boolean first, @Nullable final String next)
    {
        if ((messageId <= 0) || (words == null) || words.isEmpty() || words.equals(next))
        {
            return;
        }
        if (OrmaDatabase.run_update_with_args(KEEP_SQL, kind, messageId, words, writtenMs, first ? 1 : 0) < 0)
        {
            Log.i(TAG, "keep:EE:" + kind + ":" + messageId);
        }
    }

    /** The versions kept of the message of row {@code messageId} of {@code kind}, the newest first; none, empty. */
    static List<Version> versions(final int kind, final long messageId)
    {
        final List<Version> versions = new ArrayList<>();
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(VERSIONS_SQL, 3, kind, messageId))
        {
            if ((row[0] instanceof String) && (row[1] instanceof Number))
            {
                versions.add(new Version((String) row[0], ((Number) row[1]).longValue(),
                                         (row[2] instanceof Number) && (((Number) row[2]).longValue() != 0L)));
            }
        }
        return versions;
    }

    /** At each start of a profile, on the database's thread: the triggers set again, the versions of gone ones swept. */
    static void start()
    {
        for (final String trigger : TRIGGERS_SQL)
        {
            if (OrmaDatabase.run_update_with_args(trigger) < 0)
            {
                Log.i(TAG, "start:trigger:EE");
            }
        }
        for (final String prune : PRUNE_SQL)
        {
            OrmaDatabase.run_update_with_args(prune);
        }
    }
}
