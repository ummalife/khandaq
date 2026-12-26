package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.9): the words and the map of each whole of a group, by the row of its
 * first part. A whole is the parts of one message that went or came after their map (02 6E, GroupWholeMap). Its parts
 * stay rows of their own, each with its words, its id and its time, as every text of a group keeps them, and each says
 * the whole it is of: GroupMessage.whole_first, the id of the row of its first part, and whole_index, the place of its
 * part from 1; both are 0 on every other row. The whole's words and its map, as it came or as we sent it, are here:
 * not in GroupMessage, whose rows every read of a chat's log takes whole. Table {@link #TABLE}, added by step 10265 of
 * the database. A trigger of the database deletes an entry with its row, whichever way the row goes; the step sets it,
 * each start sets it again where it is missing (a table a later step rebuilds loses its own) and sweeps the entries of
 * rows gone without it, as GroupFileTailBook does. Never sent, and not in the profile backup, which carries the parts
 * as lines of their own. Each whole it binds or unbinds is shown again where it stands (GroupWholeShown.changed).
 */
final class GroupWholeBook
{
    private static final String TAG = "trifa.GroupWholeBook";

    static final String TABLE = "GroupWholeBook";

    /** Step 10265 of the database: the table, empty (one statement for run_multi_sql). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`message_id` INTEGER PRIMARY KEY,"
                                     + " `words` TEXT NOT NULL, `map` TEXT NOT NULL)";
    /** The entry of a whole goes with the row of its first part; one statement, a trigger's body holds a ';'. */
    static final String TRIGGER_SQL = "CREATE TRIGGER IF NOT EXISTS `" + TABLE + "_of_GroupMessage` AFTER DELETE ON"
                                      + " `GroupMessage` BEGIN DELETE FROM `" + TABLE + "` WHERE `message_id` ="
                                      + " OLD.`id`; END";
    /** A whole's words and its map (Base64), over the ones it kept. */
    static final String KEEP_SQL = "INSERT OR REPLACE INTO `" + TABLE + "` (`message_id`, `words`, `map`) VALUES (?, ?,"
                                   + " ?)";
    static final String FORGET_SQL = "DELETE FROM `" + TABLE + "` WHERE `message_id` = ?";
    static final String ALL_GONE_SQL = "DELETE FROM `" + TABLE + "`";
    /** The entries whose row went by a way the trigger did not see. */
    static final String PRUNE_SQL = "DELETE FROM `" + TABLE + "` WHERE NOT EXISTS (SELECT 1 FROM `GroupMessage` WHERE"
                                    + " `GroupMessage`.`id` = `" + TABLE + "`.`message_id`)";
    static final String READ_SQL = "SELECT `words`, `map` FROM `" + TABLE + "` WHERE `message_id` = ?";

    /** What the book keeps of a whole: its words and its map. */
    static final class Entry
    {
        final String words;
        final byte[] map;

        Entry(final String words, final byte[] map)
        {
            this.words = words;
            this.map = map;
        }
    }

    private GroupWholeBook()
    {
    }

    /** The trigger that deletes the entry of a whole with the row of its first part, where it is missing. */
    static void setTriggers()
    {
        if (OrmaDatabase.run_update_with_args(TRIGGER_SQL) < 0)
        {
            Log.i(TAG, "trigger:EE");
        }
    }

    /** At each start of a profile, before anything is deleted: the trigger, and the entries of gone rows swept. */
    static void start()
    {
        setTriggers();
        OrmaDatabase.run_update_with_args(PRUNE_SQL);
    }

    /** A profile imported over this one: every entry goes with every row. */
    static void everythingGone()
    {
        OrmaDatabase.run_update_with_args(ALL_GONE_SQL);
    }

    /**
     * A whole of ours as it went (docs/LONG-TEXTS.md 7.1): the row of its first part, stored, is the first of the
     * whole, and the book keeps the whole's words and its map as we sent it. Each part after it takes the row of the
     * first before it is stored (partOf).
     */
    static void ourFirst(final GroupMessage first, final String words, final byte[] map)
    {
        if (first == null || first.id <= 0 || words == null || map == null || TrifaToxService.orma == null)
        {
            return;
        }
        TrifaToxService.orma.updateGroupMessage().idEq(first.id).whole_first(first.id).whole_index(1).execute();
        first.whole_first = first.id;
        first.whole_index = 1;
        if (OrmaDatabase.run_update_with_args(KEEP_SQL, first.id, words, Base64.getEncoder().encodeToString(map)) < 0)
        {
            Log.i(TAG, "keep:EE:" + first.id);
        }
        GroupWholeShown.changed(first.group_identifier, first.id, true);
    }

