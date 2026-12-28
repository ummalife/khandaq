package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.trifa.GroupFileStopToldTest.Tox;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.GroupFileStopToldTest.assertStopsTo;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.chunkOf;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.stopOf;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.upTo;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.wentTo;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-16, MED-18, docs/GROUP-SETTINGS.md section 8 rule 5, docs/LARGE-FILES.md section 5): Delete of a group
 * stops its files before the group is left, while its members can still hear it. A member's file that still comes
 * here stops as Cancel stops it, and the members that send it are told so alone (STOP), by the rule of Clear history:
 * one whose bytes come here, whatever its age (its assembly is open, a tap or its row of the history asked for it, it
 * was given up after a silence), and one that waits for a tap and came within the window a cleared history remembers.
 * An older one that waits tells nobody. A serve of a file here whole to a member, of the whole file or of the chunks
 * it asked for, ends before the file goes, and so does a send of ours, which waits for no member after it; its mark
 * goes, one of an earlier run and one of a file that neither goes nor waits too.
 *
 * <p>Against the stand-in toxcore of GroupFileStopToldTest: a group of us and two members, A and B, who take every
 * packet; the app's database in memory, the parts of the files in a plain folder. The group is deleted as its menu
 * deletes it (GroupListHolder.delete_group_now): left with a notice, after which toxcore keeps the group for a while
 * (GroupPendingLeaves), and its messages deleted on a thread of their own.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {Tox.class})
public class GroupDeleteStopTest
{
    private static final int CHUNK = NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
    /** What GroupFileStopToldTest.chunkOf gives for a BEGIN. */
    private static final int BEGIN = -1;
    private static final long WAIT_MS = 30_000L;
    /** A member's file of 40 MB, of version 1. */
    private static final long SIZE = 40_000_000L;
    /** Sent within the window of a cleared history (GroupMessageTombstones.CLEARED_WINDOW_MS), and past it. */
    private static final long RECENT_MS = 10L * 60_000L;
    private static final long OLD_MS = 5L * 60L * 60_000L;
    /** The send states live as long as the JVM, per group and file: each test has a group and files of its own. */
    private static final AtomicInteger IDS = new AtomicInteger();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private String group;
    private final List<GroupMessage> files = new ArrayList<>();
    private int appSelfConnection;
    private boolean appInternet;
    private int appDownloadMode;
    private boolean appPendingLoaded;
    private boolean appPendingLoadQueued;

