package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 40, schema step 10259, DESIGN-ngc-signed-history-sync.md section 11): the signature a member's text
 * came with (02 51) gets two columns of GroupMessage, its time and its bytes. A database of the version before, made by
 * every step of MainActivity.upgrade_db_schema_do that touches GroupMessage, takes step 10259: its rows keep what they
 * held and came with no signature (0 and null), and a row written after it keeps the one it came with.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupLiveSignatureMigrationTest
{
    private static final String MAIN = "src/main/java/com/zoffcc/applications/trifa/MainActivity.java";
    private static final String SIG = "5a".repeat(64);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void rows_from_before_came_with_no_signature_and_one_written_after_keeps_its_own() throws Exception
    {
        final String main = BubbleTokens.read(MAIN);
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION = (\\d+);").matcher(main);
        assertTrue(version.find());
        assertTrue("the database has the step of the signature", Integer.parseInt(version.group(1)) >= 10259);
        final TreeMap<Integer, List<String>> steps = GroupFileNameMigrationTest.groupMessageSteps(main);
        assertEquals(List.of("ALTER TABLE GroupMessage ADD COLUMN author_sig_ts INTEGER NOT NULL DEFAULT 0",
                             "ALTER TABLE GroupMessage ADD COLUMN author_sig TEXT"), steps.get(10259));

        final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        try
        {
            for (final Map.Entry<Integer, List<String>> step : steps.headMap(10259).entrySet())
            {
                for (final String sql : step.getValue())
                {
                    db.execSQL(sql);
                }
            }
            assertFalse("the version before has the columns", columns(db).contains("author_sig"));
            // A member's text as the version before wrote it.
            final ContentValues before = text(db, "0a000020");
            assertTrue(db.insert("GroupMessage", null, before) > 0);

            for (final String sql : steps.get(10259))
            {
                db.execSQL(sql);
            }
            assertTrue(columns(db).contains("author_sig_ts"));
            assertTrue(columns(db).contains("author_sig"));
            try (Cursor c = db.rawQuery("SELECT author_sig_ts, author_sig FROM GroupMessage WHERE message_id_tox = ?",
                                        new String[]{"0a000020"}))
            {
                assertTrue(c.moveToFirst());
                assertEquals(0L, c.getLong(0));
                assertTrue(c.isNull(1));
            }

            // A text the step's version writes keeps the signature it came with.
            final ContentValues after = text(db, "0a000030");
            after.put("author_sig_ts", 1_754_870_400L);
            after.put("author_sig", SIG);
            assertTrue(db.insert("GroupMessage", null, after) > 0);
            try (Cursor c = db.rawQuery("SELECT author_sig_ts, author_sig FROM GroupMessage WHERE message_id_tox = ?",
                                        new String[]{"0a000030"}))
            {
                assertTrue(c.moveToFirst());
                assertEquals(1_754_870_400L, c.getLong(0));
                assertEquals(SIG, c.getString(1));
            }
        }
        finally
        {
            db.close();
        }
    }

    /** The sorm reads the columns and writes them in its insert, at places of their own after file_name_came. */
    @Test
    public void the_sorm_reads_and_writes_the_columns()
    {
        final String sorm = BubbleTokens.read("src/main/java/com/zoffcc/applications/sorm/GroupMessage.java");
        assertTrue(sorm.contains("public long author_sig_ts = 0;"));
        assertTrue(sorm.contains("public String author_sig;"));
        assertTrue(sorm.contains("out.author_sig_ts = in.author_sig_ts;"));
        assertTrue(sorm.contains("out.author_sig = in.author_sig;"));
        assertTrue(sorm.contains("out.author_sig_ts = rs.getLong(\"author_sig_ts\");"));
        assertTrue(sorm.contains("out.author_sig = rs.getString(\"author_sig\");"));
        final int from = sorm.indexOf("insert_pstmt_sql =\"insert into \"");
        final int to = sorm.indexOf("insert_pstmt = sqldb.prepareStatement(insert_pstmt_sql);", from);
        assertTrue(from > 0 && to > from);
        final Matcher columns = Pattern.compile("\\+ \",?(\\w+)\"").matcher(sorm.substring(from, to));
        final List<String> inserted = new ArrayList<>();
        while (columns.find())
        {
            inserted.add(columns.group(1));
        }
        final int time = inserted.indexOf("author_sig_ts") + 1;
        final int bytes = inserted.indexOf("author_sig") + 1;
        assertEquals(inserted.indexOf("file_name_came") + 2, time);
        assertEquals(time + 1, bytes);
        assertEquals(inserted.size(), bytes);
        assertTrue(sorm.contains("+ \",?" + bytes + "\""));
        assertTrue(sorm.contains("insert_pstmt.setLong(" + time + ", this.author_sig_ts);"));
        assertTrue(sorm.contains("insert_pstmt.setString(" + bytes + ", this.author_sig);"));
        assertTrue(sorm.contains("public GroupMessage author_sig_ts(long author_sig_ts)"));
        assertTrue(sorm.contains("public GroupMessage author_sig(String author_sig)"));
    }

    private static ContentValues text(final SQLiteDatabase db, final String messageId)
    {
        final ContentValues values = GroupFileNameMigrationTest.required(db);
        values.put("text", "Is the lesson at five?");
        values.put("message_id_tox", messageId);
        values.put("TRIFA_MESSAGE_TYPE", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        return values;
    }

    private static List<String> columns(final SQLiteDatabase db)
    {
        final List<String> names = new ArrayList<>();
        try (Cursor c = db.rawQuery("PRAGMA table_info(GroupMessage)", null))
        {
            while (c.moveToNext())
            {
                names.add(c.getString(c.getColumnIndexOrThrow("name")));
            }
        }
        return names;
    }
}
