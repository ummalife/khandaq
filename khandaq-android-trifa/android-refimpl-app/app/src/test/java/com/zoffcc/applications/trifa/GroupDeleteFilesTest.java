package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * KHANDAQ (16.12.2026): Delete of a group takes the files of every file message it held, a member's and the copies of
 * ours, before the messages go. {@code HelperGroup.delete_group_all_files} read two rows a turn and kept every second
 * incoming file only, never our copies, and gave them to the task of a selection in the chat, which raced the thread
 * of {@code delete_group_all_messages}: a row that thread deleted first was not found, nor its file deleted, so a
 * deleted group left its files on the device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupDeleteFilesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a";
    private static final String OTHER = "6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b6b";

    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void every_file_of_the_group_goes_once_theirs_and_our_copies()
    {
        final long in1 = row(GROUP, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        final long out1 = row(GROUP, 1, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        row(GROUP, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        final long in2 = row(GROUP, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        final long in3 = row(GROUP, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        row(OTHER, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        final long out2 = row(GROUP, 1, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        row(GROUP, 1, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);

        final List<Long> deleted = new ArrayList<>();
        HelperGroup.delete_group_all_files(GROUP.toUpperCase(), m -> deleted.add(m.id));

        assertEquals(Arrays.asList(in1, out1, in2, in3, out2), deleted);
        assertEquals("the rows stay for the thread that deletes them next", 8, db.groupMessages.all().size());
    }

    @Test
    public void an_odd_number_of_incoming_files_all_go()
    {
        final List<Long> files = new ArrayList<>();
        for (int i = 0; i < 3; i++)
        {
            files.add(row(GROUP, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value));
        }

        final List<Long> deleted = new ArrayList<>();
        HelperGroup.delete_group_all_files(GROUP, m -> deleted.add(m.id));

        assertEquals(files, deleted);
    }

    @Test
    public void a_file_that_fails_does_not_keep_the_next_ones()
    {
        final long first = row(GROUP, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        final long second = row(GROUP, 1, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);

        final List<Long> deleted = new ArrayList<>();
        HelperGroup.delete_group_all_files(GROUP, m ->
        {
            deleted.add(m.id);
            if (m.id == first)
            {
                throw new IllegalStateException("the store refused");
            }
        });

        assertEquals(Arrays.asList(first, second), deleted);
    }

    @Test
    public void the_files_go_on_the_thread_that_deletes_the_messages_before_it_deletes_them()
    {
        final String holder = bare(body(read(JAVA + "GroupListHolder.java"), "static void delete_group_now("));
        assertFalse("no task of a selection that runs after the rows are gone", holder.contains("delete_group_all_files("));
        assertInOrder(holder, "delete_group_all_messages(f2.group_identifier);", "delete_group(f2.group_identifier);");

        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "static void delete_group_all_messages(")),
                      "publicvoidrun(){",
                      "delete_group_all_files(group_identifier,MainActivity::delete_files_of_group_message);",
                      "orma.deleteFromGroupMessage().group_identifierEq(group_identifier.toLowerCase()).execute();");
        final String files = bare(body(helper, "static void delete_group_all_files("));
        assertFalse("no selection of the chat on screen", files.contains("selected_group_messages"));
        assertFalse("no task: deleted here and now", files.contains("delete_selected_group_messages"));
    }

    private long row(final String group, final int direction, final int type)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = type;
        m.text = "";
        return db.insertIntoGroupMessage(m);
    }
}
