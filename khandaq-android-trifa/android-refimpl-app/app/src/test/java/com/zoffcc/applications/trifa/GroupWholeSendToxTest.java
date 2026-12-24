package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.GroupOwnOldTextsTest.Tox;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours to a group as it goes through HelperGroup to
 * toxcore (GroupOwnOldTextsTest.Tox stands in for it): the map right before toxcore takes the first part, signed by our
 * history-signing key, then the parts; a text that waits for the group waits whole, with no map, and goes so from the
 * queue, each part a row of its own. The lane of the group with the app's senders: a pass that finds it in use sends
 * nothing and one a moment later sends what waited, and the main thread comes back at once from every sender while the
 * lane is held long. Which way each text with no file goes (a forwarded text, the location pin, a caption whose files
 * were all refused: a text, by GroupWholeSend), and a caption with its file (in parts of its own, as before).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupOwnOldTextsTest.Tox.class})
public class GroupWholeSendToxTest
{
    private static final long AMINA = 3L;
    private static final long DANA = 4L;
    private static final String SELF_KEY = key("5E");
    private static final String AMINA_KEY = key("A1");
    private static final String DANA_KEY = key("D4");
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** Three parts of one message of the group. */
    private static final String LONG = GroupWholeSendTest.repeat("Peace be upon you all. ", 130).trim();
    private static final long FILE_SENT = 1_766_500_000_000L;
    private static final GroupWholeSend.Went NOTHING = (index, messageId) -> {
    };
    /** The caches of the paths are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(700L);

    private InMemoryOrma db;
    private Context context;
    private int appSelfConnection;
    private boolean appStarted;
    private Executor appWriter;
    private GroupResendSettle appSettle;
    private java.util.function.LongSupplier appClock;
    private java.util.function.BiConsumer<String, Long> appLook;
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private String group;
    private KeyPair hsk;
    /** The maps that went, each with how many texts toxcore had taken by then. */
    private final List<WentMap> maps = new CopyOnWriteArrayList<>();
    private final List<GroupWholeSendTest.Holder> holders = new ArrayList<>();
    private final List<ExecutorService> executors = new ArrayList<>();

    @Before
    public void setUp() throws Exception
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        appWriter = OwnSentLedger.writer;
        OwnSentLedger.writer = Runnable::run;
        OwnSentLedger.forgetRead();
        // Our own node online, directly, all along: a text goes at once (HelperGroup.own_node_group_wait_ms).
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        appSettle = HelperGroup.group_resend_settle;
        appClock = HelperGroup.group_resend_clock;
        appLook = HelperGroup.group_resend_look;
        HelperGroup.group_resend_settle = new GroupResendSettle();
        HelperGroup.group_resend_clock = now::get;
        HelperGroup.group_resend_look = (key, ms) -> {
        };
        appStarted = TrifaToxService.is_tox_started;

