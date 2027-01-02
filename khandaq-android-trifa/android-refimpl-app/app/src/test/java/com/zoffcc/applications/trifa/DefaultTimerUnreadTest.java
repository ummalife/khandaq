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
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.sql.Connection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the default timer of new chats, as the person picks it in Settings, when a
 * read of it does not go through: its choices do not open on a default that did not read even read again, and a pick
 * is refused and leaves the default as it was. A default this version cannot read (not a period it has) is set aside
 * under a key of its own before a pick is written over it.
 *
 * <p>On a database made by every step of the app's schema, the SQLite of Android (NATIVE), as TimersUnreadTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class DefaultTimerUnreadTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final OwnFolders own = new OwnFolders();

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection sqldbBefore;
    private long pauseWas;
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
        pauseWas = HelperGeneric.g_opts_unread_pause_ms;
        HelperGeneric.g_opts_unread_pause_ms = 0L;
    }

    @After
    public void tearDown()
    {
        readsFail = false;
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
        OrmaDatabase.sqldb = sqldbBefore;
        TrifaToxService.orma = ormaBefore;
        db.close();
    }

    private void put(final String value)
    {
        final ContentValues row = new ContentValues();
        row.put("key", AutoDeleteFriend.DEFAULT_KEY);
        row.put("value", value);
        db.insertWithOnConflict("TRIFADatabaseGlobalsNew", null, row, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** The default as the database keeps it, read past sorm and its failing reads. */
    private String stored()
    {
        try (Cursor c = db.rawQuery("SELECT value FROM TRIFADatabaseGlobalsNew WHERE key = ?",
                                    new String[]{AutoDeleteFriend.DEFAULT_KEY}))
        {
            return c.moveToNext() ? c.getString(0) : null;
        }
    }

    /** The value set aside under the default's key and a moment, null for none; there is never more than one here. */
    private String keptAside()
    {
        try (Cursor c = db.rawQuery("SELECT key, value FROM TRIFADatabaseGlobalsNew WHERE key LIKE ?",
                                    new String[]{AutoDeleteFriend.DEFAULT_KEY + "~kept-%"}))
        {
            if (!c.moveToNext())
            {
                return null;
            }
            assertTrue(c.getString(0), c.getString(0).matches("kqad_default~kept-\\d+"));
            final String value = c.getString(1);
            assertTrue("one value set aside", !c.moveToNext());
            return value;
        }
    }

    @Test
    public void a_pick_of_the_default_is_refused_while_the_default_does_not_read()
    {
        put(Long.toString(AutoDelete.DAY));
        readsFail = true;
        try
        {
            AutoDeleteFriend.setDefaultPeriod(AutoDelete.WEEK);
            fail("the pick went over a default that did not read");
        }
        catch (AutoDeleteBook.NotRead expected)
        {
            // refused
        }
        readsFail = false;
        assertEquals("the default stays", Long.toString(AutoDelete.DAY), stored());
        assertNull("nothing set aside", keptAside());
    }

    @Test
    public void a_default_this_version_cannot_read_is_set_aside_before_a_pick_is_written_over_it()
    {
        put("1d;later");
        AutoDeleteFriend.setDefaultPeriod(AutoDelete.WEEK);
        assertEquals(Long.toString(AutoDelete.WEEK), stored());
        assertEquals("1d;later", keptAside());
    }

    @Test
    public void a_period_this_version_does_not_have_is_set_aside_too()
    {
        put("30");
        AutoDeleteFriend.setDefaultPeriod(0L);
        assertEquals("0", stored());
        assertEquals("30", keptAside());
    }

    @Test
    public void a_default_this_version_reads_is_written_over_as_before()
    {
        put(Long.toString(AutoDelete.DAY));
        AutoDeleteFriend.setDefaultPeriod(AutoDelete.WEEK);
        assertEquals(Long.toString(AutoDelete.WEEK), stored());
        AutoDeleteFriend.setDefaultPeriod(0L);
        assertEquals("0", stored());
        assertNull("nothing set aside", keptAside());
    }

    /** The row of the default in Settings: its choices open on the default read now, and a refused pick is said. */
    @Test
    public void the_choices_of_the_default_open_on_a_default_read_now_and_a_refused_pick_is_said()
    {
        final String settings = AntispamOnRequestTest.code(BubbleTokens.read(JAVA + "SettingsTabFragment.java"))
                                                    .replaceAll("\\s+", "");
        final String rows = ChatPinsTest.body(settings, "privatevoidaddPrivacyRows(");
        final int read = rows.indexOf("autoDelete.setOnClickListener(v->{finallongheld;try{held=AutoDeleteFriend"
                                      + ".defaultPeriodOrFail();}catch(AutoDeleteBook.NotReade)"
                                      + "{AutoDeleteWords.notReady(context);return;}");
        assertTrue("the default read again as the row is tapped, refused when it does not read", read >= 0);
        final int choose = rows.indexOf("AutoDeleteWords.choose(", read);
        assertTrue("the choices open after it", choose > read);
        assertTrue("on the default read then",
                   rows.indexOf("getString(R.string.air_autodelete_note_old),held,period->{", choose) > choose);
        assertTrue("a refused pick is said and shows no other term",
                   rows.indexOf("try{AutoDeleteFriend.setDefaultPeriod(period);}catch(AutoDeleteBook.NotReade)"
                                + "{AutoDeleteWords.notReady(context);return;}"
                                + "autoDelete.setValue(AutoDeleteWords.name(context,period));", choose) > choose);
    }
}
