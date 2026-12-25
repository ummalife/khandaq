package com.zoffcc.applications.trifa;

import android.app.Application;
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

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 50): the JDBC connection of the tests (SqliteJdbcForTest) closes a result set with the statement that
 * made it, as JDBC's Statement.close does. sorm closes its statement after a read and never its result set
 * (GroupMessage.toList): through a connection that did not, each read left its cursor to the GC, which closes it on
 * the Finalizer thread, CursorWindow's native dispose with it, while a test runs the native SQLite on its own thread.
 * And a statement that writes reads the rows it changed with no cursor.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SqliteJdbcForTestCloseTest
{
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection connection;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    /** The cursors the database made by its own factory, as rawQuery makes them. */
    private final AtomicInteger cursorsOfTheDatabase = new AtomicInteger();

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"),
                                                 (database, driver, table, query) -> {
            cursorsOfTheDatabase.incrementAndGet();
            return new SQLiteCursor(driver, table, query);
        });
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        connection = SqliteJdbcForTest.connection(db, () -> {
        });
        OrmaDatabase.sqldb = connection;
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

    /** A result set is closed with the statement that made it: read then, it fails, as JDBC says. */
    @Test
    public void a_result_set_is_closed_with_its_statement() throws Exception
    {
        final PreparedStatement statement = connection.prepareStatement("SELECT 1");
        final ResultSet rows = statement.executeQuery();
        statement.close();
        try
        {
            rows.next();
            fail("a result set read after its statement was closed");
        }
        catch (SQLException expected)
        {
            // A result set closed, as JDBC has it.
        }
    }

    /** A statement run again closes the result set it made before, as JDBC has it, and its own at its close. */
    @Test
    public void a_statement_run_again_closes_the_result_set_it_made_before() throws Exception
    {
        final int before = SqliteJdbcForTest.openCursors();
        final PreparedStatement statement = connection.prepareStatement("SELECT 1");
        final ResultSet first = statement.executeQuery();
        final ResultSet second = statement.executeQuery();
        assertTrue("the result set made before", first.isClosed());
        assertEquals("cursors open with the statement run twice", before + 1, SqliteJdbcForTest.openCursors());
        assertTrue(second.next());
        statement.close();
        assertEquals("cursors open after the statement's close", before, SqliteJdbcForTest.openCursors());
    }

    /** A read of sorm, which closes its statement and never its result set, leaves no cursor open. */
    @Test
    public void a_read_of_sorm_leaves_no_cursor_open()
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = "6e".repeat(32);
        m.tox_group_peer_pubkey = "5E".repeat(32);
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = "Salam";
        m.sent_timestamp = 1_000L;
        m.rcvd_timestamp = 1_000L;
        m.message_id_tox = "0a000021";
        m.read = true;
        final long id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(id > 0);
        final int before = SqliteJdbcForTest.openCursors();
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        assertEquals(1, rows.size());
        assertEquals("cursors open after a read of sorm", before, SqliteJdbcForTest.openCursors());
    }

    /** A statement that writes, prepared or plain, gives the rows it changed and makes no cursor to read them. */
    @Test
    public void a_write_reads_its_changes_with_no_cursor() throws Exception
    {
        db.execSQL("CREATE TABLE t (x INTEGER)");
        db.execSQL("INSERT INTO t (x) VALUES (0), (0)");
        final int before = cursorsOfTheDatabase.get();
        final PreparedStatement prepared = connection.prepareStatement("UPDATE t SET x = 1");
        assertEquals("rows the prepared write changed", 2, prepared.executeUpdate());
        prepared.close();
        final Statement plain = connection.createStatement();
        assertEquals("rows the plain write changed", 2, plain.executeUpdate("UPDATE t SET x = 2"));
        plain.close();
        assertEquals("cursors of the database after two writes", before, cursorsOfTheDatabase.get());
    }
}
