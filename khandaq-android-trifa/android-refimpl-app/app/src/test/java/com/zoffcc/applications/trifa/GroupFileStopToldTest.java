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
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): a member that stops a group file it gets says so to the
 * members that send it (STOP, 0x15, to each of them alone), and they send it no more to that member. Before, the
 * sender was never told that a member gave the file up or cancelled it, and went on sending it to that member.
 *
 * <p>The sends run as they are, at their pace, against the stand-in toxcore {@link Tox}: a group of us and two members,
 * A and B, who take every packet; what a member says back comes through the app's callback of private packets, on the
 * sending thread, as the packet it answers goes. The receive watchdog runs a round at a time on this thread.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupFileStopToldTest.Tox.class})
public class GroupFileStopToldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final int CHUNK = NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
    private static final int BEGIN = -1;
    private static final long WAIT_MS = 30_000L;
    /** The send states live as long as the JVM, per group and file: each test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    /** A member's file of 40 MB, half of it here. */
    private static final long SIZE = 40_000_000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private String group;
    private final List<GroupMessage> files = new ArrayList<>();
    private int appSelfConnection;
    private boolean appInternet;
    private int appDownloadMode;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        appDownloadMode = MainActivity.PREF__attachment_download_mode;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        MainActivity.PREF__attachment_download_mode = 2;
        group = String.format(Locale.ROOT, "%064x", 0x15F0L * 1000L + GROUPS.incrementAndGet());
        Tox.reset(group);
    }

    @After
    public void tearDown() throws Exception
    {
        Tox.hook = null;
        for (final GroupMessage m : files)
        {
            awaitSendsOf(m);
            HelperGroup.disarm_ngc_incoming_file_timeout(group, m.msg_id_hash);
            assemblies().remove(Tox.NUMBER + ":" + m.msg_id_hash.toUpperCase(Locale.ROOT));
            nacks().forget(receiveKey(m));
            HelperGroup.clear_ngc_incoming_stopped(group, m.msg_id_hash);
            HelperGroup.clear_ngc_manual_download_requested(group, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_failed(group, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_progress(group, m.msg_id_hash);
        }
        GroupFileHolderServe.useForTest(null);
        MainActivity.PREF__attachment_download_mode = appDownloadMode;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    // ---- the sender: a member that stopped a file gets no more of it ----

    @Test
    public void a_member_that_stopped_our_file_gets_no_more_of_it_and_the_other_member_gets_it_whole() throws Exception
    {
        final GroupMessage ours = ours(12);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && chunkOf(data, ours) == 3)
            {
                stopFrom(Tox.A, ours);
            }
        };
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals("to the member that stopped it", Arrays.asList(BEGIN, 0, 1, 2, 3), wentTo(Tox.A, ours));
        assertEquals("to the other member", upTo(11), wentTo(Tox.B, ours));
        assertFalse(NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertFalse(NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash));
    }

    @Test
    public void once_every_member_it_goes_to_stopped_it_our_send_ends_as_one_that_went_whole() throws Exception
    {
        final GroupMessage ours = ours(12);
        // As a send marks it: ours to send until it went whole.
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && chunkOf(data, ours) == 3)
            {
                stopFrom(Tox.A, ours);
            }
            if (peer == Tox.B && chunkOf(data, ours) == 6)
            {
                stopFrom(Tox.B, ours);
            }
        };
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList(BEGIN, 0, 1, 2, 3), wentTo(Tox.A, ours));
        assertEquals(Arrays.asList(BEGIN, 0, 1, 2, 3, 4, 5, 6), wentTo(Tox.B, ours));
        // Sent: it waits for no member, is no longer ours to send, and did not fail.
        assertFalse("it waits for a member", NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertFalse("it is still ours to send", NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash));
        assertFalse(HelperGroup.is_ngc_file_transfer_failed(group, ours.msg_id_hash));
    }

    @Test
    public void a_request_of_a_member_after_its_stop_takes_it_up_again_during_the_own_send() throws Exception
    {
        final GroupMessage ours = ours(12);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && chunkOf(data, ours) == 3)
            {
                stopFrom(Tox.A, ours);
            }
            // A taps Download again: it asks for the whole file (a request of 44 bytes). The own send goes on, so the
            // resend of the whole file waits for it; A takes its chunks again from the next one, after a BEGIN.
            if (peer == Tox.B && chunkOf(data, ours) == 6)
            {
                privatePacket(Tox.A, NgcGroupFileTransfer.buildFileRequestPacket(msgIdOf(ours), 0, null,
                                                                                 NgcGroupFileTransfer.VERSION_V1));
            }
        };
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList(BEGIN, 0, 1, 2, 3, BEGIN, 7, 8, 9, 10, 11), wentTo(Tox.A, ours));
        assertEquals(upTo(11), wentTo(Tox.B, ours));
    }

    @Test
    public void a_resend_of_the_chunks_a_member_asked_for_ends_at_its_stop() throws Exception
    {
        final GroupMessage ours = ours(12);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && chunkOf(data, ours) == 4)
            {
                stopFrom(Tox.A, ours);
            }
        };
        // No own send runs: A asks for all its chunks, listed.
        final int[] all = new int[12];
        for (int i = 0; i < all.length; i++)
        {
            all[i] = i;
        }
        for (final byte[] request : NgcGroupFileTransfer.buildListedFileRequestPackets(msgIdOf(ours), all,
                                                                                         NgcGroupFileTransfer.VERSION_V1))
        {
            privatePacket(Tox.A, request);
        }
        awaitServe(ours, Tox.A);
        assertEquals(Arrays.asList(BEGIN, 0, 1, 2, 3, 4), wentTo(Tox.A, ours));
        assertTrue(wentTo(Tox.B, ours).isEmpty());
    }

    @Test
    public void a_serve_of_a_members_file_we_hold_ends_at_its_stop_and_its_next_ask_takes_it_up_again() throws Exception
    {
        final GroupMessage theirs = heldFile(6);
        GroupFileHolderServe.useForTest(new SignedName("report.pdf".getBytes(StandardCharsets.UTF_8)));
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && chunkOf(data, theirs) == 2 && wentTo(Tox.A, theirs).size() == 4)
            {
                stopFrom(Tox.A, theirs);
            }
        };
        NgcGroupFileTransfer.serveTheirFile(theirs, Tox.A, null);
        awaitServe(theirs, Tox.A);
        assertEquals(Arrays.asList(BEGIN, 0, 1, 2), wentTo(Tox.A, theirs));
        // It asks this device for the file again (02 54): served whole.
        NgcGroupFileTransfer.serveTheirFile(theirs, Tox.A, null);
        awaitServe(theirs, Tox.A);
        assertEquals(Arrays.asList(BEGIN, 0, 1, 2, BEGIN, 0, 1, 2, 3, 4, 5), wentTo(Tox.A, theirs));
    }

    @Test
    public void a_stop_of_a_file_with_no_send_of_ours_going_is_not_kept() throws Exception
    {
        final GroupMessage ours = ours(12);
        // A member can name any file: what it says of one this device does not send now changes nothing.
        stopFrom(Tox.A, ours);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(upTo(11), wentTo(Tox.A, ours));
        assertEquals(upTo(11), wentTo(Tox.B, ours));
    }

    @Test
    public void a_stop_that_comes_to_the_whole_group_is_dropped() throws Exception
    {
        final GroupMessage ours = ours(12);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && chunkOf(data, ours) == 3)
            {
                MainActivity.android_tox_callback_group_custom_packet_cb_method(Tox.NUMBER, Tox.A,
                                                                                stopOf(ours, (byte) 0x01), 40);
            }
        };
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(upTo(11), wentTo(Tox.A, ours));
        assertEquals(upTo(11), wentTo(Tox.B, ours));
    }

    // ---- the receiver: it says so to the members that send the file, once ----

    @Test
    public void cancel_tells_the_sender_once_in_the_version_of_its_file() throws Exception
    {
        final GroupMessage theirs = theirFile(SIZE, Tox.A_KEY);
        HelperGroup.stop_ngc_incoming_file(theirs);
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(group, theirs.msg_id_hash));
    }

    @Test
    public void a_file_over_200_mib_is_stopped_in_version_2() throws Exception
    {
        final GroupMessage theirs = theirFile(300_000_000L, Tox.A_KEY);
        HelperGroup.stop_ngc_incoming_file(theirs);
        assertStopsTo(theirs, (byte) 0x02, Tox.A);
    }

    @Test
    public void the_member_its_bytes_come_from_is_told_too() throws Exception
    {
        // A row of the history that B holds and sends here, under A's signature: A and B are told, each once.
        final GroupMessage theirs = theirFile(SIZE, Tox.B_KEY);
        HelperGroup.stop_ngc_incoming_file(theirs);
        assertStopsTo(theirs, (byte) 0x01, Tox.A, Tox.B);
    }

    @Test
    public void a_sender_away_is_not_told_and_its_next_begin_of_the_file_is_answered_once() throws Exception
    {
        Tox.aIn = false;
        final GroupMessage theirs = theirFile(SIZE, Tox.A_KEY);
        HelperGroup.stop_ngc_incoming_file(theirs);
        assertTrue("told a sender away", Tox.SENT.isEmpty());
        // Its part went with the stop. On a phone its row names a file of the encrypted store that is no longer
        // there; the library of that store is not in these tests, so here the row names none.
        TrifaToxService.orma.updateGroupMessage().idEq(theirs.id).filename_fullpath("").execute();

        // It comes back and sends the file again, from its BEGIN, twice in a row.
        Tox.aIn = true;
        final byte[] begin = beginOf(theirs);
        NgcGroupFileTransfer.handleIncomingBegin(Tox.NUMBER, Tox.A, begin, begin.length);
        NgcGroupFileTransfer.handleIncomingBegin(Tox.NUMBER, Tox.A, begin, begin.length);
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        assertFalse("it came again", NgcGroupFileTransfer.hasIncomingAssemblyInProgress(group, theirs.msg_id_hash));
    }

    @Test
    public void a_begin_of_a_file_deleted_here_is_answered() throws Exception
    {
        final GroupMessage theirs = theirFile(SIZE, Tox.A_KEY);
        HelperMessageDelete.rememberDeletedGroupMessage(theirs);
        assemblies().remove(Tox.NUMBER + ":" + theirs.msg_id_hash.toUpperCase(Locale.ROOT));
        final byte[] begin = beginOf(theirs);
        NgcGroupFileTransfer.handleIncomingBegin(Tox.NUMBER, Tox.A, begin, begin.length);
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
    }

    @Test
    public void its_deletion_tells_the_sender_and_a_file_here_whole_tells_nothing() throws Exception
    {
        final GroupMessage whole = wholeFile();
        HelperMessageDelete.deleteGroupMessageHere(whole);
        assertTrue("a file here whole told its sender: " + Tox.SENT.size(), Tox.SENT.isEmpty());

        final GroupMessage theirs = theirFile(SIZE, Tox.A_KEY);
        HelperMessageDelete.deleteGroupMessageHere(theirs);
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
    }

    @Test
    public void delete_for_me_stops_it_coming_and_tells_the_sender() throws Exception
    {
        final GroupMessage theirs = theirFile(SIZE, Tox.A_KEY);
        final File part = new File(theirs.filename_fullpath);
        assertTrue(part.isFile());
        HelperMessageDelete.stopTheirFileHere(theirs);
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        assertFalse(NgcGroupFileTransfer.hasIncomingAssemblyInProgress(group, theirs.msg_id_hash));
        assertFalse("its part is kept", part.exists());
    }

    @Test
    public void a_minute_of_silence_of_its_sender_gives_it_up_and_tells_the_sender() throws Exception
    {
        final GroupMessage theirs = theirFile(SIZE, Tox.A_KEY);
        // Its silence began a minute ago, its sender in the group all along.
        nacks().silentRound(receiveKey(theirs), NgcGroupFileTransfer.nowMs() - NgcFileNackBudget.SILENCE_LIMIT_MS);
        round(theirs);
        assertTrue("given up", HelperGroup.is_ngc_file_transfer_failed(group, theirs.msg_id_hash));
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
    }

    // ---- where it is wired ----

    @Test
    public void a_stop_comes_to_us_alone_before_the_packets_of_a_file() throws Exception
    {
        final String main = read(JAVA + "MainActivity.java");
        assertInOrder(bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method(")),
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "if(LargeFileRules.stopFileId(data,length)!=null){NgcGroupFileTransfer.handleIncomingStop("
                      + "group_number,peer_id,data,length);return;}",
                      "if(routeNgcChunkedFileTransferPacket(group_number,peer_id,data,length))");
        assertFalse(bare(body(main, "static void android_tox_callback_group_custom_packet_cb_method("))
                            .contains("handleIncomingStop"));
    }

    @Test
    public void a_v2_file_refused_for_room_tells_its_senders() throws Exception
    {
        // The free space of a phone is not made up in these tests: this reads the source.
        assertTrue(bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "private static IncomingAssembly createAssembly("))
                           .contains("if((versionOf(totalSize)==VERSION_V2)&&!roomFor(groupId,msgIdHex,displayFilename,"
                                     + "totalSize,dbMessage)){tellStopped(groupNumber,msgIdHex,VERSION_V2,peerPubkeyOf("
                                     + "groupNumber,peerId),(dbMessage!=null)?dbMessage.tox_group_peer_pubkey:null);"
                                     + "returnnull;}"));
    }

    @Test
    public void delete_for_me_stops_a_members_file_before_its_files_go() throws Exception
    {
        final String task = body(read(JAVA + "MainActivity.java"), "static class delete_selected_group_messages_asynchtask");
        assertInOrder(bare(body(task, "protected String doInBackground(")),
                      "HelperMessageDelete.rememberDeletedGroupMessage(m_to_delete);",
                      "HelperMessageDelete.stopTheirFileHere(m_to_delete);",
                      "delete_files_of_group_message(m_to_delete);");
    }

    // ---- helpers ----

    /** Our file of {@code chunks} chunks into the group, its last chunk short, its row written as a send writes it. */
    private GroupMessage ours(final int chunks) throws Exception
    {
        final int n = GROUPS.incrementAndGet();
        final File bytes = folder.newFile("survey" + n + ".bin");
        final byte[] data = new byte[(chunks - 1) * CHUNK + 1000];
        for (int i = 0; i < data.length; i++)
        {
            data[i] = (byte) (i * 31 + n);
        }
        Files.write(bytes.toPath(), data);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x15F0L * 1_000_000L + n);
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = Tox.SELF_KEY;
        m.file_name = bytes.getName();
        m.filename_fullpath = bytes.getAbsolutePath();
        m.filesize = data.length;
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = "";
        m.message_id_tox = "";
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertEquals(chunks, LargeFileRules.chunks(m.filesize));
        files.add(m);
        return m;
    }

    /** Another member's file this device holds whole, of {@code chunks} chunks, under the signature of its author. */
    private GroupMessage heldFile(final int chunks) throws Exception
    {
        final GroupMessage m = ours(chunks);
        m.direction = 0;
        m.tox_group_peer_pubkey = Tox.AUTHOR_KEY;
        m.file_sig_ts = 1_797_327_000L;
        return m;
    }

    /**
     * A member's file sent by {@code senderKey} (its author A, or a member that serves its row), half of it here: its
     * row, its assembly in memory and its part in a plain folder.
     */
    private GroupMessage theirFile(final long size, final String senderKey) throws Exception
    {
        final int n = GROUPS.incrementAndGet();
        final File part = folder.newFile("lecture" + n + ".mp4");
        Files.write(part.toPath(), "the first chunks".getBytes(StandardCharsets.UTF_8));
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x7E1F0L * 1_000_000L + n);
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = Tox.A_KEY;
        m.file_name = part.getName();
        m.text = part.getName();
        m.filename_fullpath = part.getAbsolutePath();
        m.filesize = size;
        m.sent_timestamp = System.currentTimeMillis() - 10L * 60_000L;
        m.rcvd_timestamp = m.sent_timestamp + 500L;
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        files.add(m);

        final int chunks = (int) LargeFileRules.chunks(size);
        final int here = chunks / 2;
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.displayFilename = m.file_name;
        asm.filename = m.file_name;
        asm.totalSize = size;
        asm.totalChunks = chunks;
        asm.chunkPayload = CHUNK;
        asm.outPath = part.getAbsolutePath();
        asm.received = new boolean[chunks];
        Arrays.fill(asm.received, 0, here, true);
        asm.receivedCount = here;
        asm.bytesReceived = (long) here * CHUNK;
        asm.msgId = HelperGeneric.hex_to_bytes(m.msg_id_hash);
        asm.groupId = group;
        asm.groupNumber = Tox.NUMBER;
        asm.peerId = senderKey.equals(Tox.A_KEY) ? Tox.A : Tox.B;
        asm.senderPubkey = senderKey;
        asm.lastChunkTs = System.currentTimeMillis() - 60_000L;
        asm.createdTs = asm.lastChunkTs - 60_000L;
        assemblies().put(Tox.NUMBER + ":" + m.msg_id_hash.toUpperCase(Locale.ROOT), asm);
        HelperGroup.notify_group_file_recv_progress_bytes(group, m.msg_id_hash, asm.bytesReceived, size);
        HelperGroup.arm_ngc_incoming_file_timeout(group, m.msg_id_hash);
        return m;
    }

    /** A member's file all of whose bytes are here, in a plain folder. */
    private GroupMessage wholeFile() throws Exception
    {
        final int n = GROUPS.incrementAndGet();
        final File whole = folder.newFile("notes" + n + ".pdf");
        final byte[] data = new byte[CHUNK + 1000];
        Arrays.fill(data, (byte) 7);
        Files.write(whole.toPath(), data);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x3E1F0L * 1_000_000L + n);
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = Tox.A_KEY;
        m.file_name = whole.getName();
        m.text = whole.getName();
        m.filename_fullpath = whole.getAbsolutePath();
        m.filesize = data.length;
        m.sent_timestamp = System.currentTimeMillis() - 10L * 60_000L;
        m.rcvd_timestamp = m.sent_timestamp + 500L;
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        files.add(m);
        assertTrue(HelperFiletransfer.isGroupMessageMediaReady(m, null));
        return m;
    }

    /** The BEGIN of the member's file, as its sender sends it. */
    static byte[] beginOf(final GroupMessage m)
    {
        return NgcGroupFileTransfer.beginOfV1(msgIdOf(m), m.file_name.getBytes(StandardCharsets.UTF_8), m.filesize,
                                              (int) LargeFileRules.chunks(m.filesize), 0L);
    }

    /** The STOP of a file, built here byte by byte (docs/LARGE-FILES.md section 3). */
    static byte[] stopOf(final GroupMessage m, final byte version)
    {
        final byte[] stop = new byte[40];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, version, 0x15}, 0, stop, 0, 8);
        System.arraycopy(msgIdOf(m), 0, stop, 8, 32);
        return stop;
    }

    /** The member stops the file: its STOP comes to us alone. */
    private static void stopFrom(final long peer, final GroupMessage m)
    {
        privatePacket(peer, stopOf(m, (byte) 0x01));
    }

    private static void privatePacket(final long peer, final byte[] packet)
    {
        MainActivity.android_tox_callback_group_custom_private_packet_cb_method(Tox.NUMBER, peer, packet,
                                                                                packet.length);
    }

    static byte[] msgIdOf(final GroupMessage m)
    {
        return HelperGeneric.hex_to_bytes(m.msg_id_hash);
    }

    /** The chunk of the file the packet carries, BEGIN for its BEGIN; null for any other packet. */
    static Integer chunkOf(final byte[] data, final GroupMessage m)
    {
        if (data.length < 40 || !Arrays.equals(Arrays.copyOfRange(data, 8, 40), msgIdOf(m)))
        {
            return null;
        }
        if (data[7] == NgcGroupFileTransfer.PKT_FILE_BEGIN)
        {
            return BEGIN;
        }
        if (data[7] == NgcGroupFileTransfer.PKT_FILE_CHUNK && data.length > NgcGroupFileTransfer.FILE_CHUNK_HEADER)
        {
            return ByteBuffer.wrap(data, 40, 4).getInt();
        }
        return null;
    }

    /** The BEGINs and chunks of the file that went to the member, in their order. */
    static List<Integer> wentTo(final long peer, final GroupMessage m)
    {
        final List<Integer> went = new ArrayList<>();
        for (final Tox.Sent sent : Tox.SENT)
        {
            final Integer chunk = (sent.peer == peer) ? chunkOf(sent.data, m) : null;
            if (chunk != null)
            {
                went.add(chunk);
            }
        }
        return went;
    }

    static List<Integer> upTo(final int last)
    {
        final List<Integer> all = new ArrayList<>();
        all.add(BEGIN);
        for (int i = 0; i <= last; i++)
        {
            all.add(i);
        }
        return all;
    }

    /** All that went is a STOP of the file to each of {@code peers}, once each, in the version given. */
    static void assertStopsTo(final GroupMessage m, final byte version, final long... peers)
    {
        final List<Long> to = new ArrayList<>();
        for (final Tox.Sent sent : Tox.SENT)
        {
            assertEquals("not a STOP: " + sent.data.length + " bytes", 40, sent.data.length);
            assertArrayEquals(stopOf(m, version), sent.data);
            to.add(sent.peer);
        }
        final List<Long> want = new ArrayList<>();
        for (final long peer : peers)
        {
            want.add(peer);
        }
        assertEquals(want, to);
    }

    /** Waits until no send of the file runs: its own send, a resend to a member or a serve. */
    private void awaitSendsOf(final GroupMessage m) throws Exception
    {
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (System.currentTimeMillis() < until
               && (NgcGroupFileTransfer.isOutgoingGoing(group, m.msg_id_hash)
                   || NgcGroupFileTransfer.servesTo(m, Tox.A) || NgcGroupFileTransfer.servesTo(m, Tox.B)))
        {
            Thread.sleep(20L);
        }
        assertFalse("a send of the file did not end", NgcGroupFileTransfer.isOutgoingGoing(group, m.msg_id_hash)
                                                     || NgcGroupFileTransfer.servesTo(m, Tox.A)
                                                     || NgcGroupFileTransfer.servesTo(m, Tox.B));
    }

    private void awaitServe(final GroupMessage m, final long peer) throws Exception
    {
        // Queued from the caller's thread: it is going or it went.
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (NgcGroupFileTransfer.servesTo(m, peer) && System.currentTimeMillis() < until)
        {
            Thread.sleep(20L);
        }
        assertFalse("its serve did not end", NgcGroupFileTransfer.servesTo(m, peer));
    }

    /** The round of the receive watchdog of the file that is armed, on this thread. */
    private void round(final GroupMessage m) throws Exception
    {
        final Runnable task = watchdogTasks().get(group.toLowerCase(Locale.ROOT) + "|"
                                                  + m.msg_id_hash.toLowerCase(Locale.ROOT));
        assertNotNull("its watchdog is armed", task);
        HelperGroup.disarm_ngc_incoming_file_timeout(group, m.msg_id_hash);
        task.run();
    }

    private String receiveKey(final GroupMessage m)
    {
        return group.toLowerCase(Locale.ROOT) + ":" + m.msg_id_hash.toLowerCase(Locale.ROOT);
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

    /** What the serve of a member's file reads: the name its author's signature covers, and no tail. */
    static final class SignedName implements GroupFileHolderServe.Device
    {
        private final byte[] name;

        SignedName(final byte[] name)
        {
            this.name = name;
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return null;
        }

        @Override
        public String memberKey(final long groupNumber, final long peerId)
        {
            return null;
        }

        @Override
        public String ourKey(final long groupNumber)
        {
            return null;
        }

        @Override
        public GroupMessage row(final String groupId, final String fileIdHex)
        {
            return null;
        }

        @Override
        public boolean whole(final GroupMessage row)
        {
            return true;
        }

        @Override
        public boolean deleted(final GroupMessage row)
        {
            return false;
        }

        @Override
        public boolean ends(final GroupMessage row)
        {
            return false;
        }

        @Override
        public boolean takes(final GroupMessage row)
        {
            return true;
        }

        @Override
        public byte[] signedName(final String groupId, final GroupMessage row)
        {
            return name;
        }

        @Override
        public byte[] tail(final String groupId, final GroupMessage row)
        {
            return new byte[0];
        }

        @Override
        public boolean hash(final GroupMessage row, final byte[] sha256, final GroupFileHolderServe.Hashed then)
        {
            return false;
        }

        @Override
        public void asAuthor(final long groupNumber, final long peerId, final byte[] request, final int length)
        {
        }

        @Override
        public void serve(final GroupMessage row, final long peerId, final boolean[] wanted)
        {
        }

        @Override
        public boolean serving(final GroupMessage row, final long peerId)
        {
            return false;
        }

        /** KHANDAQ (GRP-28, docs/NETWORK.md rule 74): a public group, where rule 7 weighs no first sight. */
        @Override
        public boolean privateGroup(final long groupNumber)
        {
            return false;
        }

        @Override
        public boolean visible(final String groupId)
        {
            return false;
        }

        @Override
        public long firstSeenMs(final String groupId, final String memberKey)
        {
            return 0L;
        }

        @Override
        public boolean banned(final String groupId, final String memberKey)
        {
            return false;
        }

        @Override
        public long privateRuleSince()
        {
            return 0L;
        }
    }

    /**
     * toxcore: group 12 of us and the members A and B, each online while in the group; it keeps every packet that goes
     * to a member and hands it to {@link #hook} on the sending thread.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final long NUMBER = 12L;
        static final long SELF = 0L;
        static final long A = 1L;
        static final long B = 2L;
        static final String SELF_KEY = "5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F";
        static final String A_KEY = "C0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0A";
        static final String B_KEY = "C0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0B";
        /** The author of a file a member's device holds, not in the group now. */
        static final String AUTHOR_KEY = "A07A07A0A07A07A0A07A07A0A07A07A0A07A07A0A07A07A0A07A07A0A07A07A0";
        static final List<Sent> SENT = new CopyOnWriteArrayList<>();
        private static volatile String chatId;
        static volatile boolean aIn;
        static volatile boolean bIn;
        static volatile Hook hook;

        interface Hook
        {
            void went(long peer, byte[] data);
        }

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
            aIn = true;
            bIn = true;
            hook = null;
            SENT.clear();
        }

        private static boolean in(final long group_number)
        {
            return chatId != null && group_number == NUMBER;
        }

        private static boolean member(final long group_number, final long peer_id)
        {
            return in(group_number) && (peer_id == SELF || (peer_id == A && aIn) || (peer_id == B && bIn));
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
            return in(group_number) ? 1L + (aIn ? 1L : 0L) + (bIn ? 1L : 0L) : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (!in(group_number))
            {
                return null;
            }
            final List<Long> peers = new ArrayList<>();
            peers.add(SELF);
            if (aIn)
            {
                peers.add(A);
            }
            if (bIn)
            {
                peers.add(B);
            }
            final long[] out = new long[peers.size()];
            for (int i = 0; i < out.length; i++)
            {
                out[i] = peers.get(i);
            }
            return out;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (!member(group_number, peer_id))
            {
                return null;
            }
            return (peer_id == SELF) ? SELF_KEY : (peer_id == A) ? A_KEY : B_KEY;
        }

        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key)
        {
            if (!in(group_number) || peer_public_key == null)
            {
                return -1L;
            }
            if (SELF_KEY.equalsIgnoreCase(peer_public_key))
            {
                return SELF;
            }
            if (aIn && A_KEY.equalsIgnoreCase(peer_public_key))
            {
                return A;
            }
            return (bIn && B_KEY.equalsIgnoreCase(peer_public_key)) ? B : -1L;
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
            if (!member(group_number, peer_id) || peer_id == SELF)
            {
                return -1;
            }
            final byte[] packet = Arrays.copyOf(data, data_length);
            SENT.add(new Sent(peer_id, packet));
            final Hook h = hook;
            if (h != null)
            {
                h.went(peer_id, packet);
            }
            return 1;
        }

        @Implementation
        protected static int tox_group_send_custom_packet(final long group_number, final int lossless,
                                                          final byte[] data, final int data_length)
        {
            return in(group_number) ? 1 : -1;
        }
    }
}
