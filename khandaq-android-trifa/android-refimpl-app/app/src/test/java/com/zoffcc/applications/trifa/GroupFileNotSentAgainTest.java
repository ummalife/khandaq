package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): a group file a tap asked for that is given up with nothing
 * of it here says its sender did not send it, as on the desktop and iOS; one that came in part, or came by itself, does
 * not; a tap asks again and it says nothing until it comes to nothing again.
 */
public class GroupFileNotSentAgainTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";

    @Test
    public void only_a_file_a_tap_asked_for_of_which_nothing_came_says_so()
    {
        assertTrue(GroupFileNotSentAgain.tells(true, 0L));
        assertTrue(GroupFileNotSentAgain.tells(true, -1L));
        assertFalse(GroupFileNotSentAgain.tells(true, 1L));
        assertFalse(GroupFileNotSentAgain.tells(false, 0L));

        GroupFileNotSentAgain.givenUp(GROUP, "AA11", true, -1L);
        GroupFileNotSentAgain.givenUp(GROUP, "bb22", true, 36_952L);
        GroupFileNotSentAgain.givenUp(GROUP, "cc33", false, 0L);
        assertTrue(GroupFileNotSentAgain.says(GROUP.toLowerCase(), "aa11"));
        assertFalse(GroupFileNotSentAgain.says(GROUP, "bb22"));
        assertFalse(GroupFileNotSentAgain.says(GROUP, "cc33"));
        assertFalse(GroupFileNotSentAgain.says(null, "aa11"));

        GroupFileNotSentAgain.askedAgain(GROUP, "AA11");
        assertFalse(GroupFileNotSentAgain.says(GROUP, "aa11"));
    }

    @Test
    public void it_is_wired_where_a_file_is_given_up_asked_for_and_drawn()
    {
        final String group = read(JAVA + "HelperGroup.java");
        final String failed = bare(method(group, "static void mark_ngc_file_transfer_failed("));
        final String givenUp = "GroupFileNotSentAgain.givenUp(groupId,msgIdHash,is_ngc_manual_download_requested(groupId,"
                               + "msgIdHash),ngc_file_transfer_bytes_done_count(groupId,msgIdHash));";
        assertTrue(failed.contains(givenUp));
        assertTrue("read before its progress goes",
                   failed.indexOf(givenUp) < failed.indexOf("clear_ngc_file_transfer_progress(groupId,msgIdHash);"));

        final String helper = bare(read(JAVA + "ChatTransferProgressHelper.java"));
        assertTrue(helper.contains("HelperGroup.clear_ngc_incoming_stopped(message.group_identifier,message.msg_id_hash);"
                                   + "GroupFileNotSentAgain.askedAgain(message.group_identifier,message.msg_id_hash);"
                                   + "HelperGroup.mark_ngc_manual_download_requested("));

        final String entry = bare(method(read(JAVA + "AirFileEntry.java"), "static void applyGroupState("));
        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): why it stopped comes between, by the member's name as a
        // sentence says it, and "did not send it again" still comes first in what is shown (TheirFileBeforeBytesTest).
        final int stopped = entry.indexOf("e.state=State.FAILED;sayFailed(context,e);");
        final int why = entry.indexOf("e.note=stoppedText(context,LargeFileRules.stoppedNote(", stopped);
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): of a sender approximate, as of one online.
        // KHANDAQ (GRP-29, rule 5): both by "its sender" for a row nobody confirmed (GroupRelayedHistoryTest).
        final int named = entry.indexOf("AirPresence.offeredAsOnline(HelperGroup.is_group_message_sender_online(m),"
                                        + "approximate)),groupSenderNamed(context,m));", why);
        final int notSentAgain = entry.indexOf("if(!outgoing&&GroupFileNotSentAgain.says(m.group_identifier,"
                                               + "m.msg_id_hash)){e.note=notSentAgainText(context,"
                                               + "groupSenderNamed(context,m));}", named);
        assertTrue(stopped >= 0 && why > stopped && named > why && notSentAgain > named);
        assertEquals(1, entry.split("GroupFileNotSentAgain.says\\(", -1).length - 1);
    }

    /** The code without its whitespace and its lines of comment alone. */
    private static String bare(final String source)
    {
        return source.replaceAll("(?m)^\\s*//.*$", "").replaceAll("\\s+", "");
    }

    /** The text of the method that starts with signature, up to its closing brace at class level. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
