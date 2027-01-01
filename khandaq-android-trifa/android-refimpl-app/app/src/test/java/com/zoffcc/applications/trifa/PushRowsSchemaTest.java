package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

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
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 57, NOT-06): schema step 10267 (MainActivity) on a database made by every step of the app's schema: the
 * column of a row from a push (Message.push_row), 0 on every row of before, and its index, which holds only the rows
 * from a push. sorm writes, reads and sets the column; the rows from a push are read by the index alone (PushRows
 * reads them as each text comes), without statistics and after ANALYZE; no other statement of Message in the app
 * changes its plan with the index. The SQLite of Android (NATIVE), as UnreadIndexTest: Robolectric's LEGACY one makes
 * no index on an expression.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class PushRowsSchemaTest
{
    private static final int STEP = 10267;
    private static final String INDEX = "index_push_row_on_Message";
    /** The term of Message.push_rowWaiting, as sorm writes it. */
    private static final String WAITING = "push_row + 0>0";
    private static final String PERSON = "5E".repeat(32);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection connectionBefore;

    @Before
    public void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        ormaBefore = TrifaToxService.orma;
        connectionBefore = OrmaDatabase.sqldb;
        // Only the query objects are wanted, but for the test of sorm's own reads and writes (sormKeepsIt).
        TrifaToxService.orma = new OrmaDatabase("", "", false);
    }

    @After
    public void close()
    {
        TrifaToxService.orma = ormaBefore;
        OrmaDatabase.sqldb = connectionBefore;
        if (db != null)
        {
            db.close();
        }
    }

    @Test
    public void the_step_adds_the_column_and_its_index_and_nothing_else()
    {
        assertTrue(AppSchemaForTest.version() >= STEP);
        assertEquals(List.of("ALTER TABLE Message ADD COLUMN push_row INTEGER NOT NULL DEFAULT 0",
                             "CREATE INDEX IF NOT EXISTS `" + INDEX + "` ON `Message` (push_row + 0, `tox_friendpubkey`)"
                             + " WHERE push_row + 0 > 0"), AppSchemaForTest.steps().get(STEP));
        assertEquals(1L, AppSchemaForTest.number(db, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = ?",
                                                 INDEX));
        boolean column = false;
        try (Cursor c = db.rawQuery("PRAGMA table_info(Message)", null))
        {
            while (c.moveToNext())
            {
                if ("push_row".equals(c.getString(c.getColumnIndexOrThrow("name"))))
                {
                    column = true;
                    assertEquals("INTEGER", c.getString(c.getColumnIndexOrThrow("type")));
                    assertEquals(1, c.getInt(c.getColumnIndexOrThrow("notnull")));
                    assertEquals("0", c.getString(c.getColumnIndexOrThrow("dflt_value")));
                }
            }
        }
        assertTrue(column);
        // The index made again makes nothing more.
        db.execSQL(AppSchemaForTest.steps().get(STEP).get(1));
        assertEquals(1L, AppSchemaForTest.number(db, "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name"
                                                     + " LIKE 'index_push_row_%'"));
    }

    @Test
    public void a_profile_of_the_step_before_keeps_its_rows_and_none_of_them_is_from_a_push()
    {
        final SQLiteDatabase old = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "old.db"), null);
        try
        {
            AppSchemaForTest.create(old, STEP - 1);
            history(old, 50, 0);
            final long rows = AppSchemaForTest.number(old, "SELECT count(*) FROM Message");
            for (final String statement : AppSchemaForTest.steps().get(STEP))
            {
                old.execSQL(statement);
            }
            assertEquals(rows, AppSchemaForTest.number(old, "SELECT count(*) FROM Message"));
            assertEquals(rows, AppSchemaForTest.number(old, "SELECT count(*) FROM Message WHERE push_row = 0"
                                                            + " AND typeof(push_row) = 'integer'"));
            assertEquals(0L, AppSchemaForTest.number(old, "SELECT count(*) FROM Message WHERE " + WAITING));
        }
        finally
        {
            old.close();
        }
    }

    @Test
    public void sorm_writes_reads_and_sets_the_column()
    {
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        final Message plain = text("Peace", PushRows.NONE);
        final long plainId = TrifaToxService.orma.insertIntoMessage(plain);
        final Message fromPush = text("See you at six", PushRows.CUT);
        final long id = TrifaToxService.orma.insertIntoMessage(fromPush);
        assertTrue(plainId > 0 && id > plainId);

        final List<Message> waiting = TrifaToxService.orma.selectFromMessage().push_rowWaiting().toList();
        assertEquals(1, waiting.size());
        assertEquals(id, waiting.get(0).id);
        assertEquals(PushRows.CUT, waiting.get(0).push_row);
        assertTrue(waiting.get(0).toString().endsWith(", push_row=" + PushRows.CUT));
        assertEquals(PushRows.NONE, TrifaToxService.orma.selectFromMessage().idEq(plainId).toList().get(0).push_row);

        TrifaToxService.orma.updateMessage().idEq(id).push_row(PushRows.NONE).execute();
        assertTrue(TrifaToxService.orma.selectFromMessage().push_rowWaiting().toList().isEmpty());
        assertEquals(2, TrifaToxService.orma.selectFromMessage().push_rowEq(PushRows.NONE).toList().size());
        assertEquals(0, TrifaToxService.orma.selectFromMessage().push_rowNotEq(PushRows.NONE).toList().size());
    }

    @Test
    public void the_rows_from_a_push_are_read_by_their_index_alone()
    {
        history(db, 600, 3);
        final String sql = SormQueriesForTest.sql(TrifaToxService.orma.selectFromMessage().push_rowWaiting(), "Message",
                                                  false);
        assertTrue(sql, sql.contains(WAITING));
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            final String plan = AppSchemaForTest.plan(db, sql);
            assertTrue(analyzed + ": " + plan, plan.contains("INDEX " + INDEX));
            assertEquals(3L, AppSchemaForTest.number(db, sql.replaceFirst("SELECT \\* FROM", "SELECT count(*) FROM")));
        }
        // Each read of them in the app's sources is this statement.
        int reads = 0;
        for (final Map.Entry<String, String> query : SormQueriesForTest.queriesOf("Message").entrySet())
        {
            if (query.getKey().contains(WAITING))
            {
                assertEquals(query.getValue(), sql, query.getKey());
                assertTrue(query.getValue(), query.getValue().startsWith("PushRows.java:"));
                reads++;
            }
        }
        assertEquals(1, reads);
    }

    @Test
    public void no_other_statement_of_a_chat_takes_the_index()
    {
        history(db, 600, 3);
        final Map<String, String> queries = SormQueriesForTest.queriesOf("Message");
        assertTrue(queries.size() + " statements of Message", queries.size() >= 100);
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL(AppSchemaForTest.steps().get(STEP).get(1));
                db.execSQL("ANALYZE");
            }
            final Map<String, String> with = new HashMap<>();
            for (final String sql : queries.keySet())
            {
                with.put(sql, AppSchemaForTest.plan(db, sql));
            }
            db.execSQL("DROP INDEX " + INDEX);
            final List<String> changed = new ArrayList<>();
            int others = 0;
            for (final Map.Entry<String, String> query : queries.entrySet())
            {
                final String sql = query.getKey();
                if (sql.contains(WAITING))
                {
                    continue; // the_rows_from_a_push_are_read_by_their_index_alone
                }
                others++;
                final String plan = with.get(sql);
                final String without = AppSchemaForTest.plan(db, sql);
                if (!without.equals(plan) || plan.contains(INDEX))
                {
                    changed.add(query.getValue() + ": " + sql + "\n    without: " + without + "\n    with:    " + plan);
                }
            }
            assertTrue(others > 100);
            assertEquals("analyzed " + analyzed + ", " + changed.size() + " changed:\n" + String.join("\n", changed), 0,
                         changed.size());
        }
    }

    // ---- rows ----

    /** {@code rows} rows of three chats, a file among every 7, one in 5 ours; the last {@code fromPush} from a push. */
    private static void history(final SQLiteDatabase into, final int rows, final int fromPush)
    {
        final ContentValues required = AppSchemaForTest.required(into, "Message");
        final boolean hasColumn = AppSchemaForTest.number(into, "SELECT count(*) FROM pragma_table_info('Message')"
                                                                + " WHERE name = 'push_row'") == 1L;
        into.beginTransaction();
        try
        {
            for (int i = 0; i < rows; i++)
            {
                final ContentValues row = new ContentValues(required);
                final long time = 1_798_000_000_000L + 1_500L * i;
                row.put("tox_friendpubkey", String.format(Locale.ROOT, "%064X", 0xD400L + i % 3));
                row.put("msg_idv3_hash", String.format(Locale.ROOT, "%064X", 0xE500L + i));
                row.put("direction", i % 5 == 0 ? 1 : 0);
                row.put("TRIFA_MESSAGE_TYPE", i % 7 == 0 ? 1 : 0);
                row.put("is_new", 0);
                row.put("rcvd_timestamp", time);
                row.put("sent_timestamp", time - 300L);
                if (hasColumn)
                {
                    row.put("push_row", (i >= rows - fromPush) ? PushRows.WHOLE : PushRows.NONE);
                }
                assertTrue(into.insert("Message", null, row) > 0);
            }
            into.setTransactionSuccessful();
        }
        finally
        {
            into.endTransaction();
        }
        assertFalse(fromPush > 0 && !hasColumn);
    }

    private static Message text(final String words, final int pushRow)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON;
        m.direction = 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.read = false;
        m.is_new = true;
        m.message_id = -1;
        m.text = words;
        m.sent_timestamp = 1_798_761_600_000L;
        m.rcvd_timestamp = 1_798_761_630_000L;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        m.push_row = pushRow;
        return m;
    }
}
