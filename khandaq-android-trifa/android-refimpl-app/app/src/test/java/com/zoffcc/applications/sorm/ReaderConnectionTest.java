package com.zoffcc.applications.sorm;

import android.content.Context;
import android.preference.PreferenceManager;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.trifa.DbRekeyHelper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out"): the database's one connection made every read of the
 * main thread wait for any long write of another thread. In WAL a second connection, read only, reads while a write
 * runs: the reader, which toList(), count() and a SELECT of run_query_for_single_result() on the main thread take.
 * Here with JDBC objects of the test; DbReaderDeviceTest runs the real driver on a phone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReaderConnectionTest
{
    /** A JDBC object of a test: it closes, makes statements and answers each query with one value. */
    private static final class Fake implements InvocationHandler
    {
        final String name;
        final String answer;
        volatile boolean closed = false;
        final List<Fake> made = new CopyOnWriteArrayList<>();
        final List<String> asked = new CopyOnWriteArrayList<>();
        private int rows = 1;

        Fake(final String name, final String answer)
        {
            this.name = name;
            this.answer = answer;
        }

        Connection connection()
        {
            return (Connection) Proxy.newProxyInstance(Fake.class.getClassLoader(), new Class<?>[]{Connection.class},
                                                       this);
        }

        /** Every query asked of the statements this connection made. */
        int queries()
        {
            int n = 0;
            for (final Fake statement : made)
            {
                n += statement.asked.size();
            }
            return n;
        }

        @Override
        public Object invoke(final Object proxy, final Method method, final Object[] args) throws SQLException
        {
            switch (method.getName())
            {
                case "close":
                    closed = true;
                    for (final Fake statement : made)
                    {
                        statement.closed = true;
                    }
                    return null;
                case "isClosed":
                    return closed;
                case "prepareStatement":
                case "createStatement":
                {
                    if (closed)
                    {
                        throw new SQLException(name + " is closed");
                    }
                    final Fake statement = new Fake(name, answer);
                    made.add(statement);
                    if (args != null && args.length > 0)
                    {
                        statement.asked.add(String.valueOf(args[0]));
                    }
                    final Class<?> kind = method.getName().equals("prepareStatement") ? PreparedStatement.class :
                                          Statement.class;
                    return Proxy.newProxyInstance(Fake.class.getClassLoader(), new Class<?>[]{kind}, statement);
                }
                case "execute":
                    asked.add(String.valueOf(args[0]));
                    return false;
                case "executeQuery":
                    if (args != null && args.length > 0)
                    {
                        asked.add(String.valueOf(args[0]));
                    }
                    return Proxy.newProxyInstance(Fake.class.getClassLoader(), new Class<?>[]{ResultSet.class},
                                                  new Fake(name, answer));
                case "next":
                    return rows-- > 0;
                case "getObject":
                case "getString":
                    return answer;
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                case "toString":
                    return name;
                default:
                {
                    final Class<?> type = method.getReturnType();
                    if (type == boolean.class)
                    {
                        return false;
                    }
                    if (type == int.class || type == long.class)
                    {
                        return (type == int.class) ? (Object) 0 : (Object) 0L;
                    }
                    return null;
                }
            }
        }
    }

    private Connection sqldbBefore;
    private Callable<Connection> connectorBefore;
    private Fake writer;
    private Connection writing;
    private final AtomicInteger opened = new AtomicInteger();
    private Fake reader;
    private OrmaDatabase db;

    @Before
    public void open()
    {
        sqldbBefore = OrmaDatabase.sqldb;
        connectorBefore = OrmaDatabase.reader_connector;
        db = new OrmaDatabase("/no/such/main.db", "key", true);
        writer = new Fake("sqldb", "wal");
        writing = writer.connection();
        OrmaDatabase.sqldb = writing;
        reader = new Fake("reader", "from the reader");
        OrmaDatabase.reader_connector = () -> {
            opened.incrementAndGet();
            return reader.connection();
        };
    }

    @After
    public void close()
    {
        OrmaDatabase.close_reader();
        OrmaDatabase.sqldb = sqldbBefore;
        OrmaDatabase.reader_connector = connectorBefore;
        new OrmaDatabase("", "", false);
    }

    @Test(timeout = 20_000L)
    public void a_read_of_the_main_thread_takes_the_reader_and_any_other_takes_sqldb() throws Exception
    {
        openReader();
        assertTrue(OrmaDatabase.reader_open());
        // Read only, and waiting little for a busy answer.
        final List<String> setup = reader.made.get(0).asked;
        assertTrue(setup.toString(), setup.contains("PRAGMA query_only = 1;"));
        assertTrue(setup.toString(), setup.contains("PRAGMA busy_timeout = " + OrmaDatabase.READER_BUSY_MS + ";"));

        final int writes = writer.made.size();
        OrmaDatabase.prepare_read("SELECT * FROM Message").close();
        assertEquals("the main thread's read on sqldb", writes, writer.made.size());
        assertEquals("SELECT * FROM Message", last(reader).asked.get(0));

        final int reads = reader.made.size();
        offMain(() -> OrmaDatabase.prepare_read("SELECT * FROM GroupMessage").close());
        assertEquals("another thread's read on the reader", reads, reader.made.size());
        assertEquals("SELECT * FROM GroupMessage", last(writer).asked.get(0));
    }

    @Test(timeout = 20_000L)
    public void the_tables_read_on_the_reader_on_the_main_thread() throws Exception
    {
        openReader();
        final int writes = writer.made.size();
        final List<Message> rows = db.selectFromMessage().tox_friendpubkeyEq("C3").toList();
        assertEquals(1, rows.size());
        assertTrue(last(reader).asked.get(0), last(reader).asked.get(0).startsWith("SELECT"));
        assertTrue(last(reader).closed);
        db.selectFromGroupDB().count();
        assertTrue(last(reader).asked.get(0), last(reader).asked.get(0).contains("count(*)"));
        assertEquals("on sqldb", writes, writer.made.size());

        // Another thread's reads stay on sqldb.
        final int reads = reader.made.size();
        offMain(() -> db.selectFromMessage().tox_friendpubkeyEq("C3").toList());
        assertEquals(reads, reader.made.size());
        assertEquals(writes + 1, writer.made.size());
    }

    @Test(timeout = 20_000L)
    public void a_transfer_read_on_the_reader_does_not_wait_for_a_raw_statement() throws Exception
    {
        openReader();
        // A raw statement of another thread (run_multi_sql) holds the global write lock while it writes; at most
        // 3 s here, so a read that waits for it still ends.
        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final Thread raw = new Thread(() -> {
            OrmaDatabase.orma_global_writeLock.lock();
            try
            {
                held.countDown();
                release.await(3, TimeUnit.SECONDS);
            }
            catch (InterruptedException ignored)
            {
            }
            finally
            {
                OrmaDatabase.orma_global_writeLock.unlock();
            }
        }, "test-raw-write");
        raw.start();
        assertTrue(held.await(10, TimeUnit.SECONDS));
        final Thread beside;
        try
        {
            // MainActivity's resume of stalled transfers, on the main thread: read on the reader, with no wait.
            final long t0 = System.nanoTime();
            assertEquals(1, db.selectFromFiletransfer().directionEq(0).toList().size());
            db.selectFromFiletransfer().count();
            final long waited = (System.nanoTime() - t0) / 1_000_000L;
            assertTrue("the main thread's transfer read waited " + waited + " ms for a raw statement", waited < 1000L);
            assertTrue(last(reader).asked.get(0), last(reader).asked.get(0).contains("count(*)"));

            // Another thread's read is on sqldb and waits for the lock, as before.
            beside = new Thread(() -> db.selectFromFiletransfer().toList(), "test-beside");
            beside.start();
            beside.join(300L);
            assertTrue("a read of sqldb went past a raw statement's lock", beside.isAlive());
        }
        finally
        {
            release.countDown();
            raw.join(10_000L);
        }
        beside.join(10_000L);
        assertFalse(beside.isAlive());
    }

    @Test(timeout = 20_000L)
    public void a_select_of_the_main_thread_takes_the_reader_and_a_pragma_stays_on_sqldb() throws Exception
    {
        openReader();
        assertEquals("from the reader", OrmaDatabase.run_query_for_single_result("SELECT sqlite_version()"));
        final int writes = writer.queries();
        assertEquals("wal", OrmaDatabase.run_query_for_single_result("PRAGMA user_version"));
        assertEquals(writes + 1, writer.queries());
        // And a SELECT of another thread stays on sqldb.
        final String[] got = {null};
        offMain(() -> got[0] = OrmaDatabase.run_query_for_single_result("SELECT 1"));
        assertEquals("wal", got[0]);
    }

    @Test(timeout = 20_000L)
    public void a_statement_a_failed_read_left_open_is_closed_at_the_next_read() throws Exception
    {
        openReader();
        OrmaDatabase.prepare_read("SELECT * FROM FriendList");
        final Fake left = last(reader);
        assertFalse(left.closed);
        OrmaDatabase.prepare_read("SELECT * FROM GroupDB").close();
        assertTrue("its snapshot would hold the WAL", left.closed);
    }

    @Test(timeout = 20_000L)
    public void a_closed_reader_leaves_the_read_to_sqldb() throws Exception
    {
        openReader();
        reader.closed = true;
        final int writes = writer.made.size();
        OrmaDatabase.prepare_read("SELECT * FROM Message").close();
        assertEquals(writes + 1, writer.made.size());
    }

    @Test(timeout = 20_000L)
    public void the_shutdown_closes_the_reader_first() throws Exception
    {
        openReader();
        OrmaDatabase.shutdown();
        assertFalse(OrmaDatabase.reader_open());
        assertTrue(reader.closed);
        assertTrue(writer.closed);
        // A read after it no longer finds the reader.
        final int reads = reader.made.size();
        OrmaDatabase.sqldb = new Fake("next", "x").connection();
        OrmaDatabase.prepare_read("SELECT 1").close();
        assertEquals(reads, reader.made.size());
    }

    @Test(timeout = 20_000L)
    public void a_reader_opened_for_a_database_closed_since_is_closed_too() throws Exception
    {
        OrmaDatabase.close_reader();
        // An open begun before that close (an earlier generation) ends now.
        OrmaDatabase.open_reader(Long.MIN_VALUE);
        assertEquals(1, opened.get());
        assertFalse(OrmaDatabase.reader_open());
        assertTrue(reader.closed);
    }

    @Test(timeout = 20_000L)
    public void a_database_not_in_wal_has_no_reader() throws Exception
    {
        writer = new Fake("sqldb", "delete");
        OrmaDatabase.sqldb = writer.connection();
        OrmaDatabase.open_reader_later().join(10_000L);
        assertEquals("opened", 0, opened.get());
        assertFalse(OrmaDatabase.reader_open());

        // Nor one with WAL turned off.
        writer = new Fake("sqldb", "wal");
        OrmaDatabase.sqldb = writer.connection();
        new OrmaDatabase("/no/such/main.db", "key", false);
        OrmaDatabase.open_reader_later().join(10_000L);
        assertEquals("opened", 0, opened.get());
        assertFalse(OrmaDatabase.reader_open());
    }

    @Test(timeout = 20_000L)
    public void a_reader_that_does_not_open_leaves_every_read_to_sqldb() throws Exception
    {
        OrmaDatabase.reader_connector = () -> {
            throw new SQLException("file is not a database");
        };
        OrmaDatabase.open_reader_later().join(10_000L);
        assertFalse(OrmaDatabase.reader_open());
        final int writes = writer.made.size();
        OrmaDatabase.prepare_read("SELECT 1").close();
        assertEquals(writes + 1, writer.made.size());
    }

    @Test(timeout = 20_000L)
    public void a_rekey_closes_a_reader_left_open() throws Exception
    {
        openReader();
        final Context app = ApplicationProvider.getApplicationContext();
        PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean("DB_rekey_pending", true).commit();
        // No database is open in this process (TrifaToxService.orma is null in a test), so the rekey goes on; its
        // staging is unreadable here and it rolls back. Before it touches a file, a reader left open is closed.
        DbRekeyHelper.performPendingRekeyIfNeeded(app);
        assertFalse(OrmaDatabase.reader_open());
        assertTrue(reader.closed);
    }

    @Test
    public void a_backup_import_closes_its_database_and_so_its_reader() throws IOException
    {
        // AndroidBackupImport writes a restored profile through a database of its own, then shuts it down.
        final String importer = source("trifa/AndroidBackupImport.java");
        final int last = importer.lastIndexOf("finally");
        assertTrue(last > 0);
        assertTrue(importer.indexOf("OrmaDatabase.shutdown();", last) > last);
        // And shutdown() closes the reader before sqldb.
        final String orma = source("sorm/OrmaDatabase.java");
        final int shutdown = orma.indexOf("public static void shutdown()");
        assertTrue(orma.indexOf("close_reader();", shutdown) < orma.indexOf("sqldb.close();", shutdown));
    }

    @Test
    public void the_reader_opens_once_the_schema_is_final() throws IOException
    {
        // init() runs the migrations (the schema upgrade callbacks, then update_db) before it opens the reader.
        final String orma = source("sorm/OrmaDatabase.java");
        final int init = orma.indexOf("public static void init(final int db_schema_version)");
        final int end = orma.indexOf("\n    }\n", init);
        // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): in open_schema, taken out of init as it was
        final int migrated = orma.indexOf("open_schema();", init);
        final int opened = orma.indexOf("open_reader_later();", init);
        assertTrue(init > 0 && migrated > init && migrated < end);
        assertTrue("the reader opens before the migrations end", opened > migrated && opened < end);
        final int open = orma.indexOf("public static int open_schema()");
        final int written = orma.indexOf("current_db_schema_version = update_db(current_db_schema_version);", open);
        assertTrue(open > 0 && written > open && written < orma.indexOf("\n    }\n", open));
    }

    private static String source(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new IOException(name);
    }

    private void openReader() throws InterruptedException
    {
        OrmaDatabase.open_reader_later().join(10_000L);
        assertEquals(1, opened.get());
        assertTrue(OrmaDatabase.reader_open());
    }

    private static Fake last(final Fake connection)
    {
        assertFalse(connection.made.isEmpty());
        return connection.made.get(connection.made.size() - 1);
    }

    private interface Work
    {
        void run() throws Exception;
    }

    private static void offMain(final Work work) throws InterruptedException
    {
        final Throwable[] failed = {null};
        final Thread thread = new Thread(() -> {
            try
            {
                work.run();
            }
            catch (Throwable t)
            {
                failed[0] = t;
            }
        }, "test-worker");
        thread.start();
        thread.join(10_000L);
        assertFalse(thread.isAlive());
        assertSame(null, failed[0]);
    }
}
