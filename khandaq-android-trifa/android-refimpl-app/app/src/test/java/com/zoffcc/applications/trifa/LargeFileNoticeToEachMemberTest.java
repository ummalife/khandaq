package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.trifa.GroupFileExcludedMemberTest.Rule7;
import com.zoffcc.applications.trifa.GroupFileExcludedMemberTest.Tox;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.GroupFileExcludedMemberTest.BEGIN;
import static com.zoffcc.applications.trifa.GroupFileExcludedMemberTest.awaitSendsOf;
import static com.zoffcc.applications.trifa.GroupFileExcludedMemberTest.chunkOf;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 3): the notice
 * for old members of our file of v2. While rule 7 decides for the file as an attempt of its send begins, the notice
 * goes to each member alone right after each BEGIN that goes to it, in that attempt and in each one after it, to a
 * member that comes meanwhile and to one that asks for the file too, and nothing goes to the group. Else it goes to
 * the group once, right after a BEGIN. An attempt keeps the way it chose at its start.
 *
 * <p>The sends run as they are, at their pace, against the stand-in toxcore of GroupFileExcludedMemberTest: a
 * private group of us and the members A, B and C, rule 7 reading its Rule7. A send of the file, of more than 200
 * MiB, ends once what a test weighs went: by a stop, or as the group's number names another group (the file then
 * waits for a member, and goes again from its BEGIN).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {Tox.class})
public class LargeFileNoticeToEachMemberTest
{
    /** The send states live as long as the JVM, per group and file: each test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final List<String> NOTHING = Collections.emptyList();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private String group;
    private Rule7 rule7;
    private final List<GroupMessage> files = new ArrayList<>();
    private int appSelfConnection;
    private boolean appInternet;
    private Context appContext;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        appContext = MainActivity.context_s;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        // The app's strings, which a unit test has no resources for: the notice is one of them.
        MainActivity.context_s = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        group = String.format(Locale.ROOT, "%064x", 0x7E8L * 1000L + GROUPS.incrementAndGet());
        Tox.reset(group);
        rule7 = new Rule7(group);
        GroupFileHolderServe.useForTest(rule7);
    }

    @After
    public void tearDown() throws Exception
    {
        Tox.hook = null;
        Tox.numberNames(group);
        for (final GroupMessage m : files)
        {
            HelperGroup.cancel_ngc_file_send(group, m.msg_id_hash);
            awaitSendsOf(m);
            HelperGroup.clear_ngc_file_transfer_failed(group, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_progress(group, m.msg_id_hash);
        }
        GroupFileHolderServe.useForTest(null);
        MainActivity.context_s = appContext;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    /**
     * A private group not held Visible: right after the BEGIN to A, and right after the one to B, the notice to that
     * member alone, the notice its BEGIN names; nothing to the group, and the notice is not marked as gone there. C,
     * first seen there after the file, gets neither.
     */
    @Test
    public void in_a_private_group_the_notice_goes_to_each_member_alone_right_after_its_begin() throws Exception
    {
        Tox.cIn = true;
        rule7.firstSeen.put(Tox.C_KEY, System.currentTimeMillis() + 60_000L);
        final GroupMessage ours = ours();
        stopsAt(ours, Tox.B, 1);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 0", "chunk 1"), events(Tox.A, ours, 0));
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 0", "chunk 1"), events(Tox.B, ours, 0));
        assertEquals("first seen after the file", NOTHING, events(Tox.C, ours, 0));
        assertEquals("nothing to the group", NOTHING, toGroup(0));
        assertArrayEquals(LargeFileRules.noticeHash(noticeOf(ours)), noticeHashOfBegin(Tox.A, ours, 0));
        assertArrayEquals(LargeFileRules.noticeHash(noticeOf(ours)), noticeHashOfBegin(Tox.B, ours, 0));
        assertFalse("not marked as gone to the group", LargeFileOffer.noticeSent(ours));
    }

