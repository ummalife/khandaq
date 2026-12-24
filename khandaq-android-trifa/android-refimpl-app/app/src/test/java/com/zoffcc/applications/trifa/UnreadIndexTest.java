package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, PWR-03): the chat list's unread count of a chat, and its reads of the chat's unread albums and
 * forwarded files (ChatListUiHelper, MediaAlbumUi, ForwardLineUi), the counts of the hidden list of chats as it is read
 * again (FriendListFragment) and of Saved Messages (FavoritesChatHelper), the read marks of a chat's log
 * (MessageListFragment, GroupMessageListFragment) and the reads before them of the chat's unread from others, for the
 * mark over the first of them (AirUnreadMark), and a group's for a member hidden (GroupHiddenMembers), are read by the
 * two indexes of schema step 10262 (MainActivity), which hold only the unread rows, on a database made by every step
 * of the app's schema. Their term (is_newUnread) gives the rows is_newEq(true) gave, on rows of every kind, with the
 * indexes and without them (a profile whose step has not run); each statement of it takes the new index, without
 * statistics and after ANALYZE (MaintenanceActivity makes them); each count of a chat by it is the one checked on rows
 * of every kind, each read of a chat's unread from others gives the rows is_newEq(true) gave, and each read mark clears
 * the flags is_newEq(true) cleared; no other statement of GroupMessage or Message in the app changes its plan with
 * them, and no read of a chat by its id and one more term of equality takes them; the step made again, or on a profile
 * of the step before with its rows, changes nothing else.
 *
 * <p>The SQLite of Android (NATIVE), as NewestIndexTest: Robolectric's LEGACY one, its default on Windows, makes no
 * index on an expression.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class UnreadIndexTest
{
    private static final int STEP = 10262;
    private static final String GROUP_INDEX = "index_unread_on_GroupMessage";
    private static final String PERSON_INDEX = "index_unread_on_Message";
    /** The term of is_newUnread, as sorm writes it. */
    private static final String UNREAD = "is_new + 0=1";

    // A group's id is its lower case, a person's key its upper case.
    private static final String GROUP = "a1b2c3d4" + "e5".repeat(28);
    private static final String PERSON = "A1B2C3D4" + "E5".repeat(28);
    private static final String OTHER = "0f".repeat(32);
    /** The ids of chats the rows hold, as the app writes them and not: case, a short one, an empty one, -1. */
    private static final String[] GROUP_IDS = {GROUP, GROUP.toUpperCase(Locale.ROOT), OTHER, "a1b2", "", "-1"};
    private static final String[] PERSON_KEYS = {PERSON, PERSON.toLowerCase(Locale.ROOT),
                                                 OTHER.toUpperCase(Locale.ROOT), "A1B2", ""};
    /** And one no row holds. */
    private static final String ABSENT = "ab".repeat(32);
    /**
     * The flags a row may hold: the 1 and 0 sorm writes, a text of 1 that the column's affinity makes the number 1, a
     * 2 and a text no number is made of.
     */
    private static final Object[] FLAGS = {1, 0, "1", 2, "true"};
    /** Of each flag and each direction, so many rows of a chat; unread are those of 1 and "1". */
    private static final int OF_EACH = 3;
    private static final int UNREAD_OF_A_CHAT = 2 * 2 * OF_EACH;

    /** The chats of {@link #history}, each with so many rows, the newest so many of them unread. */
    private static final int CHATS = 3;
    private static final int ROWS_OF_A_CHAT = 400;
    private static final int UNREAD_OF_HISTORY = 12;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private OrmaDatabase before;

    @Before
    public void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        before = TrifaToxService.orma;
        // Only the query objects are wanted: sorm's database with no connection behind it builds them.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
    }

    @After
    public void close()
    {
        TrifaToxService.orma = before;
        if (db != null)
        {
            db.close();
        }
    }

    // ---- the rows ----

    /**
     * Rows of every kind in the columns the indexes and the terms take: each chat's id of {@link #GROUP_IDS} and
     * {@link #PERSON_KEYS}, each flag of {@link #FLAGS}, received and sent.
     */
    private static void everyKindOfRow(final SQLiteDatabase into)
    {
        final ContentValues groupRequired = AppSchemaForTest.required(into, "GroupMessage");
        final ContentValues personRequired = AppSchemaForTest.required(into, "Message");
        into.beginTransaction();
        try
        {
            long time = 1_000L;
            for (int i = 0; i < OF_EACH; i++)
            {
                for (final Object flag : FLAGS)
                {
                    for (final int direction : new int[]{0, 1})
                    {
                        for (final String id : GROUP_IDS)
                        {
                            final ContentValues row = new ContentValues(groupRequired);
                            row.put("group_identifier", id);
                            putFlag(row, flag);
                            row.put("direction", direction);
                            row.put("rcvd_timestamp", time++);
                            assertTrue(into.insert("GroupMessage", null, row) > 0);
                        }
                        for (final String key : PERSON_KEYS)
                        {
                            final ContentValues row = new ContentValues(personRequired);
                            row.put("tox_friendpubkey", key);
                            putFlag(row, flag);
                            row.put("direction", direction);
                            row.put("rcvd_timestamp", time++);
                            assertTrue(into.insert("Message", null, row) > 0);
                        }
                    }
                }
            }
            into.setTransactionSuccessful();
        }
        finally
        {
            into.endTransaction();
        }
    }

    private static void putFlag(final ContentValues row, final Object flag)
    {
        if (flag instanceof String)
        {
            row.put("is_new", (String) flag);
        }
        else
        {
            row.put("is_new", (Integer) flag);
        }
    }

    /**
     * A history as a phone keeps it: {@link #CHATS} groups and as many people of {@link #ROWS_OF_A_CHAT} rows each,
     * the chats' rows in turn, each at a time of its own, a file among every 7 rows, one row in 5 ours, and of each
     * chat the newest {@link #UNREAD_OF_HISTORY} rows that came from others unread, as the rows that came after the
     * chat was last open are.
     */
    private void history()
    {
        final ContentValues groupRequired = AppSchemaForTest.required(db, "GroupMessage");
        final ContentValues personRequired = AppSchemaForTest.required(db, "Message");
        db.beginTransaction();
        try
        {
            final int rows = CHATS * ROWS_OF_A_CHAT;
            for (int i = 0; i < rows; i++)
            {
                final int chat = i % CHATS;
                final int direction = i % 5 == 0 ? 1 : 0;
                final boolean unread = (i >= rows - CHATS * UNREAD_OF_HISTORY) && (direction == 0);
                final long time = 1_765_000_000_000L + 1_500L * i;
                final ContentValues group = new ContentValues(groupRequired);
                group.put("group_identifier", String.format(Locale.ROOT, "%064x", 0xA100L + chat));
                group.put("tox_group_peer_pubkey", String.format(Locale.ROOT, "%064X", 0xB200L + i % 17));
                group.put("msg_id_hash", String.format(Locale.ROOT, "%064x", 0xC300L + i));
                putHistory(group, direction, i % 7 == 0, unread, time);
                assertTrue(db.insert("GroupMessage", null, group) > 0);
                final ContentValues person = new ContentValues(personRequired);
                person.put("tox_friendpubkey", String.format(Locale.ROOT, "%064X", 0xD400L + chat));
                person.put("msg_idv3_hash", String.format(Locale.ROOT, "%064x", 0xE500L + i));
                putHistory(person, direction, i % 7 == 0, unread, time);
                assertTrue(db.insert("Message", null, person) > 0);
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    private static void putHistory(final ContentValues row, final int direction, final boolean file,
                                   final boolean unread, final long time)
    {
        row.put("direction", direction);
        row.put("TRIFA_MESSAGE_TYPE", file ? 1 : 0);
        row.put("is_new", unread ? 1 : 0);
        row.put("rcvd_timestamp", time);
        row.put("sent_timestamp", time - 300L);
    }

    // ---- sorm's query, run as the app's driver runs it ----

    /**
     * A new database of the app's schema, with or without the step's indexes, and the rows of every kind
     * ({@link #everyKindOfRow}).
     */
    private SQLiteDatabase everyKindOfRowIn(final String name, final boolean indexed)
    {
        final SQLiteDatabase made = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), name), null);
        AppSchemaForTest.create(made, AppSchemaForTest.version());
        if (!indexed)
        {
            for (final String index : new String[]{GROUP_INDEX, PERSON_INDEX})
            {
                made.execSQL("DROP INDEX " + index);
            }
        }
        everyKindOfRow(made);
        return made;
    }

    /** The ids of the rows the query gives, in the order of their ids. */
    private static List<Long> ids(final SQLiteDatabase on, final Object query, final String table)
    {
        final String sql = SormQueriesForTest.sql(query, table, false)
                .replaceFirst("SELECT \\* FROM \"" + table + "\"", "SELECT id FROM \"" + table + "\"");
        final List<Long> ids = new ArrayList<>();
        try (Cursor c = bound(on, query, sql))
        {
            while (c.moveToNext())
            {
                ids.add(c.getLong(0));
            }
        }
        Collections.sort(ids);
        return ids;
    }

    /** What the query's count() gives. */
    private static long count(final SQLiteDatabase on, final Object query, final String table)
    {
        try (Cursor c = bound(on, query, SormQueriesForTest.sql(query, table, true)))
        {
            assertTrue(c.moveToFirst());
            return c.getLong(0);
        }
    }

    /**
     * The query's cursor, each value bound as OrmaDatabase.set_bindvars_where binds it: at 400 (its
     * BINDVAR_OFFSET_WHERE) on, a text as a text, a flag as 1 or 0 (setBoolean), a number as a number.
     */
    private static Cursor bound(final SQLiteDatabase on, final Object query, final String sql)
    {
        final List<?> vars = (List<?>) SormQueriesForTest.field(query, "bind_where_vars");
        return on.rawQueryWithFactory((database, driver, name, program) -> {
            for (int i = 0; i < vars.size(); i++)
            {
                final Object value = SormQueriesForTest.field(vars.get(i), "value");
                if (value instanceof String)
                {
                    program.bindString(400 + i, (String) value);
                }
                else if (value instanceof Boolean)
                {
                    program.bindLong(400 + i, ((Boolean) value) ? 1L : 0L);
                }
                else
                {
                    program.bindLong(400 + i, ((Number) value).longValue());
                }
            }
            return new SQLiteCursor(driver, name, program);
        }, sql, null, null);
    }

    /**
     * Runs the update sorm built, its values bound as OrmaDatabase.set_bindvars_where_and_set binds them: the terms' at
     * 400 (BINDVAR_OFFSET_WHERE) on, the set's at 600 (BINDVAR_OFFSET_SET) on. The rows it wrote.
     */
    private static long update(final SQLiteDatabase on, final Object query, final String table)
    {
        final SQLiteStatement statement = on.compileStatement(SormQueriesForTest.sql(query, table, false));
        try
        {
            bind(statement, (List<?>) SormQueriesForTest.field(query, "bind_where_vars"), 400);
            bind(statement, (List<?>) SormQueriesForTest.field(query, "bind_set_vars"), 600);
            return statement.executeUpdateDelete();
        }
        finally
        {
            statement.close();
        }
    }

    private static void bind(final SQLiteStatement statement, final List<?> vars, final int from)
    {
        for (int i = 0; i < vars.size(); i++)
        {
            final Object value = SormQueriesForTest.field(vars.get(i), "value");
            if (value instanceof String)
            {
                statement.bindString(from + i, (String) value);
            }
            else if (value instanceof Boolean)
            {
                statement.bindLong(from + i, ((Boolean) value) ? 1L : 0L);
            }
            else
            {
                statement.bindLong(from + i, ((Number) value).longValue());
            }
        }
    }

    /** Each row of the table: its id, its flag and the flag's type. */
    private static List<String> flags(final SQLiteDatabase on, final String table)
    {
        final List<String> rows = new ArrayList<>();
        try (Cursor c = on.rawQuery("SELECT id, is_new, typeof(is_new) FROM " + table + " ORDER BY id", null))
        {
            while (c.moveToNext())
            {
                rows.add(c.getLong(0) + " " + c.getString(1) + " " + c.getString(2));
            }
        }
        return rows;
    }

    /** The read mark of a group's log as GroupMessageListFragment.read_log writes it, by the term or by the flag. */
    private static GroupMessage groupMark(final String id, final boolean term)
    {
        final GroupMessage mark = TrifaToxService.orma.updateGroupMessage().group_identifierEq(id);
        return (term ? mark.is_newUnread() : mark.is_newEq(true)).is_new(false);
    }

    /** The read mark of a person's chat as MessageListFragment.read_front writes it, by the term or by the flag. */
    private static Message personMark(final String key, final boolean term)
    {
        final Message mark = TrifaToxService.orma.updateMessage().tox_friendpubkeyEq(key);
        return (term ? mark.is_newUnread() : mark.is_newEq(true)).is_new(false);
    }

    /**
     * A group's unread from others as AirUnreadMark.unreadOfGroup and GroupHiddenMembers.afterChange read them, by the
     * term or by the flag.
     */
    private static GroupMessage groupFromOthers(final String id, final boolean term)
    {
        final GroupMessage read = groupSelect().group_identifierEq(id);
        return (term ? read.is_newUnread() : read.is_newEq(true)).directionEq(0);
    }

    /** A person's unread from them as AirUnreadMark.unreadOfFriend reads them, by the term or by the flag. */
    private static Message personFromThem(final String key, final boolean term)
    {
        final Message read = personSelect().tox_friendpubkeyEq(key);
        return (term ? read.is_newUnread() : read.is_newEq(true)).directionEq(0);
    }

    private static GroupMessage groupSelect()
    {
        return TrifaToxService.orma.selectFromGroupMessage();
    }

    private static Message personSelect()
    {
        return TrifaToxService.orma.selectFromMessage();
    }

    /** The step 10262 as MainActivity has it: these two indexes and nothing else. */
    private static List<String> step()
    {
        assertTrue(AppSchemaForTest.version() >= STEP);
        return AppSchemaForTest.steps().get(STEP);
    }

    private static void makeIndexes(final SQLiteDatabase on)
    {
        for (final String statement : step())
        {
            on.execSQL(statement);
        }
    }

    private void dropIndexes()
    {
        for (final String index : new String[]{GROUP_INDEX, PERSON_INDEX})
        {
            db.execSQL("DROP INDEX " + index);
        }
    }

    private static long indexes(final SQLiteDatabase on)
    {
        return AppSchemaForTest.number(on, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name LIKE "
                                           + "'index_unread_%'");
    }

    // ---- the tests ----

    @Test
    public void the_step_makes_the_two_indexes_and_nothing_else()
    {
        final List<String> step = step();
        assertEquals(List.of(
                "CREATE INDEX IF NOT EXISTS `" + GROUP_INDEX + "` ON `GroupMessage` (is_new + 0, `group_identifier`) "
                + "WHERE is_new + 0 = 1",
                "CREATE INDEX IF NOT EXISTS `" + PERSON_INDEX + "` ON `Message` (is_new + 0, `tox_friendpubkey`) "
                + "WHERE is_new + 0 = 1"), step);
        // A database made by every step has them, and a step that runs again makes nothing more.
        for (final String index : new String[]{GROUP_INDEX, PERSON_INDEX})
        {
            assertEquals(index, 1L, AppSchemaForTest.number(
                    db, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = ?", index));
        }
        makeIndexes(db);
        assertEquals(2L, indexes(db));
    }

    /**
     * A profile of the step before, with its rows, takes the step as the app's start does (OrmaDatabase.init runs each
     * step once): its rows stay, each chat counts as many unread with the new term as with the old one, and the step
     * run again on it, as on a profile whose step ran, changes none of it.
     */
    @Test
    public void a_profile_of_the_step_before_takes_the_step_and_its_counts_stay()
    {
        final SQLiteDatabase old = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "old.db"), null);
        try
        {
            AppSchemaForTest.create(old, STEP - 1);
            assertEquals(0L, indexes(old));
            everyKindOfRow(old);
            final long groupRows = AppSchemaForTest.number(old, "SELECT count(*) FROM GroupMessage");
            final long personRows = AppSchemaForTest.number(old, "SELECT count(*) FROM Message");
            final Map<String, Long> counted = new LinkedHashMap<>();
            for (final String id : withAbsent(GROUP_IDS))
            {
                counted.put("g:" + id, count(old, groupSelect().group_identifierEq(id).is_newEq(true), "GroupMessage"));
            }
            for (final String key : withAbsent(PERSON_KEYS))
            {
                counted.put("p:" + key, count(old, personSelect().tox_friendpubkeyEq(key).is_newEq(true), "Message"));
            }
            for (int run = 1; run <= 2; run++)
            {
                makeIndexes(old);
                assertEquals("run " + run, 2L, indexes(old));
                assertEquals(groupRows, AppSchemaForTest.number(old, "SELECT count(*) FROM GroupMessage"));
                assertEquals(personRows, AppSchemaForTest.number(old, "SELECT count(*) FROM Message"));
                for (final String id : withAbsent(GROUP_IDS))
                {
                    final long want = id.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT;
                    assertEquals(id, want, (long) counted.get("g:" + id));
                    assertEquals("run " + run + ", group " + id, want,
                                 count(old, groupSelect().group_identifierEq(id).is_newUnread(), "GroupMessage"));
                    assertEquals("run " + run + ", group " + id, want,
                                 count(old, groupSelect().group_identifierEq(id).is_newEq(true), "GroupMessage"));
                }
                for (final String key : withAbsent(PERSON_KEYS))
                {
                    final long want = key.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT;
                    assertEquals(key, want, (long) counted.get("p:" + key));
                    assertEquals("run " + run + ", person " + key, want,
                                 count(old, personSelect().tox_friendpubkeyEq(key).is_newUnread(), "Message"));
                    assertEquals("run " + run + ", person " + key, want,
                                 count(old, personSelect().tox_friendpubkeyEq(key).is_newEq(true), "Message"));
                }
            }
        }
        finally
        {
            old.close();
        }
    }

    /** The term's rows are those of is_newEq(true), each chat's, with the indexes and without them. */
    @Test
    public void the_unread_of_a_chat_are_the_rows_they_were()
    {
        everyKindOfRow(db);
        for (final boolean indexed : new boolean[]{true, false})
        {
            if (!indexed)
            {
                // A profile whose step has not run reads the same.
                dropIndexes();
            }
            final String how = indexed ? "" : ", no index";
            for (final String id : withAbsent(GROUP_IDS))
            {
                final List<Long> plain = ids(db, groupSelect().group_identifierEq(id).is_newEq(true), "GroupMessage");
                assertEquals(id + how, id.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT, plain.size());
                assertEquals(id + how, plain,
                             ids(db, groupSelect().group_identifierEq(id).is_newUnread(), "GroupMessage"));
                assertEquals(id + how, plain.size(),
                             count(db, groupSelect().group_identifierEq(id).is_newUnread(), "GroupMessage"));
            }
            for (final String key : withAbsent(PERSON_KEYS))
            {
                final List<Long> plain = ids(db, personSelect().tox_friendpubkeyEq(key).is_newEq(true), "Message");
                assertEquals(key + how, key.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT, plain.size());
                assertEquals(key + how, plain,
                             ids(db, personSelect().tox_friendpubkeyEq(key).is_newUnread(), "Message"));
                assertEquals(key + how, plain.size(),
                             count(db, personSelect().tox_friendpubkeyEq(key).is_newUnread(), "Message"));
            }
        }
    }

    private static String[] withAbsent(final String[] ids)
    {
        final String[] all = java.util.Arrays.copyOf(ids, ids.length + 1);
        all[ids.length] = ABSENT;
        return all;
    }

    /**
     * The statements of the app's sources that write the term: the two counts of the chat list, the reads of the
     * unread albums and forwarded files, the four counts of the hidden list's read, the count of Saved Messages, the
     * read marks of a chat's log (a person's; a group's, General's and a topic's, GRP-16), the two reads of a chat's
     * unread from others before them and a group's for a member hidden, 22 in all; each takes the new index of its
     * table on the term and the chat's id, and sorts nothing, without statistics and after ANALYZE.
     */
    @Test
    public void the_unread_statements_take_the_new_indexes()
    {
        history();
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            final TreeMap<String, Integer> files = new TreeMap<>();
            int places = 0;
            for (final String table : new String[]{"GroupMessage", "Message"})
            {
                for (final Map.Entry<String, String> query : SormQueriesForTest.queriesOf(table).entrySet())
                {
                    if (!query.getKey().contains(UNREAD))
                    {
                        continue;
                    }
                    final String plan = AppSchemaForTest.plan(db, query.getKey());
                    assertTrue(analyzed + ": " + query.getValue() + ": " + plan,
                               plan.matches("SEARCH (TABLE )?" + table + " USING (COVERING )?INDEX "
                                            + (table.equals("Message") ? PERSON_INDEX + " \\(<expr>=\\? AND "
                                                                         + "tox_friendpubkey=\\?\\)"
                                                                       : GROUP_INDEX + " \\(<expr>=\\? AND "
                                                                         + "group_identifier=\\?\\)")));
                    for (final String at : query.getValue().split(", "))
                    {
                        files.merge(at.replaceFirst(":\\d+$", ""), 1, Integer::sum);
                        places++;
                    }
                }
            }
            // Of ChatListUiHelper a person's count and a group's; of MediaAlbumUi and of ForwardLineUi two reads of a
            // person's and two of a group's; of FriendListFragment two counts of a person's and two of a group's; of
            // FavoritesChatHelper the count of Saved Messages; the read mark of a person's chat and the three of a
            // group's (of the group, of General and of a topic, GRP-16); of AirUnreadMark the unread from others of a
            // person's chat and of a group's; of GroupHiddenMembers a group's.
            assertEquals(files.toString(), Map.of("AirUnreadMark.java", 2, "ChatListUiHelper.java", 2,
                                                  "FavoritesChatHelper.java", 1, "ForwardLineUi.java", 4,
                                                  "FriendListFragment.java", 4, "GroupHiddenMembers.java", 1,
                                                  "GroupMessageListFragment.java", 3, "MediaAlbumUi.java", 4,
                                                  "MessageListFragment.java", 1), files);
            assertEquals(22, places);
        }
    }

    /**
     * Each count of a chat's unread rows by the term in the app's sources is the one statement of its table that
     * the_unread_of_a_chat_are_the_rows_they_were and a_profile_of_the_step_before_takes_the_step_and_its_counts_stay
     * count on rows of every kind against is_newEq(true): of each table, the chat list's count (ChatListUiHelper) and
     * the two of the hidden list's read (FriendListFragment); of Message, the count of Saved Messages too
     * (FavoritesChatHelper), whose rows hold its id where a person's key stands.
     */
    @Test
    public void each_count_of_a_chats_unread_by_the_term_is_the_one_checked_on_rows_of_every_kind()
    {
        assertEquals(Map.of("ChatListUiHelper.java", 1, "FavoritesChatHelper.java", 1, "FriendListFragment.java", 2),
                     byTheTerm("Message", "SELECT count(*)", SormQueriesForTest.sql(
                             personSelect().tox_friendpubkeyEq(PERSON).is_newUnread(), "Message", true)));
        assertEquals(Map.of("ChatListUiHelper.java", 1, "FriendListFragment.java", 2),
                     byTheTerm("GroupMessage", "SELECT count(*)", SormQueriesForTest.sql(
                             groupSelect().group_identifierEq(GROUP).is_newUnread(), "GroupMessage", true)));
    }

    /**
     * The read mark of a chat's log by the term is the one update of its table by the term in the app's sources
     * (MessageListFragment.read_front, GroupMessageListFragment.read_log), and it clears the flags is_newEq(true)
     * cleared, on rows of every kind, chat after chat, with the indexes and without them: as many rows, the same ones,
     * and none of another chat or of a flag that is not 1.
     */
    @Test
    public void a_chats_read_mark_clears_the_flags_it_cleared()
    {
        assertEquals(Map.of("MessageListFragment.java", 1), byTheTerm("Message", "UPDATE", SormQueriesForTest.sql(
                personMark(PERSON, true), "Message", false)));
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): and General's and a topic's, the group's with the term of
        // the place after it, each once; the rows they clear: ForumTopicMigrationTest.
        final String group = SormQueriesForTest.sql(groupMark(GROUP, true), "GroupMessage", false);
        assertEquals(Map.of(group, "GroupMessageListFragment.java",
                            group + " and forum_topic IS NULL ", "GroupMessageListFragment.java",
                            group + " and +forum_topic=?401 ", "GroupMessageListFragment.java"), marks("GroupMessage"));
        for (final boolean indexed : new boolean[]{true, false})
        {
            final SQLiteDatabase byTerm = everyKindOfRowIn("term-" + indexed + ".db", indexed);
            final SQLiteDatabase byFlag = everyKindOfRowIn("flag-" + indexed + ".db", indexed);
            try
            {
                final String how = indexed ? "" : ", no index";
                assertEquals(flags(byFlag, "GroupMessage"), flags(byTerm, "GroupMessage"));
                for (final String id : withAbsent(GROUP_IDS))
                {
                    final long want = id.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT;
                    assertEquals(id + how, want, update(byFlag, groupMark(id, false), "GroupMessage"));
                    assertEquals(id + how, want, update(byTerm, groupMark(id, true), "GroupMessage"));
                    assertEquals(id + how, flags(byFlag, "GroupMessage"), flags(byTerm, "GroupMessage"));
                }
                assertEquals(flags(byFlag, "Message"), flags(byTerm, "Message"));
                for (final String key : withAbsent(PERSON_KEYS))
                {
                    final long want = key.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT;
                    assertEquals(key + how, want, update(byFlag, personMark(key, false), "Message"));
                    assertEquals(key + how, want, update(byTerm, personMark(key, true), "Message"));
                    assertEquals(key + how, flags(byFlag, "Message"), flags(byTerm, "Message"));
                }
                // What stays is of the flags that are not 1: 0, 2 and the text no number is made of.
                assertEquals(0L, AppSchemaForTest.number(byTerm, "SELECT count(*) FROM GroupMessage WHERE is_new=1"));
                assertEquals(0L, AppSchemaForTest.number(byTerm, "SELECT count(*) FROM Message WHERE is_new=1"));
                assertEquals(2L * GROUP_IDS.length * OF_EACH * 2, AppSchemaForTest.number(
                        byTerm, "SELECT count(*) FROM GroupMessage WHERE is_new=2 OR is_new='true'"));
            }
            finally
            {
                byTerm.close();
                byFlag.close();
            }
        }
    }

    /**
     * Each read of a chat's unread rows from others by the term in the app's sources is the one statement of its table
     * checked here: of each table, AirUnreadMark's, for the mark over the first of them, read before the chat's read
     * mark clears them; of GroupMessage, GroupHiddenMembers.afterChange's too, for the unread of a member hidden. On
     * rows of every kind, chat after chat, with the indexes and without them, it gives the rows is_newEq(true) gave:
     * those of the flag 1 that came from others.
     */
    @Test
    public void each_read_of_a_chats_unread_from_others_by_the_term_gives_the_rows_it_gave()
    {
        assertEquals(Map.of("AirUnreadMark.java", 1), byTheTerm("Message", "SELECT *", " and direction=",
                SormQueriesForTest.sql(personFromThem(PERSON, true), "Message", false)));
        assertEquals(Map.of("AirUnreadMark.java", 1, "GroupHiddenMembers.java", 1),
                     byTheTerm("GroupMessage", "SELECT *", " and direction=",
                               SormQueriesForTest.sql(groupFromOthers(GROUP, true), "GroupMessage", false)));
        everyKindOfRow(db);
        for (final boolean indexed : new boolean[]{true, false})
        {
            if (!indexed)
            {
                // A profile whose step has not run reads the same.
                dropIndexes();
            }
            final String how = indexed ? "" : ", no index";
            for (final String id : withAbsent(GROUP_IDS))
            {
                final List<Long> plain = ids(db, groupFromOthers(id, false), "GroupMessage");
                assertEquals(id + how, id.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT / 2, plain.size());
                assertEquals(id + how, plain, ids(db, groupFromOthers(id, true), "GroupMessage"));
            }
            for (final String key : withAbsent(PERSON_KEYS))
            {
                final List<Long> plain = ids(db, personFromThem(key, false), "Message");
                assertEquals(key + how, key.equals(ABSENT) ? 0 : UNREAD_OF_A_CHAT / 2, plain.size());
                assertEquals(key + how, plain, ids(db, personFromThem(key, true), "Message"));
            }
        }
    }

    /** The statements of {@code table} in the app's sources that write the term as they mark rows read, their files. */
    private static Map<String, String> marks(final String table)
    {
        final Map<String, String> marks = new TreeMap<>();
        for (final Map.Entry<String, String> query : SormQueriesForTest.queriesOf(table).entrySet())
        {
            if (query.getKey().contains(UNREAD) && query.getKey().startsWith("UPDATE"))
            {
                marks.put(query.getKey(), query.getValue().replaceAll(":\\d+", ""));
            }
        }
        return marks;
    }

    /**
     * The places of {@code checked} among the statements of {@code table} in the app's sources that start with
     * {@code kind} and write the term, by file; and no other such statement there.
     */
    private static Map<String, Integer> byTheTerm(final String table, final String kind, final String checked)
    {
        return byTheTerm(table, kind, "", checked);
    }

    /** As {@link #byTheTerm(String, String, String)}, among the statements that also hold {@code holding}. */
    private static Map<String, Integer> byTheTerm(final String table, final String kind, final String holding,
                                                  final String checked)
    {
        final Map<String, Integer> files = new TreeMap<>();
        for (final Map.Entry<String, String> query : SormQueriesForTest.queriesOf(table).entrySet())
        {
            if (!query.getKey().contains(UNREAD) || !query.getKey().startsWith(kind)
                || !query.getKey().contains(holding))
            {
                continue;
            }
            assertEquals(query.getValue(), checked, query.getKey());
            for (final String at : query.getValue().split(", "))
            {
                files.merge(at.replaceFirst(":\\d+$", ""), 1, Integer::sum);
            }
        }
        return files;
    }

    /**
     * Every other statement of GroupMessage and Message the app's sources build with sorm takes the plan it took
     * without the two indexes, without statistics and after ANALYZE; and reads of a chat by its id and one more term of
     * equality, among them a chat's unread from others by is_newEq(true), as AirUnreadMark read them before the term,
     * take neither. Only a statement whose terms imply the indexes' WHERE can.
     */
    @Test
    public void no_other_statement_of_a_chat_takes_the_new_indexes()
    {
        history();
        final Map<String, String> groupQueries = SormQueriesForTest.queriesOf("GroupMessage");
        final Map<String, String> personQueries = SormQueriesForTest.queriesOf("Message");
        assertTrue(groupQueries.size() + " statements of GroupMessage", groupQueries.size() >= 90);
        assertTrue(personQueries.size() + " statements of Message", personQueries.size() >= 100);
        final Map<String, String> others = new LinkedHashMap<>();
        others.put("a group's rows of a member", SormQueriesForTest.sql(
                groupSelect().group_identifierEq(GROUP).tox_group_peer_pubkeyEq(PERSON), "GroupMessage", false));
        others.put("a group's unread from others", SormQueriesForTest.sql(
                groupSelect().group_identifierEq(GROUP).is_newEq(true).directionEq(0), "GroupMessage", false));
        others.put("a group's files", SormQueriesForTest.sql(
                groupSelect().group_identifierEq(GROUP).TRIFA_MESSAGE_TYPEEq(1), "GroupMessage", false));
        others.put("a group's unread counted by the flag", SormQueriesForTest.sql(
                groupSelect().group_identifierEq(GROUP).is_newEq(true), "GroupMessage", true));
        others.put("a person's unread from them", SormQueriesForTest.sql(
                personSelect().tox_friendpubkeyEq(PERSON).is_newEq(true).directionEq(0), "Message", false));
        others.put("a person's rows from them", SormQueriesForTest.sql(
                personSelect().tox_friendpubkeyEq(PERSON).directionEq(0), "Message", false));
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                makeIndexes(db);
                db.execSQL("ANALYZE");
            }
            for (final Map.Entry<String, String> other : others.entrySet())
            {
                final String plan = AppSchemaForTest.plan(db, other.getValue());
                assertFalse(analyzed + ", " + other.getKey() + ": " + other.getValue() + " -> " + plan,
                            plan.contains("index_unread_"));
            }
            final Map<String, String> with = new HashMap<>();
            for (final Map<String, String> queries : List.of(groupQueries, personQueries))
            {
                for (final String sql : queries.keySet())
                {
                    with.put(sql, AppSchemaForTest.plan(db, sql));
                }
            }
            dropIndexes();
            final List<String> changed = new ArrayList<>();
            int unread = 0;
            int unchanged = 0;
            for (final Map<String, String> queries : List.of(groupQueries, personQueries))
            {
                for (final Map.Entry<String, String> query : queries.entrySet())
                {
                    final String sql = query.getKey();
                    if (sql.contains(UNREAD))
                    {
                        unread++; // the_unread_statements_take_the_new_indexes
                        continue;
                    }
                    final String plan = with.get(sql);
                    final String without = AppSchemaForTest.plan(db, sql);
                    if (!without.equals(plan) || plan.contains("index_unread_"))
                    {
                        changed.add(query.getValue() + ": " + sql + "\n    without: " + without + "\n    with:    "
                                    + plan);
                        continue;
                    }
                    unchanged++;
                }
            }
            assertEquals("analyzed " + analyzed + ", " + changed.size() + " changed:\n" + String.join("\n", changed), 0,
                         changed.size());
            assertEquals(groupQueries.size() + personQueries.size() - unread, unchanged);
        }
    }
}