        hsk = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        GroupWholeMap.useForTest(new Keys(), (id, packet) -> maps.add(new WentMap(id, packet, Tox.texts().size())));
        // The test's thread is the main one to Robolectric; the senders of the app run off it.
        GroupWholeSend.useForTest(null, () -> false, null);

        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6E);
        chatId[31] = (byte) GROUPS.incrementAndGet();
        Tox.reset(chatId);
        Tox.join(GROUP_NUMBERS.incrementAndGet(), SELF_KEY);
        Tox.member(AMINA, AMINA_KEY, "Amina");
        Tox.member(DANA, DANA_KEY, "Dana");
        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
        HelperGroup.new_or_updated_group(Tox.group, "", group, PRIVATE);
    }

    @After
    public void tearDown() throws Exception
    {
        for (final GroupWholeSendTest.Holder holder : holders)
        {
            holder.release();
        }
        for (final ExecutorService executor : executors)
        {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
        TrifaToxService.is_tox_started = appStarted;
        GroupWholeSend.useForTest(null, null, null);
        GroupWholeMap.useForTest(null, null);
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        HelperGroup.group_resend_settle = appSettle;
        HelperGroup.group_resend_clock = appClock;
        HelperGroup.group_resend_look = appLook;
        OwnSentLedger.forgetRead();
        OwnSentLedger.writer = appWriter;
        TrifaToxService.orma = null;
        Tox.reset(new byte[32]);
    }

    // ---- through toxcore ----

    /** 7.1 and 7.3: the map once, right before toxcore takes the first part, then the parts in their order. */
    @Test
    public void a_long_message_goes_to_toxcore_as_its_map_right_before_its_first_part_then_its_parts() throws Exception
    {
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        assertEquals(3, parts.size());
        final List<Long> ids = new ArrayList<>();
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, Tox.group, parts, () -> false, true,
                                                             (index, id) -> ids.add(id));
        assertEquals(3, stop.at);
        assertEquals(parts, Tox.texts());
        assertEquals(1, maps.size());
        assertEquals("right before toxcore took the first part", 0, maps.get(0).textsBefore);
        assertEquals(group, maps.get(0).groupId);
        assertEquals(3, ids.size());
        assertEquals("one message id a part", 3L, ids.stream().distinct().count());

        // The map says the parts, signed by our history-signing key in the group.
        final byte[] packet = maps.get(0).packet;
        assertTrue(GroupWholeMap.isWholeMap(packet, packet.length));
        assertEquals(GroupWholeMap.length(3), packet.length);
        final GroupWholeMap.Read map = GroupWholeMap.read(packet, packet.length);
        assertNotNull(map);
        assertArrayEquals(utf8Lengths(parts), map.lengths);
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(LONG.getBytes(StandardCharsets.UTF_8)), map.sha);
        assertTrue(GroupWholeMap.verifies(NgcHskStore.fromHex(group), NgcHskStore.fromHex(SELF_KEY), map,
                                          GroupFileSignatureTest.raw(hsk)));
    }

    @Test
    public void a_message_of_one_part_goes_to_toxcore_with_no_map()
    {
        assertEquals(1, GroupWholeSend.send(group, Tox.group, Collections.singletonList("Salam"), () -> false, true,
                                            NOTHING).at);
        assertEquals(Collections.singletonList("Salam"), Tox.texts());
        assertTrue(maps.isEmpty());
    }

    /** 7.1: a first part that waits sends no map: toxcore runs it only when it takes the part. */
    @Test
    public void while_our_node_is_not_online_a_long_message_waits_whole_with_no_map()
    {
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, Tox.group, GroupWholeSend.partsOf(LONG),
                                                             () -> false, true, NOTHING);
        assertEquals(0, stop.at);
        assertEquals(HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED, stop.result);
        assertTrue(Tox.texts().isEmpty());
        assertTrue(maps.isEmpty());
    }

    /**
     * 7.1: a message that waited whole goes from the queue as one that goes now: its map, then its parts, cut from its
     * words as they are now. Its row takes the first part, with its id; each part after it is a row of its own, with
     * its id, a millisecond after the one before; none waits.
     */
    @Test
    public void a_long_message_that_waited_goes_from_the_queue_as_its_map_and_its_parts_each_a_row()
    {
        final GroupMessage waited = insertOwn(LONG, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);

        final List<String> parts = GroupWholeSend.partsOf(LONG);
        assertEquals(parts, Tox.texts());
        assertEquals(1, maps.size());
        assertEquals(0, maps.get(0).textsBefore);
        assertRowsOfTheParts(waited, parts);
    }

    /**
     * 7.1: a text that waits for the group waits whole and is cut as it goes. A long text with no file sent while our
     * node is not online is one row under PENDING, whole; once our node is online and the peers of the group have
     * confirmed, the queue sends its map and its parts, each part a row.
     */
    @Test(timeout = 30_000L)
    public void a_long_text_that_waits_is_one_row_whole_and_goes_from_the_queue_as_its_map_and_its_parts()
            throws Exception
    {
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG);
        final List<GroupMessage> waiting = ownRows();
        assertEquals("one row, whole", 1, waiting.size());
        assertEquals(LONG, waiting.get(0).text);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, waiting.get(0).message_id_tox);
        assertTrue(Tox.texts().isEmpty());
        assertTrue(maps.isEmpty());

        // Our node comes back; the queue waits until the count of the group's confirmed peers stood still for 3 s, and
        // looks at the group again meanwhile. Each look does what the app's does (HelperGroup's
        // look_at_group_queue_later): on a thread of its own once its wait is over, here by the clock of the test, it
        // tells the wait that it came and asks for a pass of the queue.
        final ExecutorService timer = executor(Executors.newSingleThreadExecutor());
        HelperGroup.group_resend_look = (key, ms) -> timer.execute(() -> {
            now.addAndGet(ms);
            HelperGroup.group_resend_settle.looked(key);
            HelperGroup.schedule_pending_group_message_flush(key);
        });
        TrifaToxService.is_tox_started = true;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        HelperGroup.flush_pending_group_messages(group);
        waitFor(() -> ownRows().size() == 3);
        assertEquals(GroupWholeSend.partsOf(LONG), Tox.texts());
        assertEquals(1, maps.size());
        assertEquals(0, maps.get(0).textsBefore);
        assertRowsOfTheParts(waiting.get(0), GroupWholeSend.partsOf(LONG));
    }

    /**
     * A pass of the queue never waits for the lane (it runs on toxcore's thread too): one that finds it in use sends
     * nothing, and one a moment later sends what waited.
     */
    @Test(timeout = 30_000L)
    public void a_pass_that_finds_the_lane_in_use_sends_nothing_and_one_after_it_sends_what_waited() throws Exception
    {
        final GroupMessage waited = insertOwn(LONG, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        TrifaToxService.is_tox_started = true;
        final GroupWholeSendTest.Holder holder = hold(group);
        final long start = System.nanoTime();
        HelperGroup.flush_pending_group_messages(group);
        assertTrue("the pass did not wait", GroupWholeSendTest.msSince(start) < GroupWholeSendTest.AT_ONCE_MS);
        assertTrue(Tox.texts().isEmpty());
        assertTrue(maps.isEmpty());
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(waited.id).message_id_tox);

        holder.release();
        // The pass a moment later runs on a thread of its own: its last row is written right after its last part.
        waitFor(() -> ownRows().size() == 3);
        assertEquals(GroupWholeSend.partsOf(LONG), Tox.texts());
        assertEquals(1, maps.size());
        assertRowsOfTheParts(waited, GroupWholeSend.partsOf(LONG));
    }

    /**
     * The main thread never takes a lane: with the lane of the group held long elsewhere, every sender of the app comes
     * back at once there, and nothing goes: a send, a caption with its file, a text with no file, a flush of the queue
     * (a tap on Retry) and the notice of a large file. Once the lane is free each goes, off the main thread, in the
     * order they were handed over; a whole goes with nothing of ours between its map and its last part.
     */
    @Test(timeout = 60_000L)
    public void the_main_thread_comes_back_at_once_from_every_sender_while_the_lane_is_held_long() throws Exception
    {
        final Thread main = Thread.currentThread();
        // The thread the attachments' queue hands a group its texts on (OutgoingAttachmentQueue.inGroupOrder).
        final ExecutorService queue = executor(Executors.newSingleThreadExecutor());
        GroupWholeSend.useForTest(null, () -> Thread.currentThread() == main, queue);
        insertOwn("Waited", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        TrifaToxService.is_tox_started = true;
        final GroupWholeSendTest.Holder holder = hold(group);
        final List<String> parts = GroupWholeSend.partsOf(LONG);

        final long start = System.nanoTime();
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, Tox.group, parts, () -> false, true, NOTHING);
        MediaSendPreviewHelper.sendGroupCaption(context, group, "With its photo", FILE_SENT);
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG);
        HelperGroup.flush_pending_group_messages(group);
        LargeFileOffer.sendNotice(Tox.group, group, "A large file");
        final long ms = GroupWholeSendTest.msSince(start);
        assertTrue("the main thread waited " + ms + " ms", ms < GroupWholeSendTest.AT_ONCE_MS);
        assertEquals(GroupWholeSend.LANE_IN_USE, stop.result);
        assertTrue("nothing went while the lane was held", Tox.texts().isEmpty());
        assertTrue(maps.isEmpty());
        assertTrue("the lane still held elsewhere", holder.holds());

        holder.release();
        queue.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
        waitFor(() -> Tox.texts().contains("Waited"));
        final List<String> texts = Tox.texts();
        final List<String> handedOver = new ArrayList<>();
        handedOver.add("With its photo");
        handedOver.addAll(parts);
        handedOver.add("A large file");
        final List<String> withoutThePass = new ArrayList<>(texts);
        assertTrue(withoutThePass.remove("Waited"));
        assertEquals(handedOver, withoutThePass);
        final int first = texts.indexOf(parts.get(0));
        assertEquals("nothing between the map and the last part", parts, texts.subList(first, first + parts.size()));
        assertEquals(1, maps.size());
        assertEquals(first, maps.get(0).textsBefore);
    }

    // ---- which way a text with no file goes ----

    /**
     * A forwarded text with no file (AirForwardSend hands it to sendGroupCaption with no file) goes as a text: the map
     * of its parts, then the parts, the header lines of the forward in the first; each part a row of ours as it went.
     */
    @Test
    public void a_forwarded_text_with_no_file_goes_as_a_text_with_its_header_lines_in_its_first_part()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final String lines = AirForward.MARK + "Forwarded from Family\n" + AirForward.MARK + "Maryam\n";
        final String forward = lines + LONG;
        MediaSendPreviewHelper.sendGroupCaption(context, group, forward);

        final List<String> parts = partsAtSend(forward, lines.length());
        assertEquals(3, parts.size());
        assertTrue(parts.get(0).startsWith(lines));
        assertEquals(wentAsAText(parts), wire.events);
        assertTrue("not by the parts of a caption", Tox.texts().isEmpty());
        assertOwnRows(parts);
    }

    /** The location pin (GroupMessageListActivity) goes as a text: one message of the group. */
    @Test
    public void the_location_pin_goes_as_a_text()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final String pin = HelperLocationMessage.encode(41.00820, 28.97840);
        MediaSendPreviewHelper.sendGroupCaption(context, group, pin);
        assertEquals(Collections.singletonList(pin + " (wakes)"), wire.events);
        assertTrue(Tox.texts().isEmpty());
        assertOwnRows(Collections.singletonList(pin));
    }

    /** A caption whose files were all refused (MediaSendPreviewHelper, OutgoingAttachmentQueue) goes as a text. */
    @Test
    public void a_caption_whose_files_were_all_refused_goes_as_a_text()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final String caption = GroupWholeSendTest.repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ",
                                                         150).trim();
        MediaSendPreviewHelper.sendGroupCaption(context, group, caption);
        final List<String> parts = partsAtSend(caption, 0);
        assertTrue(parts.size() > 1);
        assertEquals(wentAsAText(parts), wire.events);
        assertTrue(Tox.texts().isEmpty());
        assertOwnRows(parts);
    }

    /**
     * R7: a caption with its file goes as before, in parts of its own (AirGroupModel.textParts) with no map, dated just
     * after its file, in the lane of the group.
     */
    @Test
    public void a_caption_with_its_file_goes_as_before_in_parts_of_its_own()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final String caption = GroupWholeSendTest.repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ",
                                                         150).trim();
        MediaSendPreviewHelper.sendGroupCaption(context, group, caption, FILE_SENT);
        final List<String> parts = new ArrayList<>();
        for (final int[] part : AirGroupModel.textParts(caption, caption))
        {
            parts.add(caption.substring(part[0], part[1]));
        }
        assertTrue(parts.size() > 1);
        assertTrue("not by GroupWholeSend", wire.events.isEmpty());
        assertEquals(parts, Tox.texts());
        assertTrue(maps.isEmpty());
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts.size(), rows.size());
        for (int i = 0; i < rows.size(); i++)
        {
            assertEquals(parts.get(i), rows.get(i).text);
            assertEquals(FILE_SENT + 1L + i, rows.get(i).sent_timestamp);
        }
    }

    // ---- values ----

    /** A map as it went to the group, and how many texts toxcore had taken by then. */
    private static final class WentMap
    {
        final String groupId;
        final byte[] packet;
        final int textsBefore;

        WentMap(final String groupId, final byte[] packet, final int textsBefore)
        {
            this.groupId = groupId;
            this.packet = packet;
            this.textsBefore = textsBefore;
        }
    }

    /** Our keys in the group: our key in it, and a history-signing key of the test. */
    private final class Keys implements GroupLiveSignature.Keys
    {
        @Override
        public String ours(final String groupId)
        {
            return SELF_KEY;
        }

        @Override
        public byte[] sign(final String groupId, final byte[] preimage)
        {
            return GroupFileSignatureTest.jdkSign(hsk, preimage);
        }

        @Override
        public byte[] theirs(final String groupId, final String memberKey)
        {
            return null;
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return GroupFileSignatureTest.jdkVerify(hskPub, preimage, sig);
        }
    }

    private GroupWholeSendTest.Wire useWire()
    {
        final GroupWholeSendTest.Wire wire = new GroupWholeSendTest.Wire();
        GroupWholeSend.useForTest(wire, () -> false, null);
        return wire;
    }

    private GroupWholeSendTest.Holder hold(final String groupId) throws InterruptedException
    {
        final GroupWholeSendTest.Holder holder = GroupWholeSendTest.Holder.start(groupId);
        holders.add(holder);
        return holder;
    }

    private ExecutorService executor(final ExecutorService executor)
    {
        executors.add(executor);
        return executor;
    }

    /** The parts of the one message text goes as, cut as a text from the field is, its first head chars its head. */
    private static List<String> partsAtSend(final String text, final int head)
    {
        final List<MessageSplitter.GroupCut> messages =
                MessageSplitter.groupMessages(text, head, AirGroupModel.COMPOSE_LIMIT_BYTES);
        assertEquals(1, messages.size());
        final List<String> parts = new ArrayList<>();
        for (final int[] part : messages.get(0).parts)
        {
            parts.add(text.substring(part[0], part[1]));
        }
        return parts;
    }

    /** What the wire of the test takes of a text: the map of its parts when there are more, then the parts. */
    private static List<String> wentAsAText(final List<String> parts)
    {
        final List<String> events = new ArrayList<>();
        if (parts.size() > 1)
        {
            events.add("map " + String.join("|", parts));
        }
        for (int i = 0; i < parts.size(); i++)
        {
            events.add(parts.get(i) + (i == 0 ? " (wakes)" : ""));
        }
        return events;
    }

    /** Our rows of the group, one a part as it went, a millisecond apart, none waiting. */
    private void assertOwnRows(final List<String> parts)
    {
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts.size(), rows.size());
        for (int i = 0; i < rows.size(); i++)
        {
            assertEquals(parts.get(i), rows.get(i).text);
            assertEquals(rows.get(0).sent_timestamp + i, rows.get(i).sent_timestamp);
            assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(i).message_id_tox);
        }
    }

    /** The row that waited took the first part and its id; each part after it a row of its own, with its id. */
    private void assertRowsOfTheParts(final GroupMessage waited, final List<String> parts)
    {
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts.size(), rows.size());
        assertEquals("the row that waited", waited.id, rows.get(0).id);
        final List<String> ids = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++)
        {
            final GroupMessage row = rows.get(i);
            assertEquals(parts.get(i), row.text);
            assertEquals(waited.sent_timestamp + i, row.sent_timestamp);
            assertEquals(1, row.direction);
            assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row.message_id_tox);
            ids.add(row.message_id_tox);
        }
        assertEquals("one id a part", parts.size(), ids.stream().distinct().count());
    }

    /** Our own rows of the group, oldest first. */
    private List<GroupMessage> ownRows()
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (group.equalsIgnoreCase(row.group_identifier) && row.direction == 1)
            {
                out.add(row);
            }
        }
        out.sort(Comparator.comparingLong((GroupMessage m) -> m.sent_timestamp).thenComparingLong(m -> m.id));
        return out;
    }

    private GroupMessage row(final long id)
    {
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (row.id == id)
            {
                return row;
            }
        }
        throw new AssertionError("no row " + id);
    }

    /** Our own row of text in the group, as the chat writes it: under PENDING while it waits here. */
    private GroupMessage insertOwn(final String text, final String messageIdTox)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = Tox.self.toUpperCase(Locale.ROOT);
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = text;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.message_id_tox = messageIdTox;
        m.id = HelperGroup.insert_into_group_message_db(m, false);
        assertTrue(m.id > 0L);
        return m;
    }

    private static int[] utf8Lengths(final List<String> parts)
    {
        final int[] out = new int[parts.size()];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = parts.get(i).getBytes(StandardCharsets.UTF_8).length;
        }
        return out;
    }

    /** Until it holds, for 20 s at most. */
    private static void waitFor(final BooleanSupplier holds) throws InterruptedException
    {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!holds.getAsBoolean())
        {
            assertTrue("in time", System.nanoTime() < until);
            Thread.sleep(25L);
        }
    }

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }
}
