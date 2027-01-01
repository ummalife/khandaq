package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.database.Cursor;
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
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (Q9, 22.12.2026; docs/DESIGN-start-without-screen.md sections 6 and 11): the schema steps after 10242 on an
 * SQLite file, made as AppSchemaForTest makes it and with two rows in every table, cut short and run again by the next
 * start (the file closed and opened again): the same schema and the same rows as a start that was not cut, every time.
 * OrmaDatabase.run_schema_steps runs each step in a transaction with its version, so a start is cut after a step that
 * went through, or in a step that failed, which leaves the database and its version as the step before left them. The
 * old way ran each statement by itself and wrote the version at the end: a kill left steps done under the old version,
 * which the next start runs again. A step that fails at every start holds the steps after it for two starts; the third
 * runs it the old way, and the rest in transactions again.
 *
 * <p>The SQLite of Android (NATIVE): Robolectric's LEGACY one, its default on Windows, makes no index on an
 * expression, and step 10256 makes one.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class OpenCutShortTest
{
    private static final String ORMA = "src/main/java/com/zoffcc/applications/sorm/OrmaDatabase.java";
    /** The schema of the first public Khandaq: no profile of Khandaq is older. */
    private static final int FIRST = 10242;
    /** A step of before Khandaq that rebuilds a table, GroupMessage: a copy, a drop, a rename, the indexes. */
    private static final int REBUILD = 10241;
    /** A step of one statement, which no step after it needs: a column of GroupMessage, written_timestamp. */
    private static final int BROKEN = 10253;
    /** Where OrmaDatabase counts the starts in a row that failed one step. */
    private static final String COUNT = "orma_schema_failed_step";
    private static final Consumer<String> NOTHING = sql -> {
    };

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final List<SQLiteDatabase> opened = new ArrayList<>();
    private Connection sqldbBefore;
    private int last;
    private File base;
    private int starts;

    @Before
    public void setUp()
    {
        sqldbBefore = OrmaDatabase.sqldb;
        OrmaDatabase.set_schema_upgrade_callback(MainActivity::upgrade_db_schema_do);
        last = AppSchemaForTest.version();
        base = made(FIRST);
    }

    @After
    public void tearDown()
    {
        for (final SQLiteDatabase db : opened)
        {
            if (db.isOpen())
            {
                db.close();
            }
        }
        OrmaDatabase.sqldb = sqldbBefore;
        OrmaDatabase.set_schema_upgrade_callback(null);
    }

    @Test
    public void init_runs_the_steps_one_by_one_before_it_writes_the_last_version()
    {
        final String orma = BubbleTokens.read(ORMA);
        final String init = ChatPinsTest.body(orma, "public static void init(final int db_schema_version)");
        assertTrue("init runs the schema of the open", init.contains("open_schema();"));
        // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): what init does with the schema, taken out of it as it was
        final String open = ChatPinsTest.body(orma, "public static int open_schema()");
        final int steps = open.indexOf(
                "current_db_schema_version = run_schema_steps(current_db_schema_version, THIS_DB_SCHEMA_VERSION);");
        final int written = open.indexOf("current_db_schema_version = update_db(current_db_schema_version);");
        assertTrue(steps > 0 && written > steps);
        assertFalse("a step runs outside run_schema_steps", init.contains(".upgrade(") || open.contains(".upgrade("));
    }

    @Test
    public void a_start_cut_after_any_step_is_finished_by_the_next()
    {
        final List<String> whole = whole();
        for (int k = FIRST + 1; k <= last; k++)
        {
            final File file = copy(base);
            SQLiteDatabase db = open(file, NOTHING);
            assertEquals(k, OrmaDatabase.run_schema_steps(FIRST, k));
            assertEquals(k, version(db));
            db = reopen(db, file);
            assertEquals(last, OrmaDatabase.run_schema_steps(version(db), last));
            same("cut after " + k, whole, dump(db));
        }
    }

    @Test
    public void a_step_that_fails_is_rolled_back_and_not_counted()
    {
        final List<String> whole = whole();
        // what each step leaves, the one before the first included
        final TreeMap<Integer, List<String>> after = new TreeMap<>();
        final SQLiteDatabase steps = open(copy(base), NOTHING);
        after.put(FIRST, dump(steps));
        for (int k = FIRST + 1; k <= last; k++)
        {
            assertEquals(k, OrmaDatabase.run_schema_steps(k - 1, k));
            after.put(k, dump(steps));
        }
        // every write of a start: the statements of each step, then its version (an update, an insert with no row)
        final List<String> writes = new ArrayList<>();
        open(copy(base), writes::add);
        assertEquals(last, OrmaDatabase.run_schema_steps(FIRST, last));
        assertTrue(writes.toString(), writes.size() > 2 * (last - FIRST));
        for (int i = 0; i < writes.size(); i++)
        {
            final String what = "failed at " + writes.get(i);
            final File file = copy(base);
            final int failing = i;
            final int[] seen = {0};
            SQLiteDatabase db = open(file, sql -> {
                if (seen[0]++ == failing)
                {
                    throw new IllegalStateException("database or disk is full");
                }
            });
            final int at = OrmaDatabase.run_schema_steps(FIRST, last);
            assertTrue(what, at < last);
            assertEquals(what, at, version(db));
            assertEquals(what, (at + 1) + ":1", failedStep(db));
            same(what, after.get(at), uncounted(dump(db)));
            db = reopen(db, file);
            assertEquals(what, last, OrmaDatabase.run_schema_steps(at, last));
            // the step that went through took its count with it
            same(what + ", then the next start", whole, dump(db));
        }
    }

    @Test
    public void the_end_of_the_open_keeps_the_version_that_a_failed_step_left() throws Exception
    {
        // init: run_schema_steps, then update_db, which writes the app's version only once every step went through
        final Field app = OrmaDatabase.class.getDeclaredField("THIS_DB_SCHEMA_VERSION");
        app.setAccessible(true);
        final int appBefore = app.getInt(null);
        app.setInt(null, last);
        try
        {
            final SQLiteDatabase db = open(copy(base), sql -> {
                if (sql.contains("muted_until"))
                {
                    throw new IllegalStateException("database or disk is full");
                }
            });
            final int at = OrmaDatabase.run_schema_steps(FIRST, last);
            assertEquals("10249 adds muted_until", 10248, at);
            assertEquals(at, OrmaDatabase.update_db(at));
            assertEquals(at, version(db));
            OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, NOTHING);
            assertEquals(last, OrmaDatabase.update_db(OrmaDatabase.run_schema_steps(at, last)));
            assertEquals(last, version(db));
        }
        finally
        {
            app.setInt(null, appBefore);
        }
    }

    @Test
    public void a_step_that_fails_at_every_start_runs_the_old_way_at_the_third()
    {
        // a mistake in the step, or rows it did not expect: its statement fails at every start
        final Consumer<String> broken = sql -> {
            if (sql.contains("written_timestamp"))
            {
                throw new IllegalStateException("duplicate column name: written_timestamp");
            }
        };
        final SQLiteDatabase before = open(copy(base), broken);
        oldWay(FIRST, last);
        before.execSQL("update orma_schema set db_version='" + last + "'");
        final List<String> oldWay = dump(before);
        assertFalse("the old way passed the statement over", oldWay.toString().contains("written_timestamp"));
        final File file = copy(base);
        SQLiteDatabase db = open(file, broken);
        for (int start = 1; start <= 2; start++)
        {
            assertEquals("start " + start, BROKEN - 1, OrmaDatabase.run_schema_steps(version(db), last));
            assertEquals("start " + start, BROKEN - 1, version(db));
            assertEquals("start " + start, BROKEN + ":" + start, failedStep(db));
            db.close();
            db = open(file, broken);
        }
        assertEquals("the third start", last, OrmaDatabase.run_schema_steps(version(db), last));
        assertEquals("the third start", "", failedStep(db));
        same("the third start", oldWay, dump(db));
        db.close();
        db = open(file, broken);
        assertEquals("a start after it", last, OrmaDatabase.run_schema_steps(version(db), last));
        same("a start after it", oldWay, dump(db));
    }

    @Test
    public void a_start_killed_in_a_step_counts_no_failure()
    {
        final List<String> whole = whole();
        final File file = copy(base);
        SQLiteDatabase db = open(file, sql -> {
            if (sql.contains("written_timestamp"))
            {
                throw new Killed();
            }
        });
        try
        {
            OrmaDatabase.run_schema_steps(FIRST, last);
            fail("the kill did not come through");
        }
        catch (Killed expected)
        {
            // the process ends here; SQLite rolls the step back at the next open
        }
        db = reopen(db, file);
        assertEquals(BROKEN - 1, version(db));
        assertEquals("", failedStep(db));
        assertEquals(last, OrmaDatabase.run_schema_steps(version(db), last));
        same("a kill, then the next start", whole, dump(db));
    }

    @Test
    public void what_the_old_way_left_after_a_kill_the_next_start_runs_again()
    {
        final List<String> whole = whole();
        final List<String> writes = new ArrayList<>();
        final SQLiteDatabase all = open(copy(base), writes::add);
        oldWay(FIRST, last);
        assertEquals("the old way wrote the version at the end", FIRST, version(all));
        assertTrue(writes.toString(), writes.size() > last - FIRST);
        for (int n = 0; n <= writes.size(); n++)
        {
            final File file = copy(base);
            SQLiteDatabase db = open(file, killedAfter(n));
            oldWay(FIRST, last);
            db = reopen(db, file);
            assertEquals(last, OrmaDatabase.run_schema_steps(version(db), last));
            same("the old way cut after " + n + " of " + writes.size() + " writes", whole, dump(db));
        }
    }

    @Test
    public void a_rebuild_of_a_table_the_old_way_cut_short_is_finished_by_the_next_start()
    {
        final File before = made(REBUILD - 1);
        final SQLiteDatabase straight = open(copy(before), NOTHING);
        assertEquals(REBUILD, OrmaDatabase.run_schema_steps(REBUILD - 1, REBUILD));
        final List<String> whole = dump(straight);
        assertEquals("the rows of GroupMessage came through the copy", 2, rows(whole, "GroupMessage"));
        final List<String> writes = new ArrayList<>();
        open(copy(before), writes::add);
        oldWay(REBUILD - 1, REBUILD);
        assertTrue(writes.toString(), writes.get(0).contains("CREATE TABLE `__temp_GroupMessage`"));
        for (int n = 0; n <= writes.size(); n++)
        {
            final File file = copy(before);
            SQLiteDatabase db = open(file, killedAfter(n));
            oldWay(REBUILD - 1, REBUILD);
            db = reopen(db, file);
            assertEquals(REBUILD, OrmaDatabase.run_schema_steps(version(db), REBUILD));
            same("the rebuild cut after " + n + " of " + writes.size() + " writes", whole, dump(db));
        }
    }

    @Test
    public void a_new_profile_gets_the_schema_the_old_way_gave_it()
    {
        final SQLiteDatabase now = fresh();
        assertEquals(last, OrmaDatabase.run_schema_steps(0, last));
        assertEquals(last, version(now));
        final SQLiteDatabase before = fresh();
        oldWay(0, last);
        before.execSQL("update orma_schema set db_version='" + last + "'");
        same("a new profile", dump(before), dump(now));
    }

    @Test
    public void a_version_table_a_kill_left_with_no_row_gets_one()
    {
        final SQLiteDatabase db = open(copy(base), NOTHING);
        db.execSQL("DELETE FROM orma_schema");
        assertEquals(last, OrmaDatabase.run_schema_steps(FIRST, last));
        assertEquals(1, AppSchemaForTest.number(db, "SELECT count(*) FROM orma_schema"));
        assertEquals(last, version(db));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): a version that is there and does not read is no new database. A 0
     * read for it ran every step from nothing over the profile: the rebuilds of the tables before FIRST put the columns
     * of every step since back to what they hold in a new row. The open fails instead, and nothing is written.
     */
    @Test
    public void a_version_that_cannot_be_read_runs_no_step_and_keeps_every_row()
    {
        final SQLiteDatabase db = open(copy(base), NOTHING);
        final List<String> before = dump(db);
        // the reads of orma_schema fail, no other read
        final Pattern version = Pattern.compile("\\bfrom\\s+orma_schema\\b", Pattern.CASE_INSENSITIVE);
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, NOTHING, sql -> {
            if (version.matcher(sql).find())
            {
                throw new IllegalStateException("disk I/O error");
            }
        });
        try
        {
            // what init does with the version it reads (init, CREATE THE DATABASE)
            int read = OrmaDatabase.get_current_db_version();
            if (read == 0)
            {
                read = OrmaDatabase.get_current_db_legacy_version();
            }
            final int at = OrmaDatabase.run_schema_steps(read, last);
            fail("the open went on from " + read + " to " + at);
        }
        catch (IllegalStateException expected)
        {
            // the profile does not open at this start
        }
        same("a version that did not read", before, dump(db));
        assertEquals(FIRST, version(db));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the steps from nothing make a new profile's tables. A database that
     * says 0 while its tables hold rows is a profile whose version went: they would rebuild its tables as the first
     * steps made them. They refuse before any step, and count no failed step. A new profile's tables hold no row.
     */
    @Test
    public void steps_from_nothing_refuse_a_database_whose_tables_hold_rows()
    {
        final SQLiteDatabase db = open(copy(base), NOTHING);
        db.execSQL("update orma_schema set db_version='0'");
        final List<String> before = dump(db);
        try
        {
            final int at = OrmaDatabase.run_schema_steps(0, last);
            fail("the steps from 0 ran over the rows, to " + at);
        }
        catch (IllegalStateException expected)
        {
            // the profile does not open at this start
        }
        same("steps from 0 over rows", before, dump(db));
        assertEquals(0, version(db));
        assertEquals("", failedStep(db));
    }

    /** A start that was not cut, every step after FIRST: what it leaves. */
    private List<String> whole()
    {
        final SQLiteDatabase db = open(copy(base), NOTHING);
        assertEquals(last, OrmaDatabase.run_schema_steps(FIRST, last));
        assertEquals(last, version(db));
        // the UPDATEs of the steps found their rows: a chat muted before stays muted (10249), the file of a member
        // kept with the founder's 0 has no role (10255)
        assertEquals(2147483647L, AppSchemaForTest.number(
                db, "SELECT muted_until FROM FriendList WHERE notification_silent = 1"));
        assertEquals(-1L, AppSchemaForTest.number(
                db, "SELECT tox_group_peer_role FROM GroupMessage WHERE TRIFA_MESSAGE_TYPE = 1"));
        return dump(db);
    }

    /** The database of a profile at {@code version}, its steps run as AppSchemaForTest runs them, two rows a table. */
    private File made(final int version)
    {
        final File file = new File(folder.getRoot(), "at-" + version + ".db");
        final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null);
        db.beginTransaction();
        try
        {
            AppSchemaForTest.create(db, version);
            db.execSQL("CREATE TABLE orma_schema (db_version INTEGER NOT NULL)");
            db.execSQL("insert into orma_schema values ('" + version + "')");
            fill(db);
            if (version >= FIRST)
            {
                // what 10255 looks for: the file of a member, kept with 0 for a role
                db.execSQL("UPDATE GroupMessage SET direction = 0, tox_group_peer_role = 0"
                           + " WHERE TRIFA_MESSAGE_TYPE = 1");
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
        db.close();
        return file;
    }

    /** Two rows in every table of the app, each column with a value of its own, other in the second row. */
    private static void fill(final SQLiteDatabase db)
    {
        for (final String table : tables(db))
        {
            if (table.startsWith("sqlite_") || table.equals("orma_schema"))
            {
                continue;
            }
            for (int n = 1; n <= 2; n++)
            {
                final ContentValues row = new ContentValues();
                try (Cursor c = db.rawQuery("PRAGMA table_info(`" + table + "`)", null))
                {
                    while (c.moveToNext())
                    {
                        final String name = c.getString(c.getColumnIndexOrThrow("name"));
                        final String type = c.getString(c.getColumnIndexOrThrow("type")).toUpperCase(Locale.ROOT);
                        if (c.getInt(c.getColumnIndexOrThrow("pk")) > 0 && type.contains("INT"))
                        {
                            continue; // the row's id
                        }
                        if (type.contains("TEXT") || type.contains("CHAR"))
                        {
                            row.put(name, name + "-" + n);
                        }
                        else
                        {
                            row.put(name, n);
                        }
                    }
                }
                db.insertOrThrow(table, null, row);
            }
        }
    }

    /** A new profile: a database in memory with nothing but orma_schema, at 0, and OrmaDatabase on it. */
    private SQLiteDatabase fresh()
    {
        final SQLiteDatabase db = SQLiteDatabase.create(null);
        opened.add(db);
        db.execSQL("CREATE TABLE orma_schema (db_version INTEGER NOT NULL)");
        db.execSQL("insert into orma_schema values ('0')");
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, NOTHING);
        return db;
    }

    private File copy(final File from)
    {
        final File to = new File(folder.getRoot(), "start-" + (++starts) + ".db");
        try
        {
            Files.copy(from.toPath(), to.toPath());
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
        return to;
    }

    /** A start on {@code file}: OrmaDatabase on it, each statement that writes seen by {@code beforeWrite} first. */
    private SQLiteDatabase open(final File file, final Consumer<String> beforeWrite)
    {
        final SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
        opened.add(db);
        // A test needs no file kept safe from a power cut, and goes faster for it.
        db.execSQL("PRAGMA synchronous = OFF");
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, beforeWrite);
        return db;
    }

    /** The next start: the file closed and opened again. */
    private SQLiteDatabase reopen(final SQLiteDatabase db, final File file)
    {
        db.close();
        return open(file, NOTHING);
    }

    /** A kill after {@code writes} statements that write: none after them goes through. */
    private static Consumer<String> killedAfter(final int writes)
    {
        final int[] seen = {0};
        return sql -> {
            if (seen[0]++ >= writes)
            {
                throw new IllegalStateException("killed");
            }
        };
    }

    /** The steps as init ran them before: each statement by itself, a failure passed over, no version written. */
    private static void oldWay(final int from, final int to)
    {
        for (int v = from + 1; v <= to; v++)
        {
            MainActivity.upgrade_db_schema_do(v - 1, v);
        }
    }

    private static int version(final SQLiteDatabase db)
    {
        return (int) AppSchemaForTest.number(db, "SELECT db_version FROM orma_schema");
    }

    /** The count of failed starts as version:starts, "" with none. */
    private static String failedStep(final SQLiteDatabase db)
    {
        if (AppSchemaForTest.number(db, "SELECT count(*) FROM sqlite_master WHERE name = '" + COUNT + "'") == 0)
        {
            return "";
        }
        final StringBuilder all = new StringBuilder();
        try (Cursor c = db.rawQuery("SELECT db_version, starts FROM " + COUNT, null))
        {
            while (c.moveToNext())
            {
                all.append(all.length() == 0 ? "" : ", ").append(c.getInt(0)).append(':').append(c.getInt(1));
            }
        }
        return all.toString();
    }

    /** A dump without the count of failed starts: its table and its row. */
    private static List<String> uncounted(final List<String> dump)
    {
        final List<String> lines = new ArrayList<>();
        for (final String line : dump)
        {
            if (!line.startsWith("table " + COUNT + " ") && !line.startsWith(COUNT + ":"))
            {
                lines.add(line);
            }
        }
        return lines;
    }

    /** A kill: an Error, which no catch of the app takes, so nothing of the runner runs after it but its finally. */
    private static final class Killed extends Error
    {
    }

    /** The tables, sqlite_sequence too, without the one of Android's own. */
    private static List<String> tables(final SQLiteDatabase db)
    {
        final List<String> tables = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name <> 'android_metadata'"
                                    + " ORDER BY name", null))
        {
            while (c.moveToNext())
            {
                tables.add(c.getString(0));
            }
        }
        return tables;
    }

    /** What a start leaves: the schema as SQLite keeps it, then the rows of every table, sorted. */
    private static List<String> dump(final SQLiteDatabase db)
    {
        final List<String> lines = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT type, name, tbl_name, sql FROM sqlite_master"
                                    + " WHERE name <> 'android_metadata' ORDER BY type, name", null))
        {
            while (c.moveToNext())
            {
                lines.add(c.getString(0) + " " + c.getString(1) + " of " + c.getString(2) + ": " + c.getString(3));
            }
        }
        for (final String table : tables(db))
        {
            // The columns named: a SELECT * that Android kept prepared from before a step would read the old ones.
            final StringBuilder columns = new StringBuilder();
            try (Cursor c = db.rawQuery("PRAGMA table_info(`" + table + "`)", null))
            {
                while (c.moveToNext())
                {
                    columns.append(columns.length() == 0 ? "`" : ", `")
                           .append(c.getString(c.getColumnIndexOrThrow("name"))).append('`');
                }
            }
            final List<String> rows = new ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT " + columns + " FROM `" + table + "`", null))
            {
                while (c.moveToNext())
                {
                    final StringBuilder row = new StringBuilder(table).append(':');
                    for (int i = 0; i < c.getColumnCount(); i++)
                    {
                        row.append(' ').append(c.getColumnName(i)).append('=');
                        if (c.getType(i) == Cursor.FIELD_TYPE_STRING)
                        {
                            row.append('\'').append(c.getString(i)).append('\'');
                        }
                        else
                        {
                            row.append(c.getString(i));
                        }
                    }
                    rows.add(row.toString());
                }
            }
            Collections.sort(rows);
            lines.addAll(rows);
        }
        return lines;
    }

    private static int rows(final List<String> dump, final String table)
    {
        int n = 0;
        for (final String line : dump)
        {
            if (line.startsWith(table + ": "))
            {
                n++;
            }
        }
        return n;
    }

    /** The first line that differs, so that a failure says where. */
    private static void same(final String what, final List<String> want, final List<String> got)
    {
        for (int i = 0; i < Math.min(want.size(), got.size()); i++)
        {
            assertEquals(what + ", line " + i, want.get(i), got.get(i));
        }
        assertEquals(what + ", lines", want.size(), got.size());
    }
}
