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
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (UX-1, NET-01, head-and-field "Our own node is off or connecting"): a file into a group waits for our own
 * node, and once it is back for the group's peers to confirm again, as the group's texts do (GroupResendSettle) and as
 * iOS and the desktop hold it. toxcore counts the members confirmed for up to 58 seconds after the network goes and
 * took the file for nobody; once our node is back it sends a packet only to the members it has confirmed at that
 * moment, and they come back one by one.
 *
 * <p>The paths run as they are, their database in memory: the send of a file (HelperGroup.send_group_file), the
 * service's tick of the files that wait (NgcGroupFileTransfer.resumeWaitingSends) and the send of a small file in its
 * one packet (HelperGroup.send_group_image). toxcore is the stand-in {@link Tox}: one group, whose members it confirms
 * as the test says. The wait of the group runs on a clock of the test; the tick's own two seconds for a member to know
 * us (NgcOutgoingFileWaits.PEER_SETTLE_MS) on the real one.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {OwnNodeGroupFileTest.Tox.class})
public class OwnNodeGroupFileTest
{
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    /** The static state of the files is per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final AtomicInteger FILES = new AtomicInteger();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    private int appSelfConnection;
    private boolean appInternet;
    private GroupResendSettle appSettle;
    private java.util.function.LongSupplier appClock;
    private java.util.function.BiConsumer<String, Long> appLook;
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final List<Long> looks = new CopyOnWriteArrayList<>();
    private String group;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TRIFAGlobals.global_self_connection_status = UDP;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        appSettle = HelperGroup.group_resend_settle;
        appClock = HelperGroup.group_resend_clock;
        appLook = HelperGroup.group_resend_look;
        HelperGroup.group_resend_settle = new GroupResendSettle();
        HelperGroup.group_resend_clock = now::get;
        HelperGroup.group_resend_look = (key, ms) -> looks.add(ms);
        group = String.format(Locale.ROOT, "%064x", 0x6F11E5L * 1000L + GROUPS.incrementAndGet());
        Tox.reset(group);
        // Our node online since before the test: what came before settles nothing.
        HelperGroup.observe_own_node();
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        HelperGroup.observe_own_node();
        HelperGroup.group_resend_settle = appSettle;
        HelperGroup.group_resend_clock = appClock;
        HelperGroup.group_resend_look = appLook;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    @Test
    public void a_file_into_a_group_waits_while_our_node_is_not_online_and_goes_to_nobody() throws Exception
    {
        TRIFAGlobals.global_self_connection_status = NONE;
        HelperGroup.observe_own_node();
        // toxcore still counts three members confirmed: only our own node says that nothing gets through.
        Tox.confirmed(4);

        final GroupMessage photo = file();
        HelperGroup.send_group_file(photo);

        assertTrue("a file went while our own node was not online", waits(photo));
        assertFalse(NgcGroupFileTransfer.isOutgoingGoing(group, photo.msg_id_hash));
        // The service's tick holds it as well.
        NgcGroupFileTransfer.resumeWaitingSends();
        assertTrue(waits(photo));
        Thread.sleep(200L);
        assertEquals(0, Tox.packets());
    }

    @Test
    public void a_file_waits_for_the_group_s_peers_after_our_node_came_back_and_goes_once_they_stopped_coming()
            throws Exception
    {
        TRIFAGlobals.global_self_connection_status = NONE;
        HelperGroup.observe_own_node();
        TRIFAGlobals.global_self_connection_status = UDP;
        final long back = now.get();
        HelperGroup.observe_own_node();

        // Half a second later, with one member confirmed again, a photo is sent: it waits for the others.
        Tox.confirmed(2);
        now.set(back + 500L);
        final GroupMessage photo = file();
        HelperGroup.send_group_file(photo);
        assertTrue("a file went before the group's peers confirmed again", waits(photo));
        assertFalse(looks.isEmpty());

        // The service's ticks while they still confirm: the photo stays.
        NgcGroupFileTransfer.resumeWaitingSends();
        Thread.sleep(NgcOutgoingFileWaits.PEER_SETTLE_MS + 200L);
        Tox.confirmed(3);
        now.set(back + 1_500L);
        NgcGroupFileTransfer.resumeWaitingSends();
        assertTrue("the tick let a file go while the group's peers still confirmed", waits(photo));
        assertEquals(0, Tox.packets());

        // Three seconds with no member more: the next ticks let it go, two seconds apart as for a member who came.
        now.set(back + 4_500L);
        NgcGroupFileTransfer.resumeWaitingSends();
        assertTrue(waits(photo));
        Thread.sleep(NgcOutgoingFileWaits.PEER_SETTLE_MS + 200L);
        NgcGroupFileTransfer.resumeWaitingSends();
        assertFalse("the file still waits once the group's peers confirmed again", waits(photo));

        // The tick hands it to the send, as a file that waited for a member (resume_group_file_send): one packet.
        assertEquals(1, packetsWithin(10_000L));
    }

    @Test
    public void a_file_goes_at_once_long_after_our_node_came_back() throws Exception
    {
        TRIFAGlobals.global_self_connection_status = NONE;
        HelperGroup.observe_own_node();
        TRIFAGlobals.global_self_connection_status = UDP;
        HelperGroup.observe_own_node();
        Tox.confirmed(3);
        now.addAndGet(GroupResendSettle.LIMIT_MS);

        final GroupMessage photo = file();
        HelperGroup.send_group_file(photo);
        assertFalse(waits(photo));
        assertEquals(1, packetsWithin(10_000L));
    }

    @Test
    public void the_rest_of_the_paths_hold_a_group_s_file_while_our_node_is_not_online() throws Exception
    {
        final String send = body(code("HelperGroup.java"), "static void send_group_file(");
        final int gate = send.indexOf("own_node_group_wait_ms(g.group_identifier,");
        assertTrue(gate > 0);
        assertTrue(send.indexOf("!= GroupResendSettle.GOES", gate) > gate);
        assertTrue(send.indexOf("NgcGroupFileTransfer.waitForMember(g,", gate) > gate);
        assertTrue(gate < send.indexOf("NgcGroupFileTransfer.sendGroupFileChunked(g)"));
        assertTrue(gate < send.indexOf("NgcGroupFileTransfer.sendGroupFileSmall(g)"));

        final String ngc = code("NgcGroupFileTransfer.java");
        final String tick = body(ngc, "static void resumeWaitingSends(");
        final int settled = tick.indexOf("HelperGroup.own_node_group_wait_ms(groupId, groupNum)");
        assertTrue(settled > 0);
        assertTrue(settled < tick.indexOf("WAITS.due(groupId, reachable, now)"));
        assertTrue(tick.indexOf("== GroupResendSettle.GOES", settled) > settled);

        // A file going when our node goes has nobody to send to: it waits, and goes again from its BEGIN.
        final String paced = body(ngc, "private static final class PacedSend");
        final String loop = body(paced, "private int send(final byte[] pkt, final boolean isBegin)");
        assertTrue(loop.contains("if (!targets.hasPrivatePeer() || !HelperGroup.own_node_online_now())"));
    }

    private boolean waits(final GroupMessage g)
    {
        return NgcGroupFileTransfer.isOutgoingWaiting(group, g.msg_id_hash);
    }

    private static int packetsWithin(final long ms) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + ms;
        while (Tox.packets() == 0 && System.currentTimeMillis() < until)
        {
            // The resume of a file comes back to the main thread when the app has one.
            ShadowLooper.idleMainLooper();
            Thread.sleep(20L);
        }
        // A second packet of the same file would come at once.
        Thread.sleep(300L);
        ShadowLooper.idleMainLooper();
        return Tox.packets();
    }

    private static String code(final String name) throws java.io.IOException
    {
        return AntispamOnRequestTest.code(new String(Files.readAllBytes(
                new File("src/main/java/com/zoffcc/applications/trifa/" + name).toPath()),
                                                     java.nio.charset.StandardCharsets.UTF_8));
    }

    /** What is between the braces that open after {@code head}. */
    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head, at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if ((text.charAt(i) == '}') && (--depth == 0))
            {
                return text.substring(open + 1, i);
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }

