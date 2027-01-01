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
import java.util.function.IntSupplier;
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
 * <p>KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027), level C: a step that fails stops the open, at any start: the steps
 * throw, init with them, and the start goes to the page of a profile that does not open (ProfileStore.notOpened), so
 * the code of a version never writes into a column its step did not make. The old way passes over a statement that
 * makes a table or a column only when SQLite says it is there already. The version is never written lower, and the
 * highest one written is kept where older builds write nothing (PRAGMA user_version), so the steps a newer build did
 * do not run again after an older build wrote its own. A profile whose version went opens from FIRST when its tables
 * have the column of FIRST, and a column of a step that the database lacks is added at the open (open_schema).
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
            // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the open stops there
            stops(what, () -> OrmaDatabase.run_schema_steps(FIRST, last));
            final int at = version(db);
            assertTrue(what, at < last);
            assertEquals(what, (at + 1) + ":1", failedStep(db));
            same(what, after.get(at), uncounted(dump(db)));
            db = reopen(db, file);
            assertEquals(what, last, OrmaDatabase.run_schema_steps(at, last));
            // the step that went through took its count with it
            same(what + ", then the next start", whole, dump(db));
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the open of a start whose step fails stops (init throws), with the
     * version of the step before and none of the columns the step adds, at its first statement as at a statement after
     * its columns: an update, an index. Before, the open went on at the version before, and the code of the new version
     * wrote into columns that were not there: the rows it stored then did not go in. The next start, with nothing
     * failing, runs the step and goes on.
     */
    @Test
    public void a_step_that_fails_on_a_column_stops_the_open_and_the_next_start_goes_on()
    {
        failsThenGoesOn("ADD COLUMN muted_until", 10249, "FriendList.muted_until");
    }

    @Test
    public void a_step_that_fails_on_an_update_stops_the_open_and_leaves_none_of_its_columns()
    {
        failsThenGoesOn("UPDATE FriendList SET muted_until", 10249, "FriendList.muted_until", "GroupDB.muted_until",
                        "ConferenceDB.muted_until");
    }

    @Test
    public void a_step_that_fails_on_an_index_stops_the_open_and_leaves_none_of_its_columns()
    {
        failsThenGoesOn("index_push_row_on_Message", 10267, "Message.push_row");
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
            // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the open of each stops
            final int from = version(db);
            stops("start " + start, () -> OrmaDatabase.run_schema_steps(from, last));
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

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the old way, at the third start of a step that fails at every start,
     * passes over a statement that adds a column only when SQLite says the column is there. Any other failure of it
     * stops the open, as at the starts before: before, the step was counted without its column, for good, and the rows
     * the code wrote into that column did not go in.
     */
    @Test
    public void the_old_way_stops_the_open_at_a_column_it_cannot_add()
    {
        final SQLiteDatabase db = oldWayStops(BROKEN, "written_timestamp");
        assertFalse("the column of the step", columns(db, "GroupMessage").contains("written_timestamp"));
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): as a column, a table: the one of ChatBadgeBook, of 10251. */
    @Test
    public void the_old_way_stops_the_open_at_a_table_it_cannot_make()
    {
        final SQLiteDatabase db = oldWayStops(10251, "CREATE TABLE IF NOT EXISTS `" + ChatBadgeBook.TABLE + "`");
        assertEquals("the table of 10251 was made", 0, AppSchemaForTest.number(
                db, "SELECT count(*) FROM sqlite_master WHERE name = ?", ChatBadgeBook.TABLE));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): what the old way still passes over: a table SQLite says is there, and
     * an update, an index or a trigger that fails, whatever the failure, as before. The step is counted, and the open
     * goes on to the last version.
     */
    @Test
    public void the_old_way_passes_over_a_table_that_is_there_and_an_update_as_before()
    {
        oldWayPasses(10251, "CREATE TABLE IF NOT EXISTS `" + ChatBadgeBook.TABLE + "`",
                     "table " + ChatBadgeBook.TABLE + " already exists");
        oldWayPasses(10249, "UPDATE FriendList SET muted_until", "database or disk is full");
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): an older build that opens a database of a newer one runs no step and
     * writes no version: before, it wrote its own, lower, and the newer build, back, ran again every step after it.
     */
    @Test
    public void a_newer_database_keeps_its_version_and_runs_no_step()
    {
        final File file = copy(base);
        SQLiteDatabase db = open(file, NOTHING);
        assertEquals(last, openSchema(last));
        // what a newer build with level C leaves: its version, in orma_schema and as the highest one
        db.execSQL("update orma_schema set db_version='" + (last + 3) + "'");
        db.execSQL("PRAGMA user_version = " + (last + 3));
        final List<String> before = dump(db);
        db.close();
        final List<String> writes = new ArrayList<>();
        db = open(file, writes::add);
        final int at = openSchema(last);
        assertEquals("the version a newer build wrote", last + 3, version(db));
        assertEquals("the highest version", last + 3, userVersion(db));
        assertEquals("what the open of the older build wrote", Collections.emptyList(), writes);
        assertEquals(last + 3, at);
        same("a newer database", before, dump(db));
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the version of the schema is never written lower. */
    @Test
    public void a_version_is_never_written_lower()
    {
        final SQLiteDatabase db = open(copy(base), NOTHING);
        assertEquals(last, openSchema(last));
        final long highest = userVersion(db);
        OrmaDatabase.set_new_db_version(FIRST);
        assertEquals("a version lower than the database's", last, version(db));
        assertEquals("the highest version", highest, userVersion(db));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the released builds before level C write their own version at every
     * open, lower than a newer one (update_db). The highest version written is kept where they write nothing, PRAGMA
     * user_version, and the open takes the higher of the two: no step runs again. Before, the steps after the older
     * build's version ran again; 10255, run again, took the role of the founder's file stored since.
     */
    @Test
    public void a_database_an_older_build_lowered_runs_no_step_again()
    {
        final File file = copy(base);
        SQLiteDatabase db = open(file, NOTHING);
        assertEquals(last, openSchema(last));
        // a file of the founder, stored since 10255 with the founder's role, 0
        db.execSQL("UPDATE GroupMessage SET TRIFA_MESSAGE_TYPE = 1, direction = 0, tox_group_peer_role = 0"
                   + " WHERE TRIFA_MESSAGE_TYPE = 2");
        final List<String> before = dump(db);
        // the open of 0.2.111, a released build at 10252
        db.execSQL("update orma_schema set db_version='10252'");
        db.close();
        final List<String> writes = new ArrayList<>();
        db = open(file, writes::add);
        assertEquals(last, openSchema(last));
        final List<String> steps = new ArrayList<>();
        for (final String write : writes)
        {
            if (!versionOnly(write))
            {
                steps.add(write);
            }
        }
        assertEquals("no step ran again", Collections.emptyList(), steps);
        assertEquals(last, version(db));
        same("a database an older build lowered", before, dump(db));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the highest version is written in the transaction of the step, before
     * its version in orma_schema: a step that fails after it takes it back with the rest of the step.
     */
    @Test
    public void the_highest_version_goes_back_with_a_step_that_fails()
    {
        final SQLiteDatabase db = open(copy(base), sql -> {
            if (sql.trim().toLowerCase(Locale.ROOT).startsWith("update orma_schema") && sql.contains(BROKEN + "'"))
            {
                throw new IllegalStateException("database or disk is full");
            }
        });
        try
        {
            OrmaDatabase.run_schema_steps(FIRST, last);
        }
        catch (IllegalStateException stopped)
        {
            // the open stops there (a_step_that_fails_on_a_column_stops_the_open_and_the_next_start_goes_on)
        }
        assertEquals("the step's version went back with it", BROKEN - 1, version(db));
        assertEquals("the highest version went back with the step", BROKEN - 1, userVersion(db));
        assertFalse("the column of the step went back with it",
                    columns(db, "GroupMessage").contains("written_timestamp"));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the steps run again over a database at the last version, from each
     * released version, as after a lower version a build before level C wrote, change none of the rows the app wrote:
     * chats muted for a time, for a time now gone, for good and not at all, as ChatMuteStore writes them (the old
     * switch on only with a mute for good). 10249 makes muted for good only a chat whose old switch is on, so it needs
     * no guard of muted_until: with one, a chat a build before 10249 muted over a mute for a time would keep its switch
     * on with a time, muted for the paths that read the switch and not for the others.
     */
    @Test
    public void steps_run_again_from_each_released_version_change_no_row_the_app_wrote()
    {
        final File written = copy(base);
        final SQLiteDatabase db = open(written, NOTHING);
        assertEquals(last, OrmaDatabase.run_schema_steps(FIRST, last));
        // the first row of each: muted for a time, for a time now gone, for good; the second not muted
        db.execSQL("UPDATE FriendList SET notification_silent = 0, muted_until = 1900000000"
                   + " WHERE notification_silent = 1");
        db.execSQL("UPDATE GroupDB SET notification_silent = 0, muted_until = 1700000000"
                   + " WHERE notification_silent = 1");
        db.execSQL("UPDATE ConferenceDB SET notification_silent = 1, muted_until = 2147483647"
                   + " WHERE notification_silent = 1");
        for (final String table : new String[]{"FriendList", "GroupDB", "ConferenceDB"})
        {
            db.execSQL("UPDATE " + table + " SET notification_silent = 0, muted_until = 0"
                       + " WHERE notification_silent = 2");
        }
        db.execSQL("PRAGMA user_version = 0");
        final List<String> before = dump(db);
        db.close();
        // the schema versions of the released builds, from 0.2.0-beta.1 to 0.2.119
        for (final int released : new int[]{10242, 10243, 10245, 10246, 10247, 10248, 10250, 10251, 10252, 10257,
                                             10258})
        {
            final SQLiteDatabase again = open(copy(written), NOTHING);
            again.execSQL("update orma_schema set db_version='" + released + "'");
            assertEquals("released " + released, last, OrmaDatabase.run_schema_steps(released, last));
            same("released " + released, before, dump(again));
            again.close();
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): a database whose tables hold rows and that says no version, as a kill
     * between the two statements that make orma_schema left it under the builds before Q9, is a profile of Khandaq when
     * its tables have the column of FIRST: it opens from FIRST, the steps after it repeatable, and keeps every row.
     * Before, the steps from 0 refused it and the profile did not open.
     */
    @Test
    public void a_profile_whose_version_went_opens_from_the_first_khandaq_schema()
    {
        final List<String> whole = whole();
        final SQLiteDatabase db = open(copy(base), NOTHING);
        assertEquals(last, OrmaDatabase.run_schema_steps(FIRST, last));
        db.execSQL("DELETE FROM orma_schema");
        db.execSQL("PRAGMA user_version = 0");
        final int at;
        try
        {
            at = openSchema(last);
        }
        catch (IllegalStateException e)
        {
            throw new AssertionError("the open stopped: " + e.getMessage(), e);
        }
        assertEquals(last, at);
        assertEquals(last, version(db));
        same("a profile whose version went", whole, dump(db));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): rows, no version, and not the column of FIRST: no Khandaq made it,
     * and the open stops with nothing written, as before.
     */
    @Test
    public void rows_without_the_column_of_the_first_khandaq_schema_still_open_nothing()
    {
        final SQLiteDatabase db = open(copy(made(REBUILD - 1)), NOTHING);
        db.execSQL("DELETE FROM orma_schema");
        final List<String> before = dump(db);
        stops("rows of before Khandaq", () -> openSchema(last));
        same("rows of before Khandaq", before, dump(db));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the builds before level C counted a step whose column failed, at the
     * third start since Q9 and at every start before it, and the column stayed out for good. The open adds a column of
     * a step the database lacks, as its step adds it.
     */
    @Test
    public void a_column_a_step_passed_over_is_added_at_the_next_open()
    {
        final File file = passedOver();
        final SQLiteDatabase db = open(file, NOTHING);
        assertEquals(last, openSchema(last));
        assertTrue("the column 10253 adds is there", columns(db, "GroupMessage").contains("written_timestamp"));
        assertEquals("as its step adds it", "INTEGER 1 0", column(db, "GroupMessage", "written_timestamp"));
        assertEquals(2, AppSchemaForTest.number(db, "SELECT count(*) FROM GroupMessage WHERE written_timestamp = 0"));
        assertEquals(last, version(db));
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): a column that is not there and does not go in stops the open. */
    @Test
    public void a_column_that_cannot_be_added_stops_the_open()
    {
        final File file = passedOver();
        SQLiteDatabase db = open(file, sql -> {
            if (sql.contains("ADD COLUMN written_timestamp"))
            {
                throw new IllegalStateException("database or disk is full");
            }
        });
        stops("the column of 10253 did not go in", () -> openSchema(last));
        assertFalse(columns(db, "GroupMessage").contains("written_timestamp"));
        db = reopen(db, file);
        assertEquals(last, openSchema(last));
        assertTrue(columns(db, "GroupMessage").contains("written_timestamp"));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): to find the columns of the steps, the open gathers the statements of
     * every step and runs none of them: an open with every column writes nothing but its version.
     */
    @Test
    public void an_open_with_every_column_writes_nothing_but_the_version()
    {
        final File file = copy(base);
        SQLiteDatabase db = open(file, NOTHING);
        assertEquals(last, openSchema(last));
        // the old switch on and no time, as a build before 10249 leaves a chat it mutes: 10249, run, would change it
        db.execSQL("UPDATE FriendList SET muted_until = 0 WHERE notification_silent = 1");
        final List<String> before = dump(db);
        db.close();
        final List<String> writes = new ArrayList<>();
        db = open(file, writes::add);
        assertEquals(last, openSchema(last));
        for (final String write : writes)
        {
            assertTrue(write, versionOnly(write));
        }
        same("an open with every column", before, dump(db));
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

    /**
     * A start on a copy of {@code base} whose step {@code step} fails at the first statement that holds
     * {@code failing}: its open stops, with the version of the step before, the step counted once and none of its
     * {@code columns} (table.column); the next start, with nothing failing, goes on to the last version with them.
     */
    private void failsThenGoesOn(final String failing, final int step, final String... columns)
    {
        final File file = copy(base);
        SQLiteDatabase db = open(file, sql -> {
            if (sql.contains(failing))
            {
                throw new IllegalStateException("database or disk is full");
            }
        });
        final String what = "step " + step + " fails at " + failing;
        stops(what, () -> openSchema(last));
        assertEquals(what, step - 1, version(db));
        assertEquals(what, step + ":1", failedStep(db));
        for (final String column : columns)
        {
            final String[] at = column.split("\\.");
            assertFalse(what + ": " + column + " stayed", columns(db, at[0]).contains(at[1]));
        }
        db = reopen(db, file);
        assertEquals(what + ", then the next start", last, openSchema(last));
        assertEquals(what + ", then the next start", last, version(db));
        assertEquals(what + ", then the next start", "", failedStep(db));
        for (final String column : columns)
        {
            final String[] at = column.split("\\.");
            assertTrue(what + ", then the next start: " + column, columns(db, at[0]).contains(at[1]));
        }
    }

    /**
     * The third start of a step that failed two starts in a row (its count set so), at the version before it: the
     * statement that holds {@code failing} fails with no word that it is there already. The open stops, nothing of the
     * step stays and the count goes on. Returns the database, still open.
     */
    private SQLiteDatabase oldWayStops(final int step, final String failing)
    {
        final File file = copy(base);
        SQLiteDatabase db = open(file, NOTHING);
        assertEquals(step - 1, OrmaDatabase.run_schema_steps(FIRST, step - 1));
        countFailed(db, step, 2);
        final List<String> before = dump(db);
        db.close();
        db = open(file, sql -> {
            if (sql.contains(failing))
            {
                throw new IllegalStateException("database or disk is full");
            }
        });
        final String what = "the old way, step " + step;
        stops(what, () -> OrmaDatabase.run_schema_steps(step - 1, last));
        assertEquals(what, step - 1, version(db));
        assertEquals(what, step + ":3", failedStep(db));
        same(what, uncounted(before), uncounted(dump(db)));
        return db;
    }

    /**
     * As oldWayStops, with the statement failing with {@code message}: passed over, the step counted and the open on to
     * the last version.
     */
    private void oldWayPasses(final int step, final String failing, final String message)
    {
        final File file = copy(base);
        SQLiteDatabase db = open(file, NOTHING);
        assertEquals(step - 1, OrmaDatabase.run_schema_steps(FIRST, step - 1));
        countFailed(db, step, 2);
        db.close();
        db = open(file, sql -> {
            if (sql.contains(failing))
            {
                throw new IllegalStateException(message);
            }
        });
        final String what = "the old way, step " + step + ", " + message;
        assertEquals(what, last, OrmaDatabase.run_schema_steps(step - 1, last));
        assertEquals(what, last, version(db));
        assertEquals(what, "", failedStep(db));
        db.close();
    }

    /** Counts {@code starts} starts in a row that failed the step {@code version}, as OrmaDatabase counts them. */
    private static void countFailed(final SQLiteDatabase db, final int version, final int starts)
    {
        db.execSQL("CREATE TABLE " + COUNT + " (db_version INTEGER NOT NULL, starts INTEGER NOT NULL)");
        db.execSQL("INSERT INTO " + COUNT + " (db_version, starts) VALUES (" + version + ", " + starts + ")");
    }

    /**
     * A database at the last version without the column of 10253, as the builds before level C left it when its
     * statement failed: the old way passed it over, and the version was written at the end.
     */
    private File passedOver()
    {
        final File file = copy(base);
        final SQLiteDatabase db = open(file, sql -> {
            if (sql.contains("written_timestamp"))
            {
                throw new IllegalStateException("database or disk is full");
            }
        });
        oldWay(FIRST, last);
        db.execSQL("update orma_schema set db_version='" + last + "'");
        assertFalse(columns(db, "GroupMessage").contains("written_timestamp"));
        db.close();
        return file;
    }

    /**
     * What init does with the schema once the database is open (OrmaDatabase.open_schema), the app at {@code app}: the
     * version it leaves. Throws what the open throws.
     */
    private static int openSchema(final int app)
    {
        final Field field;
        final int before;
        try
        {
            field = OrmaDatabase.class.getDeclaredField("THIS_DB_SCHEMA_VERSION");
            field.setAccessible(true);
            before = field.getInt(null);
            field.setInt(null, app);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
        try
        {
            return OrmaDatabase.open_schema();
        }
        finally
        {
            try
            {
                field.setInt(null, before);
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(e);
            }
        }
    }

    /**
     * An open that stops: what it runs throws, as init does then, and the start goes to the page of a profile that does
     * not open (ProfileStore.notOpened).
     */
    private static void stops(final String what, final IntSupplier open)
    {
        final int at;
        try
        {
            at = open.getAsInt();
        }
        catch (IllegalStateException stopped)
        {
            return;
        }
        fail(what + ": the open went on at " + at);
    }

    /** Whether a statement writes only the version: orma_schema's row, or the highest version (PRAGMA user_version). */
    private static boolean versionOnly(final String sql)
    {
        final String statement = sql.trim().toLowerCase(Locale.ROOT);
        return statement.startsWith("update orma_schema ") || statement.startsWith("insert into orma_schema ")
               || statement.startsWith("pragma user_version");
    }

    /** The highest version of the schema the database was at (PRAGMA user_version). */
    private static long userVersion(final SQLiteDatabase db)
    {
        return AppSchemaForTest.number(db, "PRAGMA user_version");
    }

    /** The names of the columns of {@code table}. */
    private static List<String> columns(final SQLiteDatabase db, final String table)
    {
        final List<String> names = new ArrayList<>();
        try (Cursor c = db.rawQuery("PRAGMA table_info(`" + table + "`)", null))
        {
            while (c.moveToNext())
            {
                names.add(c.getString(c.getColumnIndexOrThrow("name")));
            }
        }
        return names;
    }

    /** A column of {@code table} as SQLite keeps it: its type, whether NOT NULL (1) and its default; "" if none. */
    private static String column(final SQLiteDatabase db, final String table, final String name)
    {
        try (Cursor c = db.rawQuery("PRAGMA table_info(`" + table + "`)", null))
        {
            while (c.moveToNext())
            {
                if (name.equals(c.getString(c.getColumnIndexOrThrow("name"))))
                {
                    return c.getString(c.getColumnIndexOrThrow("type")) + " "
                           + c.getInt(c.getColumnIndexOrThrow("notnull")) + " "
                           + c.getString(c.getColumnIndexOrThrow("dflt_value"));
                }
            }
        }
        return "";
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

    /**
     * A start on {@code file}: OrmaDatabase on it, each statement that writes seen by {@code beforeWrite} first, and
     * the reads of a plain statement there, as the open reads the version of the schema (OrmaDatabase.open_schema).
     */
    private SQLiteDatabase open(final File file, final Consumer<String> beforeWrite)
    {
        final SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
        opened.add(db);
        // A test needs no file kept safe from a power cut, and goes faster for it.
        db.execSQL("PRAGMA synchronous = OFF");
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, beforeWrite, NOTHING);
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
