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

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (16.12.2026, by hand on an emulator): a member's photo in a group the phone founded said "QATimerDesk,
 * founder" after a restart, until the group was back. The line of a file's author asks toxcore for the member's role
 * and, while the member is not in the group's list, takes the role its row keeps (AirFileEntry.authorRole); a row of a
 * member's file kept none, so it held the 0 of an int, TOX_GROUP_ROLE_FOUNDER. A row keeps the member's live role by
 * its key or -1 (HelperGroup.member_role_for_row) on every path a member's file comes by, the rows of a backup -1, and
 * schema step 10255 takes the 0 off the rows of members' files kept before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileRoleTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "AB".repeat(32);
    private static final String GROUP = "cd".repeat(32);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void a_member_who_is_not_in_the_group_has_no_role_on_a_row()
    {
        assertEquals(-1, HelperGroup.member_role_for_row(0, KEY));
        assertEquals(-1, HelperGroup.member_role_for_row(-1, KEY));
        assertEquals(-1, HelperGroup.member_role_for_row(0, null));
        assertEquals(-1, HelperGroup.member_role_for_row(0, ""));
    }

    @Test
    public void the_file_of_a_member_who_is_away_does_not_say_founder()
    {
        final GroupMessage m = memberFile();
        // As a row of a member's file was kept before: the 0 of an int, the founder's.
        m.tox_group_peer_role = 0;
        assertEquals(AirGroupModel.ROLE_FOUNDER, AirFileEntry.authorRole(m));
        m.tox_group_peer_role = HelperGroup.member_role_for_row(0, KEY);
        assertEquals(-1, AirFileEntry.authorRole(m));
        // A role toxcore said when the row was kept stays the line's while the member is away.
        m.tox_group_peer_role = AirGroupModel.ROLE_MODERATOR;
        assertEquals(AirGroupModel.ROLE_MODERATOR, AirFileEntry.authorRole(m));
    }

    @Test
    public void every_path_a_members_file_comes_by_keeps_its_role_or_none()
    {
        final String group = read(JAVA + "HelperGroup.java");
        for (final String head : new String[]{"static void handle_incoming_group_file(long group_number, long peer_id, ",
                                              "static void handle_incoming_group_file_begin(",
                                              "static void handle_incoming_group_file_complete("})
        {
            assertTrue(head, bare(body(group, head)).contains("m.tox_group_peer_role=member_role_for_row("));
        }
        // The history of the group and the files served to a new member keep the live role since before.
        assertTrue(bare(body(group, "private static boolean group_file_add_from_sync(")).contains(
                "m.tox_group_peer_role=-1;"));
        // A backup keeps no role.
        assertTrue(bare(body(read(JAVA + "AndroidBackupImport.java"),
                             "private void groupMessage(final Map<String, Object> line)")).contains(
                "m.tox_group_peer_role=-1;"));
    }

    @Test
    public void step_10255_takes_the_founder_off_the_files_of_members_and_nothing_else() throws Exception
    {
        final String main = read(JAVA + "MainActivity.java");
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION = (\\d+);").matcher(main);
        assertTrue(version.find());
        assertTrue("the database has the step of the role", Integer.parseInt(version.group(1)) >= 10255);
        final TreeMap<Integer, List<String>> steps = GroupFileNameMigrationTest.groupMessageSteps(main);
        assertTrue("step 10255", steps.containsKey(10255));

        final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        try
        {
            for (final Map.Entry<Integer, List<String>> step : steps.headMap(10255).entrySet())
            {
                for (final String sql : step.getValue())
                {
                    db.execSQL(sql);
                }
            }
            final int file = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            final int text = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            insert(db, "41", file, 0, 0); // a member's file as kept before: the 0 of an int
            insert(db, "42", text, 0, 0); // a text of the founder: its live role
            insert(db, "43", file, 1, 0); // a file of ours in a group we founded
            insert(db, "44", file, 0, 1); // a moderator's file of the history: its live role
            insert(db, "45", file, 0, -1); // a member's file with no role
            for (final String sql : steps.get(10255))
            {
                db.execSQL(sql);
            }
            final List<Integer> roles = roles(db);
            assertEquals(List.of(-1, 0, 0, 1, -1), roles);

            final GroupMessage m = memberFile();
            m.tox_group_peer_role = roles.get(0);
            assertEquals("the line of its author while the member is away", -1, AirFileEntry.authorRole(m));
        }
        finally
        {
            db.close();
        }
    }

    private static GroupMessage memberFile()
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = KEY;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        return m;
    }

    private static void insert(final SQLiteDatabase db, final String id, final int type, final int direction,
                               final int role)
    {
        final ContentValues values = GroupFileNameMigrationTest.required(db);
        values.put("msg_id_hash", id.repeat(32));
        values.put("group_identifier", GROUP);
        values.put("tox_group_peer_pubkey", KEY);
        values.put("TRIFA_MESSAGE_TYPE", type);
        values.put("direction", direction);
        values.put("tox_group_peer_role", role);
        assertTrue(db.insert("GroupMessage", null, values) > 0);
    }

    private static List<Integer> roles(final SQLiteDatabase db)
    {
        final List<Integer> roles = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT tox_group_peer_role FROM GroupMessage ORDER BY id", null))
        {
            while (c.moveToNext())
            {
                roles.add(c.getInt(0));
            }
        }
        return roles;
    }
}