    /** A public group: the notice goes to the group once, right after the BEGIN, and to no member alone. */
    @Test
    public void in_a_public_group_the_notice_goes_to_the_group_once_and_to_no_member_alone() throws Exception
    {
        rule7.privateGroup = false;
        final GroupMessage ours = ours();
        stopsAt(ours, Tox.B, 1);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Collections.singletonList(noticeOf(ours)), toGroup(0));
        assertEquals(Arrays.asList("BEGIN", "chunk 0", "chunk 1"), events(Tox.A, ours, 0));
        assertEquals(Arrays.asList("BEGIN", "chunk 0", "chunk 1"), events(Tox.B, ours, 0));
        assertArrayEquals(LargeFileRules.noticeHash(noticeOf(ours)), noticeHashOfBegin(Tox.A, ours, 0));
        assertTrue(LargeFileOffer.noticeSent(ours));
    }

    /**
     * C, first seen there before the file, comes online while it goes: its BEGIN, right after it the notice to C
     * alone, then the chunks from where the send is.
     */
    @Test
    public void a_member_that_comes_while_the_file_goes_gets_the_notice_alone_right_after_its_begin()
            throws Exception
    {
        final GroupMessage ours = ours();
        Tox.hook = (peer, data) -> {
            final Integer chunk = chunkOf(data, ours);
            if (peer == Tox.B && Integer.valueOf(2).equals(chunk))
            {
                Tox.cIn = true;
            }
            if (peer == Tox.C && chunk != null && chunk >= 0)
            {
                HelperGroup.cancel_ngc_file_send(group, ours.msg_id_hash);
            }
        };
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 3"), events(Tox.C, ours, 0));
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 0", "chunk 1", "chunk 2", "chunk 3"),
                     events(Tox.A, ours, 0));
        assertEquals(NOTHING, toGroup(0));
    }

    /**
     * The group comes to be held Visible after the BEGINs went, and C, first seen there after the file, comes: the
     * attempt keeps the way it chose at its start, so C gets the notice alone right after its BEGIN, and nothing
     * goes to the group.
     */
    @Test
    public void held_visible_while_the_file_goes_the_attempt_still_sends_the_notice_to_each_member_alone()
            throws Exception
    {
        rule7.firstSeen.put(Tox.C_KEY, System.currentTimeMillis() + 60_000L);
        final GroupMessage ours = ours();
        Tox.hook = (peer, data) -> {
            final Integer chunk = chunkOf(data, ours);
            if (peer == Tox.B && Integer.valueOf(1).equals(chunk))
            {
                rule7.visible = true;
                Tox.cIn = true;
            }
            if (peer == Tox.C && chunk != null && chunk >= 0)
            {
                HelperGroup.cancel_ngc_file_send(group, ours.msg_id_hash);
            }
        };
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 2"), events(Tox.C, ours, 0));
        assertEquals(NOTHING, toGroup(0));
        assertFalse(LargeFileOffer.noticeSent(ours));
    }

    /**
     * The first attempt went to nobody from its third chunk on (the file waits for a member); the second, a resume
     * from that chunk, sends each member its BEGIN and right after it the notice alone again, and nothing to the
     * group.
     */
    @Test
    public void a_second_attempt_sends_each_member_the_notice_alone_again_right_after_its_begin() throws Exception
    {
        final GroupMessage ours = ours();
        endsAt(ours, Tox.B, 1);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertTrue("the first attempt waits for a member",
                   NgcGroupFileTransfer.isOutgoingWaiting(group, ours.msg_id_hash));
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 0", "chunk 1"), events(Tox.A, ours, 0));
        final int second = Tox.SENT.size();
        Tox.numberNames(group);
        stopsAt(ours, Tox.B, 2);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 2"), events(Tox.A, ours, second));
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 2"), events(Tox.B, ours, second));
        assertEquals(NOTHING, toGroup(0));
        assertArrayEquals(LargeFileRules.noticeHash(noticeOf(ours)), noticeHashOfBegin(Tox.B, ours, second));
        assertFalse(LargeFileOffer.noticeSent(ours));
    }

    /**
     * The group is public by the second attempt: rule 7 does not decide as it begins, so the notice goes to the
     * group once, right after the BEGIN, and to no member alone; it is marked as gone there.
     */
    @Test
    public void a_group_public_by_the_second_attempt_gets_the_notice_once_and_no_member_alone() throws Exception
    {
        final GroupMessage ours = ours();
        endsAt(ours, Tox.B, 1);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 0", "chunk 1"), events(Tox.B, ours, 0));
        final int second = Tox.SENT.size();
        rule7.privateGroup = false;
        Tox.numberNames(group);
        stopsAt(ours, Tox.B, 2);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList("BEGIN", "chunk 2"), events(Tox.A, ours, second));
        assertEquals(Arrays.asList("BEGIN", "chunk 2"), events(Tox.B, ours, second));
        assertEquals(Collections.singletonList(noticeOf(ours)), toGroup(0));
        assertArrayEquals(LargeFileRules.noticeHash(noticeOf(ours)), noticeHashOfBegin(Tox.A, ours, second));
        assertTrue(LargeFileOffer.noticeSent(ours));
    }

    /** A asks for a chunk of the file: its BEGIN, right after it the notice to A alone, then that chunk. */
    @Test
    public void a_member_that_asks_for_the_file_gets_the_notice_alone_right_after_its_begin() throws Exception
    {
        final GroupMessage ours = ours();
        final boolean[] wanted = new boolean[(int) LargeFileRules.chunks(ours.filesize)];
        wanted[0] = true;
        NgcGroupFileTransfer.sendGroupFileChunkedSelective(ours, Tox.A, wanted);
        final long until = System.currentTimeMillis() + 30_000L;
        while (NgcGroupFileTransfer.servesTo(ours, Tox.A) && System.currentTimeMillis() < until)
        {
            Thread.sleep(20L);
        }
        assertFalse("the send to A did not end", NgcGroupFileTransfer.servesTo(ours, Tox.A));
        assertEquals(Arrays.asList("BEGIN", "notice", "chunk 0"), events(Tox.A, ours, 0));
        assertEquals(NOTHING, events(Tox.B, ours, 0));
        assertEquals(NOTHING, toGroup(0));
        assertFalse(LargeFileOffer.noticeSent(ours));
    }

    /**
     * A notice longer than a private text holds (AirGroupModel.PRIVATE_LIMIT_BYTES), by a name that long, goes to no
     * member: the member's toxcore would never take it, and would hold back all that follows it. Nor does it go to
     * the group; the file goes as before.
     */
    @Test
    public void a_notice_longer_than_a_private_text_holds_goes_to_no_member() throws Exception
    {
        final GroupMessage ours = ours();
        ours.file_name = String.join("", Collections.nCopies(AirGroupModel.PRIVATE_LIMIT_BYTES, "a")) + ".bin";
        assertTrue(AirGroupModel.privateOverflow(noticeOf(ours)) > 0);
        stopsAt(ours, Tox.B, 1);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals(Arrays.asList("BEGIN", "chunk 0", "chunk 1"), events(Tox.A, ours, 0));
        assertEquals(Arrays.asList("BEGIN", "chunk 0", "chunk 1"), events(Tox.B, ours, 0));
        assertEquals(NOTHING, toGroup(0));
    }

    // ---- helpers ----

    /**
     * Our file of v2, of more than 200 MiB, into the group: its row as a send writes it, and the hash of the file as
     * its copy took it (GroupOutgoingCopy), with no notice marked as gone.
     */
    private GroupMessage ours() throws Exception
    {
        final int n = 1_000 + GROUPS.incrementAndGet();
        final File bytes = folder.newFile("survey" + n + ".bin");
        try (RandomAccessFile file = new RandomAccessFile(bytes, "rw"))
        {
            file.setLength(TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES + 1000L);
        }
        final GroupMessage m = GroupFileExcludedMemberTest.row(group, n, bytes);
        assertEquals(NgcGroupFileTransfer.VERSION_V2,
                     NgcGroupFileTransfer.sendVersionOf(m.filesize, LargeFileRules.GROUP_V2_SEND));
        GroupFileHashes.put(GroupFileHashes.G_OPTS, group, m.msg_id_hash,
                            new GroupFileHashes.Pair(LargeFileRules.sha256(bytes.getName().getBytes(
                                    StandardCharsets.UTF_8)), LargeFileOffer.NO_NOTICE));
        files.add(m);
        return m;
    }

    /** The notice of the file as it goes. */
    private static String noticeOf(final GroupMessage m)
    {
        return LargeFileOffer.noticeText(MainActivity.context_s, m, m.filesize);
    }

    /** The send of the file stops once its chunk {@code chunk} went to the member of {@code peer}. */
    private void stopsAt(final GroupMessage m, final long peer, final int chunk)
    {
        Tox.hook = (to, data) -> {
            if (to == peer && Integer.valueOf(chunk).equals(chunkOf(data, m)))
            {
                HelperGroup.cancel_ngc_file_send(group, m.msg_id_hash);
            }
        };
    }

    /**
     * The attempt ends once chunk {@code chunk} of the file went to the member of {@code peer}: the group's number
     * names another group from then on, and the next packet goes to nobody.
     */
    private void endsAt(final GroupMessage m, final long peer, final int chunk)
    {
        Tox.hook = (to, data) -> {
            if (to == peer && Integer.valueOf(chunk).equals(chunkOf(data, m)))
            {
                Tox.numberNames(String.format(Locale.ROOT, "%064x", 0xD1FFL));
            }
        };
    }

    /**
     * What went to the member of {@code peer}, from the {@code from}th thing toxcore took on, in order: "BEGIN" and
     * "chunk N" of the file, "notice" for its notice to that member alone, "text" for any other text to it alone.
     */
    private static List<String> events(final long peer, final GroupMessage m, final int from)
    {
        final String notice = noticeOf(m);
        final List<String> out = new ArrayList<>();
        for (int i = from; i < Tox.SENT.size(); i++)
        {
            final Tox.Sent sent = Tox.SENT.get(i);
            if (sent.peer != peer)
            {
                continue;
            }
            if (sent.data == null)
            {
                out.add(notice.equals(sent.text) ? "notice" : "text");
                continue;
            }
            final Integer chunk = chunkOf(sent.data, m);
            if (chunk != null)
            {
                out.add((chunk == BEGIN) ? "BEGIN" : "chunk " + chunk);
            }
        }
        return out;
    }

    /** The texts that went to the group, from the {@code from}th thing toxcore took on. */
    private static List<String> toGroup(final int from)
    {
        final List<String> out = new ArrayList<>();
        for (int i = from; i < Tox.SENT.size(); i++)
        {
            if (Tox.SENT.get(i).peer == Tox.GROUP)
            {
                out.add(Tox.SENT.get(i).text);
            }
        }
        return out;
    }

    /** The hash of the notice the first BEGIN of the file to the member names, from the {@code from}th thing on. */
    private static byte[] noticeHashOfBegin(final long peer, final GroupMessage m, final int from)
    {
        for (int i = from; i < Tox.SENT.size(); i++)
        {
            final Tox.Sent sent = Tox.SENT.get(i);
            if (sent.peer == peer && sent.data != null && Integer.valueOf(BEGIN).equals(chunkOf(sent.data, m)))
            {
                final LargeFileRules.BeginV2 begin = LargeFileRules.parseBeginV2(sent.data);
                assertNotNull("a BEGIN of v2", begin);
                return begin.noticeHash;
            }
        }
        throw new AssertionError("no BEGIN went to peer " + peer);
    }
}
