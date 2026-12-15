package com.zoffcc.applications.trifa;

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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): the ends of messages in the database (AutoDeleteBook.DatabaseStore) on a
 * real SQLite file, through the statements of OrmaDatabase: the step of the database adds the table empty and runs
 * twice unharmed and is the last step; an end is put, read, replaced and dropped, with the sent time and the period
 * it carried; what is due comes earliest first, and the nearest end; an end whose message (of a person or of a group)
 * went by another way goes at the start; and what is past its end while still here (the read-time filter) with the
 * unread among it, in a chat with a person and in a group; our own timer of a group under its own key.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AutoDeleteBookStoreTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String CHAT = "f:5A5A";
    private static final String KEY = "5A5A";
    private static final String GROUP_ID = "7a7a";
    private static final String GROUP_CHAT = "g:7a7a";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        db.execSQL("CREATE TABLE IF NOT EXISTS `Message` (`id` INTEGER PRIMARY KEY AUTOINCREMENT,"
                   + " `tox_friendpubkey` TEXT, `is_new` BOOLEAN)");
        db.execSQL("CREATE TABLE IF NOT EXISTS `GroupMessage` (`id` INTEGER PRIMARY KEY AUTOINCREMENT,"
                   + " `group_identifier` TEXT, `is_new` BOOLEAN)");
        step();
    }

    @After
    public void tearDown()
    {
        OrmaDatabase.sqldb = savedConnection;
        db.close();
    }

    private void step()
    {
        for (final String one : AutoDeleteBook.SCHEMA_SQL.split(";"))
        {
            if (!one.trim().isEmpty())
            {
                db.execSQL(one);
            }
        }
    }

    private long message(final boolean isNew)
    {
        db.execSQL("INSERT INTO `Message` (`tox_friendpubkey`, `is_new`) VALUES (?, ?)",
                   new Object[]{KEY, isNew ? 1 : 0});
        try (Cursor c = db.rawQuery("SELECT last_insert_rowid()", null))
        {
            c.moveToFirst();
            return c.getLong(0);
        }
    }

    private long groupMessage(final boolean isNew)
    {
        db.execSQL("INSERT INTO `GroupMessage` (`group_identifier`, `is_new`) VALUES (?, ?)",
                   new Object[]{GROUP_ID, isNew ? 1 : 0});
        try (Cursor c = db.rawQuery("SELECT last_insert_rowid()", null))
        {
            c.moveToFirst();
            return c.getLong(0);
        }
    }

    @Test
    public void the_step_of_the_database_adds_the_table_empty_runs_twice_and_runs_on_every_profile() throws Exception
    {
        step();
        final List<String> columns = new ArrayList<>();
        try (Cursor c = db.rawQuery("PRAGMA table_info(`" + AutoDeleteBook.TABLE + "`)", null))
        {
            while (c.moveToNext())
            {
                columns.add(c.getString(1));
            }
        }
        assertEquals(Arrays.asList("id", "chat_key", "message_id", "expires_ms", "first_hand", "sent_s", "period_s"),
                     columns);
        assertEquals(0L, new AutoDeleteBook.DatabaseStore().nearest());
        final String main = new String(Files.readAllBytes(new File(JAVA + "MainActivity.java").toPath()),
                                       StandardCharsets.UTF_8);
        // The version is the last step, so every step runs; later steps may follow the step of the ends (10253 adds
        // GroupMessage.written_timestamp, MSG-35).
        final Matcher version = Pattern.compile("final static int ORMA_CURRENT_DB_SCHEMA_VERSION = (\\d+);")
                                       .matcher(main);
        assertTrue(version.find());
        final Matcher steps = Pattern.compile("new_version == (\\d+)\\)").matcher(main);
        int last = 0;
        while (steps.find())
        {
            last = Math.max(last, Integer.parseInt(steps.group(1)));
        }
        assertTrue("the step of the ends runs", last >= 10252);
        assertEquals("the version is the last step", Integer.parseInt(version.group(1)), last);
    }

    @Test
    public void an_end_is_put_read_replaced_and_dropped()
    {
        final AutoDeleteBook.DatabaseStore store = new AutoDeleteBook.DatabaseStore();
        final long id = message(false);
        store.putEnd(CHAT, id, 5_000L, false);
        assertEquals(5_000L, store.end(CHAT, id)[0]);
        assertEquals(0L, store.end(CHAT, id)[1]);
        store.putEnd(CHAT, id, 7_000L, true);
        assertEquals(7_000L, store.end(CHAT, id)[0]);
        assertEquals(1L, store.end(CHAT, id)[1]);
        assertNull("an end put without them keeps no sent time and period", store.facts(CHAT, id));
        store.putEnd(CHAT, id, 7_000L, true, 3L, 3_600L);
        assertArrayEquals(new long[]{3L, 3_600L}, store.facts(CHAT, id));
        store.dropEnd(CHAT, id);
        assertNull(store.end(CHAT, id));
        assertNull(store.facts(CHAT, id));
    }

    @Test
    public void the_ends_of_a_group_go_with_their_rows_and_its_unread_count_as_a_persons_does()
    {
        final AutoDeleteBook.DatabaseStore store = new AutoDeleteBook.DatabaseStore();
        final long kept = groupMessage(true);
        final long gone = groupMessage(false);
        final long going = groupMessage(true);
        final long person = message(false);
        store.putEnd(GROUP_CHAT, kept, 1_000L, true, 1L, 60L);
        store.putEnd(GROUP_CHAT, gone, 2_000L, false, 1L, 60L);
        store.putEnd(GROUP_CHAT, going, 9_000L, true, 1L, 60L);
        store.putEnd(CHAT, person, 1_000L, true);
        assertEquals(1, store.endedUnread(GROUP_CHAT, GROUP_ID, 5_000L));
        db.execSQL("DELETE FROM `GroupMessage` WHERE `id` = " + gone);
        store.prune();
        assertTrue(store.end(GROUP_CHAT, kept) != null);
        assertNull(store.end(GROUP_CHAT, gone));
        assertTrue("a person's end of the same row id is another chat's", store.end(CHAT, person) != null);
        assertEquals("kqad_g_7a7a", AutoDeleteBook.timerKey(GROUP_CHAT));
        assertEquals("kqad_f_5A5A", AutoDeleteBook.timerKey(CHAT));
        assertEquals(3_600L, AutoDeleteBook.decodeOwn("3600"));
        assertEquals("not a valid period", 0L, AutoDeleteBook.decodeOwn("61"));
        assertEquals(0L, AutoDeleteBook.decodeOwn("x"));
        assertEquals(0L, AutoDeleteBook.decodeOwn(null));
    }

    @Test
    public void what_is_due_comes_earliest_first_and_the_nearest_end_is_known()
    {
        final AutoDeleteBook.DatabaseStore store = new AutoDeleteBook.DatabaseStore();
        final long a = message(false);
        final long b = message(false);
        final long c = message(false);
        store.putEnd(CHAT, a, 3_000L, true);
        store.putEnd(CHAT, b, 1_000L, true);
        store.putEnd(CHAT, c, 9_000L, true);
        final List<AutoDeleteBook.Due> due = store.due(5_000L, 10);
        assertEquals(2, due.size());
        assertEquals(b, due.get(0).messageId);
        assertEquals(a, due.get(1).messageId);
        assertEquals(1, store.due(5_000L, 1).size());
        assertEquals(1_000L, store.nearest());
    }

    @Test
    public void an_end_whose_message_went_by_another_way_goes_at_the_start()
    {
        final AutoDeleteBook.DatabaseStore store = new AutoDeleteBook.DatabaseStore();
        final long kept = message(false);
        final long gone = message(false);
        store.putEnd(CHAT, kept, 1_000L, true);
        store.putEnd(CHAT, gone, 2_000L, true);
        db.execSQL("DELETE FROM `Message` WHERE `id` = " + gone);
        store.prune();
        assertTrue(store.end(CHAT, kept) != null);
        assertNull(store.end(CHAT, gone));
        assertFalse("its read-time mark went too", store.ended(CHAT, gone, 10_000L));
    }

    @Test
    public void what_is_past_its_end_while_here_and_the_unread_among_it()
    {
        final AutoDeleteBook.DatabaseStore store = new AutoDeleteBook.DatabaseStore();
        final long readEnded = message(false);
        final long unreadEnded = message(true);
        final long unreadGoing = message(true);
        store.putEnd(CHAT, readEnded, 1_000L, true);
        store.putEnd(CHAT, unreadEnded, 2_000L, true);
        store.putEnd(CHAT, unreadGoing, 9_000L, true);
        assertTrue(store.ended(CHAT, readEnded, 5_000L));
        assertTrue(store.ended(CHAT, unreadEnded, 5_000L));
        assertFalse(store.ended(CHAT, unreadGoing, 5_000L));
        assertEquals(1, store.endedUnread(CHAT, KEY, 5_000L));
        assertEquals("a store opened later reads the ends from the database", true,
                     new AutoDeleteBook.DatabaseStore().ended(CHAT, unreadEnded, 5_000L));
    }
}