    @Before
    public void setUp() throws Exception
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        appDownloadMode = MainActivity.PREF__attachment_download_mode;
        appPendingLoaded = field("pendingSendsLoaded").getBoolean(null);
        appPendingLoadQueued = ((AtomicBoolean) field("pendingSendsLoadQueued").get(null)).get();
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        MainActivity.PREF__attachment_download_mode = 2;
        GroupPendingLeaves.clear();
        group = String.format(Locale.ROOT, "%064x", 0xDE1E7L * 1000L + IDS.incrementAndGet());
        Tox.reset(group);
    }

    @After
    public void tearDown() throws Exception
    {
        Tox.hook = null;
        for (final GroupMessage m : files)
        {
            awaitSendsOf(m);
            HelperGroup.disarm_ngc_incoming_file_timeout(m.group_identifier, m.msg_id_hash);
            assemblies().values().removeIf(asm -> isAssemblyOf(asm, m));
            HelperGroup.clear_ngc_incoming_stopped(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_manual_download_requested(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_waits_for_tap(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_failed(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_progress(m.group_identifier, m.msg_id_hash);
        }
        settle();
        field("pendingSendsLoaded").setBoolean(null, appPendingLoaded);
        ((AtomicBoolean) field("pendingSendsLoadQueued").get(null)).set(appPendingLoadQueued);
        GroupPendingLeaves.clear();
        GroupFileHolderServe.useForTest(null);
        MainActivity.PREF__attachment_download_mode = appDownloadMode;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    // ---- a member's file whose bytes come here ----

    @Test
    public void a_file_that_comes_stops_before_the_group_is_left_and_its_sender_hears_it_once() throws Exception
    {
        final GroupMessage theirs = comingFile(group, Tox.A_KEY, OLD_MS, Tox.NUMBER);
        final File part = new File(theirs.filename_fullpath);
        assertTrue(part.isFile());
        // Whether the group was left already, as each packet went.
        final List<Boolean> leftThen = new CopyOnWriteArrayList<>();
        Tox.hook = (peer, data) -> leftThen.add(GroupPendingLeaves.holdsChatId(group));
        deleteTheGroup();
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        assertEquals("the STOP went once the group was left", Collections.singletonList(false), leftThen);
        assertTrue("the group is not left", GroupPendingLeaves.holdsChatId(group));
        assertFalse("its assembly is kept", hasAssembly(theirs));
        assertFalse("its part is kept", part.exists());
    }

    @Test
    public void a_row_of_the_history_tells_its_author_and_the_member_its_bytes_come_from() throws Exception
    {
        final GroupMessage theirs = comingFile(group, Tox.B_KEY, RECENT_MS, Tox.NUMBER);
        deleteTheGroup();
        assertStopsTo(theirs, (byte) 0x01, Tox.A, Tox.B);
    }

    @Test
    public void an_older_file_a_tap_or_its_row_asked_for_or_given_up_stops_and_its_sender_hears_it()
            throws Exception
    {
        // Nothing of them is here and no assembly of them is open: their bytes come here as a tap asked for one, its
        // row of the history for another (GRP-28), and the third was given up after a minute of its sender's silence.
        final GroupMessage tapped = olderFile();
        HelperGroup.mark_ngc_manual_download_requested(group, tapped.msg_id_hash);
        final GroupMessage asked = olderFile();
        HelperGroup.mark_ngc_asked_here(group, asked.msg_id_hash);
        final GroupMessage givenUp = olderFile();
        final String silent = group + ":" + givenUp.msg_id_hash.toLowerCase(Locale.ROOT);
        nacks().silentRound(silent, 1_000L);
        assertTrue(nacks().silentRound(silent, 1_000L + NgcFileNackBudget.SILENCE_LIMIT_MS));
        assertTrue(NgcGroupFileTransfer.hasGivenUpReceive(group, givenUp.msg_id_hash));
        deleteTheGroup();
        assertStoppedToA(Arrays.asList(tapped, asked, givenUp));
    }

    @Test
    public void with_nobody_to_tell_the_file_stops_here_all_the_same() throws Exception
    {
        Tox.aIn = false;
        Tox.bIn = false;
        final GroupMessage theirs = comingFile(group, Tox.A_KEY, OLD_MS, Tox.NUMBER);
        final File part = new File(theirs.filename_fullpath);
        deleteTheGroup();
        assertTrue("told: " + Tox.SENT.size(), Tox.SENT.isEmpty());
        assertFalse("its assembly is kept", hasAssembly(theirs));
        assertFalse("its part is kept", part.exists());
    }

    // ---- a member's file that waits for a tap ----

    @Test
    public void a_file_that_waits_for_a_tap_within_the_window_is_stopped() throws Exception
    {
        final GroupMessage waits = waitingFile(group, RECENT_MS, true);
        deleteTheGroup();
        assertStopsTo(waits, (byte) 0x01, Tox.A);
    }

    @Test
    public void an_older_file_that_waits_for_a_tap_tells_nobody() throws Exception
    {
        waitingFile(group, OLD_MS, true);
        deleteTheGroup();
        assertTrue("told: " + Tox.SENT.size(), Tox.SENT.isEmpty());
    }

    @Test
    public void in_the_community_older_files_that_wait_for_a_tap_tell_nobody_at_once() throws Exception
    {
        // Every file of a member waits for a tap there: a delete would tell their senders all at once.
        group = KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT);
        Tox.reset(group);
        for (int i = 0; i < 40; i++)
        {
            waitingFile(group, OLD_MS + i * 60_000L, false);
        }
        deleteTheGroup();
        assertTrue("told at once: " + Tox.SENT.size(), Tox.SENT.isEmpty());
    }

    // ---- what tells nothing ----

    @Test
    public void a_file_here_whole_tells_nothing() throws Exception
    {
        wholeFile(RECENT_MS);
        deleteTheGroup();
        assertTrue("a file here whole told its sender: " + Tox.SENT.size(), Tox.SENT.isEmpty());
    }

    @Test
    public void a_file_stopped_here_before_is_not_told_again() throws Exception
    {
        final GroupMessage theirs = comingFile(group, Tox.A_KEY, RECENT_MS, Tox.NUMBER);
        HelperGroup.stop_ngc_incoming_file(theirs);
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        Tox.SENT.clear();
        // Its part is at its place again: with none, the app's file store would be asked, and it is not loaded here.
        Files.write(new File(theirs.filename_fullpath).toPath(), "the first chunks".getBytes(StandardCharsets.UTF_8));
        deleteTheGroup();
        assertTrue("told again: " + Tox.SENT.size(), Tox.SENT.isEmpty());
    }

    @Test
    public void the_files_of_another_group_are_left_as_they_are() throws Exception
    {
        final String other = String.format(Locale.ROOT, "%064x", 0x07E4L * 1000L + IDS.incrementAndGet());
        final GroupMessage theirs = comingFile(other, Tox.A_KEY, RECENT_MS, Tox.NUMBER + 1L);
        deleteTheGroup();
        assertFalse("stopped", HelperGroup.is_ngc_incoming_stopped(other, theirs.msg_id_hash));
        assertTrue("its assembly went", hasAssembly(theirs));
        assertNotNull("its row went", HelperGroup.find_group_message_by_msg_id_hash(other, theirs.msg_id_hash));
    }

    // ---- ours, and a serve of a file here whole ----

    @Test
    public void our_send_stops_at_the_delete_and_waits_for_no_member_after_it() throws Exception
    {
        final GroupMessage ours = ours(12);
        final CountDownLatch atChunk3 = new CountDownLatch(1);
        final CountDownLatch goOn = new CountDownLatch(1);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && Integer.valueOf(3).equals(chunkOf(data, ours)))
            {
                atChunk3.countDown();
                await(goOn);
                // It is still on its way for a while once the delete has stopped it.
                NgcGroupFileTransfer.sleepQuietly(1_000L);
            }
        };
        // As Send sends it (HelperGroup.send_group_file): ours to send until it went whole, across a restart too.
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        assertTrue("the send did not come to chunk 3", atChunk3.await(WAIT_MS, TimeUnit.MILLISECONDS));
        deleteNow();
        goOn.countDown();
        awaitDeleted();
        assertFalse("our send still goes after its file went",
                    NgcGroupFileTransfer.isOutgoingGoing(group, ours.msg_id_hash));
        awaitSendsOf(ours);
        settle();
        assertEquals("went to A after the delete", upTo(3), wentTo(Tox.A, ours));
        assertEquals("went to B after the delete", upTo(3), wentTo(Tox.B, ours));
        assertFalse("it waits for a member", NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertFalse("it is pending", NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash));
        assertNull("its mark is kept", HelperGeneric.get_g_opts(pendingMark(ours)));
        for (final Tox.Sent sent : Tox.SENT)
        {
            assertFalse("a STOP went", (sent.data.length == 40) && (sent.data[7] == 0x15));
        }
    }

    @Test
    public void our_file_that_waits_for_a_member_waits_no_more_and_its_mark_goes() throws Exception
    {
        final GroupMessage ours = ours(3);
        // Where NgcGroupFileTransfer.waitForMember leaves it: pending, and waiting for a member.
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        ((NgcOutgoingFileWaits) field("WAITS").get(null)).add(group, ours.msg_id_hash);
        settle();
        assertTrue(NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertNotNull(HelperGeneric.get_g_opts(pendingMark(ours)));
        deleteTheGroup();
        settle();
        assertFalse("it waits for a member", NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertFalse("it is pending", NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash));
        assertNull("its mark is kept", HelperGeneric.get_g_opts(pendingMark(ours)));
    }

    @Test
    public void the_mark_our_file_kept_in_an_earlier_run_goes_too() throws Exception
    {
        final GroupMessage ours = ours(3);
        // An earlier run of the app left the mark; this run has not read the marks yet.
        HelperGeneric.set_g_opts(pendingMark(ours), "1");
        field("pendingSendsLoaded").setBoolean(null, false);
        ((AtomicBoolean) field("pendingSendsLoadQueued").get(null)).set(false);
        deleteTheGroup();
        settle();
        assertNull("its mark is kept", HelperGeneric.get_g_opts(pendingMark(ours)));
        // The first look at the state of a file reads the marks: it does not come back to wait for a member.
        NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash);
        settle();
        assertFalse("it waits for a member", NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
    }

    @Test
    public void a_serve_of_a_file_here_whole_ends_before_the_file_goes_and_sends_nothing_after_it() throws Exception
    {
        final GroupMessage held = heldFile(6);
        GroupFileHolderServe.useForTest(
                new GroupFileStopToldTest.SignedName("report.pdf".getBytes(StandardCharsets.UTF_8)));
        final CountDownLatch atChunk2 = new CountDownLatch(1);
        final CountDownLatch goOn = new CountDownLatch(1);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && Integer.valueOf(2).equals(chunkOf(data, held)))
            {
                atChunk2.countDown();
                await(goOn);
                // It is still on its way for a while once the delete has stopped it.
                NgcGroupFileTransfer.sleepQuietly(1_000L);
            }
        };
        NgcGroupFileTransfer.serveTheirFile(held, Tox.A, null);
        assertTrue("the serve did not come to chunk 2", atChunk2.await(WAIT_MS, TimeUnit.MILLISECONDS));
        deleteNow();
        // The delete stops the serve before the group is left; without that, the serve goes on in 5 s.
        waitUntil(() -> HelperGroup.is_ngc_send_cancelled(group, held.msg_id_hash), 5_000L);
        goOn.countDown();
        awaitDeleted();
        assertFalse("its serve still goes after its file went", NgcGroupFileTransfer.servesTo(held, Tox.A));
        awaitServe(held, Tox.A);
        assertEquals("went after the delete", Arrays.asList(BEGIN, 0, 1, 2), wentTo(Tox.A, held));
    }

    @Test
    public void our_file_that_neither_goes_nor_waits_keeps_no_mark_either() throws Exception
    {
        final GroupMessage ours = ours(3);
        // Pending alone, as a send that failed here leaves it (said not sent, for Send again), or one that waits for
        // the members of its group to settle before it goes (GroupResendSettle).
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        settle();
        assertNotNull(HelperGeneric.get_g_opts(pendingMark(ours)));
        assertFalse(NgcGroupFileTransfer.isOutgoingGoing(group, ours.msg_id_hash));
        assertFalse(NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        deleteTheGroup();
        settle();
        assertFalse("it is pending", NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash));
        assertNull("its mark is kept", HelperGeneric.get_g_opts(pendingMark(ours)));
    }

    @Test
    public void a_serve_of_the_chunks_a_member_asked_for_ends_before_the_file_goes_too() throws Exception
    {
        final GroupMessage held = heldFile(6);
        GroupFileHolderServe.useForTest(
                new GroupFileStopToldTest.SignedName("report.pdf".getBytes(StandardCharsets.UTF_8)));
        final CountDownLatch atChunk2 = new CountDownLatch(1);
        final CountDownLatch goOn = new CountDownLatch(1);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && Integer.valueOf(2).equals(chunkOf(data, held)))
            {
                atChunk2.countDown();
                await(goOn);
                NgcGroupFileTransfer.sleepQuietly(1_000L);
            }
        };
        // A's request for what it misses: every chunk but the first.
        NgcGroupFileTransfer.serveTheirFile(held, Tox.A, new boolean[]{false, true, true, true, true, true});
        assertTrue("the serve did not come to chunk 2", atChunk2.await(WAIT_MS, TimeUnit.MILLISECONDS));
        deleteNow();
        waitUntil(() -> HelperGroup.is_ngc_send_cancelled(group, held.msg_id_hash), 5_000L);
        goOn.countDown();
        awaitDeleted();
        assertFalse("its serve still goes after its file went", NgcGroupFileTransfer.servesTo(held, Tox.A));
        awaitServe(held, Tox.A);
        assertEquals("went after the delete", Arrays.asList(BEGIN, 1, 2), wentTo(Tox.A, held));
    }

    // ---- helpers ----

    /** The group deleted as its menu deletes it, and its messages with it. */
    private void deleteTheGroup() throws Exception
    {
        deleteNow();
        awaitDeleted();
    }

    /** Delete in the menu of the group's row, on the thread the menu runs on. */
    private void deleteNow()
    {
        final GroupDB row = new GroupDB();
        row.group_identifier = group;
        GroupListHolder.delete_group_now(row);
    }

    /** Waits until the thread of the delete deleted the group's messages, which it does last. */
    private void awaitDeleted() throws Exception
    {
        assertTrue("its messages are still there", waitUntil(
                () -> TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group).toList().isEmpty(),
                WAIT_MS));
    }

    /**
     * A member's file of the group {@code groupId}, sent {@code agoMs} ago by A, that comes from {@code senderKey}
     * (A, or B that serves its row of the history), half of it here: its row, its assembly in memory (in the group of
     * that number) and its part in a plain folder.
     */
    private GroupMessage comingFile(final String groupId, final String senderKey, final long agoMs,
                                    final long groupNumber) throws Exception
    {
        final int n = IDS.incrementAndGet();
        final File part = folder.newFile("lecture" + n + ".mp4");
        Files.write(part.toPath(), "the first chunks".getBytes(StandardCharsets.UTF_8));
        final GroupMessage m = memberFile(groupId, String.format(Locale.ROOT, "%064X", 0xC0E1L * 1_000_000L + n),
                                          part.getName(), part.getAbsolutePath(), SIZE, agoMs);

        final int chunks = (int) LargeFileRules.chunks(SIZE);
        final int here = chunks / 2;
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.displayFilename = m.file_name;
        asm.filename = m.file_name;
        asm.totalSize = SIZE;
        asm.totalChunks = chunks;
        asm.chunkPayload = CHUNK;
        asm.outPath = part.getAbsolutePath();
        asm.received = new boolean[chunks];
        Arrays.fill(asm.received, 0, here, true);
        asm.receivedCount = here;
        asm.bytesReceived = (long) here * CHUNK;
        asm.msgId = HelperGeneric.hex_to_bytes(m.msg_id_hash);
        asm.groupId = groupId;
        asm.groupNumber = groupNumber;
        asm.peerId = senderKey.equals(Tox.A_KEY) ? Tox.A : Tox.B;
        asm.senderPubkey = senderKey;
        asm.lastChunkTs = System.currentTimeMillis() - 60_000L;
        asm.createdTs = asm.lastChunkTs - 60_000L;
        assemblies().put(groupNumber + ":" + m.msg_id_hash.toUpperCase(Locale.ROOT), asm);
        HelperGroup.notify_group_file_recv_progress_bytes(groupId, m.msg_id_hash, asm.bytesReceived, SIZE);
        HelperGroup.arm_ngc_incoming_file_timeout(groupId, m.msg_id_hash);
        return m;
    }

    /**
     * A member's file A sent {@code agoMs} ago, nothing of it here: its row. {@code itsRowWaits}: its row waits for a
     * tap by itself, as a row of the history may (GRP-28); else only where every file does, in Khandaq Community.
     */
    private GroupMessage waitingFile(final String groupId, final long agoMs, final boolean itsRowWaits)
    {
        final int n = IDS.incrementAndGet();
        final GroupMessage m = memberFile(groupId, String.format(Locale.ROOT, "%064X", 0x7A9L * 1_000_000L + n),
                                          "talk" + n + ".mp4", "", SIZE, agoMs);
        if (itsRowWaits)
        {
            HelperGroup.mark_ngc_waits_for_tap(groupId, m.msg_id_hash);
        }
        assertFalse(HelperGroup.ngc_incoming_download_allowed(m));
        return m;
    }

    /** A member's file A sent past the window, nothing of it here and no assembly of it open: its row. */
    private GroupMessage olderFile()
    {
        final int n = IDS.incrementAndGet();
        return memberFile(group, String.format(Locale.ROOT, "%064X", 0xA5CL * 1_000_000L + n), "talk" + n + ".mp4", "",
                          SIZE, OLD_MS);
    }

    /** A member's file A sent {@code agoMs} ago, all of it here in a plain folder. */
    private GroupMessage wholeFile(final long agoMs) throws Exception
    {
        final int n = IDS.incrementAndGet();
        final File whole = folder.newFile("notes" + n + ".pdf");
        final byte[] data = new byte[CHUNK + 1000];
        Arrays.fill(data, (byte) 7);
        Files.write(whole.toPath(), data);
        final GroupMessage m = memberFile(group, String.format(Locale.ROOT, "%064X", 0x3E1L * 1_000_000L + n),
                                          whole.getName(), whole.getAbsolutePath(), data.length, agoMs);
        assertTrue(HelperFiletransfer.isGroupMessageMediaReady(m, null));
        return m;
    }

    /** A file of an author not in the group now that this device holds whole, of {@code chunks} chunks. */
    private GroupMessage heldFile(final int chunks) throws Exception
    {
        final int n = IDS.incrementAndGet();
        final File bytes = folder.newFile("report" + n + ".pdf");
        final byte[] data = new byte[(chunks - 1) * CHUNK + 1000];
        for (int i = 0; i < data.length; i++)
        {
            data[i] = (byte) (i * 31 + n);
        }
        Files.write(bytes.toPath(), data);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x4E1DL * 1_000_000L + n);
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = Tox.AUTHOR_KEY;
        m.file_sig_ts = 1_797_327_000L;
        m.file_name = bytes.getName();
        m.text = bytes.getName();
        m.filename_fullpath = bytes.getAbsolutePath();
        m.filesize = data.length;
        m.sent_timestamp = System.currentTimeMillis() - RECENT_MS;
        m.rcvd_timestamp = m.sent_timestamp + 500L;
        m.message_id_tox = "";
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertEquals(chunks, LargeFileRules.chunks(m.filesize));
        assertTrue(HelperFiletransfer.isGroupMessageMediaReady(m, null));
        files.add(m);
        return m;
    }

    /** Our file of {@code chunks} chunks into the group, its last chunk short, its row written as a send writes it. */
    private GroupMessage ours(final int chunks) throws Exception
    {
        final int n = IDS.incrementAndGet();
        final File bytes = folder.newFile("survey" + n + ".bin");
        final byte[] data = new byte[(chunks - 1) * CHUNK + 1000];
        for (int i = 0; i < data.length; i++)
        {
            data[i] = (byte) (i * 31 + n);
        }
        Files.write(bytes.toPath(), data);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x5E1DL * 1_000_000L + n);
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

    /** The row of a member's file A sent {@code agoMs} ago. */
    private GroupMessage memberFile(final String groupId, final String msgIdHash, final String name, final String path,
                                    final long size, final long agoMs)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.msg_id_hash = msgIdHash;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = Tox.A_KEY;
        m.file_name = name;
        m.text = name;
        m.filename_fullpath = path;
        m.filesize = size;
        m.sent_timestamp = System.currentTimeMillis() - agoMs;
        m.rcvd_timestamp = m.sent_timestamp + 500L;
        m.message_id_tox = "";
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        files.add(m);
        return m;
    }

    /** The key of the mark that keeps our file pending across a restart (NgcGroupFileTransfer.PENDING_SEND_PREFIX). */
    private static String pendingMark(final GroupMessage m)
    {
        return "kqngcsend_" + m.group_identifier.toLowerCase(Locale.ROOT) + "|"
               + m.msg_id_hash.toLowerCase(Locale.ROOT);
    }

    /** Each file of {@code told}, in its order, was said stopped to A, and nothing else went. */
    private static void assertStoppedToA(final List<GroupMessage> told)
    {
        assertEquals("packets: " + Tox.SENT.size(), told.size(), Tox.SENT.size());
        for (int i = 0; i < told.size(); i++)
        {
            assertEquals(Tox.A, Tox.SENT.get(i).peer);
            assertArrayEquals("not the STOP of file " + i, stopOf(told.get(i), (byte) 0x01), Tox.SENT.get(i).data);
        }
    }

    private static boolean hasAssembly(final GroupMessage m) throws Exception
    {
        for (final NgcGroupFileTransfer.IncomingAssembly asm : assemblies().values())
        {
            if (isAssemblyOf(asm, m))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean isAssemblyOf(final NgcGroupFileTransfer.IncomingAssembly asm, final GroupMessage m)
    {
        return (asm.groupId != null) && (asm.msgId != null) && asm.groupId.equalsIgnoreCase(m.group_identifier)
               && Arrays.equals(asm.msgId, HelperGeneric.hex_to_bytes(m.msg_id_hash));
    }

    /** Waits until no send of the file runs: its own send, a resend to a member or a serve. */
    private void awaitSendsOf(final GroupMessage m) throws Exception
    {
        waitUntil(() -> !going(m), WAIT_MS);
        assertFalse("a send of the file did not end", going(m));
    }

    private boolean going(final GroupMessage m)
    {
        return NgcGroupFileTransfer.isOutgoingGoing(m.group_identifier, m.msg_id_hash)
               || NgcGroupFileTransfer.servesTo(m, Tox.A) || NgcGroupFileTransfer.servesTo(m, Tox.B);
    }

    private static void awaitServe(final GroupMessage m, final long peer) throws Exception
    {
        waitUntil(() -> !NgcGroupFileTransfer.servesTo(m, peer), WAIT_MS);
        assertFalse("its serve did not end", NgcGroupFileTransfer.servesTo(m, peer));
    }

    /** On a sending thread: waits for the test to let it go on. */
    private static void await(final CountDownLatch latch)
    {
        try
        {
            latch.await(WAIT_MS, TimeUnit.MILLISECONDS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    /** Whether {@code what} came true within {@code ms}. */
    private static boolean waitUntil(final BooleanSupplier what, final long ms) throws Exception
    {
        final long until = System.currentTimeMillis() + ms;
        while (!what.getAsBoolean())
        {
            if (System.currentTimeMillis() >= until)
            {
                return false;
            }
            Thread.sleep(20L);
        }
        return true;
    }

    /** Waits for the state work of the sends queued so far, and for what that work queued in its turn. */
    private static void settle() throws Exception
    {
        for (int i = 0; i < 2; i++)
        {
            ((ExecutorService) field("STATE_EXECUTOR").get(null)).submit(() -> { }).get(10L, TimeUnit.SECONDS);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, NgcGroupFileTransfer.IncomingAssembly> assemblies() throws Exception
    {
        return (Map<String, NgcGroupFileTransfer.IncomingAssembly>) field("assemblies").get(null);
    }

    private static NgcFileNackBudget nacks() throws Exception
    {
        return (NgcFileNackBudget) field("NACKS").get(null);
    }

    /** A field of NgcGroupFileTransfer, open to the test. */
    private static Field field(final String name) throws Exception
    {
        final Field f = NgcGroupFileTransfer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
