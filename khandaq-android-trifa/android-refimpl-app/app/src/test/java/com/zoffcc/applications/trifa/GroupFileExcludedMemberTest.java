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
import org.robolectric.shadows.ShadowLog;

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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): while rule 7
 * decides for a file of ours, a member removed there or banned while it goes gets nothing more of it, to its end,
 * also once back; and a packet is asked again, right before toxcore, whether it goes to each member, so that one
 * banned while the packet waited for the pace gets none of it.
 *
 * <p>A send of a file to the one member that asked for it, of ours or of another member's held here, goes so too:
 * rule 7 is asked before each of its packets, and once it lets the file go to that member no more, the send ends as
 * one whose member left.
 *
 * <p>The sends run as they are, at their pace, against the stand-in toxcore {@link Tox}: a private group of us and
 * the members A, B and C, each first seen there before the file; rule 7 reads {@link Rule7}, which keeps their first
 * sights as they were whatever the app does with them.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupFileExcludedMemberTest.Tox.class})
public class GroupFileExcludedMemberTest
{
    static final int BEGIN = -1;
    private static final int CHUNK = NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
    private static final long WAIT_MS = 30_000L;
    /** The send states live as long as the JVM, per group and file: each test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private String group;
    private Rule7 rule7;
    private final List<GroupMessage> files = new ArrayList<>();
    private int appSelfConnection;
    private boolean appInternet;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        group = String.format(Locale.ROOT, "%064x", 0x7E7L * 1000L + GROUPS.incrementAndGet());
        Tox.reset(group);
        rule7 = new Rule7(group);
        GroupFileHolderServe.useForTest(rule7);
    }

    @After
    public void tearDown() throws Exception
    {
        Tox.hook = null;
        for (final GroupMessage m : files)
        {
            awaitSendsOf(m);
            HelperGroup.clear_ngc_file_transfer_failed(group, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_progress(group, m.msg_id_hash);
        }
        GroupFileHolderServe.useForTest(null);
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    /**
     * Our removal of A (GroupMemberActions.kickPeer, GroupModeration.remove) and toxcore's kick of B, or a ban of it
     * that came to hold here, while our file goes: neither gets any more of it, also once back in the group with the
     * first sight this device read before. C, there all along, gets it whole.
     */
    @Test
    public void a_member_we_remove_or_kick_while_our_file_goes_gets_none_of_it_after_also_once_back()
            throws Exception
    {
        Tox.cIn = true;
        final GroupMessage ours = ours(12);
        Tox.hook = (peer, data) -> {
            final Integer chunk = chunkOf(data, ours);
            if (peer == Tox.A && Integer.valueOf(3).equals(chunk))
            {
                Tox.aIn = false;
                HelperGroup.forget_group_member_we_removed(group, Tox.A_KEY);
            }
            if (peer == Tox.B && Integer.valueOf(5).equals(chunk))
            {
                Tox.bIn = false;
                HelperGroup.forget_group_peer_first_sight(group, Tox.B_KEY);
            }
            if (peer == Tox.C && Integer.valueOf(8).equals(chunk))
            {
                Tox.aIn = true;
                Tox.bIn = true;
            }
        };
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        assertEquals("removed by us", upTo(3), wentTo(Tox.A, ours));
        assertEquals("kicked", upTo(5), wentTo(Tox.B, ours));
        assertEquals("there all along", upTo(11), wentTo(Tox.C, ours));
    }

