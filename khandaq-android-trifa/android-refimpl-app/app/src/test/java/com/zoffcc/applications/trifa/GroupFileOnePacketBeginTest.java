package com.zoffcc.applications.trifa;

import android.os.SystemClock;
import androidx.test.core.app.ApplicationProvider;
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
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-28, docs/LARGE-FILES.md sections 2 and 5): a member's file of one packet (36,701 bytes at most) comes as
 * a BEGIN and its one chunk too: the answer to a tap (X-5), or a send to some members of a private group
 * (DESIGN-ngc-signed-history-sync.md section 12 rule 7). Once its BEGIN is here (an assembly receives it), it asks its
 * sender for its chunk as a file of chunks asks for those it misses: in the rounds of the receive watchdog while its
 * sender is in the group, with the same window of requests, given up after a minute of silence with a STOP to its
 * sender, and in the automatic retries. One whose BEGIN is not here in this run, after a restart too, asks nothing by
 * itself and offers to download it again whatever its sender: the tap asks its sender (X-5). The receive watchdog
 * (HelperGroup.arm_ngc_incoming_file_timeout) runs here a round at a time on this thread, against the stand-in toxcore
 * of GroupFileSenderAwayTest, in which the sender is or is not in the group.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupFileSenderAwayTest.Tox.class})
public class GroupFileOnePacketBeginTest
{
    private static final String GROUP = String.format(Locale.ROOT, "%064x", 0x6E28L);
    /** A photo of one packet: ToxVars.TOX_MAX_NGC_FILESIZE bytes at most. */
    private static final long SIZE = 20_000L;
    /** HelperGroup.NGC_NACK_RETRY_MS: the round of the receive watchdog. */
    private static final long ROUND_MS = 3_500L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private GroupMessage file;
    private int appSelfConnection;
    private int appDownloadMode;

    @Before
    public void itsBeginCameAndItsChunkDidNot() throws Exception
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        appDownloadMode = MainActivity.PREF__attachment_download_mode;
        MainActivity.PREF__attachment_download_mode = 2;
        GroupFileSenderAwayTest.Tox.reset(GROUP);
        GroupFileSenderAwayTest.Tox.senderIn = true;

        file = new GroupMessage();
        file.group_identifier = GROUP;
        // A file of its own for each test: the transfer state lives as long as the JVM.
        file.msg_id_hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")
                                                                                       .toUpperCase(Locale.ROOT);
        file.direction = 0;
        file.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        file.file_name = "photo.jpg";
        file.text = "photo.jpg";
        file.filesize = SIZE;
        file.tox_group_peer_pubkey = GroupFileSenderAwayTest.Tox.SENDER_KEY;
        file.sent_timestamp = System.currentTimeMillis() - 10L * 60_000L;
        file.rcvd_timestamp = file.sent_timestamp + 500L;
        file.id = TrifaToxService.orma.insertIntoGroupMessage(file);

