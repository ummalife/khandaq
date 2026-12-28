package com.zoffcc.applications.trifa;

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
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.GroupFileStopToldTest.assertStopsTo;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.chunkOf;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.upTo;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.wentTo;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-16, MED-18, docs/GROUP-SETTINGS.md section 8 rules 2 to 4, docs/LARGE-FILES.md section 5): Leave the
 * group stops its files before the group is left, while its members can still hear us, and their rows stay with its
 * history (rule 2). A member's file that still comes here stops as Cancel stops it, and the members that send it are
 * told so alone (STOP), by the rule of Delete: one whose bytes come here, whatever its age, and one that waits for a
 * tap and came within the window a cleared history remembers; an older one that waits stays as it was. A send of ours
 * stops as its Cancel stops it: said not sent, with Send again, and its mark goes, one of an earlier run too; a file of
 * ours sent whole stays sent. A serve of a file here to a member stops, and goes again once the group lets us in again
 * in that run (rule 4). Leave and delete the history (rule 3) tells the senders so before the group is left too, and
 * its delete does not look at the files again. A leave the moderation makes (we were removed or banned) is not one.
 *
 * <p>Against the stand-in toxcore of GroupFileStopToldTest, as GroupDeleteStopTest: a group of us and two members, A
 * and B, who take every packet; the app's database in memory, the parts of the files in a plain folder. The group is
 * left as the question of leaving leaves it (GroupListHolder.take_leave_step): with a notice, after which toxcore keeps
 * the group for a while (GroupPendingLeaves).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {Tox.class})
