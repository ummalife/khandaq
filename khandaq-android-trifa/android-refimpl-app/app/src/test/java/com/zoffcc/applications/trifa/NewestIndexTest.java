package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Assume;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, PWR-03): the chat list's newest messages of a chat, a group's (ChatListUiHelper) and a person's
 * (ChatListUiHelper, AirRepository.lastDirectMessage), are read by the three indexes of schema step 10261
 * (MainActivity), on a database made by every step of the app's schema. Their terms give the rows the plain terms
 * gave, on rows of every kind, with the indexes and without them (a profile whose step has not run); the queries take
 * the new indexes and sort nothing; and not one other statement of GroupMessage or Message in the app (a query, a
 * count, an update or a delete) changes its plan with them, without statistics and after ANALYZE (the maintenance
 * screen ran it), which without the indexes' WHERE lets four queries of a range of times skip over their first column.
 *
 * <p>The SQLite of Android (NATIVE), as OpenCutShortTest: Robolectric's LEGACY one, its default on Windows, makes no
 * index on an expression. A run whose SQLite makes none skips these tests and says so.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class NewestIndexTest
{
    private static final int STEP = 10261;
    private static final String GROUP_INDEX = "index_newest_on_GroupMessage";
    private static final String RCVD_INDEX = "index_newest_rcvd_on_Message";
    private static final String SENT_INDEX = "index_newest_sent_on_Message";

    // A group's id is its lower case; another group's may begin with the same 8 characters.
    private static final String GROUP = "a1b2c3d4" + "e5".repeat(28);
    private static final String GROUP_ALIKE = "a1b2c3d4" + "f6".repeat(28);
    // A person's key is its upper case; another person's may begin with the same 8 characters.
    private static final String PERSON = "A1B2C3D4" + "E5".repeat(28);
    private static final String PERSON_ALIKE = "A1B2C3D4" + "F6".repeat(28);
    private static final String OTHER = "0f".repeat(32);
    private static final String SHORT = "a1b2";
    /** The ids of chats the rows hold, as the app writes them and not: case, a short one, an empty one, -1. */
    private static final String[] GROUP_IDS = {GROUP, GROUP.toUpperCase(Locale.ROOT), GROUP_ALIKE, OTHER, SHORT, "",
                                               "-1"};
    private static final String[] PERSON_KEYS = {PERSON, PERSON.toLowerCase(Locale.ROOT), PERSON_ALIKE,
                                                 OTHER.toUpperCase(Locale.ROOT), SHORT.toUpperCase(Locale.ROOT), ""};
    /** And one no row holds. */
    private static final String ABSENT = "ab".repeat(32);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private OrmaDatabase before;

    @Before
    public void open()
    {
        assumeIndexesOnExpressions();
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        before = TrifaToxService.orma;
        // Only the query objects are wanted: sorm's database with no connection behind it builds them.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
    }

    @After
    public void close()
    {
        if (db == null)
        {
            return;
        }
        TrifaToxService.orma = before;
        db.close();
    }

    /**
     * Skips the test where the SQLite of this run makes no index as the step's, on an expression and partial, as it
     * tries in a database of its own, in memory.
     */
    private static void assumeIndexesOnExpressions()
    {
        final SQLiteDatabase probe = SQLiteDatabase.create(null);
        try
        {
            String version = "?";
            try (Cursor c = probe.rawQuery("SELECT sqlite_version()", null))
            {
                if (c.moveToFirst())
                {
                    version = c.getString(0);
                }
            }
            probe.execSQL("CREATE TABLE t (a TEXT, b INTEGER)");
            try
            {
                probe.execSQL("CREATE INDEX t_a_b ON t (substr(a, 1, 8), b) WHERE substr(a, 1, 8) IS NOT NULL");
            }
            catch (SQLiteException e)
            {
                Assume.assumeNoException("the SQLite of this run, " + version
                                         + ", makes no index on an expression with a WHERE", e);
            }
        }
        finally
        {
            probe.close();
        }
    }

    // ---- the rows ----

    /**
     * Rows of every kind in the columns the indexes and the queries take: each chat's id of {@link #GROUP_IDS} and
     * {@link #PERSON_KEYS}, with times that repeat, a time 0 and none (NULL), in an order that is not the times'.
     */
    private void everyKindOfRow()
    {
        final ContentValues groupRequired = AppSchemaForTest.required(db, "GroupMessage");
        final ContentValues personRequired = AppSchemaForTest.required(db, "Message");
        db.beginTransaction();
        try
        {
            for (int i = 0; i < 48; i++)
            {
                for (final String id : GROUP_IDS)
                {
                    final ContentValues row = new ContentValues(groupRequired);
                    row.put("group_identifier", id);
                    putTime(row, "rcvd_timestamp", time(i));
                    putTime(row, "sent_timestamp", time(i + 5));
                    assertTrue(db.insert("GroupMessage", null, row) > 0);
                }
                for (final String key : PERSON_KEYS)
                {
                    final ContentValues row = new ContentValues(personRequired);
                    row.put("tox_friendpubkey", key);
                    putTime(row, "rcvd_timestamp", time(i));
                    putTime(row, "sent_timestamp", time(i + 3));
                    assertTrue(db.insert("Message", null, row) > 0);
                }
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    /** The i-th row's time: two rows of each, out of order, every 7th 0 and every 11th none. */
    private static Long time(final int i)
    {
        if (i % 11 == 10)
        {
            return null;
        }
        if (i % 7 == 6)
        {
            return 0L;
        }
        return 1_000L * ((i * 5) % 24);
    }

    private static void putTime(final ContentValues row, final String column, final Long time)
    {
        if (time == null)
        {
            row.putNull(column);
        }
        else
        {
            row.put(column, time);
        }
    }

    // ---- sorm's query, run as the app's driver runs it ----

    /** The rows the query gives, in its order: each its id and its time in {@code column}, null for none. */
    private List<Object[]> rows(final Object query, final String table, final String column)
    {
        final String sql = SormQueriesForTest.sql(query, table, false)
                .replaceFirst("SELECT \\* FROM \"" + table + "\"", "SELECT id, " + column + " FROM \"" + table + "\"");
        final List<?> vars = (List<?>) SormQueriesForTest.field(query, "bind_where_vars");
        final List<Object[]> rows = new ArrayList<>();
        try (Cursor c = db.rawQueryWithFactory((database, driver, name, program) -> {
            for (int i = 0; i < vars.size(); i++)
            {
                // A chat's id, bound as OrmaDatabase.set_bindvars_where binds a String: at 400 (its
                // BINDVAR_OFFSET_WHERE) on.
                program.bindString(400 + i, (String) SormQueriesForTest.field(vars.get(i), "value"));
            }
            return new SQLiteCursor(driver, name, program);
        }, sql, null, null))
        {
            while (c.moveToNext())
            {
                rows.add(new Object[]{c.getLong(0), c.isNull(1) ? null : c.getLong(1)});
            }
        }
        return rows;
    }

    /** Each time of the chat's rows, the ids of its rows ({@code idColumn} the chat's, matched as it is). */
    private Map<Long, TreeSet<Long>> rowsByTime(final String table, final String idColumn, final String id,
                                                final String column)
    {
        final Map<Long, TreeSet<Long>> byTime = new HashMap<>();
        try (Cursor c = db.rawQuery("SELECT id, " + column + " FROM " + table + " WHERE " + idColumn + " = ?",
                                    new String[]{id}))
        {
            while (c.moveToNext())
            {
                byTime.computeIfAbsent(c.isNull(1) ? null : c.getLong(1), k -> new TreeSet<>()).add(c.getLong(0));
            }
        }
        return byTime;
    }

    /**
     * The new query's rows are the plain one's: the same times in the same order, every row of each time but the last
     * one, and of the last as many, each a row of the chat of that time. SQL leaves the order of equal times open, so
     * the last time's rows may be others of the same time, with the index as without it.
     */
    private static void assertSameRows(final String what, final List<Object[]> plain, final List<Object[]> newest,
                                       final Map<Long, TreeSet<Long>> chat)
    {
        assertEquals(what, times(plain), times(newest));
        for (final List<Object[]> rows : List.of(plain, newest))
        {
            final Map<Long, TreeSet<Long>> byTime = new LinkedHashMap<>();
            for (final Object[] row : rows)
            {
                assertTrue(what + ": a row twice", byTime.computeIfAbsent((Long) row[1], k -> new TreeSet<>())
                        .add((Long) row[0]));
            }
            final List<Long> times = new ArrayList<>(byTime.keySet());
            for (int i = 0; i < times.size(); i++)
            {
                final Long time = times.get(i);
                final TreeSet<Long> all = chat.getOrDefault(time, new TreeSet<>());
                if (i < times.size() - 1)
                {
                    assertEquals(what + " at " + time, all, byTime.get(time));
                }
                else
                {
                    assertTrue(what + " at " + time, all.containsAll(byTime.get(time)));
                }
            }
        }
    }

    private static List<Long> times(final List<Object[]> rows)
    {
        final List<Long> times = new ArrayList<>();
        for (final Object[] row : rows)
        {
            times.add((Long) row[1]);
        }
        return times;
    }

    private static GroupMessage groupSelect()
    {
        return TrifaToxService.orma.selectFromGroupMessage();
    }

    private static Message personSelect()
    {
        return TrifaToxService.orma.selectFromMessage();
    }

    private static Message ordered(final Message query, final boolean bySent, final int count)
    {
        return (bySent ? query.orderBySent_timestampDesc() : query.orderByRcvd_timestampDesc()).limit(count);
    }

    private void dropIndexes()
    {
        for (final String index : new String[]{GROUP_INDEX, RCVD_INDEX, SENT_INDEX})
        {
            db.execSQL("DROP INDEX " + index);
        }
    }

    private void makeIndexes()
    {
        for (final String statement : step())
        {
            db.execSQL(statement);
        }
    }

    // ---- the tests ----

    @Test
    public void the_newest_of_a_chat_give_the_rows_they_gave()
    {
        everyKindOfRow();
        for (final boolean indexed : new boolean[]{true, false})
        {
            if (!indexed)
            {
                // A profile whose step has not run reads the same.
                dropIndexes();
            }
            int groupRows = 0;
            for (final String id : withAbsent(GROUP_IDS))
            {
                final Map<Long, TreeSet<Long>> chat = rowsByTime("GroupMessage", "group_identifier", id,
                                                                 "rcvd_timestamp");
                for (final int count : new int[]{1, 3, 20, 1000})
                {
                    // As ChatListUiHelper read them before (master 17da55651).
                    final List<Object[]> plain = rows(groupSelect().group_identifierEq(id).orderByRcvd_timestampDesc()
                                                              .limit(count), "GroupMessage", "rcvd_timestamp");
                    final List<Object[]> newest = rows(groupSelect().group_identifierNewestEq(id)
                                                               .orderByRcvd_timestampDesc().limit(count),
                                                       "GroupMessage", "rcvd_timestamp");
                    assertSameRows("group " + id + ", " + count + (indexed ? "" : ", no index"), plain, newest, chat);
                    groupRows += newest.size();
                }
            }
            int personRows = 0;
            for (final String key : withAbsent(PERSON_KEYS))
            {
                for (final boolean bySent : new boolean[]{true, false})
                {
                    final String column = bySent ? "sent_timestamp" : "rcvd_timestamp";
                    final Map<Long, TreeSet<Long>> chat = rowsByTime("Message", "tox_friendpubkey", key, column);
                    for (final int count : new int[]{1, 3, AirRepository.HIDDEN_LOOKAHEAD})
                    {
                        // As ChatListUiHelper and AirRepository.lastDirectMessage read them before (master 17da55651).
                        final List<Object[]> plain = rows(ordered(personSelect().tox_friendpubkeyEq(key), bySent,
                                                                  count), "Message", column);
                        final List<Object[]> newest = rows(ordered(personSelect().tox_friendpubkeyNewestEq(key),
                                                                   bySent, count), "Message", column);
                        assertSameRows("person " + key + ", " + column + ", " + count + (indexed ? "" : ", no index"),
                                       plain, newest, chat);
                        personRows += newest.size();
                    }
                }
            }
            // Each chat's 48 rows, read 1 + 3 + 20 + 48 and 2 * (1 + 3 + 48) times; none for the absent one.
            assertEquals(GROUP_IDS.length * 72, groupRows);
            assertEquals(PERSON_KEYS.length * 104, personRows);
        }
    }

    private static String[] withAbsent(final String[] ids)
    {
        final String[] all = java.util.Arrays.copyOf(ids, ids.length + 1);
        all[ids.length] = ABSENT;
        return all;
    }

    @Test
    public void the_newest_of_a_chat_take_the_new_indexes_and_sort_nothing()
    {
        everyKindOfRow();
        assertNewestPlans("without statistics", GROUP, PERSON);
        db.execSQL("ANALYZE");
        assertNewestPlans("after ANALYZE", GROUP, PERSON);
    }

    /**
     * Where chats begin alike, after ANALYZE: its statistics, of fewer beginnings than ids, would lead SQLite to the
     * index on the chat's id and a sort of all the chat's rows, which the "+" before the id in the term keeps out. On
     * the new index SQLite reads, besides the chat's newest rows, only the newer rows of the chats alike: on a
     * computer, the database in memory, unencrypted, 30 chats alike of 1000 rows each among 100,000 rows of others,
     * 0.28 against 3.0 ms for a group's 20 newest, 0.016 against 2.3 ms for a person's newest.
     */
    @Test
    public void the_newest_of_a_chat_take_the_new_indexes_after_analyze_where_chats_begin_alike()
    {
        final ContentValues groupRequired = AppSchemaForTest.required(db, "GroupMessage");
        final ContentValues personRequired = AppSchemaForTest.required(db, "Message");
        db.beginTransaction();
        try
        {
            for (int i = 0; i < 2000; i++)
            {
                // 30 chats begin as GROUP and PERSON do, 20 rows each; 50 others, 28 rows each.
                final String chat = i < 600 ? String.format(Locale.ROOT, "a1b2c3d4%056x", i % 30)
                                            : String.format(Locale.ROOT, "%064x", 0x10000000L + 7919L * (i % 50));
                final ContentValues group = new ContentValues(groupRequired);
                group.put("group_identifier", chat);
                group.put("rcvd_timestamp", 1_000L * i);
                group.put("sent_timestamp", 1_000L * i);
                assertTrue(db.insert("GroupMessage", null, group) > 0);
                final ContentValues person = new ContentValues(personRequired);
                person.put("tox_friendpubkey", chat.toUpperCase(Locale.ROOT));
                person.put("rcvd_timestamp", 1_000L * i);
                person.put("sent_timestamp", 1_000L * i);
                assertTrue(db.insert("Message", null, person) > 0);
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
        db.execSQL("ANALYZE");
        // The plan is the same for every chat: the id is a bound value, and statistics are only of the averages.
        assertNewestPlans("chats alike", GROUP, PERSON);
    }

    /** The newest of the group {@code group} and of the person {@code person} take the new indexes and sort nothing. */
    private void assertNewestPlans(final String what, final String group, final String person)
    {
        for (final int count : new int[]{20, 1000})
        {
            final String plan = AppSchemaForTest.plan(db, SormQueriesForTest.sql(
                    groupSelect().group_identifierNewestEq(group).orderByRcvd_timestampDesc().limit(count),
                    "GroupMessage", false));
            assertOnlyIndex(what + ", group, " + count + ": " + plan, plan, GROUP_INDEX);
        }
        for (final boolean bySent : new boolean[]{true, false})
        {
            for (final int count : new int[]{1, AirRepository.HIDDEN_LOOKAHEAD})
            {
                final String plan = AppSchemaForTest.plan(db, SormQueriesForTest.sql(
                        ordered(personSelect().tox_friendpubkeyNewestEq(person), bySent, count), "Message", false));
                assertOnlyIndex(what + ", person by " + (bySent ? "sending" : "receipt") + ", " + count + ": " + plan,
                                plan, bySent ? SENT_INDEX : RCVD_INDEX);
            }
        }
    }

    /** The plan is one search, by {@code index} on its first column alone, and sorts nothing. */
    private static void assertOnlyIndex(final String what, final String plan, final String index)
    {
        assertTrue(what, plan.matches("SEARCH (TABLE )?\\w+ USING INDEX " + index + " \\(<expr>=\\?\\)"));
    }

    /**
     * Every statement of GroupMessage and Message the app's sources build with sorm takes the plan it took without the
     * three indexes, without statistics and after ANALYZE, but those that write the first 8 characters of the chat's
     * id, which take them: the chat list's newest messages of a group and of a person, and no other. Only a statement
     * whose terms imply the indexes' WHERE can.
     */
    @Test
    public void no_other_statement_of_a_chat_changes_its_plan()
    {
        everyKindOfRow();
        final Map<String, String> groupQueries = SormQueriesForTest.queriesOf("GroupMessage");
        final Map<String, String> personQueries = SormQueriesForTest.queriesOf("Message");
        // 103 and 122 when this was written: queries, counts, updates and deletes of each.
        assertTrue(groupQueries.size() + " statements of GroupMessage", groupQueries.size() >= 90);
        assertTrue(personQueries.size() + " statements of Message", personQueries.size() >= 100);
        assertEveryKind(groupQueries);
        assertEveryKind(personQueries);
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                makeIndexes();
                db.execSQL("ANALYZE");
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
            final TreeSet<String> newest = new TreeSet<>();
            final List<String> changed = new ArrayList<>();
            int unchanged = 0;
            for (final Map<String, String> queries : List.of(groupQueries, personQueries))
            {
                for (final Map.Entry<String, String> query : queries.entrySet())
                {
                    final String sql = query.getKey();
                    final String plan = with.get(sql);
                    if (sql.contains("substr("))
                    {
                        final String index = sql.contains("FROM \"GroupMessage\"") ? GROUP_INDEX
                                : sql.contains("sent_timestamp DESC") ? SENT_INDEX : RCVD_INDEX;
                        assertOnlyIndex(analyzed + ": " + query.getValue() + ": " + plan, plan, index);
                        for (final String at : query.getValue().split(", "))
                        {
                            newest.add(at);
                        }
                        continue;
                    }
                    final String without = AppSchemaForTest.plan(db, sql);
                    if (!without.equals(plan) || plan.contains("index_newest_"))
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
            // The two reads of a group's row and the person's row of ChatListUiHelper, the four of lastDirectMessage;
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the two of the newest of General's own rows, one
            // statement (ForumTopicScreens.newestOfGeneral).
            // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): and, by the same statements, the newest
            // ChatListMediaLine.LOOK among which the line of a picture finds its caption: a person's when their last
            // may show one (AirRepository.newestBySent), and, past a first read that was full, a group's and
            // General's own when their last is an item of an album (ChatListUiHelper, ForumTopicScreens.placeLog).
            final TreeSet<String> files = new TreeSet<>();
            for (final String at : newest)
            {
                files.add(at.replaceFirst(":\\d+$", ""));
            }
            assertEquals(newest.toString(), new TreeSet<>(List.of("AirRepository.java", "ChatListUiHelper.java",
                                                                  "ForumTopicScreens.java")), files);
            assertEquals(newest.toString(), 12, newest.size());
            assertEquals(groupQueries.size() + personQueries.size() - 4, unchanged);
        }
    }

    /** The statements found are of every kind: queries, counts, updates and deletes. */
    private static void assertEveryKind(final Map<String, String> statements)
    {
        for (final String kind : new String[]{"SELECT * ", "SELECT count(*) ", "UPDATE ", "DELETE "})
        {
            boolean found = false;
            for (final String sql : statements.keySet())
            {
                found |= sql.startsWith(kind);
            }
            assertTrue(kind + "in " + statements.values(), found);
        }
    }

    /** The step 10261 as MainActivity has it: these three indexes and nothing else. */
    private static List<String> step()
    {
        assertTrue(AppSchemaForTest.version() >= STEP);
        return AppSchemaForTest.steps().get(STEP);
    }

    @Test
    public void the_step_makes_the_three_indexes_and_nothing_else()
    {
        final List<String> step = step();
        assertEquals(step.toString(), 3, step.size());
        final String[] wanted = {
                "CREATE INDEX IF NOT EXISTS `" + GROUP_INDEX + "` ON `GroupMessage` (substr(`group_identifier`, 1, 8), "
                + "`rcvd_timestamp`) WHERE substr(`group_identifier`, 1, 8) IS NOT NULL",
                "CREATE INDEX IF NOT EXISTS `" + RCVD_INDEX + "` ON `Message` (substr(`tox_friendpubkey`, 1, 8), "
                + "`rcvd_timestamp`) WHERE substr(`tox_friendpubkey`, 1, 8) IS NOT NULL",
                "CREATE INDEX IF NOT EXISTS `" + SENT_INDEX + "` ON `Message` (substr(`tox_friendpubkey`, 1, 8), "
                + "`sent_timestamp`) WHERE substr(`tox_friendpubkey`, 1, 8) IS NOT NULL"};
        assertEquals(List.of(wanted), step);
        // A database made by every step has them, and again they are made by a step that runs twice.
        for (final String index : new String[]{GROUP_INDEX, RCVD_INDEX, SENT_INDEX})
        {
            assertEquals(index, 1L, AppSchemaForTest.number(
                    db, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = ?", index));
        }
        makeIndexes();
        assertEquals(3L, AppSchemaForTest.number(
                db, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_newest_%'"));
    }
}
