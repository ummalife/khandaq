package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.ConferenceDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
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
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1): the reads behind the pins of chats and of messages, which tell a row that is not
 * there from a read that did not go through (toListOrFail of FriendList, GroupDB, ConferenceDB, Message and
 * GroupMessage), on a database made by every step of the app's schema, its statements as sorm builds them; the switch
 * of InMemoryOrma that fails the reads of a table for the tests of the pins; the lists of a build of the chat list
 * (AirRepository.ListReads) and the message the plate of a chat asks for (pinned_message).
 *
 * <p>The SQLite of Android (NATIVE), as GlobalsReadOrFailTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class PinsReadOrFailTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PERSON = "A1".repeat(32);
    private static final String GROUP = "ab".repeat(32);
    private static final String CONFERENCE = "cd".repeat(32);
    /** The tables a list of chats or a pinned message is read from. */
    private static final List<String> TABLES = Arrays.asList("FriendList", "GroupDB", "ConferenceDB", "Message",
                                                             "GroupMessage");

    @Rule
    public final OwnFolders own = new OwnFolders();

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection sqldbBefore;
    /** The table whose reads fail now, null for none. */
    private volatile String failing = null;

    /** A read of one table, as sorm's toList and as toListOrFail. */
    private interface Read
    {
        List<?> asBefore();

        List<?> orFail() throws SQLException;
    }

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
            final String table = failing;
            if (table != null && sql.contains("\"" + table + "\""))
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

    private long row(final String table, final String... columnsAndValues)
    {
        final ContentValues row = AppSchemaForTest.required(db, table);
        for (int i = 0; i < columnsAndValues.length; i += 2)
        {
            row.put(columnsAndValues[i], columnsAndValues[i + 1]);
        }
        return db.insertOrThrow(table, null, row);
    }

    /** The five reads, each of the row the test put there. */
    private static List<Read> reads(final long text, final long groupText)
    {
        final OrmaDatabase orma = TrifaToxService.orma;
        return Arrays.asList(new Read()
        {
            @Override
            public List<?> asBefore()
            {
                return orma.selectFromFriendList().tox_public_key_stringEq(PERSON).toList();
            }

            @Override
            public List<?> orFail() throws SQLException
            {
                return orma.selectFromFriendList().tox_public_key_stringEq(PERSON).toListOrFail();
            }

            @Override
            public String toString()
            {
                return "FriendList";
            }
        }, new Read()
        {
            @Override
            public List<?> asBefore()
            {
                return orma.selectFromGroupDB().group_identifierEq(GROUP).toList();
            }

            @Override
            public List<?> orFail() throws SQLException
            {
                return orma.selectFromGroupDB().group_identifierEq(GROUP).toListOrFail();
            }

            @Override
            public String toString()
            {
                return "GroupDB";
            }
        }, new Read()
        {
            @Override
            public List<?> asBefore()
            {
                return orma.selectFromConferenceDB().conference_identifierEq(CONFERENCE).toList();
            }

            @Override
            public List<?> orFail() throws SQLException
            {
                return orma.selectFromConferenceDB().conference_identifierEq(CONFERENCE).toListOrFail();
            }

            @Override
            public String toString()
            {
                return "ConferenceDB";
            }
        }, new Read()
        {
            @Override
            public List<?> asBefore()
            {
                return orma.selectFromMessage().idEq(text).toList();
            }

            @Override
            public List<?> orFail() throws SQLException
            {
                return orma.selectFromMessage().idEq(text).toListOrFail();
            }

            @Override
            public String toString()
            {
                return "Message";
            }
        }, new Read()
        {
            @Override
            public List<?> asBefore()
            {
                return orma.selectFromGroupMessage().idEq(groupText).toList();
            }

            @Override
            public List<?> orFail() throws SQLException
            {
                return orma.selectFromGroupMessage().idEq(groupText).toListOrFail();
            }

            @Override
            public String toString()
            {
                return "GroupMessage";
            }
        });
    }

    /** The public fields of each row, by name: what a read fills in. */
    private static List<String> fields(final List<?> rows)
    {
        final List<String> all = new ArrayList<>();
        for (final Object row : rows)
        {
            final StringBuilder one = new StringBuilder();
            for (final Field field : row.getClass().getFields())
            {
                if (Modifier.isStatic(field.getModifiers()))
                {
                    continue;
                }
                try
                {
                    one.append(field.getName()).append('=').append(field.get(row)).append(';');
                }
                catch (IllegalAccessException e)
                {
                    throw new AssertionError(e);
                }
            }
            all.add(one.toString());
        }
        return all;
    }

    @Test
    public void each_table_reads_its_rows_as_toList_does_and_a_read_that_fails_throws() throws SQLException
    {
        row("FriendList", "tox_public_key_string", PERSON, "name", "Ample");
        row("GroupDB", "group_identifier", GROUP, "name", "Study circle");
        row("ConferenceDB", "conference_identifier", CONFERENCE, "name", "Old circle");
        final long text = row("Message", "tox_friendpubkey", PERSON, "text", "Meet at the masjid after Asr");
        final long groupText = row("GroupMessage", "group_identifier", GROUP, "text", "Bring the books");
        for (final Read read : reads(text, groupText))
        {
            final List<?> before = read.asBefore();
            assertEquals(read + ": the row is there", 1, before.size());
            assertEquals(read + ": every field as toList reads it", fields(before), fields(read.orFail()));

            failing = read.toString();
            assertEquals(read + ": toList gives none, as sorm's gives what it had", Collections.emptyList(),
                         read.asBefore());
            try
            {
                read.orFail();
                fail(read + ": a read that failed came back");
            }
            catch (SQLException expected)
            {
                // not read: nothing is known of the row
            }
            failing = null;
            assertEquals(read + ": the next read reads again", fields(before), fields(read.orFail()));
        }
    }

    /**
     * A read that fails at its first step, as SQLite fails on an error of the disk or of a page (the views of
     * SormFailedReadTest): toListOrFail throws, and closes its statement and the result set it made.
     */
    @Test
    public void a_read_that_fails_at_its_first_step_throws_and_closes_its_statement() throws Exception
    {
        final SQLiteDatabase views = SQLiteDatabase.openOrCreateDatabase(new File(own.getRoot(), "views.db"), null);
        final Connection open = OrmaDatabase.sqldb;
        try
        {
            for (final String table : TABLES)
            {
                // A row, and under the table's name a view whose first step fails: abs() of the least integer
                // overflows.
                views.execSQL("CREATE TABLE \"" + table + "_rows\" (id INTEGER)");
                views.execSQL("INSERT INTO \"" + table + "_rows\" (id) VALUES (1)");
                views.execSQL("CREATE VIEW \"" + table + "\" AS SELECT * FROM \"" + table + "_rows\""
                              + " WHERE abs(-9223372036854775807 - 1) > 0");
            }
            OrmaDatabase.sqldb = SqliteJdbcForTest.connection(views, () -> {
            });
            for (final String table : TABLES)
            {
                final Object select = OrmaDatabase.class.getMethod("selectFrom" + table).invoke(TrifaToxService.orma);
                final int before = SqliteJdbcForTest.openCursors();
                try
                {
                    select.getClass().getMethod("toListOrFail").invoke(select);
                    fail(table + ": a read that failed came back");
                }
                catch (InvocationTargetException e)
                {
                    assertTrue(table + ": " + e.getCause(), e.getCause() instanceof SQLException);
                }
                assertEquals(table + ": no cursor left open", before, SqliteJdbcForTest.openCursors());
            }
        }
        finally
        {
            OrmaDatabase.sqldb = open;
            views.close();
        }
    }

    @Test
    public void no_connection_is_no_read()
    {
        final Connection open = OrmaDatabase.sqldb;
        OrmaDatabase.sqldb = null;
        try
        {
            for (final Read read : reads(1L, 1L))
            {
                try
                {
                    read.orFail();
                    fail(read + ": a read with no connection came back");
                }
                catch (SQLException expected)
                {
                    // not read
                }
            }
        }
        finally
        {
            OrmaDatabase.sqldb = open;
        }
    }

    @Test
    public void the_database_of_the_tests_fails_the_reads_of_a_table_as_sorm_does() throws SQLException
    {
        final InMemoryOrma memory = new InMemoryOrma();
        final ConferenceDB conference = new ConferenceDB();
        conference.conference_identifier = CONFERENCE;
        conference.name = "Old circle";
        memory.insertIntoConferenceDB(conference);
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = PERSON;
        memory.insertIntoFriendList(friend);
        assertEquals("ConferenceDB is a table of memory", 1, memory.selectFromConferenceDB().toListOrFail().size());

        memory.failingTables.add("ConferenceDB");
        assertTrue(memory.selectFromConferenceDB().toList().isEmpty());
        assertEquals(0, memory.selectFromConferenceDB().count());
        try
        {
            memory.selectFromConferenceDB().toListOrFail();
            fail("a read that failed came back");
        }
        catch (SQLException expected)
        {
            // not read
        }
        assertEquals("another table reads", 1, memory.selectFromFriendList().toListOrFail().size());
        final ConferenceDB another = new ConferenceDB();
        another.conference_identifier = "ef".repeat(32);
        memory.insertIntoConferenceDB(another);
        memory.failingTables.clear();
        assertEquals("a write goes through all the same", 2, memory.selectFromConferenceDB().toListOrFail().size());
    }

    @Test
    public void a_build_tells_a_list_that_did_not_read_and_shows_it_as_before()
    {
        final InMemoryOrma memory = new InMemoryOrma();
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = PERSON;
        memory.insertIntoFriendList(friend);

        final AirRepository.ListReads reads = new AirRepository.ListReads();
        final FriendList friends = memory.selectFromFriendList();
        assertEquals(1, reads.rows(friends::toListOrFail, friends::toList).size());
        assertTrue(reads.whole());

        memory.failingTables.add("GroupDB");
        final GroupDB groups = memory.selectFromGroupDB();
        assertEquals("the rows of the read as before", Collections.emptyList(),
                     reads.rows(groups::toListOrFail, groups::toList));
        assertFalse("a list that did not read: the build is not whole", reads.whole());
        memory.failingTables.clear();
        final ConferenceDB conferences = memory.selectFromConferenceDB();
        reads.rows(conferences::toListOrFail, conferences::toList);
        assertFalse("and stays so to its end", reads.whole());

        // A read that failed, and as before gave what it could read: those rows show.
        final AirRepository.ListReads again = new AirRepository.ListReads();
        final List<String> asBefore = Arrays.asList("a", "b");
        assertSame(asBefore, again.rows(() -> {
            throw new SQLException("disk I/O error");
        }, () -> asBefore));
        assertFalse(again.whole());

        // The build reads its three lists so, and tells the pins whether they all went through.
        final String build = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirRepository.java"),
                                                                 "private static Data build("));
        ChatPinsTest.assertInOrder(build, "finalListReadsreads=newListReads();",
                                   "finalList<FriendList>friends=reads.rows(friendRows::toListOrFail,"
                                   + "friendRows::toList);",
                                   "finalList<GroupDB>groups=reads.rows(groupRows::toListOrFail,groupRows::toList);",
                                   "finalList<ConferenceDB>conferences=reads.rows(conferenceRows::toListOrFail,"
                                   + "conferenceRows::toList);",
                                   "pinEntries(context,entries,sources,reads.whole());");
        assertTrue(build.contains("finalFriendListfriendRows=TrifaToxService.orma.selectFromFriendList()"
                                  + ".is_relayNotEq(true);"));
        assertFalse(build.contains(".toList();"));
    }

    @Test
    public void a_pinned_message_that_did_not_read_is_not_a_message_that_is_gone() throws MessagePins.NotRead
    {
        final InMemoryOrma memory = new InMemoryOrma();
        TrifaToxService.orma = memory;
        final Message text = new Message();
        text.tox_friendpubkey = PERSON;
        text.text = "Meet at the masjid after Asr";
        final long textId = memory.insertIntoMessage(text);
        final GroupMessage groupText = new GroupMessage();
        groupText.group_identifier = GROUP;
        groupText.text = "Bring the books";
        final long groupTextId = memory.insertIntoGroupMessage(groupText);

        assertEquals("Meet at the masjid after Asr", MessageListFragment.pinned_message(null, textId).text);
        assertEquals("Bring the books", GroupMessageListFragment.pinned_message(null, groupTextId).text);
        assertNull("no row: gone", MessageListFragment.pinned_message(null, textId + 100));
        assertNull("no row: gone", GroupMessageListFragment.pinned_message(null, groupTextId + 100));

        memory.failingTables.add("Message");
        memory.failingTables.add("GroupMessage");
        try
        {
            MessageListFragment.pinned_message(null, textId);
            fail("a read that failed came back");
        }
        catch (MessagePins.NotRead expected)
        {
            // not read: nothing is known of the message
        }
        try
        {
            GroupMessageListFragment.pinned_message(null, groupTextId);
            fail("a read that failed came back");
        }
        catch (MessagePins.NotRead expected)
        {
            // not read
        }

        // With no database open, nothing is known to be gone: the plate asks no read.
        TrifaToxService.orma = null;
        assertEquals(textId, MessageListFragment.pinned_message(null, textId).id);
    }
}