    /**
     * The members a packet goes to are weighed as its round begins; it then waits for the pace. B, banned while
     * chunk 5 waits, gets not that chunk: each member is asked again right before toxcore (PeerSendTargets.goesNow).
     */
    @Test
    public void a_packet_that_waits_for_the_pace_goes_to_no_member_banned_while_it_waits() throws Exception
    {
        final GroupMessage ours = ours(12);
        final AtomicReference<Thread> sender = new AtomicReference<>();
        final CountDownLatch fifthWaits = new CountDownLatch(1);
        Tox.hook = (peer, data) -> {
            if (peer == Tox.B && Integer.valueOf(4).equals(chunkOf(data, ours)))
            {
                // Chunk 4 went to B, the last member of its round: chunk 5 waits a second for the pace.
                sender.set(Thread.currentThread());
                NgcGroupFileTransfer.spendPace(NgcUploadPace.BYTES_PER_SECOND, 1, false);
                fifthWaits.countDown();
            }
        };
        final AtomicBoolean bannedWhileItWaited = new AtomicBoolean();
        final Thread moderation = new Thread(() -> {
            try
            {
                assertTrue(fifthWaits.await(WAIT_MS, TimeUnit.MILLISECONDS));
                final long until = System.currentTimeMillis() + WAIT_MS;
                while (!waitsForThePace(sender.get()) && System.currentTimeMillis() < until)
                {
                    Thread.sleep(1L);
                }
                rule7.banned.add(Tox.B_KEY);
                bannedWhileItWaited.set(waitsForThePace(sender.get()));
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }, "moderation");
        moderation.start();
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        awaitSendsOf(ours);
        moderation.join(WAIT_MS);
        assertTrue("B was banned while chunk 5 waited for the pace", bannedWhileItWaited.get());
        assertEquals(upTo(4), wentTo(Tox.B, ours));
        assertEquals(upTo(11), wentTo(Tox.A, ours));
    }

    /**
     * B asks for our file whole. Banned after chunk 4 went to it, it gets nothing more of it: a send to the member
     * that asked asks rule 7 before each packet too, and ends as one whose member left.
     */
    @Test
    public void a_member_banned_while_our_file_goes_to_it_at_its_request_gets_no_more_of_it() throws Exception
    {
        final GroupMessage ours = ours(12);
        outAfter(ours, 4, () -> rule7.banned.add(Tox.B_KEY),
                 () -> NgcGroupFileTransfer.sendGroupFileChunked(ours, Tox.B),
                 "send:chunk 5 went to nobody msg=" + ours.msg_id_hash.substring(0, 8) + " (request)");
    }

    /**
     * B asks for each chunk of our file. We remove it after chunk 3 went to it, while toxcore still lists it, as it
     * does until its next iteration: it gets none of the chunks after.
     */
    @Test
    public void a_member_we_remove_while_the_chunks_it_asked_for_go_to_it_gets_no_more_of_them() throws Exception
    {
        final GroupMessage ours = ours(12);
        final boolean[] wanted = new boolean[12];
        Arrays.fill(wanted, true);
        outAfter(ours, 3, () -> HelperGroup.forget_group_member_we_removed(group, Tox.B_KEY),
                 () -> NgcGroupFileTransfer.sendGroupFileChunkedSelective(ours, Tox.B, wanted),
                 "send:selective chunk 4 not sent res=-1");
    }

    /**
     * B asks for a file of C that this device holds whole (GroupFileHolderServe). Banned after chunk 4 went to it,
     * it gets nothing more of it: that send asks rule 7 before each packet too, by the time C signed the file.
     */
    @Test
    public void a_member_banned_while_a_file_held_here_goes_to_it_gets_no_more_of_it() throws Exception
    {
        final GroupMessage held = held(12);
        outAfter(held, 4, () -> rule7.banned.add(Tox.B_KEY),
                 () -> NgcGroupFileTransfer.serveTheirFile(held, Tox.B, null),
                 "send:chunk 5 went to nobody msg=" + held.msg_id_hash.substring(0, 8) + " (request)");
    }

    // ---- helpers ----

    /** Whether the send thread waits for the pace now (NgcGroupFileTransfer.awaitPace). */
    private static boolean waitsForThePace(final Thread sender)
    {
        for (final StackTraceElement frame : sender.getStackTrace())
        {
            if (frame.getClassName().equals(NgcGroupFileTransfer.class.getName())
                && frame.getMethodName().equals("awaitPace"))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Runs {@code send}, a send of {@code m} to B alone; {@code out} puts B out, on the sending thread, right after
     * chunk {@code last} went to it. Then, within the grace of a send with nobody to send to (NO_MEMBER_GRACE_MS)
     * and 3 s more: no packet of the file went after that, B got the file up to that chunk, the send went round no
     * more often than that grace paces it (Tox.ROUNDS), and it ended as a send with nobody: {@code ended} is in its
     * log.
     */
    private static void outAfter(final GroupMessage m, final int last, final Runnable out, final Runnable send,
                                 final String ended) throws Exception
    {
        final CountDownLatch isOut = new CountDownLatch(1);
        final AtomicInteger sentThen = new AtomicInteger();
        final AtomicLong outAtMs = new AtomicLong();
        Tox.hook = (peer, data) -> {
            if (peer == Tox.B && Integer.valueOf(last).equals(chunkOf(data, m)))
            {
                out.run();
                sentThen.set(packetsOf(m));
                Tox.ROUNDS.set(0);
                Tox.counted = Thread.currentThread();
                outAtMs.set(System.currentTimeMillis());
                isOut.countDown();
            }
        };
        try
        {
            send.run();
            assertTrue("B was not put out", isOut.await(WAIT_MS, TimeUnit.MILLISECONDS));
            final long until = outAtMs.get() + noMemberGraceMs() + 3_000L;
            while (NgcGroupFileTransfer.servesTo(m, Tox.B) && System.currentTimeMillis() < until)
            {
                Thread.sleep(20L);
            }
            assertEquals("packets of the file after B was out", sentThen.get(), packetsOf(m));
            assertEquals(upTo(last), wentTo(Tox.B, m));
            // With nobody to send to, the send waits 500 ms between its rounds: some ten of them in its grace. Round
            // on round at once, they would be thousands.
            assertTrue("rounds of the send after B was out: " + Tox.ROUNDS.get(), Tox.ROUNDS.get() < 100);
            assertFalse("the send to B goes on", NgcGroupFileTransfer.servesTo(m, Tox.B));
            assertTrue("it did not end as a send with nobody to send to", logged(ended));
        }
        finally
        {
            // What still goes of it ends: the number of its group names no group from now on.
            Tox.numberNames(null);
            final long until = System.currentTimeMillis() + WAIT_MS;
            while (NgcGroupFileTransfer.servesTo(m, Tox.B) && System.currentTimeMillis() < until)
            {
                Thread.sleep(20L);
            }
        }
    }

    /** The packets of the file that went, to any member: those that carry its id where its BEGIN and chunks do. */
    private static int packetsOf(final GroupMessage m)
    {
        final byte[] id = HelperGeneric.hex_to_bytes(m.msg_id_hash);
        int n = 0;
        for (final Tox.Sent sent : Tox.SENT)
        {
            if (sent.data != null && sent.data.length >= 40
                && Arrays.equals(Arrays.copyOfRange(sent.data, 8, 40), id))
            {
                n++;
            }
        }
        return n;
    }

    /** NgcGroupFileTransfer.NO_MEMBER_GRACE_MS: how long a send with nobody to send to waits before it ends. */
    private static long noMemberGraceMs() throws Exception
    {
        final Field grace = NgcGroupFileTransfer.class.getDeclaredField("NO_MEMBER_GRACE_MS");
        grace.setAccessible(true);
        return grace.getLong(null);
    }

    /** Whether NgcGroupFileTransfer logged {@code line}. */
    private static boolean logged(final String line)
    {
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag("NgcGroupFileTransfer"))
        {
            if (line.equals(item.msg))
            {
                return true;
            }
        }
        return false;
    }

    /** Our file of {@code chunks} chunks into the group, its last chunk short, its row as a send writes it. */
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
        final GroupMessage m = row(group, n, bytes);
        assertEquals(chunks, LargeFileRules.chunks(m.filesize));
        files.add(m);
        return m;
    }

    /**
     * A file of C, which is not in the group, that this device holds whole, of {@code chunks} chunks, its row as it
     * came, signed by C now; its BEGIN goes with the name C signed (Rule7.signedName).
     */
    private GroupMessage held(final int chunks) throws Exception
    {
        final int n = GROUPS.incrementAndGet();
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
        m.tox_group_peer_pubkey = Tox.C_KEY;
        m.file_sig_ts = System.currentTimeMillis() / 1000L;
        m.file_name = bytes.getName();
        m.filename_fullpath = bytes.getAbsolutePath();
        m.filesize = bytes.length();
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = bytes.getName();
        m.message_id_tox = "";
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertEquals(chunks, LargeFileRules.chunks(m.filesize));
        rule7.signedName = m.file_name.getBytes(StandardCharsets.UTF_8);
        files.add(m);
        return m;
    }

    /** The row of our file {@code bytes}, the {@code n}th of the tests, in {@code groupId}, as a send writes it. */
    static GroupMessage row(final String groupId, final int n, final File bytes)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x7E7L * 1_000_000L + n);
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = Tox.SELF_KEY;
        m.file_name = bytes.getName();
        m.filename_fullpath = bytes.getAbsolutePath();
        m.filesize = bytes.length();
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = "";
        m.message_id_tox = "";
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        return m;
    }

    /** The chunk of the file the packet carries, BEGIN for its BEGIN; null for any other packet. */
    static Integer chunkOf(final byte[] data, final GroupMessage m)
    {
        if (data.length < 40
            || !Arrays.equals(Arrays.copyOfRange(data, 8, 40), HelperGeneric.hex_to_bytes(m.msg_id_hash)))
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
            final Integer chunk = (sent.peer == peer && sent.data != null) ? chunkOf(sent.data, m) : null;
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

    /** Waits until no send of the file runs. */
    static void awaitSendsOf(final GroupMessage m) throws Exception
    {
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (NgcGroupFileTransfer.isOutgoingGoing(m.group_identifier, m.msg_id_hash)
               && System.currentTimeMillis() < until)
        {
            Thread.sleep(20L);
        }
        assertFalse("a send of the file did not end",
                    NgcGroupFileTransfer.isOutgoingGoing(m.group_identifier, m.msg_id_hash));
    }

    /**
     * What rule 7 reads: a private group not held Visible since a day before now, where A, B and C were first seen
     * an hour before now, and the members held banned. The first sights stay as they are, whatever the app forgets.
     * The BEGIN of a file held here goes with {@link #signedName}, none unless a test sets it.
     */
    static final class Rule7 implements GroupFileHolderServe.Device
    {
        private final String groupId;
        volatile boolean privateGroup = true;
        volatile boolean visible;
        final Set<String> banned = ConcurrentHashMap.newKeySet();
        final Map<String, Long> firstSeen = new ConcurrentHashMap<>();
        /** The name the author of a file held here signed. */
        volatile byte[] signedName;

        Rule7(final String groupId)
        {
            this.groupId = groupId;
            final long hourAgo = System.currentTimeMillis() - 3_600_000L;
            for (final String key : new String[]{Tox.A_KEY, Tox.B_KEY, Tox.C_KEY})
            {
                firstSeen.put(key, hourAgo);
            }
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return (groupNumber == Tox.NUMBER) ? groupId : null;
        }

        @Override
        public String memberKey(final long groupNumber, final long peerId)
        {
            return Tox.keyOf(groupNumber, peerId);
        }

        @Override
        public String ourKey(final long groupNumber)
        {
            return (groupNumber == Tox.NUMBER) ? Tox.SELF_KEY : null;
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
            return signedName;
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

        @Override
        public boolean privateGroup(final long groupNumber)
        {
            return privateGroup;
        }

        @Override
        public boolean visible(final String groupId)
        {
            return visible;
        }

        @Override
        public long firstSeenMs(final String groupId, final String memberKey)
        {
            final Long ms = firstSeen.get(memberKey.toUpperCase(Locale.ROOT));
            return (ms == null) ? 0L : ms;
        }

        @Override
        public boolean banned(final String groupId, final String memberKey)
        {
            return banned.contains(memberKey.toUpperCase(Locale.ROOT));
        }

        @Override
        public long privateRuleSince()
        {
            return System.currentTimeMillis() / 1000L - GroupFileHolderServe.DAY_SECONDS;
        }
    }

    /**
     * toxcore: group 12 of us and the members A, B and C, each online while in the group; it keeps every packet that
     * goes to a member and hands it to {@link #hook} on the sending thread, and every text, to a member alone or to
     * the group, in one order with the packets. It counts the reads of the group's id on one thread
     * ({@link #ROUNDS}).
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final long NUMBER = 12L;
        /** The peer of a text that went to the group ({@link Sent#peer}). */
        static final long GROUP = -1L;
        static final long SELF = 0L;
        static final long A = 1L;
        static final long B = 2L;
        static final long C = 3L;
        static final String SELF_KEY = "5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F5E1F";
        static final String A_KEY = "C0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0AC0FFEE0A";
        static final String B_KEY = "C0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0BC0FFEE0B";
        static final String C_KEY = "C0FFEE0CC0FFEE0CC0FFEE0CC0FFEE0CC0FFEE0CC0FFEE0CC0FFEE0CC0FFEE0C";
        static final List<Sent> SENT = new CopyOnWriteArrayList<>();
        private static volatile String chatId;
        static volatile boolean aIn;
        static volatile boolean bIn;
        static volatile boolean cIn;
        static volatile Hook hook;
        /** The reads of the group's id on the thread {@link #counted}: a send reads it as each round begins. */
        static final AtomicInteger ROUNDS = new AtomicInteger();
        static volatile Thread counted;

        interface Hook
        {
            void went(long peer, byte[] data);
        }

        static final class Sent
        {
            final long peer;
            /** The packet, null for a text. */
            final byte[] data;
            /** The text, null for a packet. */
            final String text;

            Sent(final long peer, final byte[] data, final String text)
            {
                this.peer = peer;
                this.data = data;
                this.text = text;
            }
        }

        /** The group of {@code id} with A and B in it, C out; nothing sent. */
        static void reset(final String id)
        {
            chatId = id;
            aIn = true;
            bIn = true;
            cIn = false;
            hook = null;
            SENT.clear();
            counted = null;
            ROUNDS.set(0);
        }

        /** The number of the group names the group {@code id} from now on, another group's or ours again. */
        static void numberNames(final String id)
        {
            chatId = id;
        }

        private static boolean in(final long group_number)
        {
            return chatId != null && group_number == NUMBER;
        }

        private static boolean member(final long group_number, final long peer_id)
        {
            return in(group_number)
                   && (peer_id == SELF || (peer_id == A && aIn) || (peer_id == B && bIn) || (peer_id == C && cIn));
        }

        /** The key of the member of {@code peer_id}, null when it is not in the group. */
        static String keyOf(final long group_number, final long peer_id)
        {
            if (!member(group_number, peer_id))
            {
                return null;
            }
            return (peer_id == SELF) ? SELF_KEY : (peer_id == A) ? A_KEY : (peer_id == B) ? B_KEY : C_KEY;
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
            if (Thread.currentThread() == counted)
            {
                ROUNDS.incrementAndGet();
            }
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
            return in(group_number) ? 1L + (aIn ? 1L : 0L) + (bIn ? 1L : 0L) + (cIn ? 1L : 0L) : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (!in(group_number))
            {
                return null;
            }
            final List<Long> peers = new ArrayList<>();
            for (final long peer : new long[]{SELF, A, B, C})
            {
                if (member(group_number, peer))
                {
                    peers.add(peer);
                }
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
            return keyOf(group_number, peer_id);
        }

        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key)
        {
            if (!in(group_number) || peer_public_key == null)
            {
                return -1L;
            }
            for (final long peer : new long[]{SELF, A, B, C})
            {
                if (peer_public_key.equalsIgnoreCase(keyOf(group_number, peer)))
                {
                    return peer;
                }
            }
            return -1L;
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
            return in(group_number)
                   ? TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value : -1;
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
            SENT.add(new Sent(peer_id, packet, null));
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

        @Implementation
        protected static int tox_group_send_private_message(final long group_number, final long peer_id,
                                                            final int a_TOX_MESSAGE_TYPE, final byte[] message)
        {
            if (!member(group_number, peer_id) || peer_id == SELF)
            {
                return -1;
            }
            SENT.add(new Sent(peer_id, null, new String(message, StandardCharsets.UTF_8)));
            return 0;
        }

        @Implementation
        protected static long tox_group_send_message(final long group_number, final int a_TOX_MESSAGE_TYPE,
                                                     final byte[] message)
        {
            if (!in(group_number))
            {
                return -1L;
            }
            SENT.add(new Sent(GROUP, null, new String(message, StandardCharsets.UTF_8)));
            return SENT.size();
        }
    }
}
