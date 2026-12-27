package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowSystemClock;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file with part of it here whose sender left the group
 * waits for them, 24 hours at most: its entry says "Waiting for the connection" with its bar and Cancel, its round
 * comes every 15 s and asks nothing. Once they are back it asks at once for every chunk it misses, with a new window of
 * requests. QA: a file of 205 MiB, half here, was given up 30 s after its sender's connection dropped, its entry
 * "Download it again". And our own send that waits for a member keeps the chunk it reached
 * (NgcGroupFileTransfer.waitForMember). The receive watchdog (HelperGroup.arm_ngc_incoming_file_timeout) runs here a
 * round at a time on this thread, against a stand-in toxcore in which the sender is or is not in the group.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupFileSenderAwayTest.Tox.class})
public class GroupFileSenderAwayTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = String.format(Locale.ROOT, "%064x", 0x4D16L);
    /** A file of 40 MB in 1090 chunks, half of them here. */
    private static final long SIZE = 40_000_000L;
    /** HelperGroup.NGC_SENDER_AWAY_ROUND_MS: the round of a file that waits for its sender. */
    private static final long AWAY_ROUND_MS = 15_000L;
    /** HelperGroup.NGC_NACK_RETRY_MS: the round of any other. */
    private static final long ROUND_MS = 3_500L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private GroupMessage file;
    private int chunks;
    private int here;
    private long bytesHere;
    private int appSelfConnection;
    private int appDownloadMode;

    @Before
    public void aFileHalfHereWhoseSenderLeft() throws Exception
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        appDownloadMode = MainActivity.PREF__attachment_download_mode;
        MainActivity.PREF__attachment_download_mode = 2;
        Tox.reset(GROUP);

        file = new GroupMessage();
        file.group_identifier = GROUP;
        // A file of its own for each test: the transfer state lives as long as the JVM.
        file.msg_id_hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")
                                                                                       .toUpperCase(Locale.ROOT);
        file.direction = 0;
        file.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        file.file_name = "survey.zip";
        file.text = "survey.zip";
        file.filesize = SIZE;
        file.tox_group_peer_pubkey = Tox.SENDER_KEY;
        file.sent_timestamp = System.currentTimeMillis() - 10L * 60_000L;
        file.rcvd_timestamp = file.sent_timestamp + 500L;
        file.id = TrifaToxService.orma.insertIntoGroupMessage(file);

        // Its assembly: the first half of its chunks here, the last of them a minute ago, its part in a plain folder.
        chunks = (int) LargeFileRules.chunks(SIZE);
        here = chunks / 2;
        bytesHere = (long) here * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.displayFilename = file.file_name;
        asm.filename = file.file_name;
        asm.totalSize = SIZE;
        asm.totalChunks = chunks;
        asm.chunkPayload = NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
        asm.outPath = new File(folder.getRoot(), "survey.zip").getAbsolutePath();
        asm.received = new boolean[chunks];
        Arrays.fill(asm.received, 0, here, true);
        asm.receivedCount = here;
        asm.bytesReceived = bytesHere;
        asm.msgId = HelperGeneric.hex_to_bytes(file.msg_id_hash);
        asm.groupId = GROUP;
        asm.groupNumber = Tox.NUMBER;
        asm.peerId = Tox.SENDER_PEER;
        asm.senderPubkey = Tox.SENDER_KEY;
        asm.lastChunkTs = System.currentTimeMillis() - 60_000L;
        asm.createdTs = asm.lastChunkTs - 60_000L;
        assemblies().put(assemblyKey(), asm);

        // Its bytes, and their last step 31 s ago: it stalls (HelperGroup.is_ngc_transfer_stalled).
        HelperGroup.notify_group_file_recv_progress_bytes(GROUP, file.msg_id_hash, bytesHere, SIZE);
        final long then = System.currentTimeMillis() - 31_000L;
        clock("ngc_transfer_start_ts").put(progressKey(), then - 60_000L);
        clock("ngc_transfer_last_progress_ts").put(progressKey(), then);
        HelperGroup.arm_ngc_incoming_file_timeout(GROUP, file.msg_id_hash);
    }

    @After
    public void forgetIt() throws Exception
    {
        HelperGroup.disarm_ngc_incoming_file_timeout(GROUP, file.msg_id_hash);
        assemblies().remove(assemblyKey());
        nacks().forget(receiveKey());
        HelperGroup.clear_ngc_incoming_stopped(GROUP, file.msg_id_hash);
        HelperGroup.clear_ngc_manual_download_requested(GROUP, file.msg_id_hash);
        HelperGroup.clear_ngc_file_transfer_failed(GROUP, file.msg_id_hash);
        HelperGroup.clear_ngc_file_transfer_progress(GROUP, file.msg_id_hash);
        clock("ngc_transfer_start_ts").remove(progressKey());
        clock("ngc_transfer_last_progress_ts").remove(progressKey());
        MainActivity.PREF__attachment_download_mode = appDownloadMode;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TrifaToxService.orma = null;
        Tox.reset(null);
        HelperGroup.forget_all_group_peer_files_asked();
    }

    @Test
    public void a_file_half_here_waits_for_its_sender_who_left_and_asks_nothing_meanwhile() throws Exception
    {
        final long writes = rxmapWrites();
        // The round that finds it stalled, its sender away: it waits, its bitmap on disk.
        assertEquals("a round every 15 s while it waits", AWAY_ROUND_MS, round(Duration.ZERO));
        assertTrue(waits());
        assertEquals(writes + 1L, rxmapWrites());

        // Ten minutes of rounds.
        for (int i = 0; i < 40; i++)
        {
            assertEquals(AWAY_ROUND_MS, round(Duration.ofMillis(AWAY_ROUND_MS)));
        }
        assertTrue(waits());
        assertFalse("it was given up while it waited", HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertEquals("its bytes are kept", bytesHere, HelperGroup.ngc_file_transfer_bytes_done_count(GROUP, hash()));
        assertTrue("it asked while nobody could answer: " + Tox.SENT.size(), Tox.SENT.isEmpty());
        assertEquals("its bitmap is written again while nothing of it comes", writes + 1L, rxmapWrites());
        assertTrue(assemblies().containsKey(assemblyKey()));

        final ChatTransferProgressHelper.Snapshot snap = snapshot();
        assertEquals(ChatTransferProgressHelper.Phase.PENDING, snap.phase);
        assertEquals(bytesHere, snap.bytesDone);
        assertEquals(SIZE, snap.bytesTotal);
    }

    @Test
    public void it_waits_from_the_first_round_that_finds_nothing_of_it_for_2_s_not_after_30() throws Exception
    {
        // Its last chunk a moment ago: its rounds go on as before, 3.5 s apart.
        clock("ngc_transfer_last_progress_ts").put(progressKey(), System.currentTimeMillis());
        assertEquals(ROUND_MS, round(Duration.ZERO));
        assertFalse(waits());

        // Nothing of it for 3 s, its sender away: the round waits for them, as on iOS in its round of 2.5 s. It said
        // "Download it again" once 30 s had gone.
        clock("ngc_transfer_last_progress_ts").put(progressKey(), System.currentTimeMillis() - 3_000L);
        assertEquals(AWAY_ROUND_MS, round(Duration.ofMillis(ROUND_MS)));
        assertTrue(waits());
        assertFalse(HelperGroup.is_ngc_transfer_stalled(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.PENDING, snapshot().phase);
        assertTrue(Tox.SENT.isEmpty());
    }

    @Test
    public void its_entry_and_its_item_in_the_gallery_wait_for_the_connection_with_its_progress() throws Exception
    {
        round(Duration.ZERO);
        assertTrue(waits());
        final Context context = TheirFileBeforeBytesTest.appResources(ApplicationProvider.getApplicationContext());
        final Row row = new Row(context);

        AirFileEntry.applyGroupState(context, row.root, file, false, snapshot());
        assertEquals(context.getString(R.string.air_file_waits_connection), row.note.getText().toString());
        assertEquals(View.VISIBLE, row.bar.getVisibility());
        assertEquals((int) ((1000L * bytesHere) / SIZE), row.bar.getProgress());
        assertEquals("it stops on Cancel", View.VISIBLE, row.cancel.getVisibility());
        assertEquals("it offers no Download again", View.GONE, row.retry.getVisibility());

        // One whose sender left before any of it came says it as before, with no bar.
        AirFileEntry.applyGroupState(context, row.root, file, false, new ChatTransferProgressHelper.Snapshot(
                ChatTransferProgressHelper.Phase.PENDING, 0L, SIZE, 0, 0f, false, false));
        assertEquals(context.getString(AirFileEntry.groupWaitNote(false, AirMemberPresence.approximate(
                GROUP, Tox.SENDER_KEY), AirNetworkActivity.stateNow())), row.note.getText().toString());
        assertEquals(View.GONE, row.bar.getVisibility());
        assertEquals(View.VISIBLE, row.cancel.getVisibility());

        // The gallery of the chat holds it as coming, its progress kept, as a person's file that waits for its
        // connection: it held it as stopped.
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = "Survey team";
        TrifaToxService.orma.insertIntoGroupDB(group);
        final ChatGalleryRead.Item item = galleryItem();
        assertEquals(ChatGallery.State.COMING, item.state);
        assertEquals(HelperGroup.ngc_file_transfer_progress_percent(GROUP, hash()), item.percent);
        assertTrue(item.percent > 0);
    }

    @Test
    public void once_its_sender_is_back_a_round_asks_at_once_for_all_it_misses_with_its_requests_back()
            throws Exception
    {
        spendRequests();
        assertEquals(AWAY_ROUND_MS, round(Duration.ZERO));
        assertTrue(waits());

        // Back in the group, its own round finds them: no silence counted, a request at once though all of them
        // were spent before they left, every missing chunk listed, and the rounds of a file under way again.
        Tox.senderIn = true;
        assertEquals(ROUND_MS, round(Duration.ofMillis(AWAY_ROUND_MS)));
        assertFalse(waits());
        assertAsksForTheRest();
        // It goes on: under way, not failed after the time it waited.
        assertEquals(ChatTransferProgressHelper.Phase.TRANSFERRING, snapshot().phase);
        assertFalse(HelperGroup.is_ngc_transfer_stalled(GROUP, hash()));
    }

    @Test
    public void a_join_of_its_sender_asks_at_once_for_all_it_misses() throws Exception
    {
        spendRequests();
        round(Duration.ZERO);
        assertTrue(waits());

        // Their join (HelperGroup.touch_group_peer_online, the peer join callback) brings it back at once.
        Tox.senderIn = true;
        final Handler appHandler = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        try
        {
            HelperGroup.touch_group_peer_online(GROUP, Tox.SENDER_KEY);
            shadowOf(Looper.getMainLooper()).idle();
        }
        finally
        {
            MainActivity.main_handler_s = appHandler;
        }
        assertFalse(waits());
        assertAsksForTheRest();
        assertEquals(ROUND_MS, armedDelay());
        assertEquals(ChatTransferProgressHelper.Phase.TRANSFERRING, snapshot().phase);
    }

    /**
     * KHANDAQ (task 48, PWR-03): a member's texts ask for their files again once in 15 s (touch_group_peer_online);
     * their join within the 15 s asks at once all the same.
     */
    @Test
    public void a_join_of_its_sender_within_15_s_of_their_text_asks_at_once() throws Exception
    {
        spendRequests();
        textOfItsSenderBeforeItCame();
        round(Duration.ZERO);
        assertTrue(waits());

        Tox.senderIn = true;
        onTheMainThread(() -> HelperGroup.touch_group_peer_online(GROUP, Tox.SENDER_KEY));
        assertFalse(waits());
        assertAsksForTheRest();
        assertEquals(ROUND_MS, armedDelay());
    }

    /**
     * KHANDAQ (task 48, PWR-03): its sender left and came back within the 15 s of their text: their first text asks
     * at once for all it misses. Their exit leaves nothing of the 15 s for their return.
     */
    @Test
    public void its_sender_who_left_and_came_back_within_15_s_of_their_text_asks_at_once_by_their_next_text()
            throws Exception
    {
        spendRequests();
        textOfItsSenderBeforeItCame();
        // They left (the exit callback): it waits for them.
        HelperGroup.record_group_peer_last_seen_on_exit(GROUP, Tox.SENDER_KEY);
        round(Duration.ZERO);
        assertTrue(waits());

        Tox.senderIn = true;
        onTheMainThread(() -> HelperGroup.on_group_message_received_from_peer(GROUP, Tox.NUMBER, Tox.SENDER_KEY));
        assertFalse(waits());
        assertAsksForTheRest();
        assertEquals(ROUND_MS, armedDelay());
    }

    /**
     * KHANDAQ (task 48, PWR-03): our own join of the group again within the 15 s of its sender's text, toxcore numbering
     * its peers anew: the read of its list that follows (HelperGroup.add_group_peer_to_db) asks at once for all it
     * misses, of its sender at their new number. What the 15 s of their text kept is forgotten with the join.
     */
    @Test
    public void our_own_join_again_within_15_s_of_their_text_asks_at_once_of_them_at_their_new_number()
            throws Exception
    {
        spendRequests();
        textOfItsSenderBeforeItCame();
        round(Duration.ZERO);
        assertTrue(waits());

        Tox.senderPeer = 9L;
        Tox.senderIn = true;
        onTheMainThread(() -> HelperGroup.add_group_peer_to_db(Tox.NUMBER, GROUP, Tox.SELF, Tox.SELF_KEY, 2));
        assertFalse(waits());
        assertAsksForTheRest();
        assertEquals(ROUND_MS, armedDelay());
    }

    @Test
    public void it_waits_24_hours_at_most_on_a_clock_that_goes_on_while_the_phone_sleeps() throws Exception
    {
        round(Duration.ZERO);
        assertTrue(waits());

        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(24).minusSeconds(1));
        assertEquals(AWAY_ROUND_MS, round(Duration.ZERO));
        assertTrue(waits());

        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(1));
        assertEquals("given up, no round after it", -1L, round(Duration.ZERO));
        assertFalse(waits());
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
        // As before: its part is kept, and its sender's return or a tap takes it up from there.
        assertTrue(assemblies().containsKey(assemblyKey()));
        assertFalse(NgcGroupFileTransfer.hasGivenUpReceive(GROUP, hash()));
        assertTrue(Tox.SENT.isEmpty());
    }

    @Test
    public void a_file_with_nothing_here_is_given_up_as_before() throws Exception
    {
        HelperGroup.clear_ngc_file_transfer_progress(GROUP, hash());

        assertEquals(-1L, round(Duration.ZERO));
        assertFalse(waits());
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
    }

    @Test
    public void a_row_of_the_history_that_its_sources_bring_is_given_up_as_before() throws Exception
    {
        // GRP-28 rule 6: its sources are asked one after another, and with none of them in the group it is given up.
        TrifaToxService.orma.updateGroupMessage().idEq(file.id).was_synced(true).file_sha256("33".repeat(32))
                            .file_sig("22".repeat(64)).file_tail_sha256("44".repeat(32)).execute();
        try
        {
            assertTrue(GroupFileSources.sourced(HelperGroup.find_group_message_by_msg_id_hash(GROUP, hash())));

            assertEquals(-1L, round(Duration.ZERO));
            assertFalse(waits());
            assertTrue(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        }
        finally
        {
            GroupFileSources.clearForTest();
        }
    }

    @Test
    public void cancel_ends_the_wait() throws Exception
    {
        round(Duration.ZERO);
        assertTrue(waits());

        HelperGroup.stop_ngc_incoming_file(file);
        assertFalse(waits());
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
        // The stop takes its watchdog off: no round of it comes after Cancel (PARITY MED-18).
        assertEquals(-1L, armedDelay());
        assertFalse(waits());
        assertTrue(Tox.SENT.isEmpty());
    }

    /**
     * PARITY MED-18: a round of its watchdog that its thread took up as Cancel came, its sender back in the group and
     * the file stalled, runs after the stop and does nothing: it sends its sender nothing (the stop told it, MED-16),
     * arms no round after it, and its entry still says it stopped.
     */
    @Test
    public void a_round_taken_up_as_cancel_came_asks_nothing_after_it() throws Exception
    {
        Tox.senderIn = true;
        final Runnable round = watchdogTasks().get(progressKey());
        assertNotNull("its watchdog is armed", round);

        HelperGroup.stop_ngc_incoming_file(file);
        final int told = Tox.SENT.size();
        round.run();
        assertEquals("it asked its sender for the file the person stopped", told, Tox.SENT.size());
        assertEquals("a round after it", -1L, armedDelay());
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
    }

    @Test
    public void a_file_given_up_stays_given_up_once_its_sender_left_though_a_chunk_of_it_came_late() throws Exception
    {
        // Given up (a minute of silence with its sender there), and a chunk of it came after that, as its sender left:
        // its part is here, and it says it did not come. Its sender's return or a tap takes it up from there; it does
        // not wait for them by itself.
        HelperGroup.mark_ngc_file_transfer_failed(GROUP, hash());
        HelperGroup.notify_group_file_recv_progress_bytes(GROUP, hash(), bytesHere, SIZE);
        clock("ngc_transfer_last_progress_ts").put(progressKey(), System.currentTimeMillis() - 3_000L);
        HelperGroup.arm_ngc_incoming_file_timeout(GROUP, hash());

        assertEquals("given up, no round after it", -1L, round(Duration.ZERO));
        assertFalse(waits());
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(GROUP, hash()));
        assertEquals(ChatTransferProgressHelper.Phase.FAILED, snapshot().phase);
        assertTrue(Tox.SENT.isEmpty());
    }

    @Test
    public void the_wait_is_read_where_its_entry_and_its_rounds_read_it()
    {
        final String helper = bare(read(JAVA + "HelperGroup.java"));
        final String arm = bare(body(read(JAVA + "HelperGroup.java"), "static void arm_ngc_incoming_file_timeout("));
        // Away and nothing of it for 2 s: a file with part of it here, not a row of the history, waits; one that does
        // not is given up once it stalls, as before.
        ChatPinsTest.assertInOrder(arm, "NgcGroupFileTransfer.receiveSenderAway(groupId,msgIdHash);",
                                   "if(ngc_progress_idle_for(groupId,msgIdHash,NGC_NACK_STALL_MS)&&"
                                   + "ngc_incoming_waits_for_sender(m)){arm_ngc_incoming_file_timeout(groupId,"
                                   + "msgIdHash);return;}",
                                   "if(is_ngc_transfer_stalled(groupId,msgIdHash)){mark_ngc_file_transfer_failed("
                                   + "groupId,msgIdHash);}");
        final String waitsFor = bare(body(read(JAVA + "HelperGroup.java"),
                                          "private static boolean ngc_incoming_waits_for_sender("));
        assertTrue(waitsFor.contains("GroupFileSources.sourced(m)"));
        assertTrue(waitsFor.contains("SystemClock.elapsedRealtime()"));
        assertTrue(helper.contains("privatestaticfinallongNGC_SENDER_AWAY_ROUND_MS=15_000L;"));
        // Its entry, before the failure and the stall that the wait outlasts.
        final String snap = bare(body(read(JAVA + "ChatTransferProgressHelper.java"),
                                      "static Snapshot snapshotFromGroupMessage("));
        ChatPinsTest.assertInOrder(snap, "if(isGroupMessageMediaReady(message,null)){returncompleteSnapshot(outgoing);}",
                                   "if(NgcGroupFileTransfer.isReceiveWaitingForSender(message.group_identifier,"
                                   + "message.msg_id_hash)){returnnewSnapshot(Phase.PENDING,",
                                   "if(HelperGroup.is_ngc_file_transfer_failed(");
    }

    @Test
    public void a_send_that_waits_for_a_member_keeps_the_chunk_it_reached() throws Exception
    {
        final GroupMessage ours = new GroupMessage();
        ours.group_identifier = GROUP;
        ours.msg_id_hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        ours.direction = 1;
        ours.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        ours.file_name = "report.pdf";
        ours.filesize = SIZE;
        try
        {
            // Chunk 40 went, then nobody took chunk 41 (NgcGroupFileTransfer.endUnsent).
            HelperGroup.record_ngc_outgoing_chunk_sent(GROUP, ours.msg_id_hash, 40);
            NgcGroupFileTransfer.waitForMember(ours, "no member took the chunk 41");
            assertTrue(NgcGroupFileTransfer.isOutgoingWaiting(GROUP, ours.msg_id_hash));
            assertEquals("it went again from its first chunk", 40,
                         HelperGroup.ngc_outgoing_last_chunk_index(GROUP, ours.msg_id_hash));
        }
        finally
        {
            NgcGroupFileTransfer.outgoingSent(ours);
            HelperGroup.clear_ngc_outgoing_send_resume_state(GROUP, ours.msg_id_hash);
        }
        // Its send, once a member is there: its BEGIN, then the chunk after the one it reached.
        final String send = bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "private static void sendChunkedFrom("));
        ChatPinsTest.assertInOrder(send, "finalintlastSentChunk=ownSend?HelperGroup.ngc_outgoing_last_chunk_index("
                                         + "g.group_identifier,g.msg_id_hash):-1;finalintstartChunk=lastSentChunk+1;",
                                   "finalintbeginRes=send.begin();", "for(intidx=startChunk;idx<totalChunks;idx++)");
    }

    /**
     * A text of its sender, in the group, before their file came (toxcore's group message callback,
     * on_group_message_received_from_peer): nothing of theirs is asked for. Then the file comes, and they are away.
     */
    private void textOfItsSenderBeforeItCame()
    {
        TrifaToxService.orma.deleteFromGroupMessage().idEq(file.id).execute();
        Tox.senderIn = true;
        onTheMainThread(() -> HelperGroup.on_group_message_received_from_peer(GROUP, Tox.NUMBER, Tox.SENDER_KEY));
        assertTrue("asked for before it came: " + Tox.SENT.size(), Tox.SENT.isEmpty());
        file.id = TrifaToxService.orma.insertIntoGroupMessage(file);
        Tox.senderIn = false;
    }

    /** {@code step} with the app's handler on the main looper, and what it posted there run. */
    private static void onTheMainThread(final Runnable step)
    {
        final Handler appHandler = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        try
        {
            step.run();
            shadowOf(Looper.getMainLooper()).idle();
        }
        finally
        {
            MainActivity.main_handler_s = appHandler;
        }
    }

    // ---- the watchdog, round by round ----

    /**
     * The round of the receive watchdog that is armed, on this thread, after {@code elapse} on the clock of the
     * phone; the delay of the round it armed, or -1 when it armed none. It is taken off its thread first.
     */
    private long round(final Duration elapse) throws Exception
    {
        final Runnable task = watchdogTasks().get(progressKey());
        assertNotNull("its watchdog is armed", task);
        HelperGroup.disarm_ngc_incoming_file_timeout(GROUP, hash());
        if (!elapse.isZero())
        {
            ShadowSystemClock.advanceBy(elapse);
        }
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

    private boolean waits()
    {
        return NgcGroupFileTransfer.isReceiveWaitingForSender(GROUP, hash());
    }

    private ChatTransferProgressHelper.Snapshot snapshot()
    {
        return ChatTransferProgressHelper.snapshotFromGroupMessage(
                TheirFileBeforeBytesTest.appResources(ApplicationProvider.getApplicationContext()), file, false);
    }

    /** All its requests, taken before its sender left: the window of 10 minutes is spent. */
    private void spendRequests() throws Exception
    {
        final NgcFileNackBudget budget = nacks();
        final long now = NgcGroupFileTransfer.nowMs();
        for (int i = NgcFileNackBudget.MAX_REQUESTS; i > 0; i--)
        {
            assertTrue(budget.takeRequest(receiveKey(), now - i * NgcFileNackBudget.MIN_GAP_MS));
        }
        assertFalse(budget.takeRequest(receiveKey(), now));
    }

    /** The REQUESTs (0x14) that went to the sender alone: every chunk it misses, in their order, 256 to a packet. */
    private void assertAsksForTheRest()
    {
        final List<Integer> asked = new ArrayList<>();
        int packets = 0;
        for (final Tox.Sent sent : Tox.SENT)
        {
            assertEquals("a request to another than its sender", Tox.senderPeer, sent.peer);
            final byte[] p = sent.data;
            assertEquals(NgcGroupFileTransfer.PKT_FILE_REQUEST, p[7]);
            assertArrayEquals(HelperGeneric.hex_to_bytes(hash()), Arrays.copyOfRange(p, 8, 40));
            final int n = ByteBuffer.wrap(p, 40, 4).getInt();
            assertTrue(n >= 1 && n <= NgcGroupFileTransfer.FILE_REQUEST_MAX_LISTED_CHUNKS);
            assertEquals(NgcGroupFileTransfer.FILE_REQUEST_HEADER + 4 * n, p.length);
            for (int k = 0; k < n; k++)
            {
                asked.add(ByteBuffer.wrap(p, NgcGroupFileTransfer.FILE_REQUEST_HEADER + 4 * k, 4).getInt());
            }
            packets++;
        }
        final int missing = chunks - here;
        assertEquals((missing + 255) / 256, packets);
        assertEquals(missing, asked.size());
        for (int i = 0; i < missing; i++)
        {
            assertEquals(Integer.valueOf(here + i), asked.get(i));
        }
    }

    private ChatGalleryRead.Item galleryItem()
    {
        final Context context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        for (final List<ChatGallery.Section<ChatGalleryRead.Item>> tab : ChatGalleryRead.read(
                context, GROUP, true, System.currentTimeMillis(), TimeZone.getTimeZone("UTC"), new HashSet<>()).tabs)
        {
            for (final ChatGallery.Section<ChatGalleryRead.Item> section : tab)
            {
                for (final ChatGalleryRead.Item item : section.items)
                {
                    if (item.id == file.id)
                    {
                        return item;
                    }
                }
            }
        }
        throw new AssertionError("not in the gallery");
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
        return Tox.NUMBER + ":" + file.msg_id_hash.toUpperCase(Locale.ROOT);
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

    private static long rxmapWrites() throws Exception
    {
        return ((AtomicLong) field(NgcGroupFileTransfer.class, "RXMAP_WRITES")).get();
    }

    private static Object field(final Class<?> owner, final String name) throws Exception
    {
        final Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    /** The views of a member's file entry that its state is drawn on (the layouts are not in these JVM tests). */
    private static final class Row
    {
        final FrameLayout root;
        final ProgressBar bar;
        final TextView note;
        final TextView retry;
        final TextView cancel;

        Row(final Context context)
        {
            root = new FrameLayout(context);
            final LinearLayout body = new LinearLayout(context);
            body.setId(R.id.air_file_body);
            bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
            bar.setId(R.id.ft_file_progress);
            note = new TextView(context);
            note.setId(R.id.ft_file_progress_detail);
            final LinearLayout actions = new LinearLayout(context);
            actions.setId(R.id.air_file_actions);
            action(context, actions, R.id.air_file_accept, R.drawable.air_file_action_primary);
            retry = action(context, actions, R.id.air_file_retry, R.drawable.air_file_action_quiet);
            action(context, actions, R.id.air_file_decline, R.drawable.air_file_action_quiet);
            cancel = action(context, actions, R.id.air_file_cancel, R.drawable.air_file_action_quiet);
            body.addView(bar);
            body.addView(note);
            body.addView(actions);
            root.addView(body);
        }

        /** A button of the row, its pill marked as drawn: its ground is not in the resources of these JVM tests. */
        private static TextView action(final Context context, final LinearLayout actions, final int id,
                                       final int ground)
        {
            final TextView view = new TextView(context);
            view.setId(id);
            view.setTag(R.id.air_file_actions, ground);
            actions.addView(view);
            return view;
        }
    }

    /** toxcore: group 7 of us and, while {@link #senderIn}, the file's sender, online; it keeps what is sent. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final long NUMBER = 7L;
        static final long SELF = 0L;
        static final long SENDER_PEER = 3L;
        /** The sender's number now: {@link #SENDER_PEER}, until toxcore numbers the peers anew (our own join again). */
        static volatile long senderPeer = SENDER_PEER;
        static final String SELF_KEY = "5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F";
        static final String SENDER_KEY = "C0FFEE01C0FFEE01C0FFEE01C0FFEE01C0FFEE01C0FFEE01C0FFEE01C0FFEE01";
        static final List<Sent> SENT = new CopyOnWriteArrayList<>();
        private static volatile String chatId;
        static volatile boolean senderIn;

        static final class Sent
        {
            final long peer;
            final byte[] data;

            Sent(final long peer, final byte[] data)
            {
                this.peer = peer;
                this.data = data;
            }
        }

        static void reset(final String id)
        {
            chatId = id;
            senderIn = false;
            senderPeer = SENDER_PEER;
            SENT.clear();
        }

        private static boolean in(final long group_number)
        {
            return chatId != null && group_number == NUMBER;
        }

        private static boolean member(final long group_number, final long peer_id)
        {
            return in(group_number) && (peer_id == SELF || (senderIn && peer_id == senderPeer));
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[chat_id_buffer.remaining()];
            chat_id_buffer.duplicate().get(id);
            final StringBuilder hex = new StringBuilder();
            for (final byte b : id)
            {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return (chatId != null && chatId.equalsIgnoreCase(hex.toString())) ? NUMBER : -1L;
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (!in(group_number))
            {
                return -1;
            }
            chat_id_buffer.put(HelperGeneric.hex_to_bytes(chatId));
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return in(group_number) ? (senderIn ? 2L : 1L) : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (!in(group_number))
            {
                return null;
            }
            return senderIn ? new long[]{SELF, senderPeer} : new long[]{SELF};
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (!member(group_number, peer_id))
            {
                return null;
            }
            return peer_id == SELF ? SELF_KEY : SENDER_KEY;
        }

        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key)
        {
            if (in(group_number) && SELF_KEY.equalsIgnoreCase(peer_public_key))
            {
                return SELF;
            }
            return (in(group_number) && senderIn && SENDER_KEY.equalsIgnoreCase(peer_public_key)) ? senderPeer : -1L;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            return member(group_number, peer_id) ? ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value
                                                 : ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return in(group_number) ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return in(group_number) ? SELF_KEY : "-1";
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            final int connected = TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
            return in(group_number) ? connected : -1;
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id,
                                                                  final int lossless, final byte[] data,
                                                                  final int data_length)
        {
            if (!member(group_number, peer_id))
            {
                return -1;
            }
            SENT.add(new Sent(peer_id, Arrays.copyOf(data, data_length)));
            return 1;
        }

        @Implementation
        protected static int tox_group_send_custom_packet(final long group_number, final int lossless,
                                                          final byte[] data, final int data_length)
        {
            if (!in(group_number))
            {
                return -1;
            }
            SENT.add(new Sent(-1L, Arrays.copyOf(data, data_length)));
            return 1;
        }
    }
}
