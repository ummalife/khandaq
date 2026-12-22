package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;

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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-24, schema step 10254): the name a member's file of a group came with gets a column of its own
 * (GroupMessage.file_name_came). A database of the version before, made by every step of
 * MainActivity.upgrade_db_schema_do that touches GroupMessage, with rows of files as that version wrote them, takes step
 * 10254: its rows keep what they held and have no such name, so a forward sends them under the name they are kept under,
 * as before; a row written after it keeps the name it came with and goes under that one, a voice note as a voice note.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileNameMigrationTest
{
    private static final String MAIN = "src/main/java/com/zoffcc/applications/trifa/MainActivity.java";
    private static final String CAME = "voice_1A2B3C4D.file.m4a";
    private static final String KEPT = "voice_1A2B3C4D.file.m4a_OfjVgYeIe0gf5wn3syPyuHbZ9SLp96vgVwgiQhKNtc.m4a";
    private static final String PDF = "plan.pdf";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void the_files_from_before_go_under_the_name_they_are_kept_under_and_new_ones_under_the_one_they_came_with()
            throws Exception
    {
        final String main = BubbleTokens.read(MAIN);
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION = (\\d+);").matcher(main);
        assertTrue(version.find());
        assertTrue("the database has the step of the name", Integer.parseInt(version.group(1)) >= 10254);
        final TreeMap<Integer, List<String>> steps = groupMessageSteps(main);
        assertEquals(List.of("ALTER TABLE GroupMessage ADD COLUMN file_name_came TEXT"), steps.get(10254));

        final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        try
        {
            for (final Map.Entry<Integer, List<String>> step : steps.headMap(10254).entrySet())
            {
                for (final String sql : step.getValue())
                {
                    db.execSQL(sql);
                }
            }
            assertFalse("the version before has the column", columns(db).contains("file_name_came"));
            // As the version before wrote a member's voice note whose name was taken here (its text "Voice message")
            // and a document of one packet.
            insert(db, "Voice message", KEPT, "/vfs/groups/AB12CD34/" + KEPT, "31");
            insert(db, PDF + "\n12 bytes", PDF, "/vfs/groups/AB12CD34/" + PDF, "32");

            for (final String sql : steps.get(10254))
            {
                db.execSQL(sql);
            }
            assertTrue(columns(db).contains("file_name_came"));
            final List<GroupMessage> before = rows(db);
            assertEquals(2, before.size());
            for (final GroupMessage m : before)
            {
                assertNull(m.file_name_came);
            }
            // As before: under the name each is kept under.
            assertEquals(KEPT, FavoritesChatHelper.groupForwardName(before.get(0)));
            assertEquals("Voice message", before.get(0).text);
            assertEquals(PDF, FavoritesChatHelper.groupForwardName(before.get(1)));

            // A row the step's version writes: the name it came with goes with it.
            final ContentValues values = required(db);
            values.put("text", "Voice message");
            values.put("file_name", KEPT);
            values.put("filename_fullpath", "/vfs/groups/AB12CD34/" + KEPT);
            values.put("msg_id_hash", "33".repeat(32));
            values.put("TRIFA_MESSAGE_TYPE", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
            values.put("file_name_came", CAME);
            assertTrue(db.insert("GroupMessage", null, values) > 0);
            final GroupMessage after = rows(db).get(2);
            assertEquals(CAME, after.file_name_came);
            assertEquals(CAME, FavoritesChatHelper.groupForwardName(after));
            assertTrue(AutoDownloadPreference.isVoiceNoteName(FavoritesChatHelper.groupForwardName(after)));
            // The name the sender gave it; a row from before goes on as before, a voice note by the name Android took
            // (MED-06).
            assertTrue(FavoritesChatHelper.groupForwardName(after).endsWith(".file.m4a"));
            assertTrue(AutoDownloadPreference.isVoiceNoteName(FavoritesChatHelper.groupForwardName(before.get(0))));
        }
        finally
        {
            db.close();
        }
    }

    /**
     * KHANDAQ (MSG-24): the sorm reads the column and writes it in its insert at a place of its own, right after
     * written_timestamp (MSG-35); the columns of later steps follow it (GroupLiveSignatureMigrationTest).
     */
    @Test
    public void the_sorm_reads_and_writes_the_column()
    {
        final String sorm = BubbleTokens.read("src/main/java/com/zoffcc/applications/sorm/GroupMessage.java");
        assertTrue(sorm.contains("public String file_name_came;"));
        assertTrue(sorm.contains("out.file_name_came = in.file_name_came;"));
        assertTrue(sorm.contains("out.file_name_came = rs.getString(\"file_name_came\");"));
        final int from = sorm.indexOf("insert_pstmt_sql =\"insert into \"");
        final int to = sorm.indexOf("insert_pstmt = sqldb.prepareStatement(insert_pstmt_sql);", from);
        assertTrue(from > 0 && to > from);
        // The columns of the insert, the first without its comma.
        final Matcher columns = Pattern.compile("\\+ \",?(\\w+)\"").matcher(sorm.substring(from, to));
        final List<String> inserted = new ArrayList<>();
        while (columns.find())
        {
            inserted.add(columns.group(1));
        }
        assertTrue(inserted.contains("file_name_came"));
        final int place = inserted.indexOf("file_name_came") + 1;
        assertEquals("message_id_tox", inserted.get(0));
        assertEquals(inserted.indexOf("written_timestamp") + 2, place);
        assertTrue(sorm.contains("+ \",?" + place + "\""));
        assertTrue(sorm.contains("insert_pstmt.setString(" + place + ", this.file_name_came);"));
        assertTrue(sorm.contains("public GroupMessage file_name_came(String file_name_came)"));
    }

    /** The statements of upgrade_db_schema_do that touch GroupMessage, by the step they belong to. */
    static TreeMap<Integer, List<String>> groupMessageSteps(final String main)
    {
        final String body = ChatPinsTest.body(main, "static void upgrade_db_schema_do(int old_version, int new_version)");
        final TreeMap<Integer, List<String>> steps = new TreeMap<>();
        final Matcher step = Pattern.compile("if \\(new_version == (\\d+)\\)").matcher(body);
        final List<int[]> starts = new ArrayList<>();
        while (step.find())
        {
            starts.add(new int[]{step.start(), Integer.parseInt(step.group(1))});
        }
        final Pattern sql = Pattern.compile("run_multi_sql\\(\"((?:[^\"\\\\]|\\\\.)*)\"\\);");
        for (int i = 0; i < starts.size(); i++)
        {
            final int end = i + 1 < starts.size() ? starts.get(i + 1)[0] : body.length();
            final Matcher statement = sql.matcher(body.substring(starts.get(i)[0], end));
            while (statement.find())
            {
                final String one = statement.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
                if (one.contains("GroupMessage"))
                {
                    steps.computeIfAbsent(starts.get(i)[1], k -> new ArrayList<>()).add(one);
                }
            }
        }
        return steps;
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

    /** A value for every column the table asks one of with no default. */
    static ContentValues required(final SQLiteDatabase db)
    {
        final ContentValues values = new ContentValues();
        try (Cursor c = db.rawQuery("PRAGMA table_info(GroupMessage)", null))
        {
            while (c.moveToNext())
            {
                final boolean notNull = c.getInt(c.getColumnIndexOrThrow("notnull")) == 1;
                final boolean noDefault = c.isNull(c.getColumnIndexOrThrow("dflt_value"));
                final boolean key = c.getInt(c.getColumnIndexOrThrow("pk")) > 0;
                if (notNull && noDefault && !key)
                {
                    final String name = c.getString(c.getColumnIndexOrThrow("name"));
                    final String type = c.getString(c.getColumnIndexOrThrow("type")).toUpperCase(java.util.Locale.ROOT);
                    if (type.contains("TEXT"))
                    {
                        values.put(name, "AB".repeat(32));
                    }
                    else
                    {
                        values.put(name, 0);
                    }
                }
            }
        }
        return values;
    }

    /** A row of a member's file as the version before wrote it. */
    private static void insert(final SQLiteDatabase db, final String text, final String kept, final String path,
                               final String id)
    {
        final ContentValues values = required(db);
        values.put("text", text);
        values.put("file_name", kept);
        values.put("filename_fullpath", path);
        values.put("msg_id_hash", id.repeat(32));
        values.put("TRIFA_MESSAGE_TYPE", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        assertTrue(db.insert("GroupMessage", null, values) > 0);
    }

    /** The rows, in the order they went in, as a GroupMessage holds what a forward reads of them. */
    private static List<GroupMessage> rows(final SQLiteDatabase db)
    {
        final List<GroupMessage> rows = new ArrayList<>();
        final boolean came = columns(db).contains("file_name_came");
        try (Cursor c = db.rawQuery("SELECT * FROM GroupMessage ORDER BY id", null))
        {
            while (c.moveToNext())
            {
                final GroupMessage m = new GroupMessage();
                m.text = c.getString(c.getColumnIndexOrThrow("text"));
                m.file_name = c.getString(c.getColumnIndexOrThrow("file_name"));
                m.filename_fullpath = c.getString(c.getColumnIndexOrThrow("filename_fullpath"));
                m.file_name_came = came ? c.getString(c.getColumnIndexOrThrow("file_name_came")) : null;
                rows.add(m);
            }
        }
        return rows;
    }
}
