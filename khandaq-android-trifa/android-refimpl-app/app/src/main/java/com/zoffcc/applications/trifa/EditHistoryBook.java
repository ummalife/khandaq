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
 * GroupMessage ({@link #GROUP}), with its place in the message's versions ({@code seq}, 1, 2, 3 as they were kept),
 * the words it held as they were stored (the markup of a reply or of mentions included), the moment they were written
 * and whether they were its first words. The versions are read in the order they were kept, never by their moments:
 * the clocks of two devices may disagree.
 * <p>
 * A message keeps at most {@link #MOST_VERSIONS} versions and {@link #MOST_BYTES} bytes of them; past that the oldest
 * go, but never the first words nor the newest. A trigger of the database deletes the versions of a message with its
 * row, whichever way the row goes; the step sets the triggers, each start sets them again where they are missing (a
 * table a later step rebuilds loses its own) and sweeps the versions of any message gone without them.
 */
final class EditHistoryBook
{
    private static final String TAG = "trifa.EditHistoryBook";

    static final String TABLE = "EditHistory";
    /** A version of a message of a chat with a person (its row in Message). */
    static final int PERSON = 0;
    /** A version of a message of a group (its row in GroupMessage). */
    static final int GROUP = 1;
    /** The most versions a message keeps, its first words among them. */
    static final int MOST_VERSIONS = 20;
    /** The most bytes of words (UTF-8) the versions of a message keep. */
    static final int MOST_BYTES = 32 * 1024;

    /** Step 10258 of the database: the table, empty, and its index (two statements for run_multi_sql). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`id` INTEGER PRIMARY KEY"
                                     + " AUTOINCREMENT, `kind` INTEGER NOT NULL, `message_id` INTEGER NOT NULL,"
                                     + " `seq` INTEGER NOT NULL, `text` TEXT NOT NULL, `written_ms` INTEGER NOT NULL,"
                                     + " `first` INTEGER NOT NULL DEFAULT 0);"
                                     + "CREATE INDEX IF NOT EXISTS `index_message_on_" + TABLE + "` ON `" + TABLE
                                     + "` (`kind`, `message_id`, `seq`)";
    /** The versions of a message go with its row: one statement each, for the body of a trigger holds a ';'. */
    static final String[] TRIGGERS_SQL = {
            "CREATE TRIGGER IF NOT EXISTS `" + TABLE + "_of_Message` AFTER DELETE ON `Message` BEGIN DELETE FROM `"
            + TABLE + "` WHERE `kind` = " + PERSON + " AND `message_id` = OLD.`id`; END",
            "CREATE TRIGGER IF NOT EXISTS `" + TABLE + "_of_GroupMessage` AFTER DELETE ON `GroupMessage` BEGIN DELETE"
            + " FROM `" + TABLE + "` WHERE `kind` = " + GROUP + " AND `message_id` = OLD.`id`; END"};
    /** A version, after the message's last one. */
    static final String KEEP_SQL = "INSERT INTO `" + TABLE + "` (`kind`, `message_id`, `seq`, `text`, `written_ms`,"
                                   + " `first`) SELECT ?, ?, COALESCE(MAX(`seq`), 0) + 1, ?, ?, ? FROM `" + TABLE
                                   + "` WHERE `kind` = ? AND `message_id` = ?";
    /** The versions of a message, the newest first. */
    static final String VERSIONS_SQL = "SELECT `seq`, `text`, `written_ms`, `first` FROM `" + TABLE
                                       + "` WHERE `kind` = ? AND `message_id` = ? ORDER BY `seq` DESC";
    /** What each version of a message takes, the oldest first. */
    static final String SIZES_SQL = "SELECT `id`, `first`, LENGTH(CAST(`text` AS BLOB)) FROM `" + TABLE
                                    + "` WHERE `kind` = ? AND `message_id` = ? ORDER BY `seq` ASC";
    static final String DROP_SQL = "DELETE FROM `" + TABLE + "` WHERE `id` = ?";
    static final String ALL_GONE_SQL = "DELETE FROM `" + TABLE + "`";
    /** The versions whose message went by a way the triggers did not see. */
    static final String[] PRUNE_SQL = {
            "DELETE FROM `" + TABLE + "` WHERE `kind` = " + PERSON + " AND NOT EXISTS (SELECT 1 FROM `Message` WHERE"
            + " `Message`.`id` = `" + TABLE + "`.`message_id`)",
            "DELETE FROM `" + TABLE + "` WHERE `kind` = " + GROUP + " AND NOT EXISTS (SELECT 1 FROM `GroupMessage`"
            + " WHERE `GroupMessage`.`id` = `" + TABLE + "`.`message_id`)"};

    private EditHistoryBook()
    {
    }

    /** One earlier version of a message: its place, its words as they were stored, when written, whether first. */
    static final class Version
    {
        final long seq;
        final String text;
        final long writtenMs;
        final boolean first;

        Version(final long seq, final String text, final long writtenMs, final boolean first)
        {
            this.seq = seq;
            this.text = text;
            this.writtenMs = writtenMs;
            this.first = first;
        }
    }

    /** The words of a message just before an edit, read before its row takes the edit and kept once it has. */
    static final class Was
    {
        final int kind;
        final long messageId;
        @Nullable
        final String words;
        final long writtenMs;
        final boolean first;

        Was(final int kind, final long messageId, @Nullable final String words, final long writtenMs,
            final boolean first)
        {
            this.kind = kind;
            this.messageId = messageId;
            this.words = words;
            this.writtenMs = writtenMs;
            this.first = first;
        }
    }

    /**
     * The words of a person's message {@code m} as stored now, with the moment they were written: its last edit's, or
     * the moment its bubble dates it by when it was never edited (its first words).
     */
    static Was was(final Message m)
    {
        return new Was(PERSON, m.id, m.text, m.edited ? m.edited_timestamp * 1000L : firstMs(m), !m.edited);
    }

    /** As {@link #was(Message)} for a message of a group. */
    static Was was(final GroupMessage gm)
    {
        return new Was(GROUP, gm.id, gm.text, gm.edited ? gm.edited_timestamp * 1000L : firstMs(gm), !gm.edited);
    }

    /** The moment the bubble of a person's message dates it by (docs/MESSAGE-TIME-AND-EDITS.md section 2.4). */
    static long firstMs(final Message m)
    {
        // KHANDAQ (version 11): as the bubble, a person's text that stands where it came too (MessageClock.shownMs).
        return MessageClock.shownMs(m);
    }

    /** The moment the bubble of a message of a group dates it by. */
    static long firstMs(final GroupMessage gm)
    {
        return HelperGeneric.group_message_time_ms(gm, gm.direction == 1);
    }

    /** The edit took: the words it replaced ({@code was}) are kept, unless it left them as they were ({@code next}). */
    static void keep(@Nullable final Was was, @Nullable final String next)
    {
        if (was != null)
        {
            keep(was.kind, was.messageId, was.words, was.writtenMs, was.first, next);
        }
    }

    /**
     * Keeps {@code words}, written at {@code writtenMs} ({@code first}: the message's first words), as the newest
     * version of the message of row {@code messageId} of {@code kind}, then lets the oldest go past the bounds; nothing
     * for no words or when {@code next} says the same.
     */
    static void keep(final int kind, final long messageId, @Nullable final String words, final long writtenMs,
                     final boolean first, @Nullable final String next)
    {
        if ((messageId <= 0) || (words == null) || words.isEmpty() || words.equals(next))
        {
            return;
        }
        if (OrmaDatabase.run_update_with_args(KEEP_SQL, kind, messageId, words, writtenMs, first ? 1 : 0, kind,
                                              messageId) < 0)
        {
            Log.i(TAG, "keep:EE:" + kind + ":" + messageId);
            return;
        }
        final List<Object[]> sizes = OrmaDatabase.run_query_rows_with_args(SIZES_SQL, 3, kind, messageId);
        for (final long id : overBounds(sizes))
        {
            OrmaDatabase.run_update_with_args(DROP_SQL, id);
        }
    }

    /**
     * The rows that go so that the versions {@code sizes} (each id, first, bytes; the oldest first) keep within
     * {@link #MOST_VERSIONS} and {@link #MOST_BYTES}: the oldest first, never the first words nor the newest.
     */
    static List<Long> overBounds(final List<Object[]> sizes)
    {
        int count = sizes.size();
        long bytes = 0L;
        for (final Object[] row : sizes)
        {
            bytes += number(row[2]);
        }
        final List<Long> gone = new ArrayList<>();
        for (int i = 0; (i < sizes.size() - 1) && ((count > MOST_VERSIONS) || (bytes > MOST_BYTES)); i++)
        {
            final Object[] row = sizes.get(i);
            if (number(row[1]) != 0L)
            {
                continue;
            }
            gone.add(number(row[0]));
            count--;
            bytes -= number(row[2]);
        }
        return gone;
    }

    private static long number(@Nullable final Object value)
    {
        return (value instanceof Number) ? ((Number) value).longValue() : 0L;
    }

    /** The versions kept of the message of row {@code messageId} of {@code kind}, the newest first; none, empty. */
    static List<Version> versions(final int kind, final long messageId)
    {
        final List<Version> versions = new ArrayList<>();
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(VERSIONS_SQL, 4, kind, messageId))
        {
            if ((row[0] instanceof Number) && (row[1] instanceof String) && (row[2] instanceof Number))
            {
                versions.add(new Version(((Number) row[0]).longValue(), (String) row[1],
                                         ((Number) row[2]).longValue(), number(row[3]) != 0L));
            }
        }
        return versions;
    }

    /** The triggers that delete the versions of a message with its row, where they are missing. */
    static void setTriggers()
    {
        for (final String trigger : TRIGGERS_SQL)
        {
            if (OrmaDatabase.run_update_with_args(trigger) < 0)
            {
                Log.i(TAG, "trigger:EE");
            }
        }
    }

    /** At each start of a profile, before anything is deleted: the triggers, and the versions of gone ones swept. */
    static void start()
    {
        setTriggers();
        for (final String prune : PRUNE_SQL)
        {
            OrmaDatabase.run_update_with_args(prune);
        }
    }

    /** A profile imported over this one: every version goes with every message. */
    static void everythingGone()
    {
        OrmaDatabase.run_update_with_args(ALL_GONE_SQL);
    }
}