    /** Our photo of 120 bytes into the group, one packet's worth, its row written as a send writes it. */
    private GroupMessage file() throws Exception
    {
        final File bytes = folder.newFile("photo" + FILES.incrementAndGet() + ".jpg");
        final byte[] data = new byte[120];
        for (int i = 0; i < data.length; i++)
        {
            data[i] = (byte) i;
        }
        Files.write(bytes.toPath(), data);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0xF11EL * 1000L + FILES.get());
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.file_name = bytes.getName();
        m.filename_fullpath = bytes.getAbsolutePath();
        m.filesize = data.length;
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = "";
        m.message_id_tox = "";
        db.insertIntoGroupMessage(m);
        return m;
    }

    /** toxcore: one group, number 31, its members confirmed as the test says (us included), each direct. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        private static final long GROUP = 31L;
        private static final long SELF = 0L;
        private static volatile String chatId;
        private static volatile int confirmed = 1;
        private static final AtomicInteger PACKETS = new AtomicInteger();

        static void reset(final String id)
        {
            chatId = id;
            confirmed = 1;
            PACKETS.set(0);
        }

        static void confirmed(final int peers)
        {
            confirmed = peers;
        }

        static int packets()
        {
            return PACKETS.get();
        }

        private static boolean in(final long group_number)
        {
            return chatId != null && group_number == GROUP;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[chat_id_buffer.remaining()];
            chat_id_buffer.duplicate().get(id);
            final StringBuilder hex = new StringBuilder();
            for (final byte b : id)
            {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return (chatId != null && chatId.contentEquals(hex)) ? GROUP : -1L;
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return in(group_number) ? confirmed : -1L;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return SELF;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (!in(group_number))
            {
                return null;
            }
            final long[] peers = new long[confirmed];
            for (int i = 0; i < confirmed; i++)
            {
                peers[i] = i;
            }
            return peers;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            return in(group_number) && peer_id < confirmed ? UDP : NONE;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            if (!in(group_number))
            {
                return -1;
            }
            return TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
        }

        @Implementation
        protected static int tox_group_send_custom_packet(final long group_number, final int lossless,
                                                          final byte[] data, final int data_length)
        {
            if (!in(group_number))
            {
                return -1;
            }
            PACKETS.incrementAndGet();
            return 1;
        }
    }
}
