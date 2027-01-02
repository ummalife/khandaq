package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the auto-delete timers when a read of them does not go through, on a
 * database made by every step of the app's schema and the book's own step, the statements as sorm builds them. A timer
 * that does not read is not a chat without one: held says UNREAD; a packet of a change is not taken (the person's app
 * sends it again at each connection); the person's change of the chat's timer or of our own in a group is refused;
 * the default of a new contact, a message that came and one of ours sent to a group meanwhile wait, and take their
 * timer, their end and its packet once the timer reads. The warm of the start keeps nothing it did not read, and a
 * backup fails rather than say that a chat had no timer.
 *
 * <p>The SQLite of Android (NATIVE), as AppearanceReadFailsTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class TimersUnreadTest
{
    private static final String THEM = "5A".repeat(32);
    private static final String US_LOWER = "11".repeat(32);
    private static final String GROUP = "7a".repeat(32);
    private static final String OUR_PEER_KEY = "3C".repeat(32);

    @Rule
    public final OwnFolders own = new OwnFolders();

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection sqldbBefore;
    private long pauseWas;
    /** Whether a read of TRIFADatabaseGlobalsNew fails now. */
    private volatile boolean readsFail = false;
    private final List<byte[]> sent = Collections.synchronizedList(new ArrayList<>());
    private final List<byte[]> toGroup = Collections.synchronizedList(new ArrayList<>());
    private final List<String> lines = Collections.synchronizedList(new ArrayList<>());
    private String chat;
    private String groupChat;
    private long now;

    @Before
    public void setUp()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(own.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        for (final String one : AutoDeleteBook.SCHEMA_SQL.split(";"))
        {
            if (!one.trim().isEmpty())
            {
                db.execSQL(one);
            }
        }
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
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
        AutoDeleteFriend.useSenderForTest((pubkey, packet) -> {
            sent.add(packet);
            return true;
        });
        AutoDeleteGroup.useForTest(null, new AutoDeleteGroup.Sender()
        {
            @Override
            public boolean toGroup(final String groupId, final byte[] packet)
            {
                toGroup.add(packet);
                return true;
            }

            @Override
            public boolean toMember(final String groupId, final String peerKey, final byte[] packet)
            {
                return true;
            }
        }, (groupId, key, period) -> lines.add(key), null);
        chat = AutoDeleteBook.personChat(THEM);
        groupChat = AutoDeleteBook.groupChat(GROUP);
        now = System.currentTimeMillis();
    }

    @After
    public void tearDown() throws Exception
    {
        readsFail = false;
        AutoDeleteFriend.awaitSweeperForTest();
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
        AutoDeleteFriend.useSenderForTest(null);
        AutoDeleteGroup.useForTest(null, null, null, null);
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
        OrmaDatabase.sqldb = sqldbBefore;
        TrifaToxService.orma = ormaBefore;
        db.close();
    }

    private void put(final String key, final String value)
    {
        final ContentValues row = new ContentValues();
        row.put("key", key);
        row.put("value", value);
        db.insertWithOnConflict("TRIFADatabaseGlobalsNew", null, row, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** The row as the database keeps it, read past sorm and its failing reads. */
    private String stored(final String key)
    {
        try (Cursor c = db.rawQuery("SELECT value FROM TRIFADatabaseGlobalsNew WHERE key = ?", new String[]{key}))
        {
            return c.moveToNext() ? c.getString(0) : null;
        }
    }

    /** A day, set by us an hour ago and held by both: the change kept with it. */
    private String aDay()
    {
        final List<AutoDelete.Change> changes = new ArrayList<>();
        changes.add(new AutoDelete.Change(1, AutoDelete.DAY, now - 3_600_000L));
        return AutoDeleteBook.encode(new AutoDeleteBook.Held(
                new AutoDelete.Timer(AutoDelete.DAY, 1, AutoDelete.Timer.ME, now - 3_600_000L, false), true, changes));
    }

    private static void awaitTrue(final String what, final BooleanSupplier check) throws InterruptedException
    {
        final long end = System.nanoTime() + 10_000_000_000L;
        while (!check.getAsBoolean())
        {
            if (System.nanoTime() > end)
            {
                fail(what);
            }
            Thread.sleep(10L);
        }
    }

    private static void notRead(final String what, final Runnable read)
    {
        try
        {
            read.run();
            fail(what + ": it came back though the timer did not read");
        }
        catch (AutoDeleteBook.NotRead expected)
        {
            // not read
        }
    }

    @Test
    public void a_timer_that_does_not_read_is_unread_and_not_a_chat_without_one()
    {
        put(AutoDeleteBook.timerKey(chat), aDay());
        readsFail = true;
        assertSame(AutoDeleteBook.Held.UNREAD, AutoDeleteFriend.held(THEM));
        readsFail = false;
        assertEquals("it reads again", AutoDelete.DAY, AutoDeleteFriend.held(THEM).timer.period);
    }

    @Test
    public void the_packet_of_a_change_is_not_taken_while_the_timer_does_not_read()
    {
        put(AutoDeleteBook.timerKey(chat), aDay());
        readsFail = true;
        final byte[] p = AutoDelete.timerPacket(AutoDelete.WEEK, 2, now, false, false);
        assertNull(AutoDeleteFriend.take(THEM, US_LOWER, p, p.length));
        readsFail = false;
        assertEquals("the timer stays as it was", aDay(), stored(AutoDeleteBook.timerKey(chat)));
        assertTrue("nothing answered", sent.isEmpty());
    }

    @Test
    public void the_person_s_change_of_a_timer_that_does_not_read_is_refused()
    {
        put(AutoDeleteBook.timerKey(chat), aDay());
        put(AutoDeleteBook.timerKey(groupChat), "3600");
        readsFail = true;
        notRead("the chat's timer", () -> AutoDeleteFriend.change(THEM, AutoDelete.WEEK, false));
        notRead("our own in the group", () -> AutoDeleteGroup.setOwn(GROUP, AutoDelete.DAY, false));
        readsFail = false;
        assertEquals(aDay(), stored(AutoDeleteBook.timerKey(chat)));
        assertEquals("3600", stored(AutoDeleteBook.timerKey(groupChat)));
        assertTrue("nothing went to the person", sent.isEmpty());
        assertTrue("no service line", lines.isEmpty());
    }

    @Test
    public void a_message_that_came_while_the_timer_did_not_read_takes_its_end_once_it_reads() throws Exception
    {
        put(AutoDeleteBook.timerKey(chat), aDay());
        readsFail = true;
        final Message m = new Message();
        m.tox_friendpubkey = THEM;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.msg_idv3_hash = "C0FFEE42".repeat(8);
        m.sent_timestamp = now - 60_000L;
        m.rcvd_timestamp = now;
        m.text = "a text of theirs";
        final long id = TrifaToxService.orma.insertIntoMessage(m);
        assertTrue(id > 0);
        m.id = id;
        AutoDeleteFriend.inserted(m, id);
        assertNull("no end while the timer does not read", AutoDeleteFriend.store.end(chat, id));

        readsFail = false;
        awaitTrue("its end once the timer reads", () -> AutoDeleteFriend.store.end(chat, id) != null);
        final long[] end = AutoDeleteFriend.store.end(chat, id);
        assertEquals(m.sent_timestamp + AutoDelete.DAY * 1000L, end[0]);
        assertEquals("by the changes kept, not final", 0L, end[1]);
    }

    @Test
    public void the_default_timer_of_a_new_contact_waits_for_the_read() throws Exception
    {
        put(AutoDeleteFriend.DEFAULT_KEY, Long.toString(AutoDelete.DAY));
        readsFail = true;
        AutoDeleteFriend.beginsWithDefault(THEM);
        assertNull(stored(AutoDeleteBook.timerKey(chat)));

        readsFail = false;
        awaitTrue("the default once it reads", () -> stored(AutoDeleteBook.timerKey(chat)) != null);
        final AutoDeleteBook.Held held = AutoDeleteBook.decode(stored(AutoDeleteBook.timerKey(chat)));
        assertEquals(AutoDelete.DAY, held.timer.period);
        assertTrue("a change made by the default", held.timer.byDefault);
    }

    @Test
    public void a_text_of_ours_sent_to_a_group_meanwhile_takes_its_end_and_sends_it_once_it_reads() throws Exception
    {
        put(AutoDeleteBook.timerKey(groupChat), "3600");
        readsFail = true;
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.direction = 1;
        m.was_synced = false;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = "0a0b0c0d";
        m.tox_group_peer_pubkey = OUR_PEER_KEY;
        m.private_message = 0;
        m.sent_timestamp = now;
        final long rowId = 77L;
        AutoDeleteGroup.inserted(m, rowId);
        assertNull("no end while our own timer does not read", AutoDeleteFriend.store.end(groupChat, rowId));
        assertTrue(toGroup.isEmpty());

        readsFail = false;
        awaitTrue("its end once the timer reads", () -> AutoDeleteFriend.store.end(groupChat, rowId) != null);
        assertEquals(AutoDeleteGroup.ownEnd(m, 3600L), AutoDeleteFriend.store.end(groupChat, rowId)[0]);
        awaitTrue("and its packet went to the group", () -> toGroup.size() == 1);
    }

    @Test
    public void the_warm_of_the_start_keeps_nothing_it_did_not_read()
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = THEM;
        TrifaToxService.orma.insertIntoFriendList(friend);
        assertEquals("the contact is in the list the warm walks", 1,
                     TrifaToxService.orma.selectFromFriendList().count());
        put(AutoDeleteBook.timerKey(chat), aDay());
        readsFail = true;
        final AutoDeleteBook.DatabaseStore warm = new AutoDeleteBook.DatabaseStore();
        warm.warmPersonTimers();
        readsFail = false;
        assertEquals("read when it is asked for", aDay(), warm.timer(chat));
    }

    @Test
    public void a_backup_reads_the_timers_or_fails()
    {
        put(AutoDeleteBook.timerKey(chat), aDay());
        put(AutoDeleteBook.timerKey(groupChat), "3600");
        put(AutoDeleteFriend.DEFAULT_KEY, Long.toString(AutoDelete.DAY));
        readsFail = true;
        notRead("the chat's timer", () -> AutoDeleteFriend.heldOrFail(THEM));
        notRead("our own in the group", () -> AutoDeleteGroup.ownPeriodOrFail(GROUP));
        notRead("the default", AutoDeleteFriend::defaultPeriodOrFail);
    }
}