public class GroupLeaveStopTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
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
        group = String.format(Locale.ROOT, "%064x", 0x1EA7EL * 1000L + IDS.incrementAndGet());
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

    // ---- a member's file ----

    @Test
    public void a_file_that_comes_stops_before_the_group_is_left_and_its_row_stays() throws Exception
    {
        final GroupMessage theirs = comingFile(group, Tox.A_KEY, OLD_MS, Tox.NUMBER);
        final File part = new File(theirs.filename_fullpath);
        assertTrue(part.isFile());
        // Whether the group was left already, as each packet went.
        final List<Boolean> leftThen = new CopyOnWriteArrayList<>();
        Tox.hook = (peer, data) -> leftThen.add(GroupPendingLeaves.holdsChatId(group));
        leave(GroupLeaveSteps.Choice.KEEP);
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        assertEquals("the STOP went once the group was left", Collections.singletonList(false), leftThen);
        assertTrue("the group is not left", GroupPendingLeaves.holdsChatId(group));
        assertFalse("its assembly is kept", hasAssembly(theirs));
        assertFalse("its part is kept", part.exists());
        assertTrue("it is not said stopped", HelperGroup.is_ngc_incoming_stopped(group, theirs.msg_id_hash));
        assertNotNull("its row went", HelperGroup.find_group_message_by_msg_id_hash(group, theirs.msg_id_hash));
    }

    @Test
    public void a_file_that_waits_for_a_tap_within_the_window_stops_and_its_row_stays() throws Exception
    {
        final GroupMessage waits = waitingFile(group, RECENT_MS);
        leave(GroupLeaveSteps.Choice.KEEP);
        assertStopsTo(waits, (byte) 0x01, Tox.A);
        assertTrue("it is not said stopped", HelperGroup.is_ngc_incoming_stopped(group, waits.msg_id_hash));
        assertNotNull("its row went", HelperGroup.find_group_message_by_msg_id_hash(group, waits.msg_id_hash));
    }

    @Test
    public void an_older_file_that_waits_for_a_tap_stays_as_it_was_and_tells_nobody() throws Exception
    {
        final GroupMessage waits = waitingFile(group, OLD_MS);
        leave(GroupLeaveSteps.Choice.KEEP);
        assertTrue("told: " + Tox.SENT.size(), Tox.SENT.isEmpty());
        assertFalse("it is said stopped", HelperGroup.is_ngc_incoming_stopped(group, waits.msg_id_hash));
        assertTrue("it waits for a tap no more", HelperGroup.is_ngc_waits_for_tap(group, waits.msg_id_hash));
        assertNotNull("its row went", HelperGroup.find_group_message_by_msg_id_hash(group, waits.msg_id_hash));
    }

    @Test
    public void the_files_of_another_group_are_left_as_they_are() throws Exception
    {
        final String other = String.format(Locale.ROOT, "%064x", 0x07E5L * 1000L + IDS.incrementAndGet());
        final GroupMessage theirs = comingFile(other, Tox.A_KEY, RECENT_MS, Tox.NUMBER + 1L);
        leave(GroupLeaveSteps.Choice.KEEP);
        assertTrue("told: " + Tox.SENT.size(), Tox.SENT.isEmpty());
        assertFalse("stopped", HelperGroup.is_ngc_incoming_stopped(other, theirs.msg_id_hash));
        assertTrue("its assembly went", hasAssembly(theirs));
    }

    @Test
    public void a_leave_the_moderation_makes_leaves_the_files_as_they_are() throws Exception
    {
        // Removed or banned, we are in the group no more (docs/GROUP-MODERATION.md rules 39 to 41): its leave is no
        // Leave of the person, and stops no file here (GroupModeration's leave, GroupListHolder.leave_group).
        final GroupMessage theirs = comingFile(group, Tox.A_KEY, RECENT_MS, Tox.NUMBER);
        GroupListHolder.leave_group(group);
        assertTrue("told: " + Tox.SENT.size(), Tox.SENT.isEmpty());
        assertFalse("stopped", HelperGroup.is_ngc_incoming_stopped(group, theirs.msg_id_hash));
        assertTrue("its assembly went", hasAssembly(theirs));
    }

    // ---- ours ----

    @Test
    public void our_send_stops_at_the_leave_and_its_row_says_it_was_not_sent() throws Exception
    {
        final GroupMessage ours = ours(12);
        final CountDownLatch atChunk3 = new CountDownLatch(1);
        final CountDownLatch goOn = new CountDownLatch(1);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && Integer.valueOf(3).equals(chunkOf(data, ours)))
            {
                atChunk3.countDown();
                await(goOn);
            }
        };
        // As Send sends it (HelperGroup.send_group_file): ours to send until it went whole, across a restart too.
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        assertTrue("the send did not come to chunk 3", atChunk3.await(WAIT_MS, TimeUnit.MILLISECONDS));
        // The thread of the send states busy meanwhile (the database work of the sends): the send stops at the leave
        // all the same, not once that thread comes to it.
        final CountDownLatch stateGoesOn = new CountDownLatch(1);
        ((ExecutorService) field("STATE_EXECUTOR").get(null)).execute(() -> await(stateGoesOn));
        try
        {
            leave(GroupLeaveSteps.Choice.KEEP);
            goOn.countDown();
            awaitSendsOf(ours);
        }
        finally
        {
            stateGoesOn.countDown();
        }
        settle();
        assertEquals("went to A after the leave", upTo(3), wentTo(Tox.A, ours));
        assertEquals("went to B after the leave", upTo(3), wentTo(Tox.B, ours));
        assertTrue("it is not said not sent", HelperGroup.is_ngc_send_cancelled_by_user(group, ours.msg_id_hash));
        assertEquals(ChatTransferProgressHelper.Phase.FAILED,
                     ChatTransferProgressHelper.outgoingGroupPhase(group, ours.msg_id_hash));
        assertFalse("it waits for a member", NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertFalse("it is pending", NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash));
        assertNull("its mark is kept", HelperGeneric.get_g_opts(pendingMark(ours)));
        assertNotNull("its row went", HelperGroup.find_group_message_by_msg_id_hash(group, ours.msg_id_hash));
    }

    @Test
    public void our_file_that_waits_for_a_member_is_said_not_sent_and_its_mark_goes() throws Exception
    {
        final GroupMessage ours = ours(3);
        // Where NgcGroupFileTransfer.waitForMember leaves it: pending, and waiting for a member.
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        ((NgcOutgoingFileWaits) field("WAITS").get(null)).add(group, ours.msg_id_hash);
        settle();
        assertTrue(NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        leave(GroupLeaveSteps.Choice.KEEP);
        settle();
        assertFalse("it waits for a member", NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertFalse("it is pending", NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash));
        assertNull("its mark is kept", HelperGeneric.get_g_opts(pendingMark(ours)));
        assertTrue("it is not said not sent", HelperGroup.is_ngc_send_cancelled_by_user(group, ours.msg_id_hash));
    }

    @Test
    public void the_mark_our_file_kept_in_an_earlier_run_goes_and_the_file_is_said_not_sent() throws Exception
    {
        final GroupMessage ours = ours(3);
        // An earlier run of the app left the mark; this run has not read the marks yet.
        HelperGeneric.set_g_opts(pendingMark(ours), "1");
        field("pendingSendsLoaded").setBoolean(null, false);
        ((AtomicBoolean) field("pendingSendsLoadQueued").get(null)).set(false);
        leave(GroupLeaveSteps.Choice.KEEP);
        settle();
        assertNull("its mark is kept", HelperGeneric.get_g_opts(pendingMark(ours)));
        assertTrue("it is not said not sent", HelperGroup.is_ngc_send_cancelled_by_user(group, ours.msg_id_hash));
        // The first look at the state of a file reads the marks: it does not come back to wait for a member.
        NgcGroupFileTransfer.isOutgoingPending(group, ours.msg_id_hash);
        settle();
        assertFalse("it waits for a member", NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
    }

    @Test
    public void our_file_sent_whole_stays_sent_as_its_serve_stops_at_the_leave() throws Exception
    {
        final GroupMessage ours = ours(6);
        final CountDownLatch atChunk2 = new CountDownLatch(1);
        final CountDownLatch goOn = new CountDownLatch(1);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.A && Integer.valueOf(2).equals(chunkOf(data, ours)))
            {
                atChunk2.countDown();
                await(goOn);
            }
        };
        // A asks for it whole after it went: a serve to A, with no send of ours running or pending.
        NgcGroupFileTransfer.sendGroupFileChunked(ours, Tox.A);
        assertTrue("the serve did not come to chunk 2", atChunk2.await(WAIT_MS, TimeUnit.MILLISECONDS));
        leave(GroupLeaveSteps.Choice.KEEP);
        goOn.countDown();
        awaitServe(ours, Tox.A);
        settle();
        assertEquals("went after the leave", Arrays.asList(BEGIN, 0, 1, 2), wentTo(Tox.A, ours));
        assertFalse("it is said not sent", HelperGroup.is_ngc_send_cancelled_by_user(group, ours.msg_id_hash));
        assertEquals(ChatTransferProgressHelper.Phase.COMPLETE,
                     ChatTransferProgressHelper.outgoingGroupPhase(group, ours.msg_id_hash));
    }

    // ---- a serve of a file here ----

    @Test
    public void a_serve_of_a_file_here_stops_at_the_leave_and_goes_again_once_the_group_lets_us_in_again()
            throws Exception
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
            }
        };
        NgcGroupFileTransfer.serveTheirFile(held, Tox.A, null);
        assertTrue("the serve did not come to chunk 2", atChunk2.await(WAIT_MS, TimeUnit.MILLISECONDS));
        leave(GroupLeaveSteps.Choice.KEEP);
        goOn.countDown();
        awaitServe(held, Tox.A);
        assertEquals("went after the leave", Arrays.asList(BEGIN, 0, 1, 2), wentTo(Tox.A, held));
        assertTrue("its file went", new File(held.filename_fullpath).isFile());
        // Joined again in this run (rule 4): the group lets us in, and A asks for the file again.
        Tox.hook = null;
        Tox.SENT.clear();
        GroupPendingLeaves.clear();
        HelperGroup.on_group_let_us_in(group);
        NgcGroupFileTransfer.serveTheirFile(held, Tox.A, null);
        awaitServe(held, Tox.A);
        assertEquals("went once the group let us in again", Arrays.asList(BEGIN, 0, 1, 2, 3, 4, 5),
                     wentTo(Tox.A, held));
    }

    // ---- Leave and delete the history ----

    @Test
    public void leave_and_delete_the_history_tells_the_senders_before_the_group_is_left() throws Exception
    {
        final GroupMessage theirs = comingFile(group, Tox.B_KEY, RECENT_MS, Tox.NUMBER);
        final List<Boolean> leftThen = new CopyOnWriteArrayList<>();
        Tox.hook = (peer, data) -> leftThen.add(GroupPendingLeaves.holdsChatId(group));
        leave(GroupLeaveSteps.Choice.DELETE);
        awaitDeleted();
        assertStopsTo(theirs, (byte) 0x01, Tox.A, Tox.B);
        assertEquals("a STOP went once the group was left", Arrays.asList(false, false), leftThen);
    }

    @Test
    public void leave_and_delete_the_history_does_not_look_at_the_files_again_as_the_group_goes()
    {
        // The leave stopped them: the delete right after it reads none of their rows again (GroupListHolder).
        final String holder = ChatPinsTest.read(JAVA + "GroupListHolder.java");
        assertTrue("the delete of rule 3 is not told the files stopped", ChatPinsTest.bare(
                ChatPinsTest.body(holder, "static void take_leave_step(")).contains(
                "if(step.deletes){delete_group_by_id(group_identifier,step.leaves);}"));
        assertTrue("the delete of rule 3 does not pass it on", ChatPinsTest.bare(
                ChatPinsTest.body(holder, "static void delete_group_by_id(")).contains(
                "delete_group_now(row,files_stopped);"));
        assertTrue("the delete of rule 3 looks at the files again", ChatPinsTest.bare(holder).contains(
                "if(!files_stopped){HelperMessageDelete.stopFilesOfDeletedGroup(f2.group_identifier);}"));
    }

    // ---- a serve of the chunks a member asked for ----

    @Test
    public void a_serve_of_the_chunks_a_member_asked_for_stops_at_the_leave_too() throws Exception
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
            }
        };
        // A's request for what it misses: every chunk but the first.
        NgcGroupFileTransfer.serveTheirFile(held, Tox.A, new boolean[]{false, true, true, true, true, true});
        assertTrue("the serve did not come to chunk 2", atChunk2.await(WAIT_MS, TimeUnit.MILLISECONDS));
        leave(GroupLeaveSteps.Choice.KEEP);
        goOn.countDown();
        awaitServe(held, Tox.A);
        assertEquals("went after the leave", Arrays.asList(BEGIN, 1, 2), wentTo(Tox.A, held));
    }

    // ---- a send of ours at its end ----

    @Test
    public void our_file_that_went_whole_as_the_group_is_left_stays_sent_while_its_send_ends() throws Exception
    {
        final GroupMessage ours = ours(3);
        // Where the end of its send leaves it (NgcGroupFileTransfer.sendChunkedFrom): it went whole, so it is no more
        // pending (outgoingSent), and its send is still among those that go until that send ends.
        @SuppressWarnings("unchecked")
        final Set<String> going = (Set<String>) field("inflightOwnSends").get(null);
        final String key = group.toLowerCase(Locale.ROOT) + ":" + ours.msg_id_hash.toLowerCase(Locale.ROOT);
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        going.add(key);
        try
        {
            NgcGroupFileTransfer.outgoingSent(ours);
            settle();
            leave(GroupLeaveSteps.Choice.KEEP);
            settle();
        }
        finally
        {
            going.remove(key);
        }
        assertFalse("it is said not sent", HelperGroup.is_ngc_send_cancelled_by_user(group, ours.msg_id_hash));
        assertEquals(ChatTransferProgressHelper.Phase.COMPLETE,
                     ChatTransferProgressHelper.outgoingGroupPhase(group, ours.msg_id_hash));
    }

    // ---- helpers ----

    /** The question of leaving answered {@code choice} (GroupListHolder.ask_leave), on the thread the sheet runs on. */
    private void leave(final GroupLeaveSteps.Choice choice)
    {
        GroupListHolder.take_leave_step(group, GroupLeaveSteps.step(GroupLeaveSteps.State.listed(false),
                                                                    GroupLeaveSteps.Event.LEAVE, choice));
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
        final GroupMessage m = memberFile(groupId, String.format(Locale.ROOT, "%064X", 0xC1E1L * 1_000_000L + n),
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

    /** A member's file A sent {@code agoMs} ago, nothing of it here: its row, which waits for a tap (GRP-28). */
    private GroupMessage waitingFile(final String groupId, final long agoMs)
    {
        final int n = IDS.incrementAndGet();
        final GroupMessage m = memberFile(groupId, String.format(Locale.ROOT, "%064X", 0x7B9L * 1_000_000L + n),
                                          "talk" + n + ".mp4", "", SIZE, agoMs);
        HelperGroup.mark_ngc_waits_for_tap(groupId, m.msg_id_hash);
        assertFalse(HelperGroup.ngc_incoming_download_allowed(m));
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
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x4E2DL * 1_000_000L + n);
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
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x5E2DL * 1_000_000L + n);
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

    /** A field of NgcGroupFileTransfer, open to the test. */
    private static Field field(final String name) throws Exception
    {
        final Field f = NgcGroupFileTransfer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
