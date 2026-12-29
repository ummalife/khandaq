package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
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
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (GRP-16, schema step 10264, docs/DESIGN-group-topics.md 12.5 and 12.8): where a message of a group stands
 * gets two columns of GroupMessage, forum_topic and forum_topic_taken, an index that holds only the rows of topics, an
 * index of the time a row was sent, and the table of the topics held (ForumTopicBook). A profile of the step before
 * takes the step: its rows stand in General and are no events taken, the table starts empty, and the step run again
 * changes nothing. sorm reads and writes the columns after the ones before them. The rows of a group dated near the
 * message a reply quotes (ForumTopicPlaces, as a row is stored) are read by an index of the time, never through every
 * row of the group, without statistics and after ANALYZE, and are the rows of the plain terms with the index and
 * without it; the rows of topics are read by their index alone, and the groups with topics, as a profile opens, by
 * one step of it each; the newest rows of a topic, as its list shows them, by that index, newest first (GRP-16 12.15);
 * and no other statement of GroupMessage in the app changes its plan with the two indexes.
 *
 * <p>The SQLite of Android (NATIVE), as UnreadIndexTest: Robolectric's LEGACY one, its default on Windows, may not
 * make every index of the schema.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ForumTopicMigrationTest
{
    private static final int STEP = 10264;
    private static final String INDEX = "index_forum_topic_on_GroupMessage";
    private static final String DATED = "index_dated_on_GroupMessage";
    /** The term of sent_timestampDatedBetween that only index_dated_on_GroupMessage serves, as sorm writes it. */
    private static final String SENT_NEAR = "sent_timestamp + 0 IS NOT NULL";
    /** KHANDAQ (GRP-16, 12.15): the term of GroupMessage.forum_topicEq, of the one statement the index is for. */
    private static final String TOPIC_ROWS = " and forum_topic=?";
    private static final String GROUP = String.format(Locale.ROOT, "%064x", 0xA100L);
    private static final Pattern ADD_COLUMN = Pattern.compile("ALTER TABLE (\\w+) ADD COLUMN (\\w+)");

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

    private static List<String> columns(final SQLiteDatabase on, final String table)
    {
        final List<String> names = new ArrayList<>();
        try (Cursor c = on.rawQuery("PRAGMA table_info(" + table + ")", null))
        {
            while (c.moveToNext())
            {
                names.add(c.getString(c.getColumnIndexOrThrow("name")));
            }
        }
        return names;
    }

    /** The step as the app runs it: a column that is there already is not added again (OrmaDatabase). */
    private static void takeStep(final SQLiteDatabase on)
    {
        final List<String> statements = new ArrayList<>(AppSchemaForTest.steps().get(STEP));
        statements.add(ForumTopicBook.SCHEMA_SQL);
        for (final String statement : statements)
        {
            final Matcher add = ADD_COLUMN.matcher(statement);
            if (add.find() && columns(on, add.group(1)).contains(add.group(2)))
            {
                continue;
            }
            on.execSQL(statement);
        }
    }

    private static long number(final SQLiteDatabase on, final String sql, final String... args)
    {
        return AppSchemaForTest.number(on, sql, args);
    }

    private static String stepSource()
    {
        final String body = ChatPinsTest.body(BubbleTokens.read(AppSchemaForTest.MAIN),
                                              "static void upgrade_db_schema_do(int old_version, int new_version)");
        final int at = body.indexOf("if (new_version == " + STEP + ")");
        assertTrue(at >= 0);
        return body.substring(at, body.indexOf('}', at) + 1);
    }

    @Test
    public void the_step_adds_two_columns_and_two_indexes_and_makes_the_table_of_topics()
    {
        assertTrue(AppSchemaForTest.version() >= STEP);
        assertEquals(List.of("ALTER TABLE GroupMessage ADD COLUMN forum_topic TEXT",
                             "ALTER TABLE GroupMessage ADD COLUMN forum_topic_taken BOOLEAN NOT NULL DEFAULT false",
                             "CREATE INDEX IF NOT EXISTS `" + INDEX + "` ON `GroupMessage` (`group_identifier`, "
                             + "`forum_topic`, `sent_timestamp`, `rcvd_timestamp`) WHERE `forum_topic` IS NOT NULL",
                             "CREATE INDEX IF NOT EXISTS `" + DATED + "` ON `GroupMessage` (`sent_timestamp`) WHERE "
                             + "sent_timestamp + 0 IS NOT NULL"),
                     AppSchemaForTest.steps().get(STEP));
        final String step = stepSource();
        assertTrue(step, step.contains("run_multi_sql(ForumTopicBook.SCHEMA_SQL);"));
        // Nothing reads the rows of before into a topic: they stand in General, as they stood.
        assertFalse(step, step.contains("UPDATE"));
        assertEquals(1L, number(db, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = ?", INDEX));
        assertEquals(1L, number(db, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = ?", DATED));
        assertTrue(columns(db, "GroupMessage").contains("forum_topic"));
        assertTrue(columns(db, "GroupMessage").contains("forum_topic_taken"));
    }

    @Test
    public void a_profile_of_the_step_before_takes_it_its_rows_stand_in_general_and_the_step_again_changes_nothing()
    {
        final SQLiteDatabase old = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "old.db"), null);
        try
        {
            AppSchemaForTest.create(old, STEP - 1);
            assertFalse(columns(old, "GroupMessage").contains("forum_topic"));
            assertFalse(columns(old, "GroupMessage").contains("forum_topic_taken"));
            final ContentValues required = AppSchemaForTest.required(old, "GroupMessage");
            for (int i = 0; i < 5; i++)
            {
                final ContentValues row = new ContentValues(required);
                row.put("group_identifier", GROUP);
                row.put("text", "[KQ|t|91afa260d5159acd]\nHello " + i);
                row.put("TRIFA_MESSAGE_TYPE", i % 2);
                assertTrue(old.insert("GroupMessage", null, row) > 0);
            }
            for (int round = 0; round < 2; round++)
            {
                takeStep(old);
                assertEquals(5L, number(old, "SELECT count(*) FROM GroupMessage"));
                assertEquals(5L, number(old, "SELECT count(*) FROM GroupMessage WHERE forum_topic IS NULL"));
                assertEquals(5L, number(old, "SELECT count(*) FROM GroupMessage WHERE forum_topic_taken = 0"));
                assertEquals(1L, number(old, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = ?",
                                        INDEX));
                assertEquals(1L, number(old, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = ?",
                                        DATED));
                assertEquals(0L, number(old, "SELECT count(*) FROM " + ForumTopicBook.TABLE));
            }
            // A row written after takes its place and its flag.
            final ContentValues after = new ContentValues(AppSchemaForTest.required(old, "GroupMessage"));
            after.put("group_identifier", GROUP);
            after.put("forum_topic", "91afa260d5159acd");
            after.put("forum_topic_taken", 1);
            assertTrue(old.insert("GroupMessage", null, after) > 0);
            assertEquals(1L, number(old, "SELECT count(*) FROM GroupMessage WHERE forum_topic = ? AND "
                                         + "forum_topic_taken = 1", "91afa260d5159acd"));
        }
        finally
        {
            old.close();
        }
    }

    @Test
    public void the_table_of_topics_keeps_one_row_for_a_topic_of_a_group()
    {
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        assertEquals(List.of("group_identifier", "topic_id", "opened_at", "opened_by", "named_at", "icon", "title",
                             "state_at", "closed", "muted_until"), columns(db, ForumTopicBook.TABLE));
        final ContentValues row = new ContentValues();
        row.put("group_identifier", GROUP);
        row.put("topic_id", "91afa260d5159acd");
        db.insertOrThrow(ForumTopicBook.TABLE, null, row);
        try
        {
            db.insertOrThrow(ForumTopicBook.TABLE, null, row);
            fail("a second row for the topic");
        }
        catch (SQLiteConstraintException expected)
        {
            // One row for a topic of a group.
        }
        row.put("topic_id", "5e36ec6f20716a9c");
        db.insertOrThrow(ForumTopicBook.TABLE, null, row);
        assertEquals(2L, number(db, "SELECT count(*) FROM " + ForumTopicBook.TABLE + " WHERE opened_at = 0 AND "
                                    + "named_at = 0 AND state_at = 0 AND closed = 0 AND muted_until = 0 AND "
                                    + "opened_by IS NULL AND icon IS NULL AND title IS NULL"));
        final ContentValues noGroup = new ContentValues();
        noGroup.put("topic_id", "1a8100766f942e6e");
        try
        {
            db.insertOrThrow(ForumTopicBook.TABLE, null, noGroup);
            fail("a topic of no group");
        }
        catch (SQLiteConstraintException expected)
        {
            // A topic is of a group.
        }
    }

    /** sorm reads the two columns and writes them in its insert, after file_tail_sha256, and sets them by name. */
    @Test
    public void the_sorm_reads_and_writes_the_two_columns()
    {
        final String sorm = BubbleTokens.read("src/main/java/com/zoffcc/applications/sorm/GroupMessage.java");
        assertTrue(sorm.contains("public String forum_topic;"));
        assertTrue(sorm.contains("public boolean forum_topic_taken = false;"));
        assertTrue(sorm.contains("out.forum_topic = in.forum_topic;"));
        assertTrue(sorm.contains("out.forum_topic_taken = in.forum_topic_taken;"));
        assertTrue(sorm.contains("out.forum_topic = rs.getString(\"forum_topic\");"));
        assertTrue(sorm.contains("out.forum_topic_taken = rs.getBoolean(\"forum_topic_taken\");"));
        assertTrue(sorm.contains("public GroupMessage forum_topic(String forum_topic)"));
        assertTrue(sorm.contains("public GroupMessage forum_topic_taken(boolean forum_topic_taken)"));
        final int from = sorm.indexOf("insert_pstmt_sql =\"insert into \"");
        final int to = sorm.indexOf("insert_pstmt = sqldb.prepareStatement(insert_pstmt_sql);", from);
        assertTrue(from > 0 && to > from);
        final Matcher names = Pattern.compile("\\+ \",?(\\w+)\"").matcher(sorm.substring(from, to));
        final List<String> inserted = new ArrayList<>();
        while (names.find())
        {
            inserted.add(names.group(1));
        }
        final int tail = inserted.indexOf("file_tail_sha256");
        assertTrue(tail > 0);
        assertEquals(List.of("file_tail_sha256", "forum_topic", "forum_topic_taken"),
                     inserted.subList(tail, tail + 3));
        final int place = tail + 2;
        assertTrue(sorm.contains("+ \",?" + place + "\""));
        assertTrue(sorm.contains("+ \",?" + (place + 1) + "\""));
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.9): after them the two columns of a whole, whole_first and
        // whole_index, in that order (GroupWholeBookTest), then begin_caption (GRP-37, GroupBeginCaptionTest), and
        // none more.
        assertFalse(sorm.contains("+ \",?" + (place + 5) + "\""));
        assertTrue(sorm.contains("insert_pstmt.setString(" + place + ", this.forum_topic);"));
        assertTrue(sorm.contains("insert_pstmt.setBoolean(" + (place + 1) + ", this.forum_topic_taken);"));
        // Each column the insert writes is one of the table that the steps make.
        assertTrue(columns(db, "GroupMessage").containsAll(inserted));
    }

    /** Rows of 3 groups as a phone keeps them, one in 3 of them in a topic, of 4 topics. */
    private void history()
    {
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        db.beginTransaction();
        try
        {
            for (int i = 0; i < 1_200; i++)
            {
                final ContentValues row = new ContentValues(required);
                row.put("group_identifier", String.format(Locale.ROOT, "%064x", 0xA100L + i % 3));
                row.put("tox_group_peer_pubkey", String.format(Locale.ROOT, "%064X", 0xB200L + i % 17));
                row.put("msg_id_hash", String.format(Locale.ROOT, "%064x", 0xC300L + i));
                row.put("direction", i % 5 == 0 ? 1 : 0);
                row.put("TRIFA_MESSAGE_TYPE", i % 7 == 0 ? 1 : 0);
                row.put("rcvd_timestamp", 1_765_000_000_000L + 1_500L * i);
                row.put("sent_timestamp", 1_765_000_000_000L + 1_500L * i - 300L);
                if (i % 3 == 0)
                {
                    row.put("forum_topic", String.format(Locale.ROOT, "%016x", 0x91afa260d5159ac0L + i % 4));
                }
                assertTrue(db.insert("GroupMessage", null, row) > 0);
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    private static GroupMessage groupSelect()
    {
        return TrifaToxService.orma.selectFromGroupMessage();
    }

    /**
     * The statements of the rows dated near a time: of ForumTopicPlaces, sent near it and received near it; of
     * GroupCaptionRows (task 50), the rows of a group sent in the 512 ms before a row of ours whose edit waits; of
     * HelperMessageDelete (MED-16), the rows of a group deleted here sent in its last 210 minutes, whose files stop.
     */
    private static List<String> near()
    {
        final List<String> near = new ArrayList<>();
        for (final Map.Entry<String, String> query : SormQueriesForTest.queriesOf("GroupMessage").entrySet())
        {
            if ((query.getValue().contains("ForumTopicPlaces.java:") && !query.getKey().contains(" id DESC "))
                || query.getValue().contains("GroupCaptionRows.java:")
                || (query.getValue().contains("HelperMessageDelete.java:") && query.getKey().contains(SENT_NEAR)))
            {
                near.add(query.getKey());
            }
        }
        assertEquals(near.toString(), 4, near.size());
        return near;
    }

    /**
     * As a reply is stored, the rows of its group dated near the time its head names are read by an index of the
     * time, the few rows of those seconds, never through index_group_identifier_on_GroupMessage, which would read
     * every row of the group (task 48): the ones sent by the new index, in their order, the ones received by the index
     * of the time of arrival, whose few rows alone are sorted. Without statistics and after ANALYZE, which knows groups
     * of hundreds of rows. KHANDAQ (task 50): so are the rows of the 512 ms before a row of ours whose edit waits,
     * whether it is a row of a caption (GroupCaptionRows), by the new index too. KHANDAQ (MED-16): and the rows of a
     * group deleted here sent in its last 210 minutes, whose files stop (HelperMessageDelete).
     */
    @Test
    public void the_rows_near_a_quoted_time_are_read_by_the_time_never_through_the_whole_group()
    {
        history();
        final List<String> near = near();
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            for (final String sql : near)
            {
                final String plan = AppSchemaForTest.plan(db, sql);
                final boolean sent = sql.contains(SENT_NEAR);
                final String search = sent ? "USING INDEX " + DATED
                                             + " \\(sent_timestamp>\\? AND sent_timestamp<\\?\\)"
                                           : "USING INDEX index_rcvd_timestamp_on_GroupMessage "
                                             + "\\(rcvd_timestamp>\\? AND rcvd_timestamp<\\?\\)"
                                             + " / USE TEMP B-TREE FOR ORDER BY";
                assertTrue(analyzed + ": " + sql + " -> " + plan, plan.matches(
                        "SEARCH (TABLE )?GroupMessage " + search));
            }
        }
    }

    /**
     * The rows sorm's query gives on {@code on}, by id, its values bound as OrmaDatabase binds them: from 400
     * (BINDVAR_OFFSET_WHERE) on, a number as a number and a text as a text.
     */
    private static List<Long> ids(final SQLiteDatabase on, final Object query)
    {
        final String sql = SormQueriesForTest.sql(query, "GroupMessage", false)
                .replaceFirst("SELECT \\* FROM \"GroupMessage\"", "SELECT id FROM \"GroupMessage\"");
        final List<?> vars = (List<?>) SormQueriesForTest.field(query, "bind_where_vars");
        final List<Long> ids = new ArrayList<>();
        try (Cursor c = on.rawQueryWithFactory((database, driver, name, program) -> {
            for (int i = 0; i < vars.size(); i++)
            {
                final Object value = SormQueriesForTest.field(vars.get(i), "value");
                if (value instanceof Number)
                {
                    program.bindLong(400 + i, ((Number) value).longValue());
                }
                else
                {
                    program.bindString(400 + i, (String) value);
                }
            }
            return new SQLiteCursor(driver, name, program);
        }, sql, null, null))
        {
            while (c.moveToNext())
            {
                ids.add(c.getLong(0));
            }
        }
        return ids;
    }

    /**
     * The rows dated near a time are those of the plain terms, group_identifierEq with sent_timestampBetween and with
     * rcvd_timestampBetween, both ends left out, with the new index and without it (a profile whose step has not run):
     * of the group alone, whose id is matched as it is, sent or received within the time, in the order of sending.
     */
    @Test
    public void the_rows_near_a_time_are_those_of_the_plain_terms_with_the_index_and_without_it()
    {
        history();
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        final long at = 1_765_000_000_000L + 1_500L * 600;
        // Rows at the edges: sent at the end and received within; received at the end; the id in capitals, another
        // group's; sent long before and received within; sent within and received long after.
        final Object[][] edges = {{GROUP, at - 5_001L, at - 4_000L}, {GROUP, at + 40_000L, at + 5_001L},
                                  {GROUP.toUpperCase(Locale.ROOT), at, at}, {GROUP, at - 900_000L, at + 2_000L},
                                  {GROUP, at + 1_000L, at + 60_000L}};
        for (final Object[] edge : edges)
        {
            final ContentValues row = new ContentValues(required);
            row.put("group_identifier", (String) edge[0]);
            row.put("sent_timestamp", (Long) edge[1]);
            row.put("rcvd_timestamp", (Long) edge[2]);
            assertTrue(db.insert("GroupMessage", null, row) > 0);
        }
        for (final boolean indexed : new boolean[]{true, false})
        {
            if (!indexed)
            {
                db.execSQL("DROP INDEX " + DATED);
            }
            for (final String group : new String[]{GROUP, GROUP.toUpperCase(Locale.ROOT),
                                                   String.format(Locale.ROOT, "%064x", 0xA102L)})
            {
                for (final long from : new long[]{at - 5_001L, at - 60_000L, at + 30_000L})
                {
                    final long to = from + 10_002L;
                    final List<Long> sent = ids(db, groupSelect().group_identifierDatedEq(group)
                            .sent_timestampDatedBetween(from, to).orderBySent_timestampAsc());
                    final List<Long> received = ids(db, groupSelect().group_identifierDatedEq(group)
                            .rcvd_timestampBetween(from, to).orderBySent_timestampAsc());
                    final String what = indexed + " " + group.substring(0, 6) + " " + (from - at);
                    assertEquals(what, ids(db, groupSelect().group_identifierEq(group).sent_timestampBetween(from, to)
                            .orderBySent_timestampAsc()), sent);
                    assertEquals(what, ids(db, groupSelect().group_identifierEq(group)
                            .rcvd_timestampBetween(from, to).orderBySent_timestampAsc()), received);
                    if (group.equals(GROUP) && (from == at - 5_001L))
                    {
                        // history() writes a row of the group every 4.5 s, sent 0.3 s before it comes: 3 of them
                        // each way; and of the edges, one sent within, two received within.
                        assertEquals(what + " " + sent, 4, sent.size());
                        assertEquals(what + " " + received, 5, received.size());
                        final LinkedHashSet<Long> both = new LinkedHashSet<>(sent);
                        both.addAll(received);
                        assertEquals(what, 6, both.size());
                    }
                }
            }
        }
    }

    /**
     * The index of the rows of topics serves what the list of the topics and a topic's messages read: the messages of
     * one topic of a group, the latest first, and the latest of each topic of a group, from those rows alone.
     */
    @Test
    public void the_rows_of_topics_are_read_by_their_index_alone()
    {
        history();
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            final String feed = AppSchemaForTest.plan(db, "SELECT * FROM GroupMessage WHERE group_identifier = ? AND "
                                                          + "forum_topic = ? ORDER BY sent_timestamp DESC LIMIT 50");
            assertTrue(analyzed + ": " + feed, feed.matches("SEARCH (TABLE )?GroupMessage USING INDEX " + INDEX
                                                            + " \\(group_identifier=\\? AND forum_topic=\\?\\)"));
            final String latest = AppSchemaForTest.plan(db, "SELECT forum_topic, max(sent_timestamp) FROM GroupMessage "
                                                            + "WHERE group_identifier = ? AND forum_topic IS NOT NULL "
                                                            + "GROUP BY forum_topic");
            assertTrue(analyzed + ": " + latest, latest.matches("SEARCH (TABLE )?GroupMessage USING COVERING INDEX "
                                                                + INDEX + " \\(group_identifier=\\?( AND [^/]*)?\\)"));
        }
    }

    /**
     * Task 48: as a profile opens (ForumTopicPlaces.readGroupsWithTopics), the groups a row of which stands in a topic
     * are read, each by one step of the index of the rows of topics, which holds those rows alone: one statement for
     * each such group and one more, whatever the rows of the groups; then the groups that hold a topic, in one
     * statement more. A group of another profile known before is forgotten. Without statistics and after ANALYZE.
     */
    @Test
    public void the_groups_with_topics_are_read_as_a_profile_opens_one_step_of_their_index_each()
    {
        history();
        final String second = String.format(Locale.ROOT, "%064x", 0xA101L);
        final String third = String.format(Locale.ROOT, "%064x", 0xA102L);
        db.execSQL("UPDATE GroupMessage SET forum_topic = '5e36ec6f20716a9c' WHERE group_identifier = ? "
                   + "AND id % 50 = 0", new Object[]{third});
        final String holding = String.format(Locale.ROOT, "%064x", 0xA103L);
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        db.execSQL("INSERT INTO ForumTopic (group_identifier, topic_id, named_at, title) VALUES (?, ?, 1798106400, ?)",
                   new Object[]{holding, "71ff5caae09d3612", "Lessons"});
        final String stale = String.format(Locale.ROOT, "%064x", 0xA1FFL);
        final Connection sqldb = OrmaDatabase.sqldb;
        final int[] statements = {0};
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> statements[0]++);
        try
        {
            ForumTopicPlaces.groupHasTopics(stale);
            ForumTopicPlaces.readGroupsWithTopics();
            assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
            assertFalse(ForumTopicPlaces.knowsTopicsOf(second));
            assertTrue(ForumTopicPlaces.knowsTopicsOf(third));
            assertTrue(ForumTopicPlaces.knowsTopicsOf(holding));
            assertTrue(ForumTopicPlaces.knowsTopicsOf(third.toUpperCase(Locale.ROOT)));
            assertFalse(ForumTopicPlaces.knowsTopicsOf(stale));
            // KHANDAQ (rule 42, 12.15): and the groups we left, read once.
            assertEquals(5, statements[0]);
        }
        finally
        {
            OrmaDatabase.sqldb = sqldb;
            ForumTopicPlaces.everythingGone();
        }
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            final String plan = AppSchemaForTest.plan(db, ForumTopicPlaces.NEXT_GROUP_WITH_TOPICS_SQL);
            assertTrue(analyzed + ": " + plan, plan.matches("SEARCH (TABLE )?GroupMessage USING COVERING INDEX "
                                                            + INDEX + " \\(group_identifier>\\?\\)"));
            // The groups that hold a topic: the primary key of the table of the topics held, no table read.
            final String held = AppSchemaForTest.plan(db, ForumTopicPlaces.GROUPS_HOLDING_TOPICS_SQL);
            assertTrue(analyzed + ": " + held, held.matches("SCAN (TABLE )?ForumTopic USING COVERING INDEX "
                                                            + "sqlite_autoindex_ForumTopic_1"));
        }
    }

    /**
     * Rule 42 (12.15): a group we left is read as no group with topics as a profile opens, as it was left: its rows in
     * topics and its row of the topics held count for nothing. The groups we left are read once.
     */
    @Test
    public void a_group_we_left_is_read_as_no_group_with_topics_as_a_profile_opens()
    {
        history();
        final String third = String.format(Locale.ROOT, "%064x", 0xA102L);
        db.execSQL("UPDATE GroupMessage SET forum_topic = '5e36ec6f20716a9c' WHERE group_identifier = ? "
                   + "AND id % 50 = 0", new Object[]{third});
        final String holding = String.format(Locale.ROOT, "%064x", 0xA103L);
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        db.execSQL("INSERT INTO ForumTopic (group_identifier, topic_id, named_at, title) VALUES (?, ?, 1798106400, ?)",
                   new Object[]{holding, "71ff5caae09d3612", "Lessons"});
        for (final String group : new String[]{GROUP, third, holding})
        {
            final ContentValues row = new ContentValues(AppSchemaForTest.required(db, "GroupDB"));
            row.put("group_identifier", group);
            row.put("group_we_left", GROUP.equals(group) ? 0 : 1);
            assertTrue(db.insert("GroupDB", null, row) != -1);
        }
        final Connection sqldb = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        try
        {
            ForumTopicPlaces.readGroupsWithTopics();
            assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
            assertFalse(ForumTopicPlaces.knowsTopicsOf(third));
            assertFalse(ForumTopicPlaces.knowsTopicsOf(holding));
        }
        finally
        {
            OrmaDatabase.sqldb = sqldb;
            ForumTopicPlaces.everythingGone();
        }
    }

    /** The latest rows of a group (ForumTopicPlaces) are read from its newest by its index, never sorted. */
    @Test
    public void the_latest_rows_of_a_group_are_read_from_the_newest_on()
    {
        history();
        final List<String> places = new ArrayList<>();
        for (final Map.Entry<String, String> query : SormQueriesForTest.queriesOf("GroupMessage").entrySet())
        {
            if (query.getValue().contains("ForumTopicPlaces.java:"))
            {
                places.add(query.getKey());
            }
        }
        // The latest rows, and the rows sent near a time and received near it.
        assertEquals(places.toString(), 3, places.size());
        String latest = null;
        for (final String sql : places)
        {
            if (sql.contains(" id DESC "))
            {
                latest = sql;
            }
        }
        assertTrue(places.toString(), latest != null);
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            final String plan = AppSchemaForTest.plan(db, latest);
            assertTrue(analyzed + ": " + plan, plan.startsWith("SEARCH "));
            assertTrue(analyzed + ": " + plan, plan.contains("INDEX index_group_identifier_on_GroupMessage"));
            assertFalse(analyzed + ": " + plan, plan.contains("TEMP B-TREE"));
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the newest rows of a topic, that the list of the group's
     * topics shows (ForumTopicScreens.newestOfTopic), are read by the index of the rows of topics, newest first, never
     * sorted: the one statement of the app with the plain term of a topic. Without statistics and after ANALYZE.
     * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): at three places: the first read, its read on past
     * members hidden here, and the newest ChatListMediaLine.LOOK for the line of an album
     * (ForumTopicScreens.placeLog).
     */
    @Test
    public void the_newest_rows_of_a_topic_are_read_by_their_index_newest_first()
    {
        history();
        final List<String> topics = new ArrayList<>();
        String sites = "";
        for (final Map.Entry<String, String> query : SormQueriesForTest.queriesOf("GroupMessage").entrySet())
        {
            if (query.getKey().contains(TOPIC_ROWS))
            {
                topics.add(query.getKey());
                sites = query.getValue();
            }
        }
        assertEquals(topics.toString(), 1, topics.size());
        assertTrue(sites, sites.matches("ForumTopicScreens\\.java:\\d+(, ForumTopicScreens\\.java:\\d+){2}"));
        final String newest = topics.get(0);
        assertTrue(newest, newest.contains(" order by  sent_timestamp DESC "));
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            final String plan = AppSchemaForTest.plan(db, newest);
            assertTrue(analyzed + ": " + plan, plan.matches("SEARCH (TABLE )?GroupMessage USING INDEX " + INDEX
                                                            + " \\(group_identifier=\\? AND forum_topic=\\?\\)"));
        }
    }

    @Test
    public void no_other_statement_of_GroupMessage_changes_its_plan_with_the_new_indexes()
    {
        history();
        final Map<String, String> queries = SormQueriesForTest.queriesOf("GroupMessage");
        assertTrue(queries.size() + " statements of GroupMessage", queries.size() >= 90);
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            final Map<String, String> with = new HashMap<>();
            for (final String sql : queries.keySet())
            {
                with.put(sql, AppSchemaForTest.plan(db, sql));
            }
            db.execSQL("DROP INDEX " + INDEX);
            db.execSQL("DROP INDEX " + DATED);
            final List<String> changed = new ArrayList<>();
            int sentNear = 0;
            int topicRows = 0;
            int unchanged = 0;
            for (final Map.Entry<String, String> query : queries.entrySet())
            {
                final String sql = query.getKey();
                if (sql.contains(SENT_NEAR))
                {
                    sentNear++; // the_rows_near_a_quoted_time_are_read_by_the_time_never_through_the_whole_group
                    continue;
                }
                if (sql.contains(TOPIC_ROWS))
                {
                    topicRows++; // the_newest_rows_of_a_topic_are_read_by_their_index_newest_first
                    continue;
                }
                final String plan = with.get(sql);
                final String without = AppSchemaForTest.plan(db, sql);
                if (!without.equals(plan) || plan.contains(INDEX) || plan.contains(DATED))
                {
                    changed.add(query.getValue() + ": " + sql + "\n    without: " + without + "\n    with:    "
                                + plan);
                    continue;
                }
                unchanged++;
            }
            assertEquals("analyzed " + analyzed + ", " + changed.size() + " changed:\n" + String.join("\n", changed),
                         0, changed.size());
            // ForumTopicPlaces' rows sent near a time, GroupCaptionRows' (task 50) and HelperMessageDelete's (MED-16).
            assertEquals(3, sentNear);
            assertEquals(1, topicRows);
            assertEquals(queries.size() - sentNear - topicRows, unchanged);
            takeStep(db);
        }
    }
}
