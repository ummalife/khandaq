package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a group's file says when it was sent, in the {@code created} of the
 * packets that start it, and a member dates it by that time, never after it came; its place in the log stays when it
 * came. Against the vectors every client runs: tools/large-files (createdWrite, createdRead, singleCreated,
 * beginCreated) and the {@code shown} cases of a group's file of tools/message-time-edit. The single packet goes
 * through send_group_image to a stand-in toxcore, which keeps its bytes; a BEGIN is made by beginPacketFor, as both
 * sends of a file make it; the row of a member's file is dated by dateTheirFile, which the three paths that make one
 * call (read in their code: they call toxcore, the database and the files of the app).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupFileTimeTest.Tox.class})
public class GroupFileTimeTest
{
    private static final String LARGE = "../../../tools/large-files/large_file_vectors.json";
    private static final String TIME = "../../../tools/message-time-edit/time_edit_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = String.format(Locale.ROOT, "%064x", 0x6F24L);

    private static JsonObject large;
    private static JsonObject time;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private int appSelfConnection;

    @BeforeClass
    public static void vectors() throws Exception
    {
        large = json(LARGE);
        time = json(TIME);
    }

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        Tox.reset(GROUP);
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    /** createdWrite: the whole seconds of the moment of the row, 0 out of range; a forward its own time. */
    @Test
    public void a_sender_writes_the_seconds_of_its_row_and_a_forward_the_time_of_the_forward()
    {
        int cases = 0;
        for (final JsonElement e : large.getAsJsonArray("createdWrite"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String what = c.get("what").getAsString();
            final long created = c.get("expectCreated").getAsLong();
            assertEquals(what, created, LargeFileRules.createdOf(c.get("sentMs").getAsLong()));
            if (!c.get("originalSentMs").isJsonNull())
            {
                // A forward is a new row, sent when it is forwarded: the time of the file it forwards is not written.
                assertNotEquals(what, created, LargeFileRules.createdOf(c.get("originalSentMs").getAsLong()));
            }
            cases++;
        }
        assertEquals(7, cases);
    }

    /** createdRead: the time in milliseconds from a 01 11 and a BEGIN of v1, none from anything else or from 0. */
    @Test
    public void a_receiver_reads_the_time_from_the_packets_that_start_a_file_only()
    {
        int cases = 0;
        for (final JsonElement e : large.getAsJsonArray("createdRead"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String what = c.get("what").getAsString();
            final byte[] packet = hex(c.get("hex").getAsString());
            final long sentMs = c.get("expectSentMs").isJsonNull() ? 0L : c.get("expectSentMs").getAsLong();
            assertEquals(what, sentMs, LargeFileRules.createdSentMs(packet, packet.length));
            // The packet is read to the length toxcore gives, whatever the array holds after it.
            final byte[] longer = java.util.Arrays.copyOf(packet, packet.length + 64);
            assertEquals(what, sentMs, LargeFileRules.createdSentMs(longer, packet.length));
            cases++;
        }
        assertEquals(10, cases);
        assertEquals(0L, LargeFileRules.createdSentMs(null, 400));
        final byte[] begin = hex(large.getAsJsonObject("beginCreated").get("expectHex").getAsString());
        assertEquals("a length past the array is not read", 0L,
                     LargeFileRules.createdSentMs(java.util.Arrays.copyOf(begin, 300), begin.length));
    }

    /** singleCreated: the packet of a voice note of ours of six bytes, as send_group_image hands it to toxcore. */
    @Test
    public void the_single_packet_of_a_file_says_the_time_of_its_row_byte_for_byte() throws Exception
    {
        final JsonObject v = large.getAsJsonObject("singleCreated");
        final GroupMessage voice = ours(v.get("name").getAsString(), hex(v.get("dataHex").getAsString()),
                                        v.get("msgIdHex").getAsString(), v.get("sentMs").getAsLong());
        NgcGroupFileTransfer.sendGroupFileSmall(voice);
        final byte[] packet = Tox.packet(10_000L);
        assertNotNull("the voice note did not go", packet);
        assertEquals(v.get("expectHex").getAsString(), hex(packet));
        assertEquals(v.get("expectSentMs").getAsLong(), LargeFileRules.createdSentMs(packet, packet.length));
    }

    /** beginCreated: every BEGIN of a file says the time of its row, a resend's and one after a restart alike. */
    @Test
    public void every_begin_of_a_file_says_the_time_of_its_row_byte_for_byte()
    {
        final JsonObject v = large.getAsJsonObject("beginCreated");
        final String id = v.get("msgIdHex").getAsString();
        final long size = v.get("size").getAsLong();
        final int chunks = (int) LargeFileRules.chunks(size);
        // The vector's BEGIN has no tail (section 11.3): this video of ours has no picture to make one from.
        BeginTail.keepOurs(id, new byte[0]);
        final GroupMessage lesson = row(v.get("name").getAsString(), id, v.get("sentMs").getAsLong());
        final byte[] begin = NgcGroupFileTransfer.beginPacketFor(lesson, hex(id), size, chunks,
                                                                 NgcGroupFileTransfer.VERSION_V1, null, true);
        assertNotNull(begin);
        assertEquals(v.get("expectHex").getAsString(), hex(begin));
        assertEquals(v.get("expectSentMs").getAsLong(), LargeFileRules.createdSentMs(begin, begin.length));
        // A resend minutes later, and the row read again after a restart: the time of the row, not of the packet.
        final GroupMessage again = row(v.get("name").getAsString(), id, v.get("sentMs").getAsLong());
        assertArrayEquals(begin, NgcGroupFileTransfer.beginPacketFor(again, hex(id), size, chunks,
                                                                     NgcGroupFileTransfer.VERSION_V1, null, true));
    }

    /**
     * The shown cases of a group's file (s12 to s16): a member's file made from its packet as the paths that make its
     * row date it, ours as we sent it; the bubble, the row of the list and the head of a reply say the moment, and the
     * file keeps its place in the log by when it came.
     */
    @Test
    public void a_members_file_is_dated_by_its_time_never_after_it_came_and_keeps_its_place()
    {
        final byte[] single = hex(large.getAsJsonObject("singleCreated").get("expectHex").getAsString());
        int files = 0;
        for (final JsonElement e : time.getAsJsonObject("cases").getAsJsonArray("shown"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject f = c.getAsJsonObject("facts");
            if (!"group".equals(f.get("chat").getAsString()) || !"file".equals(f.get("kind").getAsString()))
            {
                continue;
            }
            final String name = c.get("name").getAsString();
            final long shown = c.getAsJsonObject("expect").get("shownMs").getAsLong();
            final boolean ours = f.get("ours").getAsBoolean();
            final GroupMessage m = new GroupMessage();
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            m.direction = ours ? 1 : 0;
            if (ours)
            {
                // As add_outgoing_file writes our row: sent now.
                m.sent_timestamp = f.get("sentMs").getAsLong();
                m.rcvd_timestamp = m.sent_timestamp;
            }
            else
            {
                // The packet its sender wrote: the whole seconds the case says, 0 for none.
                final long created = f.get("sentMs").isJsonNull() ? 0L : f.get("sentMs").getAsLong() / 1000L;
                final byte[] packet = single.clone();
                ByteBuffer.wrap(packet).putInt(LargeFileRules.CREATED_OFFSET, (int) created);
                final long arrived = f.get("arrivedMs").getAsLong();
                NgcGroupFileTransfer.dateTheirFile(m, LargeFileRules.createdSentMs(packet, packet.length), arrived);
                assertEquals(name, arrived, m.rcvd_timestamp);
                assertEquals(name + ": its place in the log", arrived,
                             GroupMessageLayoutHelper.effectiveSortTimestampMs(m));
            }
            assertEquals(name, shown, MessageClock.shownMs(m));
            assertEquals(name, shown, HelperGeneric.group_message_time_ms(m, ours));
            assertEquals(name, shown, AirRepository.shownMs(m));
            assertEquals(name, shown, HelperReply.replyDate(m));
            files++;
        }
        assertEquals(5, files);
    }

    /** A file kept before GRP-24, sent and came stamped when it came, and a member's live text say when they came. */
    @Test
    public void what_came_before_and_a_live_text_still_say_when_they_came()
    {
        final long came = 1_797_265_800_000L;
        final GroupMessage old = new GroupMessage();
        old.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        old.rcvd_timestamp = came;
        // The single packet's path took the clock twice.
        old.sent_timestamp = came + 1L;
        assertEquals(came, MessageClock.shownMs(old));
        assertEquals(came, HelperGeneric.group_message_time_ms(old, false));
        final GroupMessage text = new GroupMessage();
        text.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        text.rcvd_timestamp = came;
        text.sent_timestamp = came - 60_000L;
        assertEquals(came, MessageClock.shownMs(text));
        assertFalse(MessageClock.saysItsTime(text));
        assertTrue(MessageClock.saysItsTime(old));
    }

    /** The three paths that make the row of a member's file date it by its packet, and tell of it as it came. */
    @Test
    public void every_row_of_a_members_file_is_dated_by_its_packet_and_told_as_it_came()
    {
        final String group = read(JAVA + "HelperGroup.java");
        final String single = bare(body(group, "static void handle_incoming_group_file(long group_number,"));
        final String begin = bare(body(group, "static void handle_incoming_group_file_begin("));
        final String complete = bare(body(group, "static void handle_incoming_group_file_complete("));
        assertTrue(single.contains(bare("NgcGroupFileTransfer.dateTheirFile(m, LargeFileRules.createdSentMs(data, "
                                        + "(int) length), System.currentTimeMillis());")));
        for (final String made : new String[]{begin, complete})
        {
            assertTrue(made.contains(bare("NgcGroupFileTransfer.dateTheirFile(m, asm.sentMs, "
                                          + "System.currentTimeMillis());")));
        }
        for (final String made : new String[]{single, begin, complete})
        {
            assertFalse(made.contains("m.sent_timestamp="));
            assertFalse(made.contains("m.rcvd_timestamp="));
            assertFalse("told by the time it was sent", made.contains("m.sent_timestamp,m.tox_group_peer_pubkey"));
        }
        assertTrue(single.contains("m.rcvd_timestamp,m.tox_group_peer_pubkey,PushPreviewSeen.forGroupFile("));
        assertTrue(complete.contains("m.rcvd_timestamp,m.tox_group_peer_pubkey,PushPreviewSeen.forGroupFile("));
        assertTrue(bare(body(group, "static void notify_incoming_group_file(")).contains(
                "m.rcvd_timestamp,m.tox_group_peer_pubkey,PushPreviewSeen.forGroupFile(m.msg_id_hash));"));

        // The first BEGIN's time reaches the assembly its row is made from, a file taken at once or one that waits.
        final String take = bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "static void handleIncomingBegin("));
        assertTrue(take.contains(bare("final long sentMs = LargeFileRules.createdSentMs(data, length);")));
        assertTrue(take.contains(bare("meta.sentMs = sentMs;")));
        assertTrue(take.contains(bare("asm.sentMs = sentMs;")));
    }

    private GroupMessage ours(final String name, final byte[] data, final String idHex, final long sentMs)
            throws Exception
    {
        final File file = folder.newFile(name);
        Files.write(file.toPath(), data);
        final GroupMessage m = row(name, idHex, sentMs);
        m.filename_fullpath = file.getAbsolutePath();
        m.filesize = data.length;
        return m;
    }

    /** A row of a file of ours as add_outgoing_file writes it. */
    private static GroupMessage row(final String name, final String idHex, final long sentMs)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.msg_id_hash = idHex.toUpperCase(Locale.ROOT);
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.file_name = name;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = sentMs;
        m.text = "";
        m.message_id_tox = "";
        return m;
    }

