package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #106, task 14, PARITY MED-18): the receiver of a file of a member declines it before it comes and
 * cancels it while it comes; nothing of it is kept or asked for and nothing is said to the group, after a restart
 * too, until a tap asks for it again (Download again). The entry offers those taps (AirFileEntry), and its
 * callbacks reach them (ChatTransferProgressHelper.groupCallbacks).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class GroupFileStopTest
{
    private static final String GROUP = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b20106";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private GroupMessage video;

    @Before
    public void aVideoOfAnotherMember()
    {
        // g_opts, in memory: what outlives a restart.
        TrifaToxService.orma = new InMemoryOrma();
        video = new GroupMessage();
        video.group_identifier = GROUP;
        // A file of its own for each test: the state of HelperGroup lives as long as the JVM.
        video.msg_id_hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        video.direction = 0;
        video.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        video.file_name = "lecture.mp4";
        video.filesize = 150_000_000L;
    }

    @After
    public void forgetIt()
    {
        HelperGroup.clear_ngc_incoming_stopped(GROUP, video.msg_id_hash);
        HelperGroup.clear_ngc_manual_download_requested(GROUP, video.msg_id_hash);
        HelperGroup.clear_ngc_file_transfer_failed(GROUP, video.msg_id_hash);
        TrifaToxService.orma = null;
    }

    @Test
    public void a_file_stopped_here_comes_only_on_a_tap_again()
    {
        // The tap asked for it: it comes.
        HelperGroup.mark_ngc_manual_download_requested(GROUP, video.msg_id_hash);
        assertTrue(HelperGroup.ngc_incoming_download_allowed(video));

        // Cancelled: whatever the rule or the tap before said, nothing of it comes, by its name and size or by the
        // mode alone (a chunk before its BEGIN).
        HelperGroup.stop_ngc_incoming_file(video);
        assertTrue(HelperGroup.is_ngc_incoming_stopped(GROUP, video.msg_id_hash));
        assertFalse(HelperGroup.is_ngc_manual_download_requested(GROUP, video.msg_id_hash));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(video));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(GROUP, video.msg_id_hash));
        // The case of its id plays no part.
        assertTrue(HelperGroup.is_ngc_incoming_stopped(GROUP.toUpperCase(java.util.Locale.ROOT),
                                                        video.msg_id_hash.toUpperCase(java.util.Locale.ROOT)));

        // Download again: the tap asks for it again.
        HelperGroup.clear_ngc_incoming_stopped(GROUP, video.msg_id_hash);
        HelperGroup.mark_ngc_manual_download_requested(GROUP, video.msg_id_hash);
        assertFalse(HelperGroup.is_ngc_incoming_stopped(GROUP, video.msg_id_hash));
        assertTrue(HelperGroup.ngc_incoming_download_allowed(video));
    }

    @Test
    public void a_file_stopped_here_stays_stopped_after_a_restart() throws Exception
    {
        HelperGroup.stop_ngc_incoming_file(video);
        // A restart: what the run kept in memory is gone, g_opts stays.
        forgetTheRun();
        assertTrue(HelperGroup.is_ngc_incoming_stopped(GROUP, video.msg_id_hash));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(video));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(GROUP, video.msg_id_hash));

        // Download again, then a restart: it is no longer stopped.
        HelperGroup.clear_ngc_incoming_stopped(GROUP, video.msg_id_hash);
        forgetTheRun();
        assertFalse(HelperGroup.is_ngc_incoming_stopped(GROUP, video.msg_id_hash));
    }

    @SuppressWarnings("unchecked")
    private static void forgetTheRun() throws Exception
    {
        final Field stopped = HelperGroup.class.getDeclaredField("ngc_incoming_stopped");
        stopped.setAccessible(true);
        ((Map<String, Boolean>) stopped.get(null)).clear();
    }

    @Test
    public void a_file_of_ours_is_never_stopped_as_one_of_a_member()
    {
        video.direction = 1;
        HelperGroup.stop_ngc_incoming_file(video);
        assertFalse(HelperGroup.is_ngc_incoming_stopped(GROUP, video.msg_id_hash));
    }

    @Test
    public void what_came_of_it_goes_with_its_map_of_chunks() throws Exception
    {
        final File part = folder.newFile("lecture.mp4");
        Files.write(part.toPath(), "the first chunks".getBytes(StandardCharsets.UTF_8));
        final File map = new File(part.getPath() + ".rxmap");
        Files.write(map.toPath(), new byte[]{1, 2, 3});
        final File other = folder.newFile("another.mp4");

        NgcGroupFileTransfer.dropIncoming(GROUP, video.msg_id_hash, part.getPath());

        assertFalse(part.exists());
        assertFalse(map.exists());
        assertTrue(other.exists());
    }

    @Test
    public void the_entry_and_its_callbacks_offer_decline_cancel_and_download_again() throws Exception
    {
        final String entry = source("AirFileEntry.java");
        final String group = entry.substring(entry.indexOf("// ---- a group ----"));
        // Waiting for a tap: Accept and Decline, unless it was stopped here (then Download again).
        assertTrue(group.contains("e.decline = view -> calls.onCancel();"));
        assertTrue(group.contains("!HelperGroup.is_ngc_incoming_stopped(m.group_identifier, m.msg_id_hash)"));
        // Waiting for its sender, and under way: Cancel, of ours and of theirs alike.
        final String pending = group.substring(group.indexOf("case PENDING:"), group.indexOf("case FAILED:"));
        assertFalse(pending.contains("if (outgoing)"));
        assertTrue(pending.contains("e.cancel = view -> calls.onCancel();"));

        final String helper = source("ChatTransferProgressHelper.java");
        final String calls = helper.substring(helper.indexOf("static Callbacks groupCallbacks("));
        assertTrue(calls.contains("HelperGroup.stop_ngc_incoming_file(message);"));
        assertTrue(calls.indexOf("HelperGroup.clear_ngc_incoming_stopped(")
                   < calls.indexOf("HelperGroup.mark_ngc_manual_download_requested("));
    }

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final File file = new File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
