package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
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
import java.sql.Connection;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.9): the wholes of a group as the database keeps them, on a real
 * SQLite file with the tables of a profile (AppSchemaForTest). Step 10265 gives GroupMessage whole_first and
 * whole_index, 0 on every row of before, and adds the table of GroupWholeBook with its trigger; sorm writes the two
 * columns in their place, after forum_topic_taken, and reads and sets them by name. The row of the first part of a
 * whole of ours is its first, each part after it takes it, and the book keeps the whole's words and its map; a whole
 * that is one no more leaves its rows messages of their own, and the book forgets it. An entry goes with its row by
 * each way a row goes. Then, read from the source, the places that call it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class GroupWholeBookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final int STEP = 10265;
    private static final String GROUP = "6e".repeat(32);
    private static final String OTHER_GROUP = "7a".repeat(32);
    private static final String SELF = "5E".repeat(32);
    /** A map of the test: the book keeps its bytes as they are. */
    private static final byte[] MAP = {0x02, 0x6E, 0x01, 0x00, (byte) 0xFF, 0x7F};

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        // sorm builds the statements; they run on the test's database.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
    }

    @After
    public void tearDown()
    {
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        if (db != null)
        {
            db.close();
        }
    }

    /** Step 10265 as MainActivity runs it: its two columns (run_multi_sql), then the table and its trigger. */
    private void step()
    {
        for (final String statement : AppSchemaForTest.steps().get(STEP))
        {
            db.execSQL(statement);
        }
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
    }

    /** A profile of now: the tables of every step, and the book's table and trigger as step 10265 makes them. */
    private void profile()
    {
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
    }

    @Test
    public void the_step_adds_the_two_columns_at_0_on_every_row_of_before_and_the_table_with_its_trigger()
    {
        assertTrue(AppSchemaForTest.version() >= STEP);
        final String main = read(JAVA + "MainActivity.java");
        final String at = main.substring(main.indexOf("if (new_version == " + STEP + ")"));
        assertEquals("{run_multi_sql(\"ALTERTABLEGroupMessageADDCOLUMNwhole_firstINTEGERNOTNULLDEFAULT0\");"
                     + "run_multi_sql(\"ALTERTABLEGroupMessageADDCOLUMNwhole_indexINTEGERNOTNULLDEFAULT0\");"
                     + "run_multi_sql(GroupWholeBook.SCHEMA_SQL);GroupWholeBook.setTriggers();}",
                     bare(body(at, "if (new_version == " + STEP + ")")));

        AppSchemaForTest.create(db, STEP - 1);
        final ContentValues v = AppSchemaForTest.required(db, "GroupMessage");
        v.put("group_identifier", GROUP);
        v.put("direction", 1);
        v.put("text", "Salam");
        final long before = db.insert("GroupMessage", null, v);
        assertTrue(before > 0);
        step();
        assertEquals(0L, number("SELECT whole_first FROM GroupMessage WHERE id = " + before));
        assertEquals(0L, number("SELECT whole_index FROM GroupMessage WHERE id = " + before));
        assertEquals(1, schema("table", GroupWholeBook.TABLE, GroupWholeBook.TABLE));
        assertEquals(1, schema("trigger", GroupWholeBook.TABLE + "_of_GroupMessage", "GroupMessage"));
        assertEquals(0, count());
        // Each start sets the trigger again where missing: twice is as once.
        GroupWholeBook.start();
        GroupWholeBook.start();
        assertEquals(1, number("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE '"
                               + GroupWholeBook.TABLE + "%'"));
    }

    @Test
    public void sorm_writes_the_two_columns_in_their_place_and_reads_and_sets_them_by_name()
    {
        profile();
        final GroupMessage m = own(GROUP, "Peace", 1_000L);
        m.file_tail_sha256 = "ab".repeat(32);
        m.forum_topic_taken = true;
        m.whole_first = 7L;
        m.whole_index = 3;
        final long id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(id > 0);
        try (Cursor c = db.rawQuery("SELECT file_tail_sha256, forum_topic_taken, whole_first, whole_index FROM"
                                    + " GroupMessage WHERE id = " + id, null))
        {
            assertTrue(c.moveToFirst());
            assertEquals("ab".repeat(32), c.getString(0));
            assertEquals(1, c.getInt(1));
            assertEquals(7L, c.getLong(2));
            assertEquals(3, c.getInt(3));
        }
        final GroupMessage back = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList().get(0);
        assertEquals(7L, back.whole_first);
        assertEquals(3, back.whole_index);
        assertTrue(back.toString().contains(", whole_first=7, whole_index=3"));

        TrifaToxService.orma.updateGroupMessage().idEq(id).whole_first(9L).whole_index(4).execute();
        final List<GroupMessage> set = TrifaToxService.orma.selectFromGroupMessage().whole_firstEq(9L).toList();
        assertEquals(1, set.size());
        assertEquals(id, set.get(0).id);
        assertEquals(4, set.get(0).whole_index);
        assertEquals(0, TrifaToxService.orma.selectFromGroupMessage().whole_firstEq(7L).toList().size());
        // A row stored as every row was before: none of a whole.
        final long plain = TrifaToxService.orma.insertIntoGroupMessage(own(GROUP, "Salam", 2_000L));
        assertEquals(0L, number("SELECT whole_first FROM GroupMessage WHERE id = " + plain));
        assertEquals(0L, number("SELECT whole_index FROM GroupMessage WHERE id = " + plain));
    }

    /**
     * 7.9: the row of the first part of a whole of ours, stored, is its first, and the book keeps the whole's words
     * and its map; each part after it takes the first's row before it is stored, its place from 1. A whole that is one
     * no more (a part of it refused) leaves the rows of its parts messages of their own, and the book forgets it; the
     * rows of another whole, here or in another group, stay as they are.
     */
    @Test
    public void our_whole_is_written_as_one_and_a_whole_no_more_leaves_its_parts_messages_of_their_own()
    {
        profile();
        final GroupMessage first = stored(own(GROUP, "Peace be ", 1_000L));
        GroupWholeBook.ourFirst(first, "Peace be upon you", MAP);
        assertEquals(first.id, first.whole_first);
        assertEquals(1, first.whole_index);
        final GroupMessage second = own(GROUP, "upon ", 1_001L);
        GroupWholeBook.partOf(second, first.id, 1);
        stored(second);
        final GroupMessage third = own(GROUP, "you", 1_002L);
        GroupWholeBook.partOf(third, first.id, 2);
        stored(third);
        assertWhole(first.id, first.id, 1);
        assertWhole(second.id, first.id, 2);
        assertWhole(third.id, first.id, 3);
        final GroupWholeBook.Entry entry = GroupWholeBook.of(first.id);
        assertNotNull(entry);
        assertEquals("Peace be upon you", entry.words);
        assertArrayEquals(MAP, entry.map);
        assertEquals(1, count());

        // Another whole here, and one of another group with the same rows' ids as its first: they stay.
        final GroupMessage other = stored(own(GROUP, "Salam ", 2_000L));
        GroupWholeBook.ourFirst(other, "Salam alaikum", MAP);
        final GroupMessage elsewhere = own(OTHER_GROUP, "alaikum", 2_001L);
        GroupWholeBook.partOf(elsewhere, first.id, 1);
        stored(elsewhere);

        GroupWholeBook.unbind(GROUP, first.id);
        assertWhole(first.id, 0L, 0);
        assertWhole(second.id, 0L, 0);
        assertWhole(third.id, 0L, 0);
        assertNull(GroupWholeBook.of(first.id));
        assertWhole(other.id, other.id, 1);
        assertNotNull(GroupWholeBook.of(other.id));
        assertWhole(elsewhere.id, first.id, 2);
        assertEquals(1, count());

        // A row not stored, a map that did not go, no words: nothing.
        GroupWholeBook.ourFirst(own(GROUP, "Peace", 3_000L), "Peace", MAP);
        final GroupMessage noMap = stored(own(GROUP, "Peace", 3_001L));
        GroupWholeBook.ourFirst(noMap, "Peace", null);
        GroupWholeBook.ourFirst(noMap, null, MAP);
        assertWhole(noMap.id, 0L, 0);
        assertNull(GroupWholeBook.of(noMap.id));
        assertEquals(1, count());
    }

    @Test
    public void an_entry_goes_with_the_row_of_its_first_part_and_a_start_sets_the_trigger_again()
    {
        profile();
        final GroupMessage one = first("One");
        final GroupMessage two = first("Two");
        final GroupMessage three = first("Three");
        assertEquals(3, count());
        // By its id, as a delete here or of its author does.
        db.execSQL("DELETE FROM GroupMessage WHERE id = ?", new Object[]{one.id});
        assertNull(GroupWholeBook.of(one.id));
        assertEquals(2, count());
        // A table that a later step builds again loses the trigger: a row gone then leaves its entry, which the start
        // sweeps, and the start sets the trigger again.
        db.execSQL("DROP TRIGGER `" + GroupWholeBook.TABLE + "_of_GroupMessage`");
        db.execSQL("DELETE FROM GroupMessage WHERE id = ?", new Object[]{two.id});
        assertEquals(2, count());
        GroupWholeBook.start();
        assertEquals(1, count());
        assertNotNull(GroupWholeBook.of(three.id));
        // By its group, as a group's history cleared or the group gone.
        db.execSQL("DELETE FROM GroupMessage WHERE group_identifier = ?", new Object[]{GROUP});
        assertEquals(0, count());
        // A profile imported over this one.
        first("Four");
        assertEquals(1, count());
        GroupWholeBook.everythingGone();
        assertEquals(0, count());
        // An entry that does not read as one is none.
        db.execSQL("INSERT INTO " + GroupWholeBook.TABLE + " (message_id, words, map) VALUES (77, 'Peace', '%%')");
        assertNull(GroupWholeBook.of(77L));
    }

    /**
     * At the start, before anything is deleted, and before the tails and the versions of other rows; the import of a
     * .tox over this profile takes them all. Never in a backup, which carries the parts as lines of their own.
     */
    @Test
    public void it_is_wired_at_the_start_and_on_an_import_and_never_in_a_backup()
    {
        assertTrue(bare(read(JAVA + "TrifaToxService.java")).contains(
                "GroupWholeBook.start();load_and_add_all_friends();GroupFileTailBook.start();"));
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): at the start after the import, the tables first (ImportSwap).
        assertInOrder(bare(read(JAVA + "ImportSwap.java")), "\"GroupMessage\",", "ForumTopics.everythingGone();",
                      "GroupWholeBook.everythingGone();");
        for (final String file : new String[]{"AndroidBackupSource.java", "AndroidBackupImport.java"})
        {
            final String source = bare(read(JAVA + file));
            assertFalse(file, source.contains("GroupWholeBook"));
            assertFalse(file, source.contains("whole_first"));
            assertFalse(file, source.contains("whole_index"));
        }
    }

    // ---- helpers ----

    /** The row of the first part of a whole of ours in GROUP, stored and kept in the book. */
    private GroupMessage first(final String words)
    {
        final GroupMessage m = stored(own(GROUP, words, 5_000L));
        GroupWholeBook.ourFirst(m, words, MAP);
        return m;
    }

    private static GroupMessage own(final String groupId, final String text, final long sentTimestamp)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.tox_group_peer_pubkey = SELF;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.message_id_tox = "0a000021";
        m.read = true;
        return m;
    }

    private static GroupMessage stored(final GroupMessage m)
    {
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(m.id > 0);
        return m;
    }

    private void assertWhole(final long id, final long wholeFirst, final int wholeIndex)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        assertEquals(1, rows.size());
        assertEquals("whole_first of " + id, wholeFirst, rows.get(0).whole_first);
        assertEquals("whole_index of " + id, wholeIndex, rows.get(0).whole_index);
    }

    private int count()
    {
        return (int) number("SELECT COUNT(*) FROM " + GroupWholeBook.TABLE);
    }

    private int schema(final String type, final String name, final String table)
    {
        return (int) number("SELECT COUNT(*) FROM sqlite_master WHERE type = '" + type + "' AND name = '" + name
                            + "' AND tbl_name = '" + table + "'");
    }

    private long number(final String sql)
    {
        try (Cursor c = db.rawQuery(sql, null))
        {
            assertTrue(c.moveToFirst());
            return c.getLong(0);
        }
    }
}
