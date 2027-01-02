/* SPDX-License-Identifier: GPL-3.0-or-later
 * [sorma2], Java part of sorma2
 * Copyright (C) 2024 Zoff <zoff@zoff.cc>
 */

package com.zoffcc.applications.sorm;

import android.os.Build;
import android.os.Looper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.zoffcc.applications.sorm.Log;

public class OrmaDatabase
{
    private static final String TAG = "sorm.OrmaDatabase";
    public static final String OrmaDatabaseVersion = "1.0.2";

    final static boolean ORMA_TRACE = false; // set "false" for release builds
    final static boolean ORMA_LONG_RUNNING_TRACE = false; // set "false" for release builds
    final static long ORMA_LONG_RUNNING_MS = 180;

    public static Connection sqldb = null;
    /**
     * KHANDAQ (power, task 10): bumped after every write of GroupDB (insert, update, delete) and of any raw SQL, so a
     * cache of its rows can tell it is still current without reading the table (HelperGroup's GroupStateCache).
     */
    public static final java.util.concurrent.atomic.AtomicLong group_db_writes = new java.util.concurrent.atomic.AtomicLong();
    /**
     * KHANDAQ (power, task 10): bumped after every write of Message and GroupMessage and of any raw SQL, so the tox
     * thread's outbox passes can tell nothing was written since they last found nothing to do (OutboxPollGate).
     */
    public static final java.util.concurrent.atomic.AtomicLong message_writes = new java.util.concurrent.atomic.AtomicLong();
    /**
     * KHANDAQ (power, task 10, P1): bumped after every write of Message (texts, files and receipts with friends) and of
     * any raw SQL: such a write holds the tox loop's full mode for a while (IteratePacer). GroupMessage writes do not;
     * an incoming group message holds it only by the rule of IteratePacer.groupMessageHolds.
     */
    public static final java.util.concurrent.atomic.AtomicLong direct_message_writes =
            new java.util.concurrent.atomic.AtomicLong();
    static int THIS_DB_SCHEMA_VERSION = 1; // HINT: this is the version the database schema should be upgraded to
    static int current_db_schema_version = 0; // HINT: this is current database schema version,
                                              // if its lower than THIS_DB_SCHEMA_VERSION some upgrade steps have to be made
    static Semaphore orma_semaphore_lastrowid_on_insert = new Semaphore(1);
    //
    static ReentrantReadWriteLock orma_global_readwritelock = new ReentrantReadWriteLock(true);
    //
    static final Lock orma_global_readLock = orma_global_readwritelock.readLock();
    public static final Lock orma_global_writeLock = orma_global_readwritelock.writeLock();
    // --- read locks ---
    static final Lock orma_global_sqlcount_lock = orma_global_readLock;
    static final Lock orma_global_sqltolist_lock = orma_global_readLock;
    // static final Lock orma_global_sqlgetlastrowid_lock = orma_global_readLock;
    static final Lock orma_global_sqlexecute_lock = orma_global_readLock;
    static final Lock orma_global_sqlinsert_lock = orma_global_readLock;
    // --- read locks ---
    //
    // --- write locks ---
    static final Lock orma_global_sqlfreehand_lock = orma_global_writeLock;
    // --- write locks ---
    //

    private static String db_file_path = null;
    private static String secrect_key = null;
    private static boolean wal_mode = false; // default mode is WAL off!

    /*
     * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out"): sqldb is the database's one connection, and the
     * JDBC driver runs one statement of it at a time (its DB is synchronized), so a read of the main thread waited for
     * any long write of another thread: on an emulator at a chat's open, a group's open and its menu, and the step
     * back to the chat list, one place after another. The database is in WAL, where a second connection reads the
     * last committed state while a write runs. The reader is such a connection, read only, opened off the main thread
     * after init and its migrations, and only in WAL: toList(), count() and a SELECT of run_query_for_single_result()
     * on the main thread take it. Writes stay on sqldb; with no reader, or with it closed, a read takes sqldb as
     * before.
     */
    private static final Object READER_LOCK = new Object();
    /** The reader, or null; changed under READER_LOCK. */
    private static volatile Connection reader = null;
    /** Bumped by each open of the reader and each close: an open begun before closes what it opened. */
    private static long reader_generation = 0;
    /** The thread whose reads take the reader, the main thread, known once a reader is open. */
    private static volatile Thread reader_thread = null;
    /** Statements of the main thread on the reader, which a failed read may have left open (main thread only). */
    private static final List<Statement> reader_reads = new ArrayList<>();
    /** How long a read on the reader waits at most when SQLite answers busy, which WAL does to a reader rarely. */
    static final int READER_BUSY_MS = 200;
    /** Opens the reader's connection (a test gives its own). */
    static Callable<Connection> reader_connector = () -> DriverManager.getConnection(
            "jdbc:sqlite:" + OrmaDatabase.db_file_path, null, OrmaDatabase.secrect_key);

    public static String getVersion()
    {
        return OrmaDatabase.OrmaDatabaseVersion;
    }

    public OrmaDatabase(final String db_file_path, final String secrect_key, boolean wal_mode)
    {
        OrmaDatabase.db_file_path = db_file_path;
        OrmaDatabase.secrect_key = secrect_key;
        OrmaDatabase.wal_mode = wal_mode;
    }

    public static interface schema_upgrade_callback {
        void upgrade(int old_version, int new_version);
    }
    static schema_upgrade_callback schema_upgrade_callback_function = null;

    public static void set_schema_upgrade_callback(schema_upgrade_callback callback)
    {
        schema_upgrade_callback_function = callback;
    }

