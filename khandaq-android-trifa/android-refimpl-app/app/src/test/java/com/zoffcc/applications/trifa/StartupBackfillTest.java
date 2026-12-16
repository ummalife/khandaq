package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play, 0.2.100: run_multi_sql from TrifaToxService's start while the main thread missed its
 * input): the NULLs of old schema steps are made 0 or false once for each version of the schema, a slice of rows of
 * rowid at a time (StartupBackfill), on a database made by every step of the app's schema. No statement walks its
 * table; each holds the database's lock for at most a slice; the values that were there stay.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StartupBackfillTest
{
    private static final String SERVICE = "src/main/java/com/zoffcc/applications/trifa/TrifaToxService.java";
    private static final String MESSAGE = "src/main/java/com/zoffcc/applications/sorm/Message.java";
    private static final int MESSAGES = 4500;
    private static final int GROUP_MESSAGES = 2100;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection before;
    private TestDatabase fills;

    /**
     * The fills on the test's database through the app's own reads and writes (StartupBackfill.ORMA, OrmaDatabase over
     * it): each statement kept, the version done in memory, and a table that fails when a test says so.
     */
    private static final class TestDatabase implements StartupBackfill.Database
    {
        final List<String> ran = new ArrayList<>();
        String done = null;
        String failsToFill = null;
        String failsToRead = null;

        @Override
        public String done()
        {
            return done;
        }

        @Override
        public void markDone(final String schemaVersion)
        {
            done = schemaVersion;
        }

        @Override
        public Long maxRowid(final String table)
        {
            return table.equals(failsToRead) ? null : StartupBackfill.ORMA.maxRowid(table);
        }

        @Override
        public boolean run(final String sql)
        {
            ran.add(sql);
            return !sql.startsWith("UPDATE " + failsToFill + " ") && StartupBackfill.ORMA.run(sql);
        }
    }

    @Before
    public void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        before = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        fills = new TestDatabase();
    }

    @After
    public void close()
    {
        OrmaDatabase.sqldb = before;
        db.close();
    }

    /** Rows as old schema steps left them: some NULLs, and values of every kind beside them. */
    private void history()
    {
        db.beginTransaction();
        try
        {
            for (int i = 1; i <= MESSAGES; i++)
            {
                final ContentValues m = AppSchemaForTest.required(db, "Message");
                m.put("tox_friendpubkey", String.format("%064X", i % 7));
                m.put("direction", i % 2);
                m.put("text", "hello " + i);
                if (i % 3 == 0)
                {
                    m.putNull("sent_push");
                }
                else
                {
                    m.put("sent_push", i % 2);
                }
                if (i % 5 == 0)
                {
                    m.putNull("filetransfer_kind");
                }
                else
                {
                    m.put("filetransfer_kind", 2);
                }
                assertTrue(db.insert("Message", null, m) > 0);
            }
            for (int i = 1; i <= GROUP_MESSAGES; i++)
            {
                final ContentValues g = AppSchemaForTest.required(db, "GroupMessage");
                g.put("group_identifier", "ab".repeat(32));
                g.put("text", "group " + i);
                g.put("TRIFA_SYNC_TYPE", i % 4 == 0 ? null : 3);
                g.put("tox_group_peer_pubkey_syncer_01_sent_timestamp", i % 2 == 0 ? null : 777L);
                g.put("tox_group_peer_pubkey_syncer_02_sent_timestamp", i % 3 == 0 ? null : 778L);
                g.put("tox_group_peer_pubkey_syncer_03_sent_timestamp", i % 5 == 0 ? null : 779L);
                assertTrue(db.insert("GroupMessage", null, g) > 0);
            }
            for (int i = 1; i <= 10; i++)
            {
                final ContentValues c = AppSchemaForTest.required(db, "ConferenceMessage");
                if (i % 2 == 0)
                {
                    c.putNull("was_synced");
                }
                else
                {
                    c.put("was_synced", true);
                }
                assertTrue(db.insert("ConferenceMessage", null, c) > 0);
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    private long count(final String sql)
    {
        return AppSchemaForTest.number(db, sql);
    }

    @Test
    public void the_nulls_become_0_or_false_and_every_other_value_stays()
    {
        history();
        assertEquals(MESSAGES / 3, count("SELECT count(*) FROM Message WHERE sent_push IS NULL"));

        assertTrue(StartupBackfill.runOnce(fills, AppSchemaForTest.version()) > 0);

        for (final StartupBackfill.Fill fill : StartupBackfill.FILLS)
        {
            assertEquals(fill.table + "." + fill.column, 0,
                         count("SELECT count(*) FROM " + fill.table + " WHERE " + fill.column + " IS NULL"));
        }
        // NULL became 0; a 1 stayed a 1 and a 0 a 0.
        assertEquals(MESSAGES / 3 + (MESSAGES - MESSAGES / 3) / 2,
                     count("SELECT count(*) FROM Message WHERE sent_push = 0"));
        assertEquals((MESSAGES - MESSAGES / 3) - (MESSAGES - MESSAGES / 3) / 2,
                     count("SELECT count(*) FROM Message WHERE sent_push = 1"));
        assertEquals(MESSAGES / 5, count("SELECT count(*) FROM Message WHERE filetransfer_kind = 0"));
        assertEquals(MESSAGES - MESSAGES / 5, count("SELECT count(*) FROM Message WHERE filetransfer_kind = 2"));
        assertEquals(GROUP_MESSAGES / 4, count("SELECT count(*) FROM GroupMessage WHERE TRIFA_SYNC_TYPE = 0"));
        assertEquals(GROUP_MESSAGES - GROUP_MESSAGES / 4,
                     count("SELECT count(*) FROM GroupMessage WHERE TRIFA_SYNC_TYPE = 3"));
        assertEquals(GROUP_MESSAGES / 2, count("SELECT count(*) FROM GroupMessage WHERE "
                                               + "tox_group_peer_pubkey_syncer_01_sent_timestamp = 777"));
        assertEquals(GROUP_MESSAGES - GROUP_MESSAGES / 3, count("SELECT count(*) FROM GroupMessage WHERE "
                                               + "tox_group_peer_pubkey_syncer_02_sent_timestamp = 778"));
        assertEquals(GROUP_MESSAGES - GROUP_MESSAGES / 5, count("SELECT count(*) FROM GroupMessage WHERE "
                                               + "tox_group_peer_pubkey_syncer_03_sent_timestamp = 779"));
        assertEquals(5, count("SELECT count(*) FROM ConferenceMessage WHERE was_synced = 0"));
        assertEquals(5, count("SELECT count(*) FROM ConferenceMessage WHERE was_synced = 1"));
        // Nothing else of a row moved.
        assertEquals(MESSAGES, count("SELECT count(*) FROM Message WHERE text = 'hello ' || id"));
    }

    @Test
    public void no_statement_walks_its_table_and_none_holds_the_lock_for_more_than_a_slice()
    {
        history();
        StartupBackfill.runOnce(fills, AppSchemaForTest.version());

        final Pattern range = Pattern.compile("rowid>(\\d+) AND rowid<=(\\d+)");
        int ofMessage = 0;
        for (final String sql : fills.ran)
        {
            final String plan = AppSchemaForTest.plan(db, sql);
            // The start's statements walked Message by sent_push and filetransfer_kind: SCAN Message.
            assertFalse(sql + " -> " + plan, plan.contains("SCAN"));
            final Matcher bounds = range.matcher(sql);
            assertTrue(sql, bounds.find());
            final long after = Long.parseLong(bounds.group(1));
            final long upTo = Long.parseLong(bounds.group(2));
            assertTrue(sql, upTo - after <= StartupBackfill.SLICE_ROWS);
            if (sql.startsWith("UPDATE Message "))
            {
                ofMessage++;
            }
        }
        // Two fills of Message, each over its rows in slices: 4500 rows of rowid, three slices.
        assertEquals(2 * ((MESSAGES + StartupBackfill.SLICE_ROWS - 1) / StartupBackfill.SLICE_ROWS), ofMessage);
    }

    @Test
    public void a_version_of_the_schema_has_its_fills_once_and_the_next_has_them_again()
    {
        history();
        final int version = AppSchemaForTest.version();
        assertTrue(StartupBackfill.runOnce(fills, version) > 0);
        assertEquals(String.valueOf(version), fills.done);

        // The next start of the same version: not one statement.
        fills.ran.clear();
        assertEquals(0, StartupBackfill.runOnce(fills, version));
        assertTrue(fills.ran.isEmpty());

        // A step of the next version leaves a NULL: its first start makes it 0.
        db.execSQL("UPDATE Message SET sent_push = NULL WHERE rowid = 4321");
        assertTrue(StartupBackfill.runOnce(fills, version + 1) > 0);
        assertEquals(0, count("SELECT count(*) FROM Message WHERE sent_push IS NULL"));
        assertEquals(String.valueOf(version + 1), fills.done);
    }

    /** As each fill was in its own try in the start: one that fails leaves the others to run, and keeps no version. */
    @Test
    public void a_fill_that_fails_leaves_the_others_and_keeps_no_version()
    {
        history();
        final int version = AppSchemaForTest.version();
        // The first fill of all, of a table that has rows.
        fills.failsToFill = "ConferenceMessage";
        assertTrue(StartupBackfill.runOnce(fills, version) > 0);
        assertEquals(5, count("SELECT count(*) FROM ConferenceMessage WHERE was_synced IS NULL"));
        for (final StartupBackfill.Fill fill : StartupBackfill.FILLS)
        {
            if (!fill.table.equals("ConferenceMessage"))
            {
                assertEquals(fill.column, 0,
                             count("SELECT count(*) FROM " + fill.table + " WHERE " + fill.column + " IS NULL"));
            }
        }
        assertNull(fills.done);

        // The next start runs them again, and keeps the version once all ran.
        fills.failsToFill = null;
        assertTrue(StartupBackfill.runOnce(fills, version) > 0);
        assertEquals(0, count("SELECT count(*) FROM ConferenceMessage WHERE was_synced IS NULL"));
        assertEquals(String.valueOf(version), fills.done);
    }

    @Test
    public void a_table_whose_rows_were_not_read_is_not_filled_and_keeps_no_version()
    {
        history();
        fills.failsToRead = "Message";
        StartupBackfill.runOnce(fills, AppSchemaForTest.version());
        assertEquals(MESSAGES / 3, count("SELECT count(*) FROM Message WHERE sent_push IS NULL"));
        assertEquals(0, count("SELECT count(*) FROM GroupMessage WHERE TRIFA_SYNC_TYPE IS NULL"));
        assertNull(fills.done);
    }

    /** The profile's database says a table with no rows (0) apart from one it could not read (null), and a failure. */
    @Test
    public void the_profile_database_tells_a_failure_from_a_table_with_no_rows()
    {
        history();
        assertEquals(Long.valueOf(0L), StartupBackfill.ORMA.maxRowid("GroupDB"));
        assertEquals(Long.valueOf(MESSAGES), StartupBackfill.ORMA.maxRowid("Message"));
        assertNull(StartupBackfill.ORMA.maxRowid("NoSuchTable"));
        assertTrue(StartupBackfill.ORMA.run(StartupBackfill.sliceSql(StartupBackfill.FILLS.get(2), 0, 10)));
        assertFalse(StartupBackfill.ORMA.run("UPDATE NoSuchTable SET a=0 WHERE rowid>0 AND rowid<=10"));

        // A profile without one of the tables: the others are filled, the version is not kept.
        db.execSQL("DROP TABLE ConferenceMessage");
        StartupBackfill.runOnce(fills, AppSchemaForTest.version());
        assertEquals(0, count("SELECT count(*) FROM Message WHERE sent_push IS NULL"));
        assertNull(fills.done);
    }

    @Test
    public void a_new_profile_runs_no_statement_and_keeps_its_version()
    {
        assertEquals(0, StartupBackfill.runOnce(fills, AppSchemaForTest.version()));
        assertTrue(fills.ran.isEmpty());
        assertEquals(String.valueOf(AppSchemaForTest.version()), fills.done);
    }

    @Test
    public void the_start_fills_through_it_and_runs_no_fill_of_its_own()
    {
        final String service = BubbleTokens.read(SERVICE);
        assertTrue(service.contains("StartupBackfill.runOnce(StartupBackfill.ORMA,\n"));
        assertTrue(service.contains("MainActivity.ORMA_CURRENT_DB_SCHEMA_VERSION);"));
        // Not one statement over a whole table by a column IS NULL is left in the service.
        assertFalse(Pattern.compile("(?i)run_multi_sql\\([^;]*\\bis NULL").matcher(service).find());
        // The fills are the start's own, every one of them.
        final List<String> columns = new ArrayList<>();
        for (final StartupBackfill.Fill fill : StartupBackfill.FILLS)
        {
            columns.add(fill.table + "." + fill.column);
        }
        assertEquals(List.of("ConferenceMessage.was_synced", "GroupDB.group_we_left", "Message.sent_push",
                             "FriendList.msgv3_capability", "Message.filetransfer_kind", "GroupMessage.TRIFA_SYNC_TYPE",
                             "GroupMessage.tox_group_peer_pubkey_syncer_01_sent_timestamp",
                             "GroupMessage.tox_group_peer_pubkey_syncer_02_sent_timestamp",
                             "GroupMessage.tox_group_peer_pubkey_syncer_03_sent_timestamp"), columns);
        // The fills come before the repair of a restore, as they did.
        assertTrue(service.indexOf("StartupBackfill.runOnce(") < service.indexOf(
                "AndroidBackupImport.repairRestoredTextsOnce()"));
    }

    /**
     * Once a version had its fills no new NULL comes in these two columns, and one that did would read as 0: every
     * insert writes both, a read takes them with getInt (JDBC: NULL is 0), and no query of the app filters on them.
     */
    @Test
    public void a_null_of_sent_push_or_filetransfer_kind_would_read_as_0_and_none_is_written()
    {
        final String sorm = BubbleTokens.read(MESSAGE);
        assertTrue(sorm.contains("insert_pstmt.setInt(28, this.sent_push);"));
        assertTrue(sorm.contains("insert_pstmt.setInt(29, this.filetransfer_kind);"));
        assertTrue(sorm.contains("out.sent_push = rs.getInt(\"sent_push\");"));
        assertTrue(sorm.contains("out.filetransfer_kind = rs.getInt(\"filetransfer_kind\");"));
        final Pattern filter = Pattern.compile("\\.(sent_push|filetransfer_kind)(Eq|NotEq|Lt|Le|Gt|Ge|Between|IsNull"
                                               + "|IsNotNull)\\(");
        // In a string of SQL: an insert into Message, or a condition or a change of one of the two.
        final Pattern raw = Pattern.compile("(?i)\"[^\"\\n]*(insert\\s+into\\s+(\\\\\")?message\\b"
                                            + "|\\b(sent_push|filetransfer_kind)\\s*(=|<|>|is\\b|in\\b))");
        final File dir = new File(new File(SERVICE).getParentFile().isDirectory() ? "src/main/java"
                                                                                   : "app/src/main/java");
        final List<String> found = new ArrayList<>();
        scan(dir, filter, raw, found);
        assertTrue(found.toString(), found.isEmpty());
    }

    private static void scan(final File dir, final Pattern filter, final Pattern raw, final List<String> found)
    {
        final File[] files = dir.listFiles();
        if (files == null)
        {
            return;
        }
        for (final File file : files)
        {
            if (file.isDirectory())
            {
                scan(file, filter, raw, found);
                continue;
            }
            if (!file.getName().endsWith(".java") || file.getName().equals("Message.java")
                || file.getName().equals("StartupBackfill.java"))
            {
                continue;
            }
            final String text = BubbleTokens.read(file.getPath());
            if (filter.matcher(text).find())
            {
                found.add(file.getName() + ": a query filters on the column");
            }
            // A raw statement on them, outside the schema's own steps (MainActivity: the tables' rebuilds).
            if (!file.getName().equals("MainActivity.java") && raw.matcher(text).find())
            {
                found.add(file.getName() + ": raw SQL on the column");
            }
        }
    }
}
