package com.zoffcc.applications.trifa;

import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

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
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 50): a read of sorm that fails after its query was made closes its statement, and with it the result
 * set the statement made (SqliteJdbcForTest, as JDBC's Statement.close). toList and count caught the error and closed
 * the statement only after a read that went through: the statement of a read that failed stayed open, its result set
 * with it, until the GC took it, or on the reader of the main thread until its next read
 * (OrmaDatabase.close_left_reads). Each table here is a view that fails at the first step of a read, as SQLite fails at
 * a step on an error of the disk or of a page.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SormFailedReadTest
{
    /** The tables of sorm, each read by OrmaDatabase.selectFrom<table>() and its toList and count. */
    private static final List<String> TABLES = Arrays.asList(
            "BootstrapNodeEntryDB", "ConferenceDB", "ConferenceMessage", "ConferencePeerCacheDB", "FileDB",
            "Filetransfer", "FriendList", "GroupDB", "GroupMessage", "GroupPeerDB", "Message", "RelayListDB",
            "TRIFADatabaseGlobalsNew");

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        for (final String table : TABLES)
        {
            // A row, and under the table's name a view whose first step fails: abs() of the least integer overflows.
            db.execSQL("CREATE TABLE \"" + table + "_rows\" (id INTEGER)");
            db.execSQL("INSERT INTO \"" + table + "_rows\" (id) VALUES (1)");
            db.execSQL("CREATE VIEW \"" + table + "\" AS SELECT * FROM \"" + table + "_rows\""
                       + " WHERE abs(-9223372036854775807 - 1) > 0");
        }
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        // sorm builds the statements; they run on the test's database.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
    }

    @After
    public void tearDown()
    {
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        if (db != null)
        {
            db.close();
        }
    }

    /** A read of each table, of its rows or of their count, fails at its first step, once its query was made. */
    @Test
    public void a_read_of_each_table_fails_at_its_first_step()
    {
        for (final String table : TABLES)
        {
            for (final String sql : Arrays.asList("SELECT * FROM \"" + table + "\" where 1=1",
                                                  "SELECT count(*) as count FROM " + table + " where 1=1"))
            {
                // The query is made with no error; its first step fails, integer overflow.
                final Cursor rows = db.rawQuery(sql, null);
                try
                {
                    rows.moveToNext();
                    fail("a read with no error: " + sql);
                }
                catch (SQLiteException expected)
                {
                    // As a read of sorm meets it: after its query was made.
                }
                finally
                {
                    rows.close();
                }
            }
        }
    }

    /** A toList that fails closes its statement: no table leaves a cursor open. */
    @Test
    public void a_list_that_fails_closes_its_statement() throws Exception
    {
        assertEquals("the tables whose toList left a cursor open", new ArrayList<String>(), leftOpen("toList"));
    }

    /** A count that fails closes its statement: no table leaves a cursor open. */
    @Test
    public void a_count_that_fails_closes_its_statement() throws Exception
    {
        assertEquals("the tables whose count left a cursor open", new ArrayList<String>(), leftOpen("count"));
    }

    /** The tables whose read by {@code read} (toList or count) left a cursor of the connection open. */
    private static List<String> leftOpen(final String read) throws Exception
    {
        final List<String> open = new ArrayList<>();
        for (final String table : TABLES)
        {
            final Object select = OrmaDatabase.class.getMethod("selectFrom" + table).invoke(TrifaToxService.orma);
            final int before = SqliteJdbcForTest.openCursors();
            select.getClass().getMethod(read).invoke(select);
            if (SqliteJdbcForTest.openCursors() != before)
            {
                open.add(table);
            }
        }
        return open;
    }
}