    /*
     * KHANDAQ (Q9, 22.12.2026): while run_schema_steps runs a step, these tell run_multi_sql and run_update_with_args
     * so, on its thread: a statement is made repeatable, a failure fails the step, and nothing of it runs after one.
     */
    /** The thread that runs the schema steps while they run, else null. */
    private static volatile Thread step_thread = null;
    /** What failed first in the step under way, or null. */
    private static Exception step_failure = null;
    /** How many times the step under way asked for SQL: a version with no step writes no version. */
    private static int step_runs = 0;
    /** The version of the step under way, for the log. */
    private static int step_version = 0;
    /**
     * Whether the step under way runs the old way, a statement that fails passed over as passed_over_the_old_way
     * says (STEP_FAILED_STARTS).
     */
    private static boolean step_old_way = false;
    /**
     * After this many starts in a row that failed the same step, the next start runs it the old way: each statement
     * by itself, one that fails logged (ERR:STEP:005) and passed over, and the step counted. A step that fails at every
     * start, through a mistake in it or rows it did not expect, would otherwise hold the steps after it for good, and
     * the code of the new version would read tables and columns that are not there. KHANDAQ (docs/KEEP-HISTORY.md,
     * 01.01.2027): only what passed_over_the_old_way says is passed over; any other failure stops the open, as at
     * the starts before.
     */
    private static final int STEP_FAILED_STARTS = 2;
    /**
     * The step the last starts failed and how many in a row: a table of its own, written after the rollback of the
     * step, which would take the count with it. The start that runs the step through drops it, in the step's own
     * transaction. A kill counts nothing: it leaves no failure seen, and SQLite rolls the step back.
     */
    private static final String STEP_FAILED_TABLE = "orma_schema_failed_step";
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the first schema of Khandaq, of 0.2.0-beta.1, whose step added
     * Filetransfer.transfer_start_ts: a profile Khandaq made has that column.
     */
    static final int FIRST_KHANDAQ_SCHEMA = 10242;
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): while add_missing_columns asks the steps for their statements, the
     * list run_multi_sql and run_update_with_args add them to on this thread instead of running them; else null.
     */
    private static final ThreadLocal<List<String>> step_gathering = new ThreadLocal<>();

    public static Connection getSqldb()
    {
        return sqldb;
    }

    public static String bytesToString(byte[] bytes)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        {
            return Base64.getEncoder().encodeToString(bytes);
        }
        return null;
    }

    public static String sha256sum_of_file(String filename_with_path)
    {
        try
        {
            byte[] buffer = new byte[8192];
            int count;
            long bytes_read_total = 0;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            BufferedInputStream bis = new BufferedInputStream(new FileInputStream(filename_with_path));
            while ((count = bis.read(buffer)) > 0)
            {
                digest.update(buffer, 0, count);
                bytes_read_total = bytes_read_total + count;
            }
            bis.close();
            Log.i(TAG, "sha256sum_of_file:bytes_read_total=" + bytes_read_total);
            byte[] hash = digest.digest();
            return (bytesToString(hash));
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return null;
        }
    }

    static final int BINDVAR_TYPE_Int = 0;
    static final int BINDVAR_TYPE_Long = 1;
    static final int BINDVAR_TYPE_String = 2;
    static final int BINDVAR_TYPE_Boolean = 3;
    static final int BINDVAR_OFFSET_WHERE = 400;
    static final int BINDVAR_OFFSET_SET = 600;

    public static class OrmaBindvar
    {
        int type;
        Object value;

        OrmaBindvar(final int type, final Object value)
        {
            this.type = type;
            this.value = value;
        }
    }

    /*
     * repair or finally replace a string that is not correct UTF-8
     */
    @Deprecated
    static String safe_string_sql(String in)
    {
        if (in == null)
        {
            return null;
        }

        if (in.equals(""))
        {
            return "";
        }

        try
        {
            byte[] bytes = in.getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < bytes.length; i++)
            {
                if (bytes[i] == 0)
                {
                    bytes[i] = '_';
                }
            }
            return (new String(bytes, StandardCharsets.UTF_8));
        }
        catch (Exception e)
        {
            Log.i(TAG, "safe_string_sql:EE:" + e.getMessage());
            e.printStackTrace();
        }
        return "__ERROR_IN_STRING__";
    }

    public static long get_last_rowid_pstmt()
    {
        // orma_global_sqlgetlastrowid_lock.lock();
        try
        {
            long ret = -1;
            PreparedStatement lastrowid_pstmt = sqldb.prepareStatement("select last_insert_rowid() as lastrowid");
            try
            {
                ResultSet rs = lastrowid_pstmt.executeQuery();
                if (rs.next())
                {
                    ret = rs.getLong("lastrowid");
                }
                rs.close();
                lastrowid_pstmt.close();
                // Log.i(TAG, "get_last_rowid_pstmt:ret=" + ret);
            }
            catch(Exception e3)
            {
                Log.i(TAG, "ERR:GLRI:001:" + e3.getMessage());
                try
                {
                    lastrowid_pstmt.close();
                }
                catch(Exception e4)
                {
                }
            }
            return ret;
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "ERR:GLRI:002:" + e.getMessage());
            return -1;
        }
        finally
        {
            // orma_global_sqlgetlastrowid_lock.unlock();
        }
    }

    /*
     * escape to prevent SQL injection, very basic and bad!
     * TODO: make me better (and later use prepared statements)
     */
    @Deprecated
    public static String s(String str)
    {
        // TODO: bad!! use prepared statements
        String data = "";

        str = safe_string_sql(str);

        if (str == null || str.length() == 0)
        {
            return "";
        }

        if (str != null && str.length() > 0)
        {
            str = str.
                    // replace("\\", "\\\\"). // \ -> \\
                    // replace("%", "\\%"). // % -> \%
                    // replace("_", "\\_"). // _ -> \_
                            replace("'", "''"). // ' -> ''
                            replace("\\x1a", "\\Z"); // \\x1a --> EOF char
            data = str;
        }

        return data;
    }

    public static String s(int i)
    {
        return "" + i;
    }

    public static String s(long l)
    {
        return "" + l;
    }

    public static int b(boolean in)
    {
        if (in == true)
        {
            return 1;
        }
        else
        {
            return 0;
        }
    }

    public static String readSQLFileAsString(String filePath) throws java.io.IOException
    {
        BufferedReader reader = new BufferedReader(new FileReader(filePath));
        String line, results = "";
        while ((line = reader.readLine()) != null)
        {
            results += line;
        }
        reader.close();
        return results;
    }

    public static String get_current_sqlite_version()
    {
        String ret = "unknown";

        orma_global_sqlfreehand_lock.lock();
        Statement statement = null;
        try
        {
            statement = sqldb.createStatement();
            final ResultSet rs = statement.executeQuery("SELECT sqlite_version()");
            if (rs.next())
            {
                ret = rs.getString(1);
            }
            try
            {
                rs.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:CSQLV:001:" + e.getMessage());
                e.printStackTrace();
            }
            return ret;
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:CSQLV:002:" + e.getMessage());
            e.printStackTrace();
        }
        finally
        {
            try
            {
                statement.close();
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
            orma_global_sqlfreehand_lock.unlock();
        }

        return ret;
    }

    public static int get_current_db_version()
    {
        int ret = 0;

        orma_global_sqlfreehand_lock.lock();
        Statement statement = null;
        try
        {
            statement = sqldb.createStatement();
            ResultSet rs = statement.executeQuery(
                    "select db_version from orma_schema order by db_version desc limit 1");
            if (rs.next())
            {
                ret = rs.getInt("db_version");
            }
            try
            {
                rs.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:CDBV:001:" + e.getMessage());
                e.printStackTrace();
            }

            try
            {
                statement.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:CDBV:002:" + e.getMessage());
            }

            return ret;
        }
        catch (Exception e)
        {
            try
            {
                statement.close();
            }
            catch (Exception e2)
            {
                e2.printStackTrace();
            }

            // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): 0 is the version of a database with no orma_schema, a new one.
            // A version that is there and did not read, or a database that does not say whether it is there, is no new
            // database: a 0 for it ran every step from nothing over the profile, and the rebuilds of the tables before
            // 10242 put the columns of every step since back to what a new row holds. The open fails instead, nothing
            // written, and the next start reads the version again.
            final boolean version_there;
            try
            {
                version_there = step_finds(STEP_TABLE_SQL, "orma_schema");
            }
            catch (Exception e2)
            {
                throw new IllegalStateException("ERR:CDBV:004:the version did not read: " + e.getMessage(), e);
            }
            if (version_there)
            {
                throw new IllegalStateException("ERR:CDBV:005:orma_schema is there and did not read: " + e.getMessage(),
                                                e);
            }

            ret = 0;

            try
            {
                final String update_001 = "CREATE TABLE orma_schema (db_version INTEGER NOT NULL);";
                run_multi_sql(update_001);
                final String update_002 = "insert into orma_schema values ('0');";
                run_multi_sql(update_002);
            }
            catch (Exception e2)
            {
                Log.i(TAG, "ERR:CDBV:003:" + e2.getMessage());
                e2.printStackTrace();
            }
        }
        finally
        {
            try
            {
                statement.close();
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
            orma_global_sqlfreehand_lock.unlock();
        }

        return ret;
    }

    public static int get_current_db_legacy_version()
    {
        int ret = 0;

        orma_global_sqlfreehand_lock.lock();
        Statement statement = null;
        try
        {
            statement = sqldb.createStatement();
            ResultSet rs = statement.executeQuery(
                    "PRAGMA user_version");
            if (rs.next())
            {
                ret = rs.getInt(1);
            }
            try
            {
                rs.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:CLDBV:001:" + e.getMessage());
                e.printStackTrace();
            }

            try
            {
                statement.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:CLDBV:002:" + e.getMessage());
            }

            try
            {
                if (ret > 0)
                {
                    set_new_db_version(ret);
                }
            }
            catch (Exception e2)
            {
                e2.printStackTrace();
            }

            return ret;
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }
        finally
        {
            try
            {
                statement.close();
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
            orma_global_sqlfreehand_lock.unlock();
        }

        return ret;
    }

    /**
     * Writes {@code new_version} as the version of the schema. KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): never
     * lower than the version there, in orma_schema as in the highest version written (highest_db_version), which
     * goes first: in a step, a failure after it takes it back with the rest of the step. Before, a released build
     * wrote its own version over a newer one at every open (update_db), and the newer build, back, ran every step
     * after it again. In a step, a version that was not written fails the step, as a statement of it would.
     */
    public static void set_new_db_version(int new_version)
    {
        orma_global_sqlfreehand_lock.lock();
        try
        {
            if (new_version > highest_db_version())
            {
                run_multi_sql("PRAGMA user_version = " + new_version + ";");
            }
            final String update_001 = "update orma_schema set db_version='" + new_version
                                      + "' where CAST(db_version AS INTEGER) < " + new_version + ";";
            run_multi_sql(update_001);
            // KHANDAQ (Q9, 22.12.2026): an orma_schema with no row, as a kill between the two statements that make it
            // leaves it (get_current_db_version), gets one; an update alone would keep no version there, ever.
            final String update_002 = "insert into orma_schema select '" + new_version
                                      + "' where not exists (select 1 from orma_schema);";
            run_multi_sql(update_002);
        }
        catch (Exception e2)
        {
            Log.i(TAG, "ERR:SNDBV:001:" + e2.getMessage());
            e2.printStackTrace();
            if ((step_thread == Thread.currentThread()) && (step_failure == null))
            {
                step_failure = e2;
            }
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the highest version of the schema written in this database, kept
     * as PRAGMA user_version by set_new_db_version. The released builds before level C never write it (they read
     * it only when orma_schema says 0, get_current_db_legacy_version), so it stays when one of them writes its
     * own, lower version into orma_schema. Throws when it does not read.
     */
    static int highest_db_version() throws SQLException
    {
        orma_global_sqlfreehand_lock.lock();
        try (PreparedStatement statement = sqldb.prepareStatement("PRAGMA user_version");
             ResultSet rs = statement.executeQuery())
        {
            return rs.next() ? rs.getInt(1) : 0;
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
    }

    public static int update_db(final int current_db_version)
    {
        if (current_db_version < THIS_DB_SCHEMA_VERSION)
        {
            // KHANDAQ (Q9, 22.12.2026): a step failed; the version stays at the last step that went through
            return current_db_version;
        }
        if (current_db_version > THIS_DB_SCHEMA_VERSION)
        {
            // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the database of a newer build keeps its version, and
            // nothing is written: that build, back, runs none of its steps again
            return current_db_version;
        }
        set_new_db_version(THIS_DB_SCHEMA_VERSION);
        // return the updated DB VERSION
        return THIS_DB_SCHEMA_VERSION;
    }

    /**
     * KHANDAQ (Q9, 22.12.2026): the schema steps after {@code from_version} up to {@code to_version}, each in a
     * transaction of its own that writes its version too. Returns {@code to_version}.
     *
     * <p>A step that fails is rolled back and not counted: its version is not written, the steps after it wait, and
     * the next start runs that step again. Before, each statement went by itself and the version was written once,
     * at the end: a step that failed was only logged and never run again, and a kill in the middle ran every step
     * again at the next start. A version with no step writes nothing; update_db writes the last one.
     *
     * <p>KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the open stops there: once the failure is counted, this throws
     * (ERR:STEP:010), init with it, and the start goes to the page of a profile that does not open. Before, the open
     * went on at the version before, and the code of the new version wrote into columns and tables that were not
     * there: the rows it stored then did not go in.
     *
     * <p>Nothing of a step has to run outside a transaction: the steps make, copy and drop tables, add columns, make
     * indexes and triggers and update rows, and SQLite does all of it inside one. What cannot, the PRAGMAs of the
     * journal, runs before the steps in init() and sets the same values at every start. What the old way left after a
     * kill, steps done with an older version written, the steps meet again: a rebuild of a table cut short is dealt
     * with first (finish_cut_rebuilds), and while a step runs, its statements are made repeatable
     * (repeatable_step_sql).
     *
     * <p>A step that failed STEP_FAILED_STARTS starts in a row runs the old way at the next (STEP_FAILED_TABLE); the
     * steps after it run in transactions again. A failure the old way does not pass over stops the open there too.
     *
     * <p>KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): from 0 only over tables that hold no row: it throws otherwise,
     * before any step (refuse_steps_over_rows).
     */
    public static int run_schema_steps(final int from_version, final int to_version)
    {
        if (from_version == 0)
        {
            refuse_steps_over_rows();
        }
        int done = from_version;
        // What stopped the steps: the failure of a step, or of the driver.
        Exception stopped = null;
        // The connection the steps begin on, should another open take sqldb meanwhile.
        final Connection steps_db = sqldb;
        orma_global_sqlfreehand_lock.lock();
        try
        {
            steps_db.setAutoCommit(false);
            step_thread = Thread.currentThread();
            if (finish_cut_rebuilds() > 0)
            {
                steps_db.commit();
            }
            // {version, starts}: the step the last starts failed, and how many in a row
            final int[] failed = failed_step();
            for (int next = from_version + 1; next <= to_version; next++)
            {
                Log.i(TAG, "trifa:calling schema upgrade callback function for " + (next - 1) + " -> " + next);
                step_failure = null;
                step_runs = 0;
                step_version = next;
                step_old_way = next == failed[0] && failed[1] >= STEP_FAILED_STARTS;
                if (step_old_way)
                {
                    Log.i(TAG, "STEP:" + next + " failed " + failed[1] + " starts in a row, runs the old way now");
                }
                try
                {
                    if (schema_upgrade_callback_function != null)
                    {
                        schema_upgrade_callback_function.upgrade(next - 1, next);
                    }
                }
                catch (Exception e)
                {
                    if (step_failure == null)
                    {
                        step_failure = e;
                    }
                }
                // The old way is for the step's own statements; its version and its count fail it as before.
                step_old_way = false;
                if (step_runs > 0 && step_failure == null)
                {
                    set_new_db_version(next);
                }
                if (next == failed[0] && step_failure == null)
                {
                    forget_failed_step();
                }
                if (step_failure != null)
                {
                    stopped = step_failure;
                    Log.i(TAG, "ERR:STEP:001:" + next + ":" + step_failure.getMessage());
                    steps_db.rollback();
                    count_failed_step(next, next == failed[0] ? failed[1] + 1 : 1);
                    steps_db.commit();
                    break;
                }
                if (step_runs > 0 || next == failed[0])
                {
                    steps_db.commit();
                }
                done = next;
            }
        }
        catch (Exception e)
        {
            // A step that threw, or a transaction the driver could not begin or end: that step is not counted.
            Log.i(TAG, "ERR:STEP:002:" + e.getMessage());
            if (stopped == null)
            {
                stopped = e;
            }
        }
        finally
        {
            step_thread = null;
            step_failure = null;
            step_old_way = false;
            try
            {
                // What a step that did not end left goes; after a commit there is nothing to undo.
                steps_db.rollback();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:STEP:003:" + e.getMessage());
            }
            try
            {
                steps_db.setAutoCommit(true);
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:STEP:004:" + e.getMessage());
            }
            orma_global_sqlfreehand_lock.unlock();
        }
        if (stopped != null)
        {
            throw new IllegalStateException("ERR:STEP:010:the step after " + done + " did not go through: "
                                            + stopped.getMessage(), stopped);
        }
        return done;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, W8b): every row of each of {@code tables} goes, in one transaction: all of them,
     * or none when a statement or the driver fails. True when the commit went through. The import of a Tox save over
     * the profile wipes the tables of its chats this way at the start (trifa.ImportSwap); deleteFrom...().execute()
     * keeps no failure, and a wipe cut short left some tables of the profile before beside the save of the new one.
     */
    public static boolean delete_all_rows_in_one_transaction(final String... tables)
    {
        final Connection db = sqldb;
        if (db == null)
        {
            return false;
        }
        boolean done = false;
        orma_global_sqlfreehand_lock.lock();
        try
        {
            db.setAutoCommit(false);
            for (final String table : tables)
            {
                try (Statement statement = db.createStatement())
                {
                    statement.executeUpdate("DELETE FROM \"" + table + "\"");
                }
            }
            db.commit();
            done = true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:DELALL:001:" + e.getMessage());
        }
        finally
        {
            if (!done)
            {
                try
                {
                    db.rollback();
                }
                catch (Exception e)
                {
                    Log.i(TAG, "ERR:DELALL:002:" + e.getMessage());
                }
            }
            try
            {
                db.setAutoCommit(true);
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:DELALL:003:" + e.getMessage());
            }
            orma_global_sqlfreehand_lock.unlock();
        }
        return done;
    }

    private static boolean check_db_open()
    {
        boolean ret2 = false;
        try
        {
            Statement statement = sqldb.createStatement();
            ResultSet rs = statement.executeQuery(
                    "SELECT count(*) as sqlite_master_count FROM sqlite_master");
            if (rs.next())
            {
                long ret3 = rs.getLong("sqlite_master_count");
                ret2 = true;
            }
            else
            {
                Log.i(TAG, "ERR:CHECK_DB_OPEN:001:can not read sqlite_master table");
                throw new RuntimeException();
            }

            try
            {
                statement.close();
            }
            catch (Exception ignored)
            {
                Log.i(TAG, "ERR:CHECK_DB_OPEN:002:can not close statement");
                throw new RuntimeException();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "ERR:CHECK_DB_OPEN:003:some other error opening the DB");
            throw new RuntimeException(e);
        }
        Log.i(TAG, "INFO:CHECK_DB_OPEN:003:DB is open");
        return ret2;
    }

    /** Opens the encrypted DB briefly to verify the passphrase without running migrations. */
    public static boolean probeEncryptedDatabase(final String db_file_path, final String secrect_key)
    {
        if ((db_file_path == null) || (secrect_key == null) || secrect_key.isEmpty())
        {
            return false;
        }

        // KHANDAQ (#10): the xerial driver opens with READWRITE|CREATE — probing a missing path would
        // CREATE an empty database and "succeed". A probe must never invent a database: during the
        // crash-safe rekey that turned a recoverable crash into deleting the .oldk backups.
        final java.io.File f = new java.io.File(db_file_path);
        if (!f.isFile() || f.length() == 0)
        {
            return false;
        }

        Connection probe = null;
        Statement statement = null;
        ResultSet rs = null;
        try
        {
            Class.forName("org.sqlite.JDBC");
            probe = DriverManager.getConnection("jdbc:sqlite:" + db_file_path, null, secrect_key);
            statement = probe.createStatement();
            rs = statement.executeQuery("SELECT count(*) as sqlite_master_count FROM sqlite_master");
            return rs.next();
        }
        catch (Exception e)
        {
            return false;
        }
        finally
        {
            try
            {
                if (rs != null)
                {
                    rs.close();
                }
            }
            catch (Exception ignored)
            {
            }
            try
            {
                if (statement != null)
                {
                    statement.close();
                }
            }
            catch (Exception ignored)
            {
            }
            try
            {
                if (probe != null)
                {
                    probe.close();
                }
            }
            catch (Exception ignored)
            {
            }
        }
    }

    /**
     * KHANDAQ (#10 change password): re-encrypt a CLOSED SQLCipher database file in place with a new
     * passphrase. Opens with the old key, checkpoints any WAL into the main file, PRAGMA rekey's to
     * the new key, closes, then verifies the file opens with the new key. Both keys must be plain
     * hex/base64 strings (the app's derived hashes are); anything else is rejected. Returns true only
     * if the file verifiably opens with the new key afterwards. MUST only be called when no other
     * connection has the file open (fresh process, before DB init).
     */
    public static boolean rekeyEncryptedDatabase(final String db_file_path, final String old_key, final String new_key)
    {
        if ((db_file_path == null) || (old_key == null) || old_key.isEmpty()
            || (new_key == null) || new_key.isEmpty())
        {
            return false;
        }
        // Only new_key is embedded in a PRAGMA string literal — it is always a derived hash
        // (hex/base64). old_key goes through the driver's password parameter, which escapes it
        // itself: auto-generated keys legitimately contain punctuation (!§$%&()=?,.;:-_+) and must
        // NOT be rejected, or "set first password" for skip-mode profiles would always abort.
        if (!new_key.matches("[A-Za-z0-9+/=]+"))
        {
            Log.i(TAG, "rekeyEncryptedDatabase: refusing new key with unexpected characters");
            return false;
        }

        Connection con = null;
        Statement statement = null;
        try
        {
            Class.forName("org.sqlite.JDBC");
            con = DriverManager.getConnection("jdbc:sqlite:" + db_file_path, null, old_key);
            statement = con.createStatement();
            // fold any WAL content into the main file so the re-encrypted file is complete
            try
            {
                statement.execute("PRAGMA wal_checkpoint(TRUNCATE);");
            }
            catch (Exception ignored)
            {
                // not in WAL mode — fine
            }
            // KHANDAQ (security): escape here too. PRAGMA key below is escaped and this was not, so a
            // passphrase containing a quote produced different SQL than the one used to reopen the file:
            // "a'; --" rekeys the database to "a" and the app then tries to open it with "a''; --",
            // which no longer matches — the database becomes unreadable with the password the user set.
            statement.execute("PRAGMA rekey = '" + escapeKeyLiteral(new_key) + "';");
        }
        catch (Exception e)
        {
            Log.i(TAG, "rekeyEncryptedDatabase:EE:" + e.getMessage());
            return false;
        }
        finally
        {
            try
            {
                if (statement != null)
                {
                    statement.close();
                }
            }
            catch (Exception ignored)
            {
            }
            try
            {
                if (con != null)
                {
                    con.close();
                }
            }
            catch (Exception ignored)
            {
            }
        }

        return probeEncryptedDatabase(db_file_path, new_key);
    }

    /**
     * KHANDAQ (#10): the IOCipher container (files.db) is also a SQLCipher database, but libsqlfs
     * hardcodes cipher_page_size = 8192 while the JDBC driver's implicit keying assumes the 4096
     * default — so the normal probe/rekey NEVER open it. These variants connect WITHOUT a password
     * (the driver skips keying entirely for an empty password) and apply PRAGMA key +
     * PRAGMA cipher_page_size manually before touching the schema.
     */
    public static boolean probeEncryptedDatabaseWithPageSize(final String db_file_path, final String secrect_key,
                                                             final int cipher_page_size)
    {
        if ((db_file_path == null) || (secrect_key == null) || secrect_key.isEmpty())
        {
            return false;
        }
        final java.io.File f = new java.io.File(db_file_path);
        if (!f.isFile() || f.length() == 0)
        {
            return false;
        }

        Connection probe = null;
        Statement statement = null;
        ResultSet rs = null;
        try
        {
            Class.forName("org.sqlite.JDBC");
            probe = DriverManager.getConnection("jdbc:sqlite:" + db_file_path);
            statement = probe.createStatement();
            statement.execute("PRAGMA key = '" + escapeKeyLiteral(secrect_key) + "';");
            statement.execute("PRAGMA cipher_page_size = " + cipher_page_size + ";");
            rs = statement.executeQuery("SELECT count(*) as sqlite_master_count FROM sqlite_master");
            return rs.next();
        }
        catch (Exception e)
        {
            return false;
        }
        finally
        {
            try
            {
                if (rs != null)
                {
                    rs.close();
                }
            }
            catch (Exception ignored)
            {
            }
            try
            {
                if (statement != null)
                {
                    statement.close();
                }
            }
            catch (Exception ignored)
            {
            }
            try
            {
                if (probe != null)
                {
                    probe.close();
                }
            }
            catch (Exception ignored)
            {
            }
        }
    }

    /**
     * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.6, 26.12.2026): as probeEncryptedDatabaseWithPageSize, then SQLite's
     * integrity_check of the whole file: true only when it answers "ok" and nothing else. It reads every page, so it
     * takes as long as the file is big: only for a copy not known to be whole (a media store of a version 1 backup
     * that does not match its digest), never at the start.
     */
    public static boolean checkEncryptedDatabaseWithPageSize(final String db_file_path, final String secrect_key,
                                                             final int cipher_page_size)
    {
        if ((db_file_path == null) || (secrect_key == null) || secrect_key.isEmpty())
        {
            return false;
        }
        final java.io.File f = new java.io.File(db_file_path);
        if (!f.isFile() || f.length() == 0)
        {
            return false;
        }
        try
        {
            Class.forName("org.sqlite.JDBC");
        }
        catch (ClassNotFoundException e)
        {
            return false;
        }
        try (Connection check = DriverManager.getConnection("jdbc:sqlite:" + db_file_path);
             Statement statement = check.createStatement())
        {
            statement.execute("PRAGMA key = '" + escapeKeyLiteral(secrect_key) + "';");
            statement.execute("PRAGMA cipher_page_size = " + cipher_page_size + ";");
            try (ResultSet rs = statement.executeQuery("PRAGMA integrity_check"))
            {
                return rs.next() && "ok".equals(rs.getString(1)) && !rs.next();
            }
        }
        catch (Exception e)
        {
            return false;
        }
    }

    public static boolean rekeyEncryptedDatabaseWithPageSize(final String db_file_path, final String old_key,
                                                             final String new_key, final int cipher_page_size)
    {
        if ((db_file_path == null) || (old_key == null) || old_key.isEmpty()
            || (new_key == null) || new_key.isEmpty())
        {
            return false;
        }
        if (!new_key.matches("[A-Za-z0-9+/=]+"))
        {
            Log.i(TAG, "rekeyEncryptedDatabaseWithPageSize: refusing new key with unexpected characters");
            return false;
        }

        Connection con = null;
        Statement statement = null;
        try
        {
            Class.forName("org.sqlite.JDBC");
            con = DriverManager.getConnection("jdbc:sqlite:" + db_file_path);
            statement = con.createStatement();
            statement.execute("PRAGMA key = '" + escapeKeyLiteral(old_key) + "';");
            statement.execute("PRAGMA cipher_page_size = " + cipher_page_size + ";");
            try
            {
                statement.execute("PRAGMA wal_checkpoint(TRUNCATE);");
            }
            catch (Exception ignored)
            {
            }
            // KHANDAQ (security): escape here too. PRAGMA key below is escaped and this was not, so a
            // passphrase containing a quote produced different SQL than the one used to reopen the file:
            // "a'; --" rekeys the database to "a" and the app then tries to open it with "a''; --",
            // which no longer matches — the database becomes unreadable with the password the user set.
            statement.execute("PRAGMA rekey = '" + escapeKeyLiteral(new_key) + "';");
        }
        catch (Exception e)
        {
            Log.i(TAG, "rekeyEncryptedDatabaseWithPageSize:EE:" + e.getMessage());
            return false;
        }
        finally
        {
            try
            {
                if (statement != null)
                {
                    statement.close();
                }
            }
            catch (Exception ignored)
            {
            }
            try
            {
                if (con != null)
                {
                    con.close();
                }
            }
            catch (Exception ignored)
            {
            }
        }

        return probeEncryptedDatabaseWithPageSize(db_file_path, new_key, cipher_page_size);
    }

    /** SQL string-literal escaping for PRAGMA key: the only dangerous character is a single quote. */
    private static String escapeKeyLiteral(final String key)
    {
        return key.replace("'", "''");
    }

    public static void shutdown()
    {
        Log.i(TAG, "SHUTDOWN:start");
        // KHANDAQ (ANR, 16.12.2026): the reader first, and one still being opened is dropped.
        close_reader();
        try
        {
            sqldb.close();
        }
        catch (Exception e2)
        {
            Log.i(TAG, "ERR:SHUTDOWN:001:" + e2.getMessage());
            e2.printStackTrace();
        }
        Log.i(TAG, "SHUTDOWN:finished");
    }

    public static void init(final int db_schema_version) throws Exception
    {
        THIS_DB_SCHEMA_VERSION = db_schema_version;

        Log.i(TAG, "INIT:start");
        // create a database connection
        try
        {
            Class.forName("org.sqlite.JDBC");
        }
        catch(Exception e)
        {
        }

        try
        {
            // HINT: "user" is always "NULL" here
            sqldb = DriverManager.getConnection("jdbc:sqlite:" + OrmaDatabase.db_file_path, null, OrmaDatabase.secrect_key);
        }
        catch(Exception e)
        {
            throw new RuntimeException(e);
        }

        // HINT: check if the database can be opened (e.g. the password for an sqlcipher db is correct), if not throw RuntimeException
        check_db_open();

        if (OrmaDatabase.wal_mode)
        {
            Log.i(TAG, "INIT:journal_mode=" + run_query_for_single_result("PRAGMA journal_mode;"));
            Log.i(TAG, "INIT:journal_size_limit=" + run_query_for_single_result("PRAGMA journal_size_limit;"));

            // set WAL mode
            final String set_wal_mode = "PRAGMA journal_mode = WAL;";
            run_multi_sql(set_wal_mode);
            Log.i(TAG, "INIT:setting WAL mode");

            Log.i(TAG, "INIT:journal_mode=" + run_query_for_single_result("PRAGMA journal_mode;"));
            Log.i(TAG, "INIT:journal_size_limit=" + run_query_for_single_result("PRAGMA journal_size_limit;"));
            Log.i(TAG, "INIT:wal_autocheckpoint=" + run_query_for_single_result("PRAGMA wal_autocheckpoint;"));

            // set journal and wal size limit to 10 MB
            final String set_journal_size_limit = "PRAGMA journal_size_limit = " + (10 * 1024 * 1024) + ";";
            run_multi_sql(set_journal_size_limit);
            Log.i(TAG, "INIT:setting journal_size_limit");

            // set wal_autocheckpoint
            final String set_wal_autocheckpoint = "PRAGMA wal_autocheckpoint = 1000;";
            run_multi_sql(set_wal_autocheckpoint);
            Log.i(TAG, "INIT:setting wal_autocheckpoint");


            Log.i(TAG, "INIT:journal_mode=" + run_query_for_single_result("PRAGMA journal_mode;"));
            Log.i(TAG, "INIT:journal_size_limit=" + run_query_for_single_result("PRAGMA journal_size_limit;"));
            Log.i(TAG, "INIT:wal_autocheckpoint=" + run_query_for_single_result("PRAGMA wal_autocheckpoint;"));
        } else {
            // turn off WAL mode (since this setting will persist inside the database even after a restart)
            final String set_wal_mode = "PRAGMA journal_mode = DELETE;";
            run_multi_sql(set_wal_mode);
            Log.i(TAG, "INIT:turning OFF WAL mode");
        }

        Log.i(TAG, "loaded:sqlite:" + get_current_sqlite_version());

        // --------------- CREATE THE DATABASE ---------------
        // --------------- CREATE THE DATABASE ---------------
        // --------------- CREATE THE DATABASE ---------------
        // --------------- CREATE THE DATABASE ---------------
        open_schema();
        // --------------- CREATE THE DATABASE ---------------
        // --------------- CREATE THE DATABASE ---------------
        // --------------- CREATE THE DATABASE ---------------
        // --------------- CREATE THE DATABASE ---------------
        // KHANDAQ (ANR, 16.12.2026): the schema is final here; the main thread's reader opens on a thread of its own.
        open_reader_later();
        Log.i(TAG, "INIT:finished");
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): what init does with the schema of the database it opened, on sqldb:
     * the version read, the steps after it up to THIS_DB_SCHEMA_VERSION, the version written. Returns the version the
     * database is at then. Taken out of init, for the tests of the open. The version read is the higher of
     * orma_schema and the highest version written (highest_db_version). A step that does not go through stops it:
     * it throws (run_schema_steps), as init does then. A profile of Khandaq that says no version opens from
     * FIRST_KHANDAQ_SCHEMA (khandaq_profile_without_version). Then the columns a step passed over are added
     * (add_missing_columns).
     */
    public static int open_schema()
    {
        current_db_schema_version = get_current_db_version();
        if (current_db_schema_version == 0)
        {
            // HINT: try to read "PRAGMA user_version" and see if there is some legacy value there
            current_db_schema_version = get_current_db_legacy_version();
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the higher of orma_schema and the highest version written: a
        // released build before level C writes its own, lower version into orma_schema, and the steps after it
        // would run again. One that does not read fails the open, nothing written, as orma_schema's does.
        final int highest;
        try
        {
            highest = highest_db_version();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("ERR:CDBV:006:the highest version did not read: " + e.getMessage(), e);
        }
        if (highest > current_db_schema_version)
        {
            Log.i(TAG, "trifa:orma_schema says " + current_db_schema_version + ", the highest version " + highest);
            current_db_schema_version = highest;
        }
        if ((current_db_schema_version == 0) && khandaq_profile_without_version())
        {
            Log.i(TAG, "trifa:no version over the rows of a profile of Khandaq: from " + FIRST_KHANDAQ_SCHEMA);
            current_db_schema_version = FIRST_KHANDAQ_SCHEMA;
        }
        Log.i(TAG, "trifa:current_db_version=" + current_db_schema_version);
        if ((current_db_schema_version < 0) || (THIS_DB_SCHEMA_VERSION < 0))
        {
            Log.i(TAG, "trifa:current_db_schema_version and/or THIS_DB_SCHEMA_VERSION are negative numbers, this is not allowed!");
        }
        if ((current_db_schema_version == 0) && (THIS_DB_SCHEMA_VERSION == 0))
        {
            Log.i(TAG, "trifa:current_db_schema_version and THIS_DB_SCHEMA_VERSION are both 0, this is not allowed!");
        }
        if (current_db_schema_version < THIS_DB_SCHEMA_VERSION)
        {
            // KHANDAQ (Q9, 22.12.2026): each step in a transaction of its own, counted only when it went through
            current_db_schema_version = run_schema_steps(current_db_schema_version, THIS_DB_SCHEMA_VERSION);
        }
        current_db_schema_version = update_db(current_db_schema_version);
        add_missing_columns(Math.min(current_db_schema_version, THIS_DB_SCHEMA_VERSION));
        Log.i(TAG, "trifa:new_db_version=" + current_db_schema_version);
        return current_db_schema_version;
    }

    /**
     * The reader of the database init opened, opened on a thread of its own, in WAL only; the one before is closed.
     * Returns that thread (for tests).
     */
    static Thread open_reader_later()
    {
        final long generation;
        synchronized (READER_LOCK)
        {
            generation = ++reader_generation;
            close_reader_locked();
        }
        final Thread opener = new Thread(() -> open_reader(generation), "kq-db-reader");
        opener.setDaemon(true);
        opener.start();
        return opener;
    }

    static void open_reader(final long generation)
    {
        Connection opened = null;
        try
        {
            final String journal = run_query_for_single_result("PRAGMA journal_mode;");
            if (!wal_mode || !"wal".equalsIgnoreCase(journal))
            {
                Log.i(TAG, "READER:none, the journal is " + journal);
                return;
            }
            opened = reader_connector.call();
            try (Statement statement = opened.createStatement())
            {
                statement.execute("PRAGMA query_only = 1;");
                statement.execute("PRAGMA busy_timeout = " + READER_BUSY_MS + ";");
                // The key opens it and the schema reads, before a read of the main thread takes it.
                try (ResultSet rs = statement.executeQuery("SELECT count(*) FROM sqlite_master"))
                {
                    rs.next();
                }
            }
            final Thread main = Looper.getMainLooper().getThread();
            synchronized (READER_LOCK)
            {
                if (generation == reader_generation)
                {
                    reader_thread = main;
                    reader = opened;
                    opened = null;
                    Log.i(TAG, "READER:open");
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "READER:none:" + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
        finally
        {
            close_quietly(opened);
        }
    }

    /** The reader closed, and one being opened dropped: at shutdown, and before a database file is replaced. */
    public static void close_reader()
    {
        synchronized (READER_LOCK)
        {
            reader_generation++;
            close_reader_locked();
        }
    }

    private static void close_reader_locked()
    {
        final Connection was = reader;
        reader = null;
        close_quietly(was);
    }

    private static void close_quietly(final Connection connection)
    {
        if (connection != null)
        {
            try
            {
                connection.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "READER:close:" + e.getMessage());
            }
        }
    }

    /** Whether the reader is open (for tests). */
    public static boolean reader_open()
    {
        return reader != null;
    }

    /** The reader when this is the main thread and it is open, or null. */
    private static Connection reader_of_this_thread()
    {
        return (Thread.currentThread() == reader_thread) ? reader : null;
    }

    /**
     * The statement of a read (toList(), count()): on the reader for the main thread while it is open, else on sqldb
     * as before. The main thread's statements a failed read left open on the reader are closed first: the snapshot
     * of one would keep the WAL from being checkpointed.
     */
    static PreparedStatement prepare_read(final String sql) throws SQLException
    {
        final Connection on = reader_of_this_thread();
        if (on != null)
        {
            close_left_reads();
            try
            {
                final PreparedStatement statement = on.prepareStatement(sql);
                reader_reads.add(statement);
                return statement;
            }
            catch (SQLException e)
            {
                if (!on.isClosed())
                {
                    throw e;
                }
                // Closed as this read began: sqldb, as with no reader.
            }
        }
        return sqldb.prepareStatement(sql);
    }

    /**
     * Takes {@code lock}, one of orma_global_readwritelock's that a read of sqldb takes (Filetransfer's), unless this
     * read is on the reader: a connection of its own, which no raw statement of sqldb holds up. True: taken.
     * KHANDAQ (ANR, 16.12.2026): on an emulator, Filetransfer.toList of the main thread (MainActivity's resume of
     * stalled transfers) stood 3.9 s on the lock while one raw statement wrote.
     */
    static boolean lock_unless_on_reader(final Lock lock)
    {
        if (reader_of_this_thread() != null)
        {
            return false;
        }
        lock.lock();
        return true;
    }

    private static void close_left_reads()
    {
        for (final Statement statement : reader_reads)
        {
            try
            {
                if (!statement.isClosed())
                {
                    statement.close();
                }
            }
            catch (Exception ignored)
            {
            }
        }
        reader_reads.clear();
    }

    /*
     * Runs SQL statements that are seperated by ";" character
     */
    public static void run_multi_sql(String sql_multi)
    {
        // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): gathered, not run (add_missing_columns)
        final List<String> gathering = step_gathering.get();
        if (gathering != null)
        {
            gathering.add(sql_multi);
            return;
        }
        orma_global_sqlfreehand_lock.lock();
        try
        {
            Statement statement = null;
            // KHANDAQ (Q9, 22.12.2026): a statement of a schema step is made repeatable, and its failure fails the step
            final boolean in_step = step_thread == Thread.currentThread();
            if (in_step)
            {
                step_runs++;
            }

            String[] queries = sql_multi.split(";");
            for (String query : queries)
            {
                if (in_step)
                {
                    query = step_statement(query);
                    if (query == null)
                    {
                        continue;
                    }
                }
                try
                {
                    statement = sqldb.createStatement();
                    statement.setQueryTimeout(10);  // set timeout to x sec.
                }
                catch (Exception e)
                {
                    Log.i(TAG, "ERR:MS:001:" + e.getMessage());
                }

                try
                {
                    if (ORMA_TRACE)
                    {
                        Log.i(TAG, "sql=" + query);
                    }
                    statement.executeUpdate(query);
                    group_db_writes.incrementAndGet(); // KHANDAQ (power, task 10): raw SQL may touch any table
                    message_writes.incrementAndGet();
                    direct_message_writes.incrementAndGet();
                }
                catch (Exception e)
                {
                    Log.i(TAG, "ERR:MS:002:" + e.getMessage());
                    if (in_step)
                    {
                        step_failed(query, e);
                    }
                }

                try
                {
                    statement.close();
                }
                catch (Exception e)
                {
                    Log.i(TAG, "ERR:MS:003:" + e.getMessage());
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:MS:004:" + e.getMessage());
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
    }

    /*
     * KHANDAQ (Q9, 22.12.2026): what makes a statement of a schema step repeatable (repeatable_step_sql).
     */
    private static final Pattern STEP_ADD_COLUMN = Pattern.compile(
            "^\\s*ALTER\\s+TABLE\\s+[`\"]?(\\w+)[`\"]?\\s+ADD\\s+(?:COLUMN\\s+)?[`\"]?(\\w+)[`\"]?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern STEP_CREATE = Pattern.compile(
            "^(\\s*CREATE\\s+(?:UNIQUE\\s+)?(?:INDEX|TABLE)\\s+)(?!\\s*IF\\s+NOT\\s+EXISTS\\b)",
            Pattern.CASE_INSENSITIVE);
    private static final String STEP_TABLE_SQL =
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? COLLATE NOCASE";
    private static final String STEP_COLUMN_SQL = "SELECT 1 FROM pragma_table_info(?) WHERE name = ? COLLATE NOCASE";
    /** How the name of a table's copy begins while a step rebuilds the table. */
    private static final String STEP_COPY_PREFIX = "__temp_";

    /** A statement of the step under way as it is to run, or null: blank, after a failure, or nothing left to do. */
    private static String step_statement(final String query)
    {
        if (step_failure != null || query.trim().isEmpty())
        {
            return null;
        }
        try
        {
            return repeatable_step_sql(query);
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:MS:005:" + e.getMessage());
            if (step_old_way)
            {
                return query; // as the old way ran it
            }
            step_failure = e;
            return null;
        }
    }

    /**
     * A statement of the step under way failed. In the step's transaction it fails the step: nothing of the step runs
     * after it, and the step is rolled back. Run the old way, it is passed over when passed_over_the_old_way says so,
     * and the log says which; otherwise it fails the step as at the starts before.
     */
    private static void step_failed(final String query, final Exception e)
    {
        if (step_old_way && passed_over_the_old_way(query, e))
        {
            Log.i(TAG, "ERR:STEP:005:" + step_version + ":" + query.trim());
        }
        else if (step_failure == null)
        {
            step_failure = e;
        }
    }

    /** A statement that makes a column or a table: what the old way may find there already. */
    private static final Pattern STEP_COLUMN_OR_TABLE = Pattern.compile(
            "^\\s*(?:ALTER\\s+TABLE|CREATE\\s+(?:TEMP(?:ORARY)?\\s+)?TABLE)\\b", Pattern.CASE_INSENSITIVE);

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): whether the old way passes over a statement that failed. An ALTER
     * TABLE or a CREATE TABLE only when SQLite said that what it makes is there already ("duplicate column",
     * "already exists"); an update, an index, a trigger or any other statement whatever the failure, as before.
     * Before, the old way counted the step without a column or a table that did not go in, for good, and the rows
     * the code wrote there did not go in.
     */
    private static boolean passed_over_the_old_way(final String query, final Throwable e)
    {
        if (!STEP_COLUMN_OR_TABLE.matcher(query).find())
        {
            return true;
        }
        Throwable cause = e;
        for (int depth = 0; (cause != null) && (depth < 8); depth++)
        {
            final String message = String.valueOf(cause.getMessage()).toLowerCase(Locale.ROOT);
            if (message.contains("duplicate column") || message.contains("already exists"))
            {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** {version, starts}: the step the last starts failed and how many in a row, or {0, 0} (STEP_FAILED_TABLE). */
    private static int[] failed_step()
    {
        try
        {
            if (step_finds(STEP_TABLE_SQL, STEP_FAILED_TABLE))
            {
                try (PreparedStatement statement = sqldb.prepareStatement(
                        "SELECT db_version, starts FROM " + STEP_FAILED_TABLE); ResultSet rs = statement.executeQuery())
                {
                    if (rs.next())
                    {
                        return new int[]{rs.getInt(1), rs.getInt(2)};
                    }
                }
            }
        }
        catch (Exception e)
        {
            // Not read, not counted: the steps run as they would with no count.
            Log.i(TAG, "ERR:STEP:006:" + e.getMessage());
        }
        return new int[]{0, 0};
    }

    /** The step {@code version} failed, the {@code starts}th start in a row: after its rollback, before the commit. */
    private static void count_failed_step(final int version, final int starts) throws SQLException
    {
        try (Statement statement = sqldb.createStatement())
        {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + STEP_FAILED_TABLE
                                    + " (db_version INTEGER NOT NULL, starts INTEGER NOT NULL)");
            statement.executeUpdate("DELETE FROM " + STEP_FAILED_TABLE);
            statement.executeUpdate("INSERT INTO " + STEP_FAILED_TABLE + " (db_version, starts) VALUES (" + version
                                    + ", " + starts + ")");
        }
    }

    /** The step that failed went through: its count goes, in the step's transaction. */
    private static void forget_failed_step()
    {
        try (Statement statement = sqldb.createStatement())
        {
            statement.executeUpdate("DROP TABLE IF EXISTS " + STEP_FAILED_TABLE);
        }
        catch (Exception e)
        {
            // The count stays, of a version that is done: no start runs that step again.
            Log.i(TAG, "ERR:STEP:007:" + e.getMessage());
        }
    }

    /**
     * A statement of a schema step, made repeatable: null for a column that is there already, and an index or a table
     * made only if it is not there. Any other statement repeats as it is: an UPDATE; a rebuild's copy, drop, rename.
     */
    private static String repeatable_step_sql(final String query) throws SQLException
    {
        final Matcher add = STEP_ADD_COLUMN.matcher(query);
        if (add.find())
        {
            return step_finds(STEP_COLUMN_SQL, add.group(1), add.group(2)) ? null : query;
        }
        return STEP_CREATE.matcher(query).replaceFirst("$1IF NOT EXISTS ");
    }

    /**
     * Before the steps, the copies that a rebuild of the old way left when a kill cut it short: a step that rebuilt a
     * table X made __temp_X, copied X into it, dropped X and renamed the copy X, each statement by itself. A copy goes
     * while its table is there; once the drop went through but not the rename, it becomes the table. Returns how many
     * there were.
     */
    private static int finish_cut_rebuilds() throws SQLException
    {
        final List<String> copies = new ArrayList<>();
        try (PreparedStatement statement = sqldb.prepareStatement(
                "SELECT name FROM sqlite_master WHERE type = 'table'"); ResultSet rs = statement.executeQuery())
        {
            while (rs.next())
            {
                final String name = rs.getString(1);
                if (name != null && name.regionMatches(true, 0, STEP_COPY_PREFIX, 0, STEP_COPY_PREFIX.length()))
                {
                    copies.add(name);
                }
            }
        }
        for (final String copy : copies)
        {
            final String table = copy.substring(STEP_COPY_PREFIX.length());
            try (Statement statement = sqldb.createStatement())
            {
                statement.executeUpdate(step_finds(STEP_TABLE_SQL, table)
                                        ? "DROP TABLE `" + copy + "`"
                                        : "ALTER TABLE `" + copy + "` RENAME TO `" + table + "`");
            }
            Log.i(TAG, "STEP:a rebuild cut short, of " + table);
        }
        return copies.size();
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): before the steps from nothing, which make a new profile's tables.
     * Over tables that hold rows they would rebuild each as the first steps made it, and the columns of every step
     * since would lose what they hold: such a database is a profile whose version went or did not read. Throws then,
     * and when its tables do not read, so that the open fails before any step and nothing is written. A new profile's
     * tables hold no row, nor do those of a first start that was cut short.
     */
    private static void refuse_steps_over_rows()
    {
        orma_global_sqlfreehand_lock.lock();
        try
        {
            final String held = table_with_rows();
            if (held != null)
            {
                throw new IllegalStateException("ERR:STEP:008:no steps from 0 over the rows of " + held);
            }
        }
        catch (SQLException e)
        {
            throw new IllegalStateException("ERR:STEP:009:no steps from 0 over tables that did not read: "
                                            + e.getMessage(), e);
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
    }

    /**
     * The first table that holds a row, or null: not SQLite's own nor Android's, and neither orma_schema nor the count
     * of failed starts (STEP_FAILED_TABLE).
     */
    private static String table_with_rows() throws SQLException
    {
        final List<String> tables = new ArrayList<>();
        try (PreparedStatement statement = sqldb.prepareStatement(
                "SELECT name FROM sqlite_master WHERE type = 'table'"); ResultSet rs = statement.executeQuery())
        {
            while (rs.next())
            {
                final String name = rs.getString(1);
                if (name != null && !name.regionMatches(true, 0, "sqlite_", 0, "sqlite_".length())
                    && !name.equalsIgnoreCase("android_metadata") && !name.equalsIgnoreCase("orma_schema")
                    && !name.equalsIgnoreCase(STEP_FAILED_TABLE))
                {
                    tables.add(name);
                }
            }
        }
        for (final String table : tables)
        {
            if (step_finds("SELECT 1 FROM `" + table.replace("`", "``") + "` LIMIT 1"))
            {
                return table;
            }
        }
        return null;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): whether a database that says no version is a profile of Khandaq:
     * its tables hold rows, and Filetransfer has the column of FIRST_KHANDAQ_SCHEMA. It opens from that version, the
     * steps after it being repeatable (repeatable_step_sql), and keeps its rows. Before, the steps from 0 refused it
     * and the profile did not open. Rows without that column are no profile of Khandaq: the steps from 0 refuse them
     * (refuse_steps_over_rows). Throws when the tables do not read.
     */
    private static boolean khandaq_profile_without_version()
    {
        orma_global_sqlfreehand_lock.lock();
        try
        {
            return (table_with_rows() != null) && step_finds(STEP_COLUMN_SQL, "Filetransfer", "transfer_start_ts");
        }
        catch (SQLException e)
        {
            throw new IllegalStateException("ERR:CDBV:007:no version, and the tables did not read: " + e.getMessage(),
                                            e);
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): the columns that the steps after FIRST_KHANDAQ_SCHEMA up to
     * {@code version} add and the database lacks, each added as its step adds it. The builds before level C counted
     * a step whose column did not go in (the old way, and every start before Q9), and the column stayed out for
     * good: the rows the code wrote into it did not go in. The statements of the steps are gathered, none run
     * (step_gathering); the columns of a table that is not there are left. Returns how many went in; throws when
     * the steps did not give their statements or a column did not go in: the open fails, and the next start tries
     * again.
     */
    static int add_missing_columns(final int version)
    {
        if ((schema_upgrade_callback_function == null) || (version <= FIRST_KHANDAQ_SCHEMA))
        {
            return 0;
        }
        orma_global_sqlfreehand_lock.lock();
        try
        {
            // the callback logs each version it is asked for: here, none of them runs
            Log.i(TAG, "trifa:the statements of the steps after " + FIRST_KHANDAQ_SCHEMA + " up to " + version
                       + ", gathered for their columns, none run");
            final List<String> gathered = new ArrayList<>();
            step_gathering.set(gathered);
            try
            {
                for (int next = FIRST_KHANDAQ_SCHEMA + 1; next <= version; next++)
                {
                    schema_upgrade_callback_function.upgrade(next - 1, next);
                }
            }
            finally
            {
                step_gathering.remove();
            }
            // the columns of each table, in lower case; none: the table is not there
            final Map<String, Set<String>> columns = new HashMap<>();
            int added = 0;
            for (final String sql : gathered)
            {
                for (final String query : sql.split(";"))
                {
                    final Matcher add = STEP_ADD_COLUMN.matcher(query);
                    if (!add.find())
                    {
                        continue;
                    }
                    final String table = add.group(1).toLowerCase(Locale.ROOT);
                    final String column = add.group(2).toLowerCase(Locale.ROOT);
                    Set<String> there = columns.get(table);
                    if (there == null)
                    {
                        there = table_columns(add.group(1));
                        columns.put(table, there);
                    }
                    if (there.isEmpty() || there.contains(column))
                    {
                        continue;
                    }
                    try (Statement statement = sqldb.createStatement())
                    {
                        statement.executeUpdate(query.trim());
                    }
                    there.add(column);
                    added++;
                    Log.i(TAG, "STEP:a column a step passed over, added: " + add.group(1) + "." + add.group(2));
                }
            }
            return added;
        }
        catch (Exception e)
        {
            throw new IllegalStateException("ERR:STEP:011:a column of the steps did not go in: " + e.getMessage(), e);
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
    }

    /** The names of the columns of {@code table}, in lower case: none when it is not there. */
    private static Set<String> table_columns(final String table) throws SQLException
    {
        final Set<String> names = new HashSet<>();
        try (PreparedStatement statement = sqldb.prepareStatement("SELECT name FROM pragma_table_info(?)"))
        {
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery())
            {
                while (rs.next())
                {
                    names.add(String.valueOf(rs.getString(1)).toLowerCase(Locale.ROOT));
                }
            }
        }
        return names;
    }

    /** Whether the query finds a row, on sqldb: inside the transaction of the step. */
    private static boolean step_finds(final String sql, final Object... args) throws SQLException
    {
        try (PreparedStatement statement = sqldb.prepareStatement(sql))
        {
            bind_args(statement, args);
            try (ResultSet rs = statement.executeQuery())
            {
                return rs.next();
            }
        }
    }

    public static String run_query_for_single_result(String sql_query)
    {
        String text_result = null;

        // KHANDAQ (ANR, 16.12.2026): a SELECT of the main thread on the reader, with no wait for sqldb's lock. A PRAGMA
        // or any other statement stays on sqldb: the reader is read only.
        final Connection on = reader_of_this_thread();
        if ((on != null) && (sql_query != null) && sql_query.trim().toLowerCase(Locale.ROOT).startsWith("select"))
        {
            close_left_reads();
            try (Statement statement = on.createStatement())
            {
                reader_reads.add(statement);
                try (ResultSet rs = statement.executeQuery(sql_query))
                {
                    if (rs.next())
                    {
                        final Object value = rs.getObject(1);
                        text_result = (value == null) ? null : value.toString();
                    }
                }
                return text_result;
            }
            catch (Exception e)
            {
                if (!closed(on))
                {
                    Log.i(TAG, "ERR:QSL:R01:" + e.getMessage());
                    return null;
                }
                // Closed as this read began: sqldb, as with no reader.
            }
        }

        orma_global_sqlfreehand_lock.lock();
        try
        {
            Statement statement = null;
            try
            {
                statement = sqldb.createStatement();
                statement.setQueryTimeout(10);  // set timeout to x sec.
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:QSL:001:" + e.getMessage());
            }

            try
            {
                if (ORMA_TRACE)
                {
                    Log.i(TAG, "sql=" + sql_query);
                }
                ResultSet rs = statement.executeQuery(sql_query);
                if (rs.next())
                {
                    text_result = rs.getObject(1).toString();
                }
                rs.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:QSL:002:" + e.getMessage());
            }

            try
            {
                statement.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:QSL:003:" + e.getMessage());
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:QSL:004:" + e.getMessage());
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }

        return text_result;
    }

    private static boolean closed(final Connection connection)
    {
        try
        {
            return connection.isClosed();
        }
        catch (Exception e)
        {
            return true;
        }
    }

    public static long run_query_for_single_result_l(String sql_query)
    {
        long long_result = 0L;

        orma_global_sqlfreehand_lock.lock();
        try
        {
            Statement statement = null;
            try
            {
                statement = sqldb.createStatement();
                statement.setQueryTimeout(10);  // set timeout to x sec.
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:QSLL:001:" + e.getMessage());
            }

            try
            {
                if (ORMA_TRACE)
                {
                    Log.i(TAG, "sql=" + sql_query);
                }
                ResultSet rs = statement.executeQuery(sql_query);
                if (rs.next())
                {
                    long_result = rs.getLong(1);
                }
                rs.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:QSLL:002:" + e.getMessage());
            }

            try
            {
                statement.close();
            }
            catch (Exception e)
            {
                Log.i(TAG, "ERR:QSLL:003:" + e.getMessage());
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:QSLL:004:" + e.getMessage());
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }

        return long_result;
    }

    /**
     * KHANDAQ (task 19 B, 03.12.2026): one statement with its values bound, not spliced into the text (a table of the
     * app's own, such as the marks of the chat list, ChatBadgeBook). It counts as no write of messages or groups: the
     * counters above stay as they are. Returns the rows changed, -1 when it failed.
     */
    public static int run_update_with_args(final String sql, final Object... args)
    {
        // KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): gathered, not run (add_missing_columns)
        final List<String> gathering = step_gathering.get();
        if (gathering != null)
        {
            gathering.add(sql);
            return 0;
        }
        orma_global_sqlfreehand_lock.lock();
        // KHANDAQ (Q9, 22.12.2026): in a schema step (the triggers of 10258) as in run_multi_sql
        final boolean in_step = step_thread == Thread.currentThread();
        if (in_step)
        {
            step_runs++;
        }
        try (PreparedStatement statement = sqldb.prepareStatement(sql))
        {
            if (in_step && step_failure != null)
            {
                return -1;
            }
            statement.setQueryTimeout(10);
            bind_args(statement, args);
            return statement.executeUpdate();
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:UWA:001:" + e.getMessage());
            if (in_step)
            {
                step_failed(sql, e);
            }
            return -1;
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
    }

    /**
     * KHANDAQ (task 19 B, 03.12.2026): the rows of one query with its values bound, each as its {@code columns} first
     * columns (Long, String or null). Empty when it failed.
     */
    public static java.util.List<Object[]> run_query_rows_with_args(final String sql, final int columns,
                                                                  final Object... args)
    {
        try
        {
            return query_rows_with_args(sql, columns, args);
        }
        catch (Exception e)
        {
            Log.i(TAG, "ERR:QRA:001:" + e.getMessage());
            return new java.util.ArrayList<>();
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): as {@link #run_query_rows_with_args}, a read that failed thrown, for
     * whoever must tell no rows from rows that did not read.
     */
    public static java.util.List<Object[]> query_rows_with_args(final String sql, final int columns,
                                                              final Object... args) throws SQLException
    {
        final java.util.List<Object[]> rows = new java.util.ArrayList<>();
        orma_global_sqlfreehand_lock.lock();
        try (PreparedStatement statement = sqldb.prepareStatement(sql))
        {
            statement.setQueryTimeout(10);
            bind_args(statement, args);
            try (ResultSet rs = statement.executeQuery())
            {
                while (rs.next())
                {
                    final Object[] row = new Object[columns];
                    for (int i = 0; i < columns; i++)
                    {
                        row[i] = rs.getObject(i + 1);
                    }
                    rows.add(row);
                }
            }
        }
        finally
        {
            orma_global_sqlfreehand_lock.unlock();
        }
        return rows;
    }

    private static void bind_args(final PreparedStatement statement, final Object... args) throws SQLException
    {
        for (int i = 0; i < args.length; i++)
        {
            final Object value = args[i];
            if (value == null)
            {
                statement.setNull(i + 1, Types.NULL);
            }
            else if (value instanceof Long || value instanceof Integer)
            {
                statement.setLong(i + 1, ((Number) value).longValue());
            }
            else
            {
                statement.setString(i + 1, value.toString());
            }
        }
    }

    public static String now_datetime_utc()
    {
        return run_query_for_single_result("select datetime('now')");
    }

    public static String now_datetime_localtime()
    {
        return run_query_for_single_result("select datetime('now','localtime')");
    }

    public static long now_unixepoch_utc()
    {
        return run_query_for_single_result_l("select unixepoch('now')");
    }

    public static long now_unixepoch_localtime()
    {
        return run_query_for_single_result_l("select unixepoch('now','localtime')");
    }

    public static boolean set_bindvars_where(final PreparedStatement statement,
                                             final int bind_where_count,
                                             final List<OrmaBindvar> bind_where_vars)
    {
        try {
            statement.clearParameters();
            if (bind_where_count > 0) {
                try {
                    for (int jj = 0; jj < bind_where_count; jj++) {
                        int type = bind_where_vars.get(jj).type;
                        if (type == BINDVAR_TYPE_Int) {
                            statement.setInt((jj + BINDVAR_OFFSET_WHERE), (int) bind_where_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_Long) {
                            statement.setLong((jj + BINDVAR_OFFSET_WHERE), (long) bind_where_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_String) {
                            statement.setString((jj + BINDVAR_OFFSET_WHERE), (String) bind_where_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_Boolean) {
                            statement.setBoolean((jj + BINDVAR_OFFSET_WHERE), (boolean) bind_where_vars.get(jj).value);
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    Log.i(TAG, "ERR:SBV:001:" + e.getMessage());
                }
            }
        }
        catch(Exception e1)
        {
            Log.i(TAG, "ERR:SBV:002:" + e1.getMessage());
            return false;
        }
        return true;
    }

    public static boolean set_bindvars_where_and_set(final PreparedStatement statement,
                                                     final int bind_where_count,
                                                     final List<OrmaBindvar> bind_where_vars,
                                                     final int bind_set_count,
                                                     final List<OrmaBindvar> bind_set_vars)
    {
        try {
            statement.clearParameters();
            if (bind_set_count > 0)
            {
                try {
                    for (int jj = 0; jj < bind_set_count; jj++) {
                        int type = bind_set_vars.get(jj).type;
                        if (type == BINDVAR_TYPE_Int) {
                            statement.setInt((jj + BINDVAR_OFFSET_SET),
                                    (int) bind_set_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_Long) {
                            statement.setLong((jj + BINDVAR_OFFSET_SET),
                                    (long) bind_set_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_String) {
                            statement.setString((jj + BINDVAR_OFFSET_SET),
                                    (String) bind_set_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_Boolean) {
                            statement.setBoolean((jj + BINDVAR_OFFSET_SET),
                                    (boolean) bind_set_vars.get(jj).value);
                        }
                    }
                }
                catch(Exception e)
                {
                    e.printStackTrace();
                    Log.i(TAG, "ERR:SBVWS:001:" + e.getMessage());
                }
            }
            if (bind_where_count > 0)
            {
                try {
                    for (int jj = 0; jj < bind_where_count; jj++) {
                        int type = bind_where_vars.get(jj).type;
                        if (type == BINDVAR_TYPE_Int) {
                            statement.setInt((jj + BINDVAR_OFFSET_WHERE),
                                    (int) bind_where_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_Long) {
                            statement.setLong((jj + BINDVAR_OFFSET_WHERE),
                                    (long) bind_where_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_String) {
                            statement.setString((jj + BINDVAR_OFFSET_WHERE),
                                    (String) bind_where_vars.get(jj).value);
                        } else if (type == BINDVAR_TYPE_Boolean) {
                            statement.setBoolean((jj + BINDVAR_OFFSET_WHERE),
                                    (boolean) bind_where_vars.get(jj).value);
                        }
                    }
                }
                catch(Exception e)
                {
                    e.printStackTrace();
                    Log.i(TAG, "ERR:SBVWS:002:" + e.getMessage());
                }
            }
        }
        catch(Exception e1)
        {
            Log.i(TAG, "ERR:SBVWS:003:" + e1.getMessage());
            return false;
        }
        return true;
    }

    public static void log_bindvars_where(final String sql, final int bind_where_count, final List<OrmaBindvar> bind_where_vars)
    {
        if (ORMA_TRACE)
        {
            Log.i(TAG, "sql=" + sql + " bindvar count=" + bind_where_count);
            if (bind_where_count > 0)
            {
                for(int jj=0;jj<bind_where_count;jj++) {
                    Log.i(TAG, "bindvar ?" + (jj + BINDVAR_OFFSET_WHERE) +
                            " = " + bind_where_vars.get(jj).value);
                }
            }
        }
    }

    public static void log_bindvars_where_and_set(final String sql, final int bind_where_count,
                                                  final List<OrmaBindvar> bind_where_vars,
                                                  final int bind_set_count,
                                                  final List<OrmaBindvar> bind_set_vars)
    {
        if (ORMA_TRACE)
        {
            Log.i(TAG, "sql=" + sql + " bindvar count=" + (bind_set_count + bind_where_count));
            if (bind_set_count > 0)
            {
                for(int jj=0;jj<bind_set_count;jj++) {
                    Log.i(TAG, "bindvar set ?" + (jj + BINDVAR_OFFSET_SET) +
                            " = " + bind_set_vars.get(jj).value);
                }
            }
            if (bind_where_count > 0)
            {
                for(int jj=0;jj<bind_where_count;jj++) {
                    Log.i(TAG, "bindvar where ?" + (jj + BINDVAR_OFFSET_WHERE) +
                            " = " + bind_where_vars.get(jj).value);
                }
            }
        }
    }


    public Message selectFromMessage()
    {
        Message ret = new Message();
        ret.sql_start = "SELECT * FROM \"Message\"";
        return ret;
    }

    public long insertIntoMessage(Message obj)
    {
        return obj.insert();
    }

    public Message updateMessage()
    {
        Message ret = new Message();
        ret.sql_start = "UPDATE \"Message\"";
        return ret;
    }

    public Message deleteFromMessage()
    {
        Message ret = new Message();
        ret.sql_start = "DELETE FROM \"Message\"";
        return ret;
    }


    public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
    {
        TRIFADatabaseGlobalsNew ret = new TRIFADatabaseGlobalsNew();
        ret.sql_start = "SELECT * FROM \"TRIFADatabaseGlobalsNew\"";
        return ret;
    }

    public long insertIntoTRIFADatabaseGlobalsNew(TRIFADatabaseGlobalsNew obj)
    {
        return obj.insert();
    }

    public TRIFADatabaseGlobalsNew updateTRIFADatabaseGlobalsNew()
    {
        TRIFADatabaseGlobalsNew ret = new TRIFADatabaseGlobalsNew();
        ret.sql_start = "UPDATE \"TRIFADatabaseGlobalsNew\"";
        return ret;
    }

    public TRIFADatabaseGlobalsNew deleteFromTRIFADatabaseGlobalsNew()
    {
        TRIFADatabaseGlobalsNew ret = new TRIFADatabaseGlobalsNew();
        ret.sql_start = "DELETE FROM \"TRIFADatabaseGlobalsNew\"";
        return ret;
    }


    public FileDB selectFromFileDB()
    {
        FileDB ret = new FileDB();
        ret.sql_start = "SELECT * FROM \"FileDB\"";
        return ret;
    }

    public long insertIntoFileDB(FileDB obj)
    {
        return obj.insert();
    }

    public FileDB updateFileDB()
    {
        FileDB ret = new FileDB();
        ret.sql_start = "UPDATE \"FileDB\"";
        return ret;
    }

    public FileDB deleteFromFileDB()
    {
        FileDB ret = new FileDB();
        ret.sql_start = "DELETE FROM \"FileDB\"";
        return ret;
    }


    public GroupDB selectFromGroupDB()
    {
        GroupDB ret = new GroupDB();
        ret.sql_start = "SELECT * FROM \"GroupDB\"";
        return ret;
    }

    public long insertIntoGroupDB(GroupDB obj)
    {
        return obj.insert();
    }

    public GroupDB updateGroupDB()
    {
        GroupDB ret = new GroupDB();
        ret.sql_start = "UPDATE \"GroupDB\"";
        return ret;
    }

    public GroupDB deleteFromGroupDB()
    {
        GroupDB ret = new GroupDB();
        ret.sql_start = "DELETE FROM \"GroupDB\"";
        return ret;
    }


    public ConferenceMessage selectFromConferenceMessage()
    {
        ConferenceMessage ret = new ConferenceMessage();
        ret.sql_start = "SELECT * FROM \"ConferenceMessage\"";
        return ret;
    }

    public long insertIntoConferenceMessage(ConferenceMessage obj)
    {
        return obj.insert();
    }

    public ConferenceMessage updateConferenceMessage()
    {
        ConferenceMessage ret = new ConferenceMessage();
        ret.sql_start = "UPDATE \"ConferenceMessage\"";
        return ret;
    }

    public ConferenceMessage deleteFromConferenceMessage()
    {
        ConferenceMessage ret = new ConferenceMessage();
        ret.sql_start = "DELETE FROM \"ConferenceMessage\"";
        return ret;
    }


    public FriendList selectFromFriendList()
    {
        FriendList ret = new FriendList();
        ret.sql_start = "SELECT * FROM \"FriendList\"";
        return ret;
    }

    public long insertIntoFriendList(FriendList obj)
    {
        return obj.insert();
    }

    public FriendList updateFriendList()
    {
        FriendList ret = new FriendList();
        ret.sql_start = "UPDATE \"FriendList\"";
        return ret;
    }

    public FriendList deleteFromFriendList()
    {
        FriendList ret = new FriendList();
        ret.sql_start = "DELETE FROM \"FriendList\"";
        return ret;
    }


    public RelayListDB selectFromRelayListDB()
    {
        RelayListDB ret = new RelayListDB();
        ret.sql_start = "SELECT * FROM \"RelayListDB\"";
        return ret;
    }

    public long insertIntoRelayListDB(RelayListDB obj)
    {
        return obj.insert();
    }

    public RelayListDB updateRelayListDB()
    {
        RelayListDB ret = new RelayListDB();
        ret.sql_start = "UPDATE \"RelayListDB\"";
        return ret;
    }

    public RelayListDB deleteFromRelayListDB()
    {
        RelayListDB ret = new RelayListDB();
        ret.sql_start = "DELETE FROM \"RelayListDB\"";
        return ret;
    }


    public GroupPeerDB selectFromGroupPeerDB()
    {
        GroupPeerDB ret = new GroupPeerDB();
        ret.sql_start = "SELECT * FROM \"GroupPeerDB\"";
        return ret;
    }

    public long insertIntoGroupPeerDB(GroupPeerDB obj)
    {
        return obj.insert();
    }

    public GroupPeerDB updateGroupPeerDB()
    {
        GroupPeerDB ret = new GroupPeerDB();
        ret.sql_start = "UPDATE \"GroupPeerDB\"";
        return ret;
    }

    public GroupPeerDB deleteFromGroupPeerDB()
    {
        GroupPeerDB ret = new GroupPeerDB();
        ret.sql_start = "DELETE FROM \"GroupPeerDB\"";
        return ret;
    }


    public ConferenceDB selectFromConferenceDB()
    {
        ConferenceDB ret = new ConferenceDB();
        ret.sql_start = "SELECT * FROM \"ConferenceDB\"";
        return ret;
    }

    public long insertIntoConferenceDB(ConferenceDB obj)
    {
        return obj.insert();
    }

    public ConferenceDB updateConferenceDB()
    {
        ConferenceDB ret = new ConferenceDB();
        ret.sql_start = "UPDATE \"ConferenceDB\"";
        return ret;
    }

    public ConferenceDB deleteFromConferenceDB()
    {
        ConferenceDB ret = new ConferenceDB();
        ret.sql_start = "DELETE FROM \"ConferenceDB\"";
        return ret;
    }


    public Filetransfer selectFromFiletransfer()
    {
        Filetransfer ret = new Filetransfer();
        ret.sql_start = "SELECT * FROM \"Filetransfer\"";
        return ret;
    }

    public long insertIntoFiletransfer(Filetransfer obj)
    {
        return obj.insert();
    }

    public Filetransfer updateFiletransfer()
    {
        Filetransfer ret = new Filetransfer();
        ret.sql_start = "UPDATE \"Filetransfer\"";
        return ret;
    }

    public Filetransfer deleteFromFiletransfer()
    {
        Filetransfer ret = new Filetransfer();
        ret.sql_start = "DELETE FROM \"Filetransfer\"";
        return ret;
    }


    public BootstrapNodeEntryDB selectFromBootstrapNodeEntryDB()
    {
        BootstrapNodeEntryDB ret = new BootstrapNodeEntryDB();
        ret.sql_start = "SELECT * FROM \"BootstrapNodeEntryDB\"";
        return ret;
    }

    public long insertIntoBootstrapNodeEntryDB(BootstrapNodeEntryDB obj)
    {
        return obj.insert();
    }

    public BootstrapNodeEntryDB updateBootstrapNodeEntryDB()
    {
        BootstrapNodeEntryDB ret = new BootstrapNodeEntryDB();
        ret.sql_start = "UPDATE \"BootstrapNodeEntryDB\"";
        return ret;
    }

    public BootstrapNodeEntryDB deleteFromBootstrapNodeEntryDB()
    {
        BootstrapNodeEntryDB ret = new BootstrapNodeEntryDB();
        ret.sql_start = "DELETE FROM \"BootstrapNodeEntryDB\"";
        return ret;
    }


    public ConferencePeerCacheDB selectFromConferencePeerCacheDB()
    {
        ConferencePeerCacheDB ret = new ConferencePeerCacheDB();
        ret.sql_start = "SELECT * FROM \"ConferencePeerCacheDB\"";
        return ret;
    }

    public long insertIntoConferencePeerCacheDB(ConferencePeerCacheDB obj)
    {
        return obj.insert();
    }

    public ConferencePeerCacheDB updateConferencePeerCacheDB()
    {
        ConferencePeerCacheDB ret = new ConferencePeerCacheDB();
        ret.sql_start = "UPDATE \"ConferencePeerCacheDB\"";
        return ret;
    }

    public ConferencePeerCacheDB deleteFromConferencePeerCacheDB()
    {
        ConferencePeerCacheDB ret = new ConferencePeerCacheDB();
        ret.sql_start = "DELETE FROM \"ConferencePeerCacheDB\"";
        return ret;
    }


    public GroupMessage selectFromGroupMessage()
    {
        GroupMessage ret = new GroupMessage();
        ret.sql_start = "SELECT * FROM \"GroupMessage\"";
        return ret;
    }

    public long insertIntoGroupMessage(GroupMessage obj)
    {
        return obj.insert();
    }

    public GroupMessage updateGroupMessage()
    {
        GroupMessage ret = new GroupMessage();
        ret.sql_start = "UPDATE \"GroupMessage\"";
        return ret;
    }

    public GroupMessage deleteFromGroupMessage()
    {
        GroupMessage ret = new GroupMessage();
        ret.sql_start = "DELETE FROM \"GroupMessage\"";
        return ret;
    }

}

