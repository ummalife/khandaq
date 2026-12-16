package com.zoffcc.applications.trifa;

import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (ANR, 16.12.2026): the NULLs that old schema steps left in columns added since are made 0 or false, as the
 * service's start did, but once for each version of the schema and a slice of rows at a time.
 * <p>
 * The start ran each fill as one statement over its whole table, every time, under OrmaDatabase's write lock (one
 * connection behind a fair lock): Message's sent_push and filetransfer_kind have no index, so on a long history each
 * walked every row of the table, and the main thread's next read queued behind it (Play, 0.2.100: run_multi_sql from
 * TrifaToxService's start thread while the main thread missed its input, "Input dispatching timed out").
 * <p>
 * Only a schema step makes such a NULL: every insert of these tables writes all of these columns (sorm binds them as
 * primitives, setInt, setLong, setBoolean) and no raw SQL inserts into them; a reader of the two without an index,
 * sent_push and filetransfer_kind, takes a NULL as 0 all the same (JDBC's getInt; no query filters on them). So a
 * version of the schema that had its fills has none to make until the next version, whose steps may add some, and the
 * first start of that version makes them, as every start did. A slice is at most
 * {@link #SLICE_ROWS} rows of rowid, a lookup by the table's own key: the lock is let go after each, and a waiting main
 * thread gets it then. Each fill goes on its own, as each did in the start: one that fails leaves the others to run,
 * and the version is kept only once every one ran, so a failed one runs again at the next start.
 */
final class StartupBackfill
{
    private static final String TAG = "StartupBackfill";
    /** The global option that holds the version of the schema whose fills were run. */
    static final String DONE_KEY = "NULL_BACKFILL_SCHEMA_VERSION_DONE";
    /** The rows of rowid one statement looks at, that is one hold of the database's lock. */
    static final int SLICE_ROWS = 2000;

    /** A column whose NULLs take a value, the value as the start wrote it in SQL. */
    static final class Fill
    {
        final String table;
        final String column;
        final String value;

        Fill(final String table, final String column, final String value)
        {
            this.table = table;
            this.column = column;
            this.value = value;
        }
    }

    /** The fills of the service's start, in the order it ran them. */
    static final List<Fill> FILLS = Collections.unmodifiableList(Arrays.asList(
            new Fill("ConferenceMessage", "was_synced", "false"),
            new Fill("GroupDB", "group_we_left", "false"),
            new Fill("Message", "sent_push", "'0'"),
            new Fill("FriendList", "msgv3_capability", "'0'"),
            new Fill("Message", "filetransfer_kind", "'0'"),
            new Fill("GroupMessage", "TRIFA_SYNC_TYPE", "'0'"),
            new Fill("GroupMessage", "tox_group_peer_pubkey_syncer_01_sent_timestamp", "'0'"),
            new Fill("GroupMessage", "tox_group_peer_pubkey_syncer_02_sent_timestamp", "'0'"),
            new Fill("GroupMessage", "tox_group_peer_pubkey_syncer_03_sent_timestamp", "'0'")));

    /** Where the fills run: the profile's database, or a test's. */
    interface Database
    {
        /** The value kept under {@link #DONE_KEY}; null when there is none. */
        @Nullable
        String done();

        void markDone(String schemaVersion);

        /** The largest rowid of the table, 0 when it has no rows; null when it could not be read. */
        @Nullable
        Long maxRowid(String table);

        /** Runs one statement, one hold of the lock; false when it failed. */
        boolean run(String sql);
    }

    /** The profile's database through orma. */
    static final Database ORMA = new Database()
    {
        @Override
        public String done()
        {
            return HelperGeneric.get_g_opts(DONE_KEY);
        }

        @Override
        public void markDone(final String schemaVersion)
        {
            HelperGeneric.set_g_opts(DONE_KEY, schemaVersion);
        }

        @Override
        public Long maxRowid(final String table)
        {
            // ifnull: a table with no rows gives 0, so only a read that failed gives no row.
            final List<Object[]> rows = OrmaDatabase.run_query_rows_with_args(
                    "SELECT ifnull(max(rowid), 0) FROM " + table, 1);
            return rows.size() == 1 && rows.get(0)[0] instanceof Number ? ((Number) rows.get(0)[0]).longValue()
                                                                         : null;
        }

        @Override
        public boolean run(final String sql)
        {
            // run_multi_sql would say nothing of a failure; this one returns -1.
            return OrmaDatabase.run_update_with_args(sql) >= 0;
        }
    };

    private StartupBackfill()
    {
    }

    /**
     * Runs every fill, slice by slice, unless this version of the schema had them all; keeps the version once every
     * fill ran. Returns the number of statements run (0 when the version had them).
     */
    static int runOnce(final Database db, final int schemaVersion)
    {
        final String version = String.valueOf(schemaVersion);
        if (version.equals(db.done()))
        {
            return 0;
        }
        int statements = 0;
        boolean all = true;
        for (final Fill fill : FILLS)
        {
            try
            {
                final Long max = db.maxRowid(fill.table);
                if (max == null)
                {
                    throw new IllegalStateException("its rows were not read");
                }
                for (long after = 0L; after < max; after += SLICE_ROWS)
                {
                    statements++;
                    if (!db.run(sliceSql(fill, after, after + SLICE_ROWS)))
                    {
                        throw new IllegalStateException("the rows after rowid " + after + " were not filled");
                    }
                }
            }
            catch (RuntimeException e)
            {
                // This fill runs again at the next start; the next one runs now.
                all = false;
                Log.i(TAG, "fill:EE:" + fill.table + "." + fill.column + ":" + e.getMessage());
            }
        }
        if (all)
        {
            db.markDone(version);
        }
        return statements;
    }

    /** The fill of the rows whose rowid is above {@code after} and up to {@code upTo}. */
    static String sliceSql(final Fill fill, final long after, final long upTo)
    {
        return "UPDATE " + fill.table + " SET " + fill.column + "=" + fill.value + " WHERE rowid>" + after +
               " AND rowid<=" + upTo + " AND " + fill.column + " IS NULL";
    }
}
