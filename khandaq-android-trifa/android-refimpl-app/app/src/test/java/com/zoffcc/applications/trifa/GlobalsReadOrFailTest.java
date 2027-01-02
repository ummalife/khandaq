package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the read of the profile's globals table that tells a row that is not there
 * from a read that did not go through (HelperGeneric.read_g_opts, TRIFADatabaseGlobalsNew.toListOrFail), on a database
 * made by every step of the app's schema, its statements as sorm builds them; and the switch of InMemoryOrma that
 * fails those reads for the tests of the stores.
 *
 * <p>The SQLite of Android (NATIVE), as AppearanceReadFailsTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class GlobalsReadOrFailTest
{
    @Rule
    public final OwnFolders own = new OwnFolders();

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection sqldbBefore;
    /** Whether a read of TRIFADatabaseGlobalsNew fails now. */
    private volatile boolean readsFail = false;

    @Before
    public void setUp()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(own.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        ormaBefore = TrifaToxService.orma;
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        sqldbBefore = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, sql -> {
        }, sql -> {
            if (readsFail && sql.contains("TRIFADatabaseGlobalsNew"))
            {
                throw new IllegalStateException("disk I/O error");
            }
        });
    }

    @After
    public void tearDown()
    {
        OrmaDatabase.sqldb = sqldbBefore;
        TrifaToxService.orma = ormaBefore;
        db.close();
    }

    private void put(final String key, final String value)
    {
        final ContentValues row = new ContentValues();
        row.put("key", key);
        row.put("value", value);
        db.insertOrThrow("TRIFADatabaseGlobalsNew", null, row);
    }

    private static void unread(final String key)
    {
        try
        {
            final String read = HelperGeneric.read_g_opts(key);
            fail("a read that failed came back as " + read);
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // not read: nothing is known of the row
        }
    }

    @Test
    public void a_read_that_fails_is_not_a_row_that_is_not_there()
    {
        put(AirBlockList.OPTS_KEY, "[]");
        assertEquals("[]", readOrFail(AirBlockList.OPTS_KEY));
        assertNull("a profile with no row of the key", readOrFail(AirContactMarks.OPTS_KEY));

        readsFail = true;
        assertNull("the read of before says no row for it", HelperGeneric.get_g_opts(AirBlockList.OPTS_KEY));
        unread(AirBlockList.OPTS_KEY);
        unread(AirContactMarks.OPTS_KEY);
        try
        {
            HelperGeneric.read_g_opts_like("kqad\\_f\\_%");
            fail("a read of a pattern that failed came back");
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // not read
        }

        readsFail = false;
        assertEquals("the next read reads again", "[]", readOrFail(AirBlockList.OPTS_KEY));
    }

    @Test
    public void the_rows_of_a_pattern_are_those_of_its_keys_only()
    {
        put("kqad_f_AA", "a");
        put("kqad_f_BB", "b");
        put("kqadXfXCC", "an underscore of the pattern is not any character");
        put("kqad_g_DD", "d");
        final TreeSet<String> keys = new TreeSet<>();
        try
        {
            for (final TRIFADatabaseGlobalsNew row : HelperGeneric.read_g_opts_like("kqad\\_f\\_%"))
            {
                keys.add(row.key + "=" + row.value);
            }
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new AssertionError(e);
        }
        assertEquals("[kqad_f_AA=a, kqad_f_BB=b]", keys.toString());
    }

    @Test
    public void no_database_or_no_connection_is_no_read()
    {
        TrifaToxService.orma = null;
        unread(AirBlockList.OPTS_KEY);
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        final Connection open = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = null;
        try
        {
            TrifaToxService.orma.selectFromTRIFADatabaseGlobalsNew().keyEq(AirBlockList.OPTS_KEY).toListOrFail();
            fail("a read with no connection came back");
        }
        catch (SQLException expected)
        {
            // not read
        }
        unread(AirBlockList.OPTS_KEY);
        OrmaDatabase.sqldb = open;
    }

    @Test
    public void the_database_of_the_tests_fails_its_reads_as_sorm_does()
    {
        final InMemoryOrma memory = new InMemoryOrma();
        TrifaToxService.orma = memory;
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, "[]");
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, "{}");

        memory.failingGlobals.add(AirBlockList.OPTS_KEY);
        unread(AirBlockList.OPTS_KEY);
        assertEquals("another key reads", "{}", readOrFail(AirContactMarks.OPTS_KEY));
        assertEquals(0, memory.selectFromTRIFADatabaseGlobalsNew().keyEq(AirBlockList.OPTS_KEY).count());
        memory.failingGlobals.clear();

        memory.globalsReadsFail = true;
        unread(AirContactMarks.OPTS_KEY);
        final List<TRIFADatabaseGlobalsNew> swallowed = memory.selectFromTRIFADatabaseGlobalsNew().toList();
        assertTrue("toList gives none, as sorm's gives what it had", swallowed.isEmpty());
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, "{\"a\":{}}");
        memory.globalsReadsFail = false;
        assertEquals("a write goes through all the same", "{\"a\":{}}", readOrFail(AirContactMarks.OPTS_KEY));
    }

    private static String readOrFail(final String key)
    {
        try
        {
            return HelperGeneric.read_g_opts(key);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new AssertionError("not read: " + e.getMessage(), e);
        }
    }
}