    /**
     * A whole of author as it came (docs/LONG-TEXTS.md 7.4): the rows of its parts, in their order, become one message.
     * Each says the whole it is of, the book keeps the whole's words and its map as it came, and the parts after the
     * first count as unread no more, so that the whole is unread when its first is; it is a mention of us when any of
     * its parts was, its one mark moved to its first (ChatBadgeBook). False, and nothing changed, when a row is not a
     * text of author in the group, or is a part of a whole already, or when the words are not those of its texts as
     * they are now: a whole is made of its texts as they are when its last part comes, and a text a map took that an
     * edit gave new words since makes none (docs/LONG-TEXTS.md 7.4, 7.6 rule 5).
     */
    static boolean theirs(@Nullable final String groupId, @Nullable final String author, @Nullable final long[] rows,
                          @Nullable final String words, @Nullable final byte[] map)
    {
        if (groupId == null || author == null || rows == null || rows.length < 2 || words == null || map == null
            || TrifaToxService.orma == null)
        {
            return false;
        }
        final String group = groupId.toLowerCase(Locale.ROOT);
        final List<GroupMessage> parts = new ArrayList<>(rows.length);
        for (final long row : rows)
        {
            final List<GroupMessage> found = TrifaToxService.orma.selectFromGroupMessage().idEq(row)
                                                                 .group_identifierEq(group).toList();
            if (found.isEmpty() || found.get(0).direction != 0 || found.get(0).whole_first != 0L
                || !author.equalsIgnoreCase(found.get(0).tox_group_peer_pubkey))
            {
                return false;
            }
            parts.add(found.get(0));
        }
        if (!Arrays.equals(wordsNow(parts), GroupTextBytes.of(words)))
        {
            return false;
        }
        for (int i = 0; i < rows.length; i++)
        {
            GroupMessage set = TrifaToxService.orma.updateGroupMessage().idEq(rows[i]).whole_first(rows[0])
                                                   .whole_index(i + 1);
            if (i > 0)
            {
                set = set.is_new(false);
            }
            set.execute();
        }
        if (OrmaDatabase.run_update_with_args(KEEP_SQL, rows[0], words, Base64.getEncoder().encodeToString(map)) < 0)
        {
            Log.i(TAG, "keep:EE:" + rows[0]);
        }
        oneMention(parts);
        GroupWholeShown.changed(group, rows[0], true);
        return true;
    }

    /**
     * The words of a whole of these texts as they are now, as the receiver puts them together (GroupWholeReceiver): the
     * block of a topic of the first, then each text without its block (UTF-8); null when a text has none, or a block
     * other than that of the first.
     */
    @Nullable
    private static byte[] wordsNow(final List<GroupMessage> parts)
    {
        final ByteArrayOutputStream words = new ByteArrayOutputStream();
        byte[] block = null;
        for (final GroupMessage part : parts)
        {
            final byte[] text = GroupTextBytes.of(part.text);
            if (text == null)
            {
                return null;
            }
            final int blockBytes = GroupWholeReceiver.blockBytes(text);
            final byte[] own = Arrays.copyOf(text, blockBytes);
            if (block == null)
            {
                block = own;
                words.write(own, 0, own.length);
            }
            else if (!Arrays.equals(block, own))
            {
                return null;
            }
            words.write(text, blockBytes, text.length - blockBytes);
        }
        return words.toByteArray();
    }

    /** A whole is a mention of us when any of its parts was: one mark, on its first, kept by its place. */
    private static void oneMention(final List<GroupMessage> parts)
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null)
        {
            return;
        }
        boolean later = false;
        for (int i = 1; i < parts.size(); i++)
        {
            final String place = ChatBadgeBook.groupChatOf(parts.get(i));
            final String entry = ChatBadgeBook.entryOf(parts.get(i).id);
            if (book.holdsMention(place, entry))
            {
                book.dropMention(place, entry);
                later = true;
            }
        }
        final GroupMessage first = parts.get(0);
        final String chat = ChatBadgeBook.groupChatOf(first);
        if (later && !book.holdsMention(chat, ChatBadgeBook.entryOf(first.id)))
        {
            book.addMention(chat, first.id, first.sent_timestamp, first.tox_group_peer_pubkey);
        }
    }

    /** The row of the part k, from 0, of the whole whose first part's row is firstId, before the row is stored. */
    static void partOf(final GroupMessage row, final long firstId, final int k)
    {
        row.whole_first = firstId;
        row.whole_index = k + 1;
    }

    /**
     * The whole whose first part's row is firstId is no whole any more (docs/LONG-TEXTS.md 7.1, a part of a text sent
     * now refused, GroupWholeSend.sendText; 7.6 rule 5, an edit of a part of a whole of a member,
     * HelperMessageEdit.handleIncomingGroupEdit): the rows of its parts are messages of their own, and the book
     * forgets it.
     * Its rows are read by their first wherever they were stored: the later parts of a whole the history put together
     * may stand before it, as the long part of a serve goes newest first (docs/LONG-TEXTS.md 7.5). A whole that
     * waited, refused as the queue sends it, stays one (GroupRefusedRows).
     */
    static void unbind(@Nullable final String groupId, final long firstId)
    {
        if (groupId == null || firstId <= 0 || TrifaToxService.orma == null)
        {
            return;
        }
        TrifaToxService.orma.updateGroupMessage().group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                            .whole_firstEq(firstId).whole_first(0).whole_index(0).execute();
        OrmaDatabase.run_update_with_args(FORGET_SQL, firstId);
        GroupWholeShown.changed(groupId, firstId, false);
    }

    /** What the book keeps of the whole whose first part's row is firstId, or null. */
    @Nullable
    static Entry of(final long firstId)
    {
        final List<Object[]> rows = OrmaDatabase.run_query_rows_with_args(READ_SQL, 2, firstId);
        if (rows.isEmpty() || !(rows.get(0)[0] instanceof String) || !(rows.get(0)[1] instanceof String))
        {
            return null;
        }
        try
        {
            return new Entry((String) rows.get(0)[0], Base64.getDecoder().decode((String) rows.get(0)[1]));
        }
        catch (IllegalArgumentException e)
        {
            Log.i(TAG, "read:EE:" + firstId);
            return null;
        }
    }
}
