package com.zoffcc.applications.trifa;

import android.content.ContentValues;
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
import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.Locale;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 48): a chat whose log is read clears the "new" flags of its unread rows only
 * (MessageListFragment.read_front, GroupMessageListFragment.read_log), on a database made by every step of the app's
 * schema. Every row of the chat was written at each read of its log: half a second at 200,000 rows on a computer, on
 * the database's one connection. A trigger counts the rows an update of the flag writes.
 *
 * <p>The SQLite of Android (NATIVE), as OpenCutShortTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ChatReadFlagsTest
{
    // A person's key is its upper case, a group's id its lower case.
    private static final String PERSON = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final String OTHER_PERSON = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final String GROUP = "a1b2c3d4" + "e5".repeat(28);
    private static final String OTHER_GROUP = "a1b2c3d4" + "f6".repeat(28);
    private static final long T = 1_795_870_000_000L;
    private static final int READ = 1000;
    private static final int UNREAD = 3;
    private static final int UNREAD_ELSEWHERE = 40;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection sqldbBefore;

    @Before
    public void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL("CREATE TABLE written (n INTEGER NOT NULL)");
        db.execSQL("INSERT INTO written (n) VALUES (0)");
        for (final String table : new String[]{"Message", "GroupMessage"})
        {
            db.execSQL("CREATE TRIGGER written_" + table + " AFTER UPDATE OF is_new ON " + table
                       + " BEGIN UPDATE written SET n = n + 1; END");
        }
        ormaBefore = TrifaToxService.orma;
        // sorm builds the statements; they run on the test's database.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        sqldbBefore = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
    }

    @After
    public void close()
    {
        OrmaDatabase.sqldb = sqldbBefore;
        TrifaToxService.orma = ormaBefore;
        db.close();
    }

    @Test
    public void a_persons_chat_read_writes_its_unread_rows_only() throws Exception
    {
        db.beginTransaction();
        try
        {
            for (int i = 0; i < READ + UNREAD; i++)
            {
                text(PERSON, i, i >= READ);
            }
            for (int i = 0; i < UNREAD_ELSEWHERE; i++)
            {
                text(OTHER_PERSON, i, true);
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }

        // The read of the log of the person's chat on the load's worker.
        final MessageListFragment chat = new MessageListFragment()
        {
            @Override
            String query_friend_pubkey()
            {
                return PERSON;
            }
        };
        final Method readFront = MessageListFragment.class.getDeclaredMethod("read_front");
        readFront.setAccessible(true);
        readFront.invoke(chat);

        assertEquals(UNREAD, written());
        assertEquals(0, unread("Message", "tox_friendpubkey", PERSON));
        assertEquals(UNREAD_ELSEWHERE, unread("Message", "tox_friendpubkey", OTHER_PERSON));
        assertEquals(READ + UNREAD, AppSchemaForTest.number(db, "SELECT count(*) FROM Message WHERE tox_friendpubkey=?",
                                                            PERSON));
    }

    @Test
    public void a_groups_log_read_writes_its_unread_rows_only()
    {
        db.beginTransaction();
        try
        {
            for (int i = 0; i < READ + UNREAD; i++)
            {
                groupText(GROUP, i, i >= READ);
            }
            for (int i = 0; i < UNREAD_ELSEWHERE; i++)
            {
                groupText(OTHER_GROUP, i, true);
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }

        // The read of the group's log on the load's worker, with the group's id as the screen may hold it: its rows
        // hold its lower case.
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.current_group_id = GROUP.toUpperCase(Locale.ROOT);
        group.read_log(true);

        assertEquals(UNREAD, written());
        assertEquals(0, unread("GroupMessage", "group_identifier", GROUP));
        assertEquals(UNREAD_ELSEWHERE, unread("GroupMessage", "group_identifier", OTHER_GROUP));
    }

    private void text(final String person, final int i, final boolean unread)
    {
        final ContentValues m = AppSchemaForTest.required(db, "Message");
        m.put("tox_friendpubkey", person);
        m.put("direction", 0);
        m.put("TRIFA_MESSAGE_TYPE", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        m.put("text", "Words " + i);
        m.put("sent_timestamp", T + (i * 1000L));
        m.put("rcvd_timestamp", T + (i * 1000L) + 1);
        m.put("is_new", unread ? 1 : 0);
        db.insertOrThrow("Message", null, m);
    }

    private void groupText(final String group, final int i, final boolean unread)
    {
        final ContentValues g = AppSchemaForTest.required(db, "GroupMessage");
        g.put("group_identifier", group);
        g.put("direction", 0);
        g.put("TRIFA_MESSAGE_TYPE", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        g.put("text", "Words " + i);
        g.put("message_id_tox", String.format(Locale.ROOT, "%08x", i));
        g.put("sent_timestamp", T + (i * 1000L));
        g.put("rcvd_timestamp", T + (i * 1000L) + 1);
        g.put("is_new", unread ? 1 : 0);
        db.insertOrThrow("GroupMessage", null, g);
    }

    /** The rows the updates of the flag wrote. */
    private long written()
    {
        return AppSchemaForTest.number(db, "SELECT n FROM written");
    }

    private long unread(final String table, final String chat, final String id)
    {
        return AppSchemaForTest.number(db, "SELECT count(*) FROM " + table + " WHERE " + chat + "=? AND is_new=1",
                                       id);
    }
}
