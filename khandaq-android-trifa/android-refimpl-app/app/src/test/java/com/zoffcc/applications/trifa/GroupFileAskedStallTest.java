package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #69, 29.11): a tester tapped Accept on a photo of another member of a group, and for a second its
 * entry said "download interrupted", then the photo came. The tap sent the request (the row's onRetry, then the
 * kickstart of ChatTransferProgressHelper.snapshotFromGroupMessage); until the first chunk came, the check of a
 * stalled file read the age of the photo's message, minutes old, and the entry showed the file as failed. A file this
 * run asks for now stalls by the clock of its asks; one nobody asked for, or one given up, by the age of its message.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileAskedStallTest
{
    private static final String GROUP = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a10069";
    private static final long MINUTE = 60_000L;

    private GroupMessage photo;

    @Before
    public void anOldPhotoOfAnotherMember()
    {
        photo = new GroupMessage();
        photo.group_identifier = GROUP;
        // A file of its own for each test: the transfer state of HelperGroup lives as long as the JVM.
        photo.msg_id_hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        photo.direction = 0;
        photo.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        photo.file_name = "photo.jpg";
        photo.filesize = 2_000_000L; // sent in chunks: over ToxVars.TOX_MAX_NGC_FILESIZE
        photo.sent_timestamp = System.currentTimeMillis() - 10 * MINUTE;
        photo.rcvd_timestamp = photo.sent_timestamp + 600;
    }

    @After
    public void forgetItsTransfer() throws Exception
    {
        HelperGroup.clear_ngc_manual_download_requested(GROUP, photo.msg_id_hash);
        HelperGroup.clear_ngc_file_transfer_failed(GROUP, photo.msg_id_hash);
        NgcGroupFileTransfer.restartReceiveRequests(GROUP, photo.msg_id_hash);
        clock("ngc_transfer_start_ts").remove(progressKey());
        clock("ngc_transfer_last_progress_ts").remove(progressKey());
    }

    @Test
    public void an_old_file_nobody_asked_for_in_this_run_reads_as_stalled()
    {
        // Nothing here asks for it: its entry offers to download it.
        assertTrue(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    @Test
    public void the_file_of_an_old_message_is_not_stalled_once_the_tap_asked_for_it()
    {
        tapAccept();

        // No chunk came yet: it goes, it did not fail.
        assertFalse(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    @Test
    public void a_file_asked_for_with_no_chunk_since_for_the_stall_window_reads_as_stalled() throws Exception
    {
        tapAccept();
        final long then = System.currentTimeMillis() - 31_000L;
        clock("ngc_transfer_start_ts").put(progressKey(), then);
        clock("ngc_transfer_last_progress_ts").put(progressKey(), then);

        assertTrue(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    @Test
    public void a_file_given_up_reads_as_stalled_by_its_age_again() throws Exception
    {
        tapAccept();
        // A minute in a row without a chunk, its sender online (HelperGroup.arm_ngc_incoming_file_timeout), and an
        // automatic retry took its failure mark back (HelperGroup.retry_group_incoming_file_download): a file given
        // up asks no more by itself.
        final NgcFileNackBudget budget = nacks();
        budget.silentRound(receiveKey(), 1_000L);
        assertTrue(budget.silentRound(receiveKey(), 1_000L + NgcFileNackBudget.SILENCE_LIMIT_MS));

        assertTrue(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    @Test
    public void a_new_file_is_not_stalled_before_anything_asked_for_it()
    {
        photo.sent_timestamp = System.currentTimeMillis();
        photo.rcvd_timestamp = photo.sent_timestamp;

        assertFalse(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    /**
     * KHANDAQ (GRP-28, docs/LARGE-FILES.md section 5): a member's file of one packet reads so too: one nothing brings
     * in this run, no BEGIN of it here and nothing asked for it, reads as stalled by the age of its message, and its
     * entry offers to download it again.
     */
    @Test
    public void a_file_of_one_packet_nothing_brings_in_this_run_reads_as_stalled()
    {
        photo.filesize = 20_000L; // one packet: ToxVars.TOX_MAX_NGC_FILESIZE at most

        assertTrue(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    @Test
    public void a_file_of_one_packet_asked_for_in_this_run_is_not_stalled()
    {
        photo.filesize = 20_000L;
        tapAccept();

        assertFalse(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    /** One a member relayed from the history comes as DESIGN-ngc-signed-history-sync.md section 12 says. */
    @Test
    public void a_file_of_one_packet_of_the_history_is_not_stalled()
    {
        photo.filesize = 20_000L;
        photo.was_synced = true;

        assertFalse(HelperGroup.is_incoming_chunked_file_stalled(photo));
    }

    /**
     * The tap on Accept or Retry (ChatTransferProgressHelper.groupCallbacks, onRetry), and what the kickstart of the
     * row drawn again right after records (HelperGroup.kickstart_incoming_chunked_file_transfer).
     */
    private void tapAccept()
    {
        HelperGroup.mark_ngc_manual_download_requested(GROUP, photo.msg_id_hash);
        HelperGroup.record_ngc_transfer_started(GROUP, photo.msg_id_hash);
    }

    /** The key of HelperGroup's transfer maps (ngc_file_progress_key). */
    private String progressKey()
    {
        return GROUP.toLowerCase(Locale.ROOT) + "|" + photo.msg_id_hash.toLowerCase(Locale.ROOT);
    }

    /** The key of NgcGroupFileTransfer's request budget (receiveDoneKey). */
    private String receiveKey()
    {
        return GROUP.toLowerCase(Locale.ROOT) + ":" + photo.msg_id_hash.toLowerCase(Locale.ROOT);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Long> clock(final String name) throws Exception
    {
        final Field field = HelperGroup.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<String, Long>) field.get(null);
    }

    private static NgcFileNackBudget nacks() throws Exception
    {
        final Field field = NgcGroupFileTransfer.class.getDeclaredField("NACKS");
        field.setAccessible(true);
        return (NgcFileNackBudget) field.get(null);
    }
}
