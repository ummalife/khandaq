package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, 14.12.2026; the owner's choice): a profile a restore of 0.2.109 or 0.2.110 took out of its groups is
 * found at the first start of this version, before the repair of its texts takes the restore's mark away, and the
 * groups that restore left are said once (RestoredGroupsHint). The mark: a text of a person kept as read with the
 * restore's resend count; the groups: the rows of the restore toxcore never held, marked left. A group left by the
 * person, one toxcore held, one still active, or any group of a profile without the mark is not one of them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RestoredGroupsHintTest
{
    private static final String LEFT = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String MINE = "1123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String ACTIVE = "2123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String FRIEND = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036";

    private OrmaDatabase ormaBefore;

    @Before
    public void keep()
    {
        ormaBefore = TrifaToxService.orma;
    }

    @After
    public void putBack()
    {
        TrifaToxService.orma = ormaBefore;
    }

    /** A row as the restore of 0.2.109 and 0.2.110 wrote it, left or not, and whether toxcore held it since. */
    private static GroupDB group(final String id, final boolean left, final boolean active, final long number)
    {
        final GroupDB g = new GroupDB();
        g.group_identifier = id;
        g.who_invited__tox_public_key_string = "";
        g.name = "Study circle";
        g.topic = "";
        g.peer_count = -1;
        g.own_peer_number = -1;
        g.tox_group_number = number;
        g.group_active = active;
        g.group_we_left = left;
        return g;
    }

    private static Message text(final int direction, final boolean read, final int resend)
    {
        final Message m = new Message();
        m.tox_friendpubkey = FRIEND;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = "Assalamu alaikum";
        m.read = read;
        m.resend_count = resend;
        return m;
    }

    @Test
    public void the_rows_of_the_restore_marked_left_are_its_groups()
    {
        final GroupDB mine = group(MINE, true, false, 3);
        final GroupDB invited = group(LEFT, true, false, -1);
        invited.who_invited__tox_public_key_string = FRIEND;
        assertEquals(Collections.singletonList(LEFT),
                     AndroidBackupImport.leftByRestore(true, Arrays.asList(group(LEFT, true, false, -1), mine,
                                                                           group(ACTIVE, false, true, -1))));
        // A group toxcore held (the person left it), one with an inviter, an active one: none.
        assertTrue(AndroidBackupImport.leftByRestore(true, Arrays.asList(mine, invited)).isEmpty());
        // Without the mark of the restore, nothing.
        assertTrue(AndroidBackupImport.leftByRestore(false, Collections.singletonList(group(LEFT, true, false, -1)))
                                      .isEmpty());
    }

    @Test
    public void the_mark_of_the_restore_is_a_text_of_theirs_kept_as_read_with_its_resend_count()
    {
        final InMemoryOrma db = new InMemoryOrma();
        TrifaToxService.orma = db;
        db.insertIntoGroupDB(group(LEFT, true, false, -1));
        db.insertIntoGroupDB(group(MINE, true, false, 3));
        // A text of theirs as a live one comes, and one of ours with its receipt: no mark.
        db.insertIntoMessage(text(0, false, 99));
        db.insertIntoMessage(text(1, true, 99));
        db.insertIntoMessage(text(0, true, 0));
        assertTrue(AndroidBackupImport.groupsLeftByRestore().isEmpty());
        db.insertIntoMessage(text(0, true, 99));
        assertEquals(Collections.singletonList(LEFT), AndroidBackupImport.groupsLeftByRestore());
    }

    @Test
    public void the_ids_kept_are_read_back_in_their_order_once_each()
    {
        assertEquals(Arrays.asList(LEFT, MINE), RestoredGroupsHint.ids(LEFT + "," + MINE + "," + LEFT));
        assertTrue(RestoredGroupsHint.ids("").isEmpty());
        assertTrue(RestoredGroupsHint.ids(null).isEmpty());
    }

    @Test
    public void the_groups_are_read_before_the_repair_and_said_once_on_the_main_screen() throws Exception
    {
        final String restore = read("AndroidBackupImport.java");
        final int start = restore.indexOf("static boolean repairRestoredTextsOnce()");
        final int groups = restore.indexOf("final List<String> left = groupsLeftByRestore();", start);
        final int kept = restore.indexOf("HelperGeneric.set_g_opts(RestoredGroupsHint.KEY, String.join(\",\", left));",
                                         start);
        final int repair = restore.indexOf("orma.run_multi_sql(READ_REPAIR_SQL);", start);
        assertTrue(start > 0 && groups > start && kept > groups && repair > kept);
        final String hint = read("RestoredGroupsHint.java");
        // Emptied before the sheet opens: never said twice.
        final int emptied = hint.indexOf("HelperGeneric.set_g_opts(KEY, \"\");");
        assertTrue(emptied > 0 && emptied < hint.indexOf("sheet.show();"));
        assertTrue(hint.contains("row.setOnClickListener(v -> sheet.dismissThen(() -> "
                                 + "GroupListHolder.open_group_chat(activity, id)));"));
        final String main = read("MainActivity.java");
        final int battery = main.indexOf("AirBatteryQuestion.askOnceIfDue(MainActivity.this");
        final int said = main.indexOf("RestoredGroupsHint.showOnceIfDue(MainActivity.this, idPageNext || linkCard");
        final int update = main.indexOf("UpdateFlow.mainReady(MainActivity.this");
        assertTrue(battery > 0 && said > battery && update > said);
        assertTrue(main.substring(update, main.indexOf(';', update)).contains("|| RestoredGroupsHint.showing())"));
    }

    private static String read(final String name) throws Exception
    {
        return new String(Files.readAllBytes(new File("src/main/java/com/zoffcc/applications/trifa/" + name).toPath()),
                          StandardCharsets.UTF_8);
    }
}