    private static JsonObject json(final String path) throws Exception
    {
        final File file = new File(path);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static byte[] hex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return out.toString();
    }

    /** toxcore: one group, number 24, of us and one member online, direct; it keeps the packets handed to it. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        private static final long NUMBER = 24L;
        private static final long SELF = 0L;
        private static volatile String chatId;
        private static final List<byte[]> PACKETS = new CopyOnWriteArrayList<>();

        static void reset(final String id)
        {
            chatId = id;
            PACKETS.clear();
        }

        /** The first packet handed over, waiting up to {@code ms} for it; null when none came. */
        static byte[] packet(final long ms) throws InterruptedException
        {
            final long until = System.currentTimeMillis() + ms;
            while (PACKETS.isEmpty() && System.currentTimeMillis() < until)
            {
                Thread.sleep(20L);
            }
            return PACKETS.isEmpty() ? null : PACKETS.get(0);
        }

        private static boolean in(final long group_number)
        {
            return chatId != null && group_number == NUMBER;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[chat_id_buffer.remaining()];
            chat_id_buffer.duplicate().get(id);
            return (chatId != null && chatId.equalsIgnoreCase(hex(id))) ? NUMBER : -1L;
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return in(group_number) ? 2L : -1L;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return SELF;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            return in(group_number) ? new long[]{SELF, 1L} : null;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            return in(group_number) ? ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value
                                    : ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            final int connected = TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
            return in(group_number) ? connected : -1;
        }

        @Implementation
        protected static int tox_group_send_custom_packet(final long group_number, final int lossless,
                                                          final byte[] data, final int data_length)
        {
            if (!in(group_number))
            {
                return -1;
            }
            PACKETS.add(java.util.Arrays.copyOf(data, data_length));
            return 1;
        }
    }
}
