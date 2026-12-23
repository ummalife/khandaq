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
 * KHANDAQ (task 41, schema step 10260, DESIGN-ngc-signed-history-sync.md section 12 rule 11): the author's signature
 * of a group file (02 52) gets four columns of GroupMessage: its time, the hash of the file, the signature and the
 * hash of the BEGIN's tail. A database of the version before, made by every step of MainActivity.upgrade_db_schema_do
 * that touches GroupMessage, takes step 10260: its rows keep what they held and came with no signature (0 and nulls),
 * and a row written after it keeps the one it came with.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileSignatureMigrationTest
{
    private static final String MAIN = "src/main/java/com/zoffcc/applications/trifa/MainActivity.java";
    private static final String FILE_ID = "FF0102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E00";
    private static final String SHA = "7c".repeat(32);
    private static final String SIG = "5a".repeat(64);
    private static final String TAIL_SHA = "e3".repeat(32);
    private static final String[] COLUMNS = {"file_sig_ts", "file_sha256", "file_sig", "file_tail_sha256"};

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void rows_from_before_came_with_no_signature_and_one_written_after_keeps_its_own() throws Exception
    {
        final String main = BubbleTokens.read(MAIN);
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION = (\\d+);").matcher(main);
        assertTrue(version.find());
        assertTrue("the database has the step of the file signature", Integer.parseInt(version.group(1)) >= 10260);
        final TreeMap<Integer, List<String>> steps = GroupFileNameMigrationTest.groupMessageSteps(main);
        assertEquals(List.of("ALTER TABLE GroupMessage ADD COLUMN file_sig_ts INTEGER NOT NULL DEFAULT 0",
                             "ALTER TABLE GroupMessage ADD COLUMN file_sha256 TEXT",
                             "ALTER TABLE GroupMessage ADD COLUMN file_sig TEXT",
                             "ALTER TABLE GroupMessage ADD COLUMN file_tail_sha256 TEXT"), steps.get(10260));

        final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        try
        {
            for (final Map.Entry<Integer, List<String>> step : steps.headMap(10260).entrySet())
            {
                for (final String sql : step.getValue())
                {
                    db.execSQL(sql);
                }
            }
            for (final String column : COLUMNS)
            {
                assertFalse("the version before has " + column, columns(db).contains(column));
            }
            // A member's file as the version before wrote it.
            assertTrue(db.insert("GroupMessage", null, file(db, FILE_ID)) > 0);

            for (final String sql : steps.get(10260))
            {
                db.execSQL(sql);
            }
            for (final String column : COLUMNS)
            {
                assertTrue(column, columns(db).contains(column));
            }
            try (Cursor c = db.rawQuery("SELECT file_sig_ts, file_sha256, file_sig, file_tail_sha256 FROM GroupMessage"
                                        + " WHERE msg_id_hash = ?", new String[]{FILE_ID}))
            {
                assertTrue(c.moveToFirst());
                assertEquals(0L, c.getLong(0));
                assertTrue(c.isNull(1));
                assertTrue(c.isNull(2));
                assertTrue(c.isNull(3));
            }

            // A file the step's version writes keeps the signature it came with.
            final String later = "C3".repeat(32);
            final ContentValues after = file(db, later);
            after.put("file_sig_ts", 1_766_400_000L);
            after.put("file_sha256", SHA);
            after.put("file_sig", SIG);
            after.put("file_tail_sha256", TAIL_SHA);
            assertTrue(db.insert("GroupMessage", null, after) > 0);
            try (Cursor c = db.rawQuery("SELECT file_sig_ts, file_sha256, file_sig, file_tail_sha256 FROM GroupMessage"
                                        + " WHERE msg_id_hash = ?", new String[]{later}))
            {
                assertTrue(c.moveToFirst());
                assertEquals(1_766_400_000L, c.getLong(0));
                assertEquals(SHA, c.getString(1));
                assertEquals(SIG, c.getString(2));
                assertEquals(TAIL_SHA, c.getString(3));
            }
        }
        finally
        {
            db.close();
        }
    }

    /** The sorm reads the columns and writes them in its insert, at places of their own after author_sig. */
    @Test
    public void the_sorm_reads_and_writes_the_columns()
    {
        final String sorm = BubbleTokens.read("src/main/java/com/zoffcc/applications/sorm/GroupMessage.java");
        assertTrue(sorm.contains("public long file_sig_ts = 0;"));
        assertTrue(sorm.contains("out.file_sig_ts = in.file_sig_ts;"));
        assertTrue(sorm.contains("out.file_sig_ts = rs.getLong(\"file_sig_ts\");"));
        assertTrue(sorm.contains("public GroupMessage file_sig_ts(long file_sig_ts)"));
        for (final String column : new String[]{"file_sha256", "file_sig", "file_tail_sha256"})
        {
            assertTrue(sorm.contains("public String " + column + ";"));
            assertTrue(sorm.contains("out." + column + " = in." + column + ";"));
            assertTrue(sorm.contains("out." + column + " = rs.getString(\"" + column + "\");"));
            assertTrue(sorm.contains("public GroupMessage " + column + "(String " + column + ")"));
        }
        final int from = sorm.indexOf("insert_pstmt_sql =\"insert into \"");
        final int to = sorm.indexOf("insert_pstmt = sqldb.prepareStatement(insert_pstmt_sql);", from);
        assertTrue(from > 0 && to > from);
        final Matcher names = Pattern.compile("\\+ \",?(\\w+)\"").matcher(sorm.substring(from, to));
        final List<String> inserted = new ArrayList<>();
        while (names.find())
        {
            inserted.add(names.group(1));
        }
        final int first = inserted.indexOf("author_sig") + 2;
        assertEquals(List.of(COLUMNS), inserted.subList(first - 1, first + 3));
        assertTrue(sorm.contains("+ \",?" + (first + 3) + "\""));
        assertTrue(sorm.contains("insert_pstmt.setLong(" + first + ", this.file_sig_ts);"));
        assertTrue(sorm.contains("insert_pstmt.setString(" + (first + 1) + ", this.file_sha256);"));
        assertTrue(sorm.contains("insert_pstmt.setString(" + (first + 2) + ", this.file_sig);"));
        assertTrue(sorm.contains("insert_pstmt.setString(" + (first + 3) + ", this.file_tail_sha256);"));
    }

    private static ContentValues file(final SQLiteDatabase db, final String fileId)
    {
        final ContentValues values = GroupFileNameMigrationTest.required(db);
        values.put("text", "photo.jpg");
        values.put("msg_id_hash", fileId);
        values.put("TRIFA_MESSAGE_TYPE", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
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
