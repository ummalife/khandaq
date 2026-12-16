package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): a file of a person's chat is forwarded under the name it
 * came with, which the first line of its message's text keeps, never the one this device keeps it under when its own
 * was taken already ("voice_1A2B3C4D.file.m4a" kept as "voice_1A2B3C4D.file.m4a_" and letters and digits and
 * ".m4a"), by the rule of a safe name the desktop and iOS keep: one that is empty, "." or could step out of a folder
 * gives the name kept.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForwardFileNameTest
{
    private static final String CAME = "voice_1A2B3C4D.file.m4a";
    private static final String KEPT = "voice_1A2B3C4D.file.m4a_OfjVgYeIe0gf5wn3syPyuHbZ9SLp96vgVwgiQhKNtc.m4a";

    @Test
    public void a_name_that_cannot_step_out_of_a_folder_is_the_one_it_came_with()
    {
        assertEquals(CAME, FavoritesChatHelper.forwardName(CAME, KEPT));
        for (final String unsafe : new String[]{null, "", ".", "../" + CAME, "a/" + CAME, "a\\" + CAME,
                                                "voice..file.m4a"})
        {
            assertEquals(String.valueOf(unsafe), KEPT, FavoritesChatHelper.forwardName(unsafe, KEPT));
        }
    }

    @Test
    public void a_file_of_a_person_goes_under_the_name_its_message_keeps()
    {
        final Message message = new Message();
        message.text = CAME + "\n4000 bytes";
        message.filename_fullpath = "/vfs/files/7F3A91C0/" + KEPT;
        assertEquals(CAME, FavoritesChatHelper.directForwardName(message));
        assertTrue(AutoDownloadPreference.isVoiceNoteName(FavoritesChatHelper.directForwardName(message)));
        // A first line that could step out of a folder, or none, gives the name kept.
        message.text = "../" + CAME + "\n4000 bytes";
        assertEquals(KEPT, FavoritesChatHelper.directForwardName(message));
        message.text = null;
        assertEquals(KEPT, FavoritesChatHelper.directForwardName(message));
    }

    @Test
    public void the_forward_of_a_person_s_file_asks_for_that_name()
    {
        final String source = BubbleTokens.read(
                "src/main/java/com/zoffcc/applications/trifa/FavoritesChatHelper.java");
        final String forwardFile = ChatPinsTest.body(AntispamOnRequestTest.code(source),
                                                     "static java.io.File forwardFile(final Object row)");
        assertTrue(forwardFile.replaceAll("\\s+", "").contains("name=directForwardName(message);"));
        // KHANDAQ (MSG-24): a file of a group by groupForwardName.
        assertTrue(forwardFile.replaceAll("\\s+", "").contains("name=groupForwardName(message);"));
    }

    /**
     * KHANDAQ (MSG-24): a member's file of a group goes under the name it came with (GroupMessage.file_name_came,
     * schema step 10254), never the one it is kept under here, taken already, and a voice note goes on as a voice
     * note (AutoDownloadPreference.isVoiceNoteName, MED-06). Its text cannot say the name: a voice note's text is
     * "Voice message".
     */
    @Test
    public void a_members_file_of_a_group_goes_under_the_name_it_came_with_and_a_voice_note_stays_one()
    {
        final GroupMessage m = new GroupMessage();
        m.file_name = KEPT;
        m.filename_fullpath = "/vfs/groups/AB12CD34/" + KEPT;
        m.text = "Voice message";
        m.file_name_came = CAME;
        assertEquals(CAME, FavoritesChatHelper.groupForwardName(m));
        assertTrue("a voice note of a group goes on as an audio file",
                   AutoDownloadPreference.isVoiceNoteName(FavoritesChatHelper.groupForwardName(m)));
        // The plain form of the rule (a name ending in ".file.m4a", LARGE-FILES.md section 2), the name the sender
        // gave it; the name Android took here is a voice note's too since MED-06, but is not the one it came with.
        assertTrue(FavoritesChatHelper.groupForwardName(m).endsWith(".file.m4a"));
        assertTrue(AutoDownloadPreference.isVoiceNoteName(KEPT));
        // One that came before the step, one of ours, and a name that could step out of a folder: the name kept.
        for (final String unsafe : new String[]{null, "", ".", "../" + CAME, "a/" + CAME, "a\\" + CAME})
        {
            m.file_name_came = unsafe;
            assertEquals(String.valueOf(unsafe), KEPT, FavoritesChatHelper.groupForwardName(m));
        }
        // Kept with no file_name: the last part of its path, as before.
        m.file_name = null;
        m.file_name_came = null;
        assertEquals(KEPT, FavoritesChatHelper.groupForwardName(m));
    }

    /**
     * KHANDAQ (MSG-24): a member's file that resumes says the name it came with again, so its row keeps it when it is
     * whole (came_with_name of its assembly); a row that keeps none says what it said before.
     */
    @Test
    public void a_file_that_resumes_says_the_name_it_came_with()
    {
        final GroupMessage m = new GroupMessage();
        m.file_name = KEPT;
        m.text = "Voice message";
        m.file_name_came = CAME;
        assertEquals(CAME, NgcGroupFileTransfer.resolveDisplayFilenameFromMessage(m));
        final GroupMessage pdf = new GroupMessage();
        pdf.file_name = "plan_ab12.pdf";
        pdf.text = "plan.pdf\n12 bytes";
        for (final String none : new String[]{null, ""})
        {
            pdf.file_name_came = none;
            assertEquals(pdf.file_name, NgcGroupFileTransfer.resolveDisplayFilenameFromMessage(pdf));
        }
        pdf.file_name_came = "plan.pdf";
        assertEquals("plan.pdf", NgcGroupFileTransfer.resolveDisplayFilenameFromMessage(pdf));
    }

    /** KHANDAQ (MSG-24): the name a file came with is what its BEGIN said, raw; none when it said none. */
    @Test
    public void the_name_a_file_came_with_is_what_its_begin_said()
    {
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.filename = KEPT;
        asm.displayFilename = CAME;
        assertEquals(CAME, HelperGroup.came_with_name(asm));
        asm.displayFilename = "";
        assertNull(HelperGroup.came_with_name(asm));
        asm.displayFilename = null;
        assertNull(HelperGroup.came_with_name(asm));
        assertNull(HelperGroup.came_with_name(null));
    }

    /**
     * KHANDAQ (MSG-24): each of the five paths that make the row of a member's file keeps the name it came with
     * before the row is written: the metadata of a row there already and the row at the BEGIN of a file in parts, the
     * end of one (a row there already and a new one), a file of one packet and one the history of a group gives.
     */
    @Test
    public void every_path_that_makes_the_row_of_a_members_file_keeps_the_name_it_came_with()
    {
        final String group = AntispamOnRequestTest.code(BubbleTokens.read(
                "src/main/java/com/zoffcc/applications/trifa/HelperGroup.java"));
        assertTrue(bare(body(group, "static String came_with_name(")).contains("asm.displayFilename"));
        assertInOrder(bare(body(group, "static void update_incoming_group_file_metadata(")),
                      "existing.file_name_came=came_with_name(asm);", "file_name_came(existing.file_name_came).");
        assertInOrder(bare(body(group, "static void handle_incoming_group_file_begin(")),
                      "m.file_name_came=came_with_name(asm);", "insert_into_group_message_db(m,");
        assertInOrder(bare(body(group, "static void handle_incoming_group_file_complete(")),
                      "existing.file_name_came=came_with_name(asm);", "file_name_came(existing.file_name_came).",
                      "m.file_name_came=came_with_name(asm);", "insert_into_group_message_db(m,");
        assertInOrder(bare(body(group, "static void handle_incoming_group_file(long group_number,")),
                      "m.file_name_came=filename;", "insert_into_group_message_db(m,");
        assertInOrder(bare(body(group, "private static boolean group_file_add_from_sync(")),
                      "m.file_name_came=filename;", "insert_into_group_message_db(m,");
    }

    /**
     * KHANDAQ (MSG-24, 16.12.2026, by hand on an emulator): the entry of a member's file whose name was taken here,
     * and the search of the chat, show the name it came with; the name it is kept under, "note.txt_", 43 letters and
     * digits and ".txt", reads as no name, and the entry said File. A name it came with that is not safe or shows
     * nothing gives the one kept, as before; a file from before keeps its own.
     */
    @Test
    public void the_entry_of_a_members_file_whose_name_was_taken_shows_the_name_it_came_with()
    {
        final String came = "note.txt";
        final String kept = "note.txt_OfjVgYeIe0gf5wn3syPyuHbZ9SLp96vgVwgiQhKNtc.txt";
        final GroupMessage m = new GroupMessage();
        m.file_name = kept;
        m.filename_fullpath = "/vfs/files/7F3A91C0/" + kept;
        assertNull("the name kept reads as a name", HelperFiletransfer.groupFileName(m));
        m.file_name_came = came;
        assertEquals(came, HelperFiletransfer.groupFileName(m));
        for (final String unsafe : new String[]{"", "\u202E", "../" + came, "a/" + came})
        {
            m.file_name_came = unsafe;
            assertNull(unsafe, HelperFiletransfer.groupFileName(m));
        }
        m.file_name_came = null;
        m.file_name = "plan.txt";
        m.filename_fullpath = "/vfs/files/7F3A91C0/plan.txt";
        assertEquals("plan.txt", HelperFiletransfer.groupFileName(m));
    }
}