        // Its BEGIN, as NgcGroupFileTransfer.handleIncomingBegin takes it, 3 s ago: its assembly of one chunk, none of
        // it here, its transfer started at 0 %, all its requests, its watchdog armed. Its chunk did not come.
        final long then = System.currentTimeMillis() - 3_000L;
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.displayFilename = file.file_name;
        asm.filename = file.file_name;
        asm.totalSize = SIZE;
        asm.totalChunks = 1;
        asm.chunkPayload = NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
        asm.outPath = new File(folder.getRoot(), file.file_name).getAbsolutePath();
        asm.received = new boolean[1];
        asm.msgId = HelperGeneric.hex_to_bytes(file.msg_id_hash);
        asm.groupId = GROUP;
        asm.groupNumber = GroupFileSenderAwayTest.Tox.NUMBER;
        asm.peerId = GroupFileSenderAwayTest.Tox.SENDER_PEER;
        asm.senderPubkey = GroupFileSenderAwayTest.Tox.SENDER_KEY;
        asm.createdTs = then;
        asm.lastChunkTs = then;
        assemblies().put(assemblyKey(), asm);
        HelperGroup.record_ngc_transfer_started(GROUP, hash());
        HelperGroup.notify_group_file_recv_progress_bytes(GROUP, hash(), 0L, SIZE);
        NgcGroupFileTransfer.restartReceiveRequests(GROUP, hash());
        clock("ngc_transfer_start_ts").put(progressKey(), then);
        clock("ngc_transfer_last_progress_ts").put(progressKey(), then);
        HelperGroup.arm_ngc_incoming_file_timeout(GROUP, hash());
    }

    @After
    public void forgetIt() throws Exception
    {
        HelperGroup.disarm_ngc_incoming_file_timeout(GROUP, hash());
        assemblies().remove(assemblyKey());
        nacks().forget(receiveKey());
        HelperGroup.clear_ngc_incoming_stopped(GROUP, hash());
        HelperGroup.clear_ngc_manual_download_requested(GROUP, hash());
        HelperGroup.clear_ngc_file_transfer_failed(GROUP, hash());
        HelperGroup.clear_ngc_file_transfer_progress(GROUP, hash());
        clock("ngc_transfer_start_ts").remove(progressKey());
        clock("ngc_transfer_last_progress_ts").remove(progressKey());
        MainActivity.PREF__attachment_download_mode = appDownloadMode;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TrifaToxService.orma = null;
        GroupFileSenderAwayTest.Tox.reset(null);
        HelperGroup.forget_all_group_peer_files_asked();
    }

    @Test
    public void a_file_of_one_packet_whose_begin_came_asks_its_sender_for_its_chunk() throws Exception
    {
        // The round that finds nothing of it for 2 s, its sender in the group: a request for its one chunk, to its
        // sender alone, and its rounds go on, 3.5 s apart.
        assertEquals(ROUND_MS, round());
        assertAsksForItsChunk();
        assertFalse(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.TRANSFERRING, snapshot().phase);
    }

    @Test
    public void silent_for_a_minute_with_its_sender_in_the_group_it_is_given_up_and_its_sender_told() throws Exception
    {
        // Its first silent round a minute ago (NgcFileNackBudget.SILENCE_LIMIT_MS), its sender in the group since.
        assertFalse(nacks().silentRound(receiveKey(),
                                        NgcGroupFileTransfer.nowMs() - NgcFileNackBudget.SILENCE_LIMIT_MS));

        assertEquals("a round armed after it was given up", -1L, round());
        // Its sender alone hears that it stopped here (STOP), in the version of the file; nothing else goes.
        assertEquals(1, GroupFileSenderAwayTest.Tox.SENT.size());
        final GroupFileSenderAwayTest.Tox.Sent stop = GroupFileSenderAwayTest.Tox.SENT.get(0);
        assertEquals(GroupFileSenderAwayTest.Tox.SENDER_PEER, stop.peer);
        assertArrayEquals(LargeFileRules.stopPacket(NgcGroupFileTransfer.versionOf(SIZE),
                                                    HelperGeneric.hex_to_bytes(hash())), stop.data);
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertTrue(NgcGroupFileTransfer.hasGivenUpReceive(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
    }

    @Test
    public void an_automatic_retry_of_it_asks_its_sender_for_its_chunk() throws Exception
    {
        // The retry its row drawn under way schedules, or its sender's return
        // (HelperGroup.schedule_auto_retry_group_file_download): no tap.
        HelperGroup.retry_group_incoming_file_download(file);
        assertAsksForItsChunk();
    }

    @Test
    public void one_whose_begin_is_not_here_asks_nothing_by_itself() throws Exception
    {
        noBeginInThisRun();

        // Not its watchdog, nor a request, nor an automatic retry: only a tap asks for it (X-5).
        assertEquals(ROUND_MS, round());
        NgcGroupFileTransfer.sendFileResendRequest(file);
        HelperGroup.retry_group_incoming_file_download(file);
        assertTrue("it asked by itself: " + GroupFileSenderAwayTest.Tox.SENT.size(),
                   GroupFileSenderAwayTest.Tox.SENT.isEmpty());
    }

    @Test
    public void one_whose_begin_is_not_here_in_this_run_offers_to_download_it_again_whatever_its_sender()
            throws Exception
    {
        // As after a restart between its BEGIN and its chunk: nothing of it in this run. Its entry offers to download
        // it again (AirFileEntry.applyGroupState), its sender in the group or not.
        noBeginInThisRun();
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
        GroupFileSenderAwayTest.Tox.senderIn = false;
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
    }

    @Test
    public void one_whose_begin_is_here_with_nothing_of_it_yet_goes_on_and_waits_for_its_sender() throws Exception
    {
        // Its assembly made again by a tap (NgcGroupFileTransfer.prepareRetryReceive), nothing of it come yet: it goes
        // on while its sender is in the group, and waits for them while they are not, as a file of chunks does.
        HelperGroup.clear_ngc_file_transfer_progress(GROUP, hash());
        clock("ngc_transfer_start_ts").remove(progressKey());
        clock("ngc_transfer_last_progress_ts").remove(progressKey());
        assertEquals(ChatTransferProgressHelper.Phase.TRANSFERRING, snapshot().phase);
        GroupFileSenderAwayTest.Tox.senderIn = false;
        assertEquals(ChatTransferProgressHelper.Phase.PENDING, snapshot().phase);
    }

    @Test
    public void a_file_of_chunks_with_nothing_of_it_here_waits_for_its_sender_as_before() throws Exception
    {
        noBeginInThisRun();
        file.filesize = 40_000_000L;
        GroupFileSenderAwayTest.Tox.senderIn = false;
        assertEquals(ChatTransferProgressHelper.Phase.PENDING, snapshot().phase);
    }

    /** Nothing of it in this run: no assembly, no progress, no ask. */
    private void noBeginInThisRun() throws Exception
    {
        assemblies().remove(assemblyKey());
        HelperGroup.clear_ngc_file_transfer_progress(GROUP, hash());
        clock("ngc_transfer_start_ts").remove(progressKey());
        clock("ngc_transfer_last_progress_ts").remove(progressKey());
    }

    /** The one packet sent: a REQUEST (0x14) to its sender alone, that lists its one chunk. */
    private void assertAsksForItsChunk()
    {
        assertEquals("packets sent", 1, GroupFileSenderAwayTest.Tox.SENT.size());
        final GroupFileSenderAwayTest.Tox.Sent sent = GroupFileSenderAwayTest.Tox.SENT.get(0);
        assertEquals("a request to another than its sender", GroupFileSenderAwayTest.Tox.SENDER_PEER, sent.peer);
        final byte[] p = sent.data;
        assertEquals(NgcGroupFileTransfer.PKT_FILE_REQUEST, p[7]);
        assertArrayEquals(HelperGeneric.hex_to_bytes(hash()), Arrays.copyOfRange(p, 8, 40));
        assertEquals("chunks listed", 1, ByteBuffer.wrap(p, 40, 4).getInt());
        assertEquals(NgcGroupFileTransfer.FILE_REQUEST_HEADER + 4, p.length);
        assertEquals("the chunk asked for", 0,
                     ByteBuffer.wrap(p, NgcGroupFileTransfer.FILE_REQUEST_HEADER, 4).getInt());
    }

    private ChatTransferProgressHelper.Snapshot snapshot()
    {
        return ChatTransferProgressHelper.snapshotFromGroupMessage(
                TheirFileBeforeBytesTest.appResources(ApplicationProvider.getApplicationContext()), file, false);
    }

    // ---- the watchdog, round by round ----

    /**
     * The round of the receive watchdog that is armed, run now on this thread; the delay of the round it armed, or -1
     * when it armed none. It is taken off its thread first.
     */
    private long round() throws Exception
    {
        final Runnable task = watchdogTasks().get(progressKey());
        assertNotNull("its watchdog is armed", task);
        HelperGroup.disarm_ngc_incoming_file_timeout(GROUP, hash());
        task.run();
        return armedDelay();
    }

    /** The delay of the round armed now, or -1 when none is. */
    private long armedDelay() throws Exception
    {
        if (watchdogTasks().get(progressKey()) == null)
        {
            return -1L;
        }
        return shadowOf(HelperGroup.ngc_watchdog_looper()).getNextScheduledTaskTime().toMillis()
               - SystemClock.uptimeMillis();
    }

    private String hash()
    {
        return file.msg_id_hash;
    }

    /** HelperGroup.ngc_file_progress_key. */
    private String progressKey()
    {
        return GROUP.toLowerCase(Locale.ROOT) + "|" + file.msg_id_hash.toLowerCase(Locale.ROOT);
    }

    /** NgcGroupFileTransfer.receiveDoneKey. */
    private String receiveKey()
    {
        return GROUP.toLowerCase(Locale.ROOT) + ":" + file.msg_id_hash.toLowerCase(Locale.ROOT);
    }

    /** NgcGroupFileTransfer.assemblyKey. */
    private String assemblyKey()
    {
        return GroupFileSenderAwayTest.Tox.NUMBER + ":" + file.msg_id_hash.toUpperCase(Locale.ROOT);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Long> clock(final String name) throws Exception
    {
        return (Map<String, Long>) field(HelperGroup.class, name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Runnable> watchdogTasks() throws Exception
    {
        return (Map<String, Runnable>) field(HelperGroup.class, "ngc_incoming_file_timeout_tasks");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, NgcGroupFileTransfer.IncomingAssembly> assemblies() throws Exception
    {
        return (Map<String, NgcGroupFileTransfer.IncomingAssembly>) field(NgcGroupFileTransfer.class, "assemblies");
    }

    private static NgcFileNackBudget nacks() throws Exception
    {
        return (NgcFileNackBudget) field(NgcGroupFileTransfer.class, "NACKS");
    }

    private static Object field(final Class<?> owner, final String name) throws Exception
    {
        final Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }
}
