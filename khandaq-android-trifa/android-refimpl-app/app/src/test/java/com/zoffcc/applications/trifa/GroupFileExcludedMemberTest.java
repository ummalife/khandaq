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
     */
    static final class Rule7 implements GroupFileHolderServe.Device
    {
        private final String groupId;
        volatile boolean privateGroup = true;
        volatile boolean visible;
        final Set<String> banned = ConcurrentHashMap.newKeySet();
        final Map<String, Long> firstSeen = new ConcurrentHashMap<>();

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
            return null;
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
     * the group, in one order with the packets.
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
