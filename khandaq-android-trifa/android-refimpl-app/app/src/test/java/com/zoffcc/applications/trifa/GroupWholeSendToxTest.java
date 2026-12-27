package com.zoffcc.applications.trifa;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours to a group as it goes through HelperGroup to
 * toxcore (GroupOwnOldTextsTest.Tox stands in for it): the map right before toxcore takes the first part, signed by our
 * history-signing key, then the parts; a text that waits for the group waits whole, with no map, and goes so from the
 * queue, each part a row of its own. The lane of the group with the app's senders: a pass that finds it in use sends
 * nothing and one a moment later sends what waited, and the main thread comes back at once from every sender while the
 * lane is held long. Which way each text with no file goes (a forwarded text, the location pin, a caption whose files
 * were all refused: a text, by GroupWholeSend), and a caption with its file (in parts of its own, as before). A whole
 * of ours as it is written (GroupWholeBook, 7.9); the rest of one that waits, which goes first, with no map, every
 * other text of ours waiting behind it, and what a refusal leaves; pieces whose map did not go, which wait as any text
 * does; the dates of the rows of a text, which keep the rows of two messages and of two texts apart (7.1).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupOwnOldTextsTest.Tox.class})
public class GroupWholeSendToxTest
{
    private static final long PERSON_A = 3L;
    private static final long DANA = 4L;
    private static final String SELF_KEY = key("5E");
    private static final String PERSON_A_KEY = key("A1");
    private static final String DANA_KEY = key("D4");
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** Three parts of one message of the group. */
    private static final String LONG = GroupWholeSendTest.repeat("Peace be upon you all. ", 130).trim();
    /** KHANDAQ (GRP-16): a topic of the group, and the block its texts open with (docs/DESIGN-group-topics.md 12.2). */
    private static final String TOPIC = "91afa260d5159acd";
    private static final String TOPIC_BLOCK = "[KQ|t|" + TOPIC + "]\n";
    private static final long FILE_SENT = 1_766_500_000_000L;
    private static final GroupWholeSend.Went NOTHING = (index, messageId) -> {
    };
    /** The caches of the paths are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(700L);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    /** The table of GroupWholeBook on a real SQLite file, for the tests that read it (useBook). */
    private SQLiteDatabase book;
    private java.sql.Connection appConnection;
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
        Tox.member(PERSON_A, PERSON_A_KEY, "Ample");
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
        GroupWholeSend.useClockForTest(null);
        GroupWholeMap.useForTest(null, null);
        if (book != null)
        {
            OrmaDatabase.sqldb = appConnection;
            book.close();
        }
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        HelperGroup.group_resend_settle = appSettle;
        HelperGroup.group_resend_clock = appClock;
        HelperGroup.group_resend_look = appLook;
        OwnSentLedger.forgetRead();
        OwnSentLedger.writer = appWriter;
        TrifaToxService.orma = null;
        Tox.reset(new byte[32]);
        // KHANDAQ (GRP-16): no group is known to have topics after a test of one.
        ForumTopicPlaces.everythingGone();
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
     * order they were handed over; a whole goes with nothing of ours between its map and its last part. The text that
     * waited and the notice stand anywhere among them: the caption and the text wait behind the text that waited and
     * go from the queue with it (7.1), and the notice waits behind no text.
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
        MediaSendPreviewHelper.sendGroupCaption(context, group, "With its photo", FILE_SENT, null);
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
        waitFor(() -> Tox.texts().containsAll(Arrays.asList("Waited", "With its photo", "A large file",
                                                            parts.get(parts.size() - 1))));
        final List<String> texts = Tox.texts();
        final List<String> handedOver = new ArrayList<>();
        handedOver.add("With its photo");
        handedOver.addAll(parts);
        final List<String> withoutThePass = new ArrayList<>(texts);
        assertTrue(withoutThePass.remove("Waited"));
        assertTrue(withoutThePass.remove("A large file"));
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
        final String lines = AirForward.MARK + "Forwarded from Family\n" + AirForward.MARK + "Marble\n";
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
        MediaSendPreviewHelper.sendGroupCaption(context, group, caption, FILE_SENT, null);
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

    // ---- a whole of ours as it is written, its rest, and the dates of a text (7.1, 7.9) ----

    /**
     * 7.9: a whole of ours as it went is written as one: the row of its first part is its first, each part after it
     * takes it with its place from 1, and the book keeps the whole's words and its map as it went. A message of one
     * part is no whole, nor one whose map did not go: their rows are messages of their own, as before. The three
     * texts go in one millisecond of the clock, and their dates keep their rows apart (7.1).
     */
    @Test
    public void our_whole_is_written_as_one_and_the_book_keeps_its_words_and_its_map()
    {
        useBook();
        final long t0 = System.currentTimeMillis();
        GroupWholeSend.useClockForTest(() -> t0);
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        assertEquals(3, parts.size());
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG);
        assertEquals(wentAsAText(parts), wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals(3, rows.size());
        assertOneWhole(rows);
        final GroupWholeBook.Entry entry = GroupWholeBook.of(rows.get(0).id);
        assertNotNull(entry);
        assertEquals(LONG, entry.words);
        assertArrayEquals(mapOf(parts), entry.map);

        MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
        wire.mapGoes = false;
        final String other = LONG + " Amin.";
        MediaSendPreviewHelper.sendGroupCaption(context, group, other);
        final List<GroupMessage> after = ownRows().subList(3, ownRows().size());
        assertEquals(1 + GroupWholeSend.partsOf(other).size(), after.size());
        assertNoWhole(after);
        for (final GroupMessage row : after)
        {
            assertNull(GroupWholeBook.of(row.id));
        }
    }

    /**
     * 7.9: a long text that waited whole is written as one as it goes from the queue: its row takes the first part and
     * is the first of the whole, each part after it a row of the whole; the book keeps its words and its map.
     */
    @Test
    public void a_long_text_that_waited_is_written_as_one_whole_as_it_goes_from_the_queue()
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final GroupMessage waited = insertOwn(LONG, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);

        final List<String> parts = GroupWholeSend.partsOf(LONG);
        assertEquals(wentFromTheQueue(parts), wire.events);
        assertRowsOfTheParts(waited, parts);
        final List<GroupMessage> rows = ownRows();
        assertOneWhole(rows);
        final GroupWholeBook.Entry entry = GroupWholeBook.of(waited.id);
        assertNotNull(entry);
        assertEquals(LONG, entry.words);
        assertArrayEquals(mapOf(parts), entry.map);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3, docs/LONG-TEXTS.md 7.1 and 7.4): a long text of
     * a topic that waited goes from the queue as one of General does, cut without its block in the 1348 bytes a part
     * leaves after it: its map is of the parts without their block, so their lengths and their hash are those of its
     * words, and every part goes with the block. Each part is a row of its own in the topic; the book keeps the
     * whole's words, the block of its first part before them, and its map.
     */
    @Test
    public void a_long_text_of_a_topic_that_waited_goes_with_its_block_in_every_part_and_none_in_its_map()
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final GroupMessage waited = insertOwn(TOPIC_BLOCK + LONG, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        assertEquals(TOPIC, waited.forum_topic);
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);

        final List<String> words = new ArrayList<>();
        for (final int[] part : MessageSplitter.groupPartRanges(LONG, 0, AirGroupModel.COMPOSE_LIMIT_BYTES - 24))
        {
            words.add(LONG.substring(part[0], part[1]));
        }
        assertEquals(3, words.size());
        final List<String> parts = new ArrayList<>();
        for (final String part : words)
        {
            parts.add(TOPIC_BLOCK + part);
        }
        final List<String> events = new ArrayList<>();
        events.add("map " + String.join("|", words));
        events.addAll(parts);
        assertEquals(events, wire.events);
        assertRowsOfTheParts(waited, parts);
        final List<GroupMessage> rows = ownRows();
        assertOneWhole(rows);
        for (final GroupMessage row : rows)
        {
            assertEquals("the row of " + row.whole_index, TOPIC, row.forum_topic);
        }
        final GroupWholeBook.Entry entry = GroupWholeBook.of(waited.id);
        assertNotNull(entry);
        assertEquals(TOPIC_BLOCK + LONG, entry.words);
        assertArrayEquals(mapOf(words), entry.map);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3): a long text from the field to a topic goes as
     * its map and its parts, cut in the 1348 bytes a part has after the block (AirGroupModel.textMessages): the block
     * opens every part as it goes and in its row, which stands in the topic, and the map is of the parts without it.
     * The book keeps the block and the words of the whole (docs/LONG-TEXTS.md 7.4).
     */
    @Test
    public void a_long_text_of_a_topic_from_the_field_goes_with_its_block_in_every_part_and_none_in_its_map()
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final List<MessageSplitter.GroupCut> messages = AirGroupModel.textMessages(LONG, TOPIC);
        final List<String> words = wordsOfTopic(LONG);
        assertEquals(1, messages.size());
        assertEquals(words, partsOf(LONG, messages.get(0)));
        final GroupWholeSend.Stop stop = GroupWholeSend.sendText(group, Tox.group, LONG, messages,
                                                                 GroupWholeSend.dated(group, 1), fieldRows(), TOPIC);
        assertEquals(3, stop.at);
        assertEquals(0L, stop.result);
        final List<String> parts = withBlock(words);
        final List<String> events = new ArrayList<>();
        events.add("map " + String.join("|", words));
        events.add(parts.get(0) + " (wakes)");
        events.addAll(parts.subList(1, 3));
        assertEquals(events, wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts, texts(rows));
        assertOneWhole(rows);
        for (final GroupMessage row : rows)
        {
            assertEquals(TOPIC, row.forum_topic);
            assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row.message_id_tox);
        }
        final GroupWholeBook.Entry entry = GroupWholeBook.of(rows.get(0).id);
        assertNotNull(entry);
        assertEquals(TOPIC_BLOCK + LONG, entry.words);
        assertArrayEquals(mapOf(words), entry.map);
    }

    /**
     * What waits of a text of a topic waits with its block: the rest of a whole whose second part waits, each row of
     * it with the block, and a text that waits whole, which then goes from the queue as a text of the topic.
     */
    @Test
    public void what_waits_of_a_text_of_a_topic_waits_with_its_block()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = withBlock(wordsOfTopic(LONG));
        wire.waitsAt = parts.get(1);
        GroupWholeSend.sendText(group, Tox.group, LONG, AirGroupModel.textMessages(LONG, TOPIC),
                                GroupWholeSend.dated(group, 1), fieldRows(), TOPIC);
        assertEquals(Arrays.asList("map " + String.join("|", wordsOfTopic(LONG)), parts.get(0) + " (wakes)",
                                   "waits " + parts.get(1)), wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts, texts(rows));
        assertOneWhole(rows);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(1).message_id_tox);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(2).message_id_tox);
        for (final GroupMessage row : rows)
        {
            assertEquals(TOPIC, row.forum_topic);
        }

        final String other = "Is the lesson at five? " + LONG;
        wire.waits = true;
        GroupWholeSend.sendText(group, Tox.group, other, AirGroupModel.textMessages(other, TOPIC),
                                GroupWholeSend.dated(group, 1), fieldRows(), TOPIC);
        final List<GroupMessage> after = ownRows().subList(3, ownRows().size());
        assertEquals(Collections.singletonList(TOPIC_BLOCK + other), texts(after));
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, after.get(0).message_id_tox);
        assertEquals(TOPIC, after.get(0).forum_topic);
        assertEquals(withBlock(wordsOfTopic(other)), GroupWholeSend.partsOf(after.get(0).text));
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3): a caption of a topic with its file goes as one
     * of General does, in parts of its own dated just after its file, each opening with the block of the topic and cut
     * in the 1348 bytes a part has after it; its rows stand in the topic.
     */
    @Test
    public void a_caption_of_a_topic_with_its_file_goes_with_its_block_in_every_part()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final String caption = GroupWholeSendTest.repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ",
                                                         150).trim();
        MediaSendPreviewHelper.sendGroupCaption(context, group, caption, FILE_SENT, TOPIC);
        final List<String> parts = captionOfTopic(caption);
        assertTrue(parts.size() > 1);
        assertTrue("not by GroupWholeSend", wire.events.isEmpty());
        assertEquals(parts, Tox.texts());
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts, texts(rows));
        for (int i = 0; i < rows.size(); i++)
        {
            assertEquals(FILE_SENT + 1L + i, rows.get(i).sent_timestamp);
            assertEquals(TOPIC, rows.get(i).forum_topic);
            assertTrue(AirUtf8Limit.nativeLength(rows.get(i).text) <= AirGroupModel.COMPOSE_LIMIT_BYTES);
        }
    }

    /** From the main thread a caption of a topic goes off it, on the queue's thread, with its block just the same. */
    @Test(timeout = 60_000L)
    public void a_caption_of_a_topic_from_the_main_thread_goes_off_it_with_its_block() throws Exception
    {
        final Thread main = Thread.currentThread();
        final ExecutorService queue = executor(Executors.newSingleThreadExecutor());
        GroupWholeSend.useForTest(null, () -> Thread.currentThread() == main, queue);
        MediaSendPreviewHelper.sendGroupCaption(context, group, "With its photo", FILE_SENT, TOPIC);
        queue.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
        waitFor(() -> ownRows().size() == 1);
        assertEquals(Collections.singletonList(TOPIC_BLOCK + "With its photo"), Tox.texts());
        assertEquals(TOPIC_BLOCK + "With its photo", ownRows().get(0).text);
        assertEquals(TOPIC, ownRows().get(0).forum_topic);
    }

    /** Inbox #47: a caption of a topic written with its batch waits held, every row with the block of the topic. */
    @Test
    public void a_caption_of_a_topic_written_with_its_batch_waits_with_its_block()
    {
        final String caption = GroupWholeSendTest.repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ",
                                                         150).trim();
        final List<Long> written = MediaSendPreviewHelper.writeWaitingGroupCaption(group, caption, FILE_SENT, TOPIC);
        try
        {
            final List<String> parts = captionOfTopic(caption);
            assertEquals(parts.size(), written.size());
            final List<GroupMessage> rows = ownRows();
            assertEquals(parts, texts(rows));
            for (int i = 0; i < rows.size(); i++)
            {
                assertEquals(FILE_SENT + 1L + i, (long) written.get(i));
                assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(i).message_id_tox);
                assertEquals(TOPIC, rows.get(i).forum_topic);
                assertTrue(GroupCaptionHold.holds(group, written.get(i)));
            }
        }
        finally
        {
            for (final long at : written)
            {
                GroupCaptionHold.drop(group, at);
            }
        }
    }

    /** The parts of a caption of the topic: cut in the room after the block, each opening with it. */
    private static List<String> captionOfTopic(final String caption)
    {
        final List<String> parts = new ArrayList<>();
        for (final int[] part : MessageSplitter.ranges(caption, 0, AirGroupModel.COMPOSE_LIMIT_BYTES - 24))
        {
            parts.add(TOPIC_BLOCK + caption.substring(part[0], part[1]));
        }
        return parts;
    }

    /**
     * A text of a topic with no file (the location pin, a caption whose files were all refused) goes as a long text
     * from the field of the topic goes: its map of the parts without the block, then each part with it.
     */
    @Test
    public void a_text_of_a_topic_with_no_file_goes_as_one_from_the_field_of_the_topic()
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG, 0L, TOPIC);
        final List<String> words = wordsOfTopic(LONG);
        final List<String> parts = withBlock(words);
        final List<String> events = new ArrayList<>();
        events.add("map " + String.join("|", words));
        events.add(parts.get(0) + " (wakes)");
        events.addAll(parts.subList(1, 3));
        assertEquals(events, wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts, texts(rows));
        for (final GroupMessage row : rows)
        {
            assertEquals(TOPIC, row.forum_topic);
        }
        assertEquals(TOPIC_BLOCK + LONG, GroupWholeBook.of(rows.get(0).id).words);
    }

    /** A text of a topic that fits one message goes from the queue as it waited, its block and all, with no map. */
    @Test
    public void a_short_text_of_a_topic_that_waited_goes_as_it_is()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final GroupMessage waited = insertOwn(TOPIC_BLOCK + "Is the lesson at five?",
                                              HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.singletonList(TOPIC_BLOCK + "Is the lesson at five?"), wire.events);
        assertRowsOfTheParts(waited, Collections.singletonList(TOPIC_BLOCK + "Is the lesson at five?"));
        assertEquals(TOPIC, ownRows().get(0).forum_topic);
    }

    /**
     * 7.1: when a part after the first of a whole of ours waits for the group, the parts from it on wait as its rest,
     * each a row of the whole, dated as it would have gone. Every other text of ours to the group waits behind it,
     * even once the group takes texts again, and wakes the members away as one that waits does (a text from the field
     * goes by the same GroupWholeSend.sendText). The queue sends the rest first, in one hold of the lane, with no map
     * and no wake, then the text: the members get them in this order. The text is sent in the millisecond of the
     * whole by the clock, and its row is dated after the rows of the whole (7.1).
     */
    @Test(timeout = 30_000L)
    public void the_rest_of_a_whole_goes_first_and_a_text_sent_meanwhile_waits_behind_it() throws Exception
    {
        useBook();
        final long t0 = System.currentTimeMillis();
        GroupWholeSend.useClockForTest(() -> t0);
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        final List<GroupMessage> rows = restOfLongWaits(wire, parts);
        assertNotNull(GroupWholeBook.of(rows.get(0).id));

        // The group takes texts again, before a pass of the queue: the text waits behind the rest.
        wire.waits = false;
        wire.waitsAt = null;
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
        assertEquals("behind the rest Salam (wakes)", wire.events.get(wire.events.size() - 1));
        final GroupMessage salam = ownRows().get(3);
        assertEquals("Salam", salam.text);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, salam.message_id_tox);
        assertTrue("after the rows of the whole", salam.sent_timestamp > rows.get(2).sent_timestamp);

        wire.events.clear();
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList(parts.get(1), parts.get(2), "Salam"), wire.events);
        final List<GroupMessage> sent = ownRows();
        assertEquals(4, sent.size());
        assertOneWhole(sent.subList(0, 3));
        assertNoWhole(sent.subList(3, 4));
        for (final GroupMessage row : sent)
        {
            assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row.message_id_tox);
        }
        assertFalse(GroupWholeSend.restWaits(group));
        assertNotNull(GroupWholeBook.of(rows.get(0).id));
    }

    /** R7: a caption with its file waits behind the rest of a whole of ours too, all its parts, and goes after it. */
    @Test(timeout = 30_000L)
    public void a_caption_with_its_file_waits_behind_the_rest_of_a_whole() throws Exception
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        restOfLongWaits(wire, parts);
        wire.waits = false;
        wire.waitsAt = null;
        MediaSendPreviewHelper.sendGroupCaption(context, group, "With its photo", FILE_SENT, null);
        assertEquals("behind the rest With its photo (wakes)", wire.events.get(wire.events.size() - 1));
        assertTrue("not to toxcore", Tox.texts().isEmpty());
        final GroupMessage caption = ownRows().get(0);
        assertEquals("With its photo", caption.text);
        assertEquals(FILE_SENT + 1L, caption.sent_timestamp);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, caption.message_id_tox);

        wire.events.clear();
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList(parts.get(1), parts.get(2), "With its photo"), wire.events);
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(caption.id).message_id_tox);
    }

    /** A caption of a topic with its file waits behind the rest of a whole as one of General does, with its block. */
    @Test(timeout = 30_000L)
    public void a_caption_of_a_topic_with_its_file_waits_behind_the_rest_of_a_whole_with_its_block() throws Exception
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        restOfLongWaits(wire, parts);
        wire.waits = false;
        wire.waitsAt = null;
        MediaSendPreviewHelper.sendGroupCaption(context, group, "With its photo", FILE_SENT, TOPIC);
        assertEquals("behind the rest " + TOPIC_BLOCK + "With its photo (wakes)",
                     wire.events.get(wire.events.size() - 1));
        assertTrue("not to toxcore", Tox.texts().isEmpty());
        final GroupMessage caption = ownRows().get(0);
        assertEquals(TOPIC_BLOCK + "With its photo", caption.text);
        assertEquals(TOPIC, caption.forum_topic);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, caption.message_id_tox);

        wire.events.clear();
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList(parts.get(1), parts.get(2), TOPIC_BLOCK + "With its photo"), wire.events);
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(caption.id).message_id_tox);
    }

    /**
     * Pieces of a whole whose map did not go are no rest: they wait as any text of ours does, rows of their own. A
     * text sent after them waits behind them, as behind any text of ours that waits (7.1); the queue, oldest first,
     * sends them in the order they were sent, the pieces, then the text, here both sent in one millisecond of the
     * clock.
     */
    @Test(timeout = 30_000L)
    public void pieces_whose_map_did_not_go_wait_as_any_text_and_go_in_the_order_they_were_sent() throws Exception
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final long t0 = System.currentTimeMillis();
        GroupWholeSend.useClockForTest(() -> t0);
        wire.mapGoes = false;
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        wire.waitsAt = parts.get(1);
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG);
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
        assertEquals(Arrays.asList("map " + String.join("|", parts) + " (did not go)", parts.get(0) + " (wakes)",
                                   "waits " + parts.get(1), "behind the rest Salam (wakes)"), wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals(4, rows.size());
        assertNoWhole(rows);
        assertNull(GroupWholeBook.of(rows.get(0).id));
        assertFalse("no rest", GroupWholeSend.restWaits(group));

        wire.events.clear();
        wire.waits = false;
        wire.waitsAt = null;
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList(parts.get(1), parts.get(2), "Salam"), wire.events);
        assertEquals(Arrays.asList(parts.get(0), parts.get(1), parts.get(2), "Salam"), texts(ownRows()));
    }

    /**
     * 7.1: the rows of a text are dated by message, 16 ms apart, and each part a ms after the one before. A change in
     * place of a message that waits (X-9, between two passes) that gives it more parts leaves them all before the next
     * message of the text, in the log and in the order the queue sends them.
     */
    @Test(timeout = 30_000L)
    public void a_change_in_place_that_gives_a_waiting_message_more_parts_keeps_them_before_the_next() throws Exception
    {
        final GroupWholeSendTest.Wire wire = useWire();
        wire.waits = true;
        final String two = GroupWholeSendTest.repeat("Peace be upon you all. ", 200).trim();
        final List<MessageSplitter.GroupCut> messages =
                MessageSplitter.groupMessages(two, 0, AirGroupModel.COMPOSE_LIMIT_BYTES);
        assertEquals(2, messages.size());
        MediaSendPreviewHelper.sendGroupCaption(context, group, two);
        final List<GroupMessage> waiting = ownRows();
        assertEquals("each message waits whole", 2, waiting.size());
        assertEquals(two.substring(messages.get(0).start, messages.get(0).end), waiting.get(0).text);
        final String second = two.substring(messages.get(1).start, messages.get(1).end);
        assertEquals(second, waiting.get(1).text);
        assertEquals(waiting.get(0).sent_timestamp + GroupWholeSend.MESSAGE_MS, waiting.get(1).sent_timestamp);

        final String changed = GroupWholeSendTest.repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ",
                                                         300).trim();
        assertTrue(changed.length() <= MessageSplitter.TEXT_LIMIT_CHARS);
        assertTrue("more parts", GroupWholeSend.partsOf(changed).size() > messages.get(0).parts.size());
        waitForThePasses();
        TrifaToxService.orma.updateGroupMessage().idEq(waiting.get(0).id).text(changed).execute();
        wire.waits = false;
        wire.events.clear();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);

        final List<String> want = new ArrayList<>(GroupWholeSend.partsOf(changed));
        want.addAll(GroupWholeSend.partsOf(second));
        assertEquals(want, texts(ownRows()));
        final List<String> wentNow = new ArrayList<>(wentFromTheQueue(GroupWholeSend.partsOf(changed)));
        wentNow.addAll(wentFromTheQueue(GroupWholeSend.partsOf(second)));
        assertEquals(wentNow, wire.events);
    }

    /**
     * 7.1: two texts of ours to the group in the same millisecond (two forwards in a row): the second is dated 16 ms
     * for each message of the first after it, so their rows never stand among each other.
     */
    @Test
    public void two_texts_in_one_millisecond_keep_their_rows_apart()
    {
        useWire();
        final long t0 = System.currentTimeMillis();
        GroupWholeSend.useClockForTest(() -> t0);
        final String lines = AirForward.MARK + "Forwarded from Family\n" + AirForward.MARK + "Marble\n";
        final String first = lines + LONG;
        final String second = lines + GroupWholeSendTest.repeat("Salam alaikum wa rahmatullah. ", 100).trim();
        MediaSendPreviewHelper.sendGroupCaption(context, group, first);
        MediaSendPreviewHelper.sendGroupCaption(context, group, second);

        final List<String> firstParts = partsAtSend(first, lines.length());
        final List<String> want = new ArrayList<>(firstParts);
        want.addAll(partsAtSend(second, lines.length()));
        assertTrue(want.size() > firstParts.size() + 1);
        final List<GroupMessage> rows = ownRows();
        assertEquals(want, texts(rows));
        assertTrue(rows.get(firstParts.size()).sent_timestamp
                   >= rows.get(0).sent_timestamp + GroupWholeSend.MESSAGE_MS);
    }

    /**
     * 7.1: a file of ours sent in the millisecond of a text of several messages stands after all of them, as a text of
     * one message (GroupWholeSend.datedFile), and a text sent as the file copies, before the rows of its caption are
     * written, stands 2 ms past the last of them: no row of ours stands among the messages of a text, nor between a
     * file and its caption.
     */
    @Test
    public void a_file_stands_after_the_text_before_it_and_a_text_sent_as_it_copies_after_its_caption()
    {
        useWire();
        final long t0 = System.currentTimeMillis();
        GroupWholeSend.useClockForTest(() -> t0);
        final String text = GroupWholeSendTest.repeat("Salam alaikum wa rahmatullah. ", 400).trim();
        final int messages = AirGroupModel.textMessages(text).size();
        assertTrue(messages > 1);
        MediaSendPreviewHelper.sendGroupCaption(context, group, text);
        final List<GroupMessage> before = ownRows();
        assertFalse(before.isEmpty());
        final String caption = GroupWholeSendTest.repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ",
                                                         1200).trim();
        final int rows = AirGroupModel.textParts(caption, caption).size();
        assertTrue(rows > GroupWholeSend.MESSAGE_MS);

        final long file = GroupFileFloorTest.datedFile(group, rows);
        assertEquals(t0 + GroupWholeSend.MESSAGE_MS * messages, file);
        for (final GroupMessage row : before)
        {
            assertTrue(row.text, row.sent_timestamp < file);
        }
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
        final List<Long> held = MediaSendPreviewHelper.writeWaitingGroupCaption(group, caption, file, null);
        try
        {
            assertEquals(rows, held.size());
            for (int j = 0; j < rows; j++)
            {
                assertEquals(file + 1L + j, (long) held.get(j));
            }
            final List<GroupMessage> salam = new ArrayList<>();
            for (final GroupMessage row : ownRows())
            {
                if ("Salam".equals(row.text))
                {
                    salam.add(row);
                }
            }
            assertEquals(1, salam.size());
            assertEquals(file + rows + 2L, salam.get(0).sent_timestamp);
        }
        finally
        {
            for (final long at : held)
            {
                GroupCaptionHold.drop(group, at);
            }
        }
    }

    /**
     * 7.1: the rows a batch keeps room for (MediaSendPreviewHelper.groupCaptionRows) are the rows its caption is
     * written in, whether it goes at its file's offer or is written with the batch to wait for it.
     */
    @Test
    public void a_caption_is_written_in_as_many_rows_as_its_batch_keeps_room_for()
    {
        useWire();
        final String caption = GroupWholeSendTest.repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ",
                                                         1200).trim();
        MediaSendPreviewHelper.sendGroupCaption(context, group, caption, FILE_SENT, null);
        assertEquals(GroupFileFloorTest.groupCaptionRows(caption), ownRows().size());
        long file = FILE_SENT;
        for (final String waiting : new String[]{"With its photo", "  With its photo \n", caption,
                                                 GroupWholeSendTest.repeat("\uD83C\uDF19 ", 3000)})
        {
            file += 100_000L;
            final List<Long> held = MediaSendPreviewHelper.writeWaitingGroupCaption(group, waiting, file, null);
            try
            {
                assertEquals(waiting.length() + " chars", GroupFileFloorTest.groupCaptionRows(waiting), held.size());
            }
            finally
            {
                for (final long at : held)
                {
                    GroupCaptionHold.drop(group, at);
                }
            }
        }
    }

    /**
     * 7.1: a part after the first of a whole of ours refused: the parts that went are messages of their own, and the
     * book forgets the whole. Nothing of it waits, and nothing waits behind it.
     */
    @Test
    public void a_part_of_a_whole_refused_leaves_the_parts_that_went_messages_of_their_own()
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        wire.refuses = parts.get(2);
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG);
        assertEquals(Arrays.asList("map " + String.join("|", parts), parts.get(0) + " (wakes)", parts.get(1),
                                   "refused " + parts.get(2)), wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals(Arrays.asList(parts.get(0), parts.get(1)), texts(rows));
        assertNoWhole(rows);
        assertNull(GroupWholeBook.of(rows.get(0).id));
        assertFalse(GroupWholeSend.restWaits(group));
    }

    /**
     * 7.1: a part of the rest refused as the queue sends it stops the whole there: the whole stays one and the book
     * keeps it, that part and those after it wait as its rest with their clock, and the passes go past them, holding
     * no text of ours back.
     */
    @Test(timeout = 30_000L)
    public void a_part_of_the_rest_refused_stops_the_whole_there_and_holds_no_text_back() throws Exception
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        final List<GroupMessage> rows = restOfLongWaits(wire, parts);
        assertNotNull(GroupWholeBook.of(rows.get(0).id));

        wire.waits = false;
        wire.waitsAt = null;
        wire.refuses = parts.get(2);
        wire.events.clear();
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList(parts.get(1), "refused " + parts.get(2)), wire.events);
        final List<GroupMessage> after = ownRows();
        assertEquals(3, after.size());
        assertOneWhole(after);
        assertNotNull("the book keeps the whole", GroupWholeBook.of(rows.get(0).id));
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, after.get(2).message_id_tox);
        assertFalse("nothing held back", GroupWholeSend.restWaits(group));
    }

    /**
     * 7.1: a part after the first of a long message that waited, refused as the queue sends it. Its row took the words
     * of its first part as that part went; the parts from the one refused on stay the rest of its whole, rows that wait
     * in their order, dated as they would have gone, so no word of the message is lost. The whole stops at that part:
     * it stays a whole, and the book keeps it.
     */
    @Test
    public void a_refused_part_of_a_waiting_message_keeps_its_words_as_the_rest_of_its_whole()
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        assertEquals(3, parts.size());
        final GroupMessage waited = insertOwn(LONG, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        wire.refuses = parts.get(1);
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);

        assertEquals(Arrays.asList("map " + String.join("|", parts), parts.get(0), "refused " + parts.get(1)),
                     wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals("the words of each part, in their order", parts, texts(rows));
        assertEquals(LONG, String.join("", texts(rows)));
        assertEquals(waited.id, rows.get(0).id);
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(0).message_id_tox);
        for (int k = 1; k < parts.size(); k++)
        {
            assertEquals("part " + k + " waits", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(k).message_id_tox);
            assertEquals("part " + k + " dated as it would have gone", waited.sent_timestamp + k,
                         rows.get(k).sent_timestamp);
        }
        assertOneWhole(rows);
        assertNotNull("the book keeps the whole", GroupWholeBook.of(waited.id));
    }

    /**
     * 7.1: a text of ours sent once the group takes texts again, before a pass of the queue, waits behind every text of
     * ours that waits, here the pieces of a whole whose map did not go, and the queue then sends them in their order.
     */
    @Test(timeout = 30_000L)
    public void a_text_sent_before_the_queue_runs_waits_behind_the_pieces_of_a_whole_whose_map_did_not_go()
            throws Exception
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        wire.mapGoes = false;
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        wire.waitsAt = parts.get(1);
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG);
        assertFalse("no rest", GroupWholeSend.restWaits(group));

        // The group takes texts again, before a pass of the queue: the text waits behind the pieces.
        wire.waits = false;
        wire.waitsAt = null;
        wire.events.clear();
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
        assertEquals(Collections.singletonList("behind the rest Salam (wakes)"), wire.events);

        wire.events.clear();
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList(parts.get(1), parts.get(2), "Salam"), wire.events);
        assertEquals(Arrays.asList(parts.get(0), parts.get(1), parts.get(2), "Salam"), texts(ownRows()));
    }

    /**
     * 7.1: a text that waited and that toxcore refuses as the queue sends it waits on with its clock and holds nothing
     * back: the pass goes on to the text after it, a text sent now goes at once, and no pass sends it again.
     */
    @Test(timeout = 30_000L)
    public void a_waiting_text_toxcore_refuses_holds_back_neither_the_text_after_it_nor_one_sent_now()
            throws Exception
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final GroupMessage refused = insertOwn("Refused here", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        final GroupMessage after = insertOwn("Salam", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        TrifaToxService.orma.updateGroupMessage().idEq(after.id).sent_timestamp(row(refused.id).sent_timestamp + 16L)
                            .execute();
        wire.refuses = "Refused here";
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList("refused Refused here", "Salam"), wire.events);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(refused.id).message_id_tox);
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(after.id).message_id_tox);

        wire.events.clear();
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Peace be upon you");
        assertEquals(Collections.singletonList("Peace be upon you (wakes)"), wire.events);
        waitForThePasses();
        wire.events.clear();
        HelperGroup.flush_pending_group_messages(group);
        assertTrue("no pass sends it again", wire.events.isEmpty());
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(refused.id).message_id_tox);
    }

    /**
     * 7.1: the app keeps what toxcore refused in memory alone. After a restart, here as the start of a test sets the
     * lane afresh (GroupWholeSend.useForTest), a text sent before a pass of the queue waits behind the refused text as
     * behind any that waits; that pass tries the refused one once more and goes on to the text, and a text sent after
     * it goes at once.
     */
    @Test(timeout = 30_000L)
    public void after_a_restart_a_text_sent_now_waits_one_pass_behind_a_refused_text_that_is_tried_once_more()
            throws Exception
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final GroupMessage refused = insertOwn("Refused here", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        TrifaToxService.orma.updateGroupMessage().idEq(refused.id).sent_timestamp(refused.sent_timestamp - 1_000L)
                            .execute();
        wire.refuses = "Refused here";
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.singletonList("refused Refused here"), wire.events);

        GroupWholeSend.useForTest(wire, () -> false, null);
        TrifaToxService.is_tox_started = false;
        wire.events.clear();
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Peace be upon you");
        assertEquals(Collections.singletonList("behind the rest Peace be upon you (wakes)"), wire.events);

        wire.events.clear();
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList("refused Refused here", "Peace be upon you"), wire.events);

        wire.events.clear();
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
        assertEquals(Collections.singletonList("Salam (wakes)"), wire.events);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(refused.id).message_id_tox);
    }

    /**
     * 7.1: a long message that waited, its second part refused as the queue sends it: the rest of its whole, from that
     * part on, waits with its clock and holds nothing back. A text sent now goes at once, and the passes go past the
     * rest. After a restart the first pass tries the first part of the rest once more and sends nothing after it, so
     * the members get no part after the one refused.
     */
    @Test(timeout = 30_000L)
    public void a_rest_refused_at_its_first_part_is_passed_over_and_after_a_restart_no_part_after_it_goes()
            throws Exception
    {
        useBook();
        final GroupWholeSendTest.Wire wire = useWire();
        final List<String> parts = GroupWholeSend.partsOf(LONG);
        final GroupMessage waited = insertOwn(LONG, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        wire.refuses = parts.get(1);
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList("map " + String.join("|", parts), parts.get(0), "refused " + parts.get(1)),
                     wire.events);
        assertFalse("nothing held back", GroupWholeSend.restWaits(group));

        TrifaToxService.is_tox_started = false;
        wire.events.clear();
        MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
        assertEquals(Collections.singletonList("Salam (wakes)"), wire.events);
        waitForThePasses();
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the passes go past the rest", Collections.singletonList("Salam (wakes)"), wire.events);

        GroupWholeSend.useForTest(wire, () -> false, null);
        wire.events.clear();
        HelperGroup.flush_pending_group_messages(group);
        waitForThePasses();
        assertEquals("no part after the one refused", Collections.singletonList("refused " + parts.get(1)),
                     wire.events);
        final List<GroupMessage> whole = new ArrayList<>();
        for (final GroupMessage row : ownRows())
        {
            if (!"Salam".equals(row.text))
            {
                whole.add(row);
            }
        }
        assertEquals(parts, texts(whole));
        assertOneWhole(whole);
        assertNotNull("the book keeps the whole", GroupWholeBook.of(waited.id));
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, whole.get(1).message_id_tox);
        assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, whole.get(2).message_id_tox);
    }

    /**
     * 7.1 and inbox #47: a caption held for its file's offer is no text a text sent now waits behind: the text goes at
     * once, and the caption after its file.
     */
    @Test
    public void a_text_sent_now_does_not_wait_behind_a_caption_held_for_its_file()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final GroupMessage caption = insertOwn("With its photo", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        final long at = row(caption.id).sent_timestamp;
        GroupCaptionHold.hold(group, at);
        try
        {
            MediaSendPreviewHelper.sendGroupCaption(context, group, "Salam");
            assertEquals(Collections.singletonList("Salam (wakes)"), wire.events);
        }
        finally
        {
            GroupCaptionHold.drop(group, at);
        }
    }

    /**
     * 7.1: a text that toxcore refused and that is changed in place as it waits (X-9) is a new text to the queue: the
     * next pass sends it with its new words.
     */
    @Test
    public void a_refused_text_changed_in_place_goes_with_its_new_words()
    {
        final GroupWholeSendTest.Wire wire = useWire();
        final GroupMessage refused = insertOwn("Refused here", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        wire.refuses = "Refused here";
        TrifaToxService.is_tox_started = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.singletonList("refused Refused here"), wire.events);

        TrifaToxService.orma.updateGroupMessage().idEq(refused.id).text("Peace be upon you").execute();
        wire.events.clear();
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.singletonList("Peace be upon you"), wire.events);
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row(refused.id).message_id_tox);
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

    /** The table of GroupWholeBook on a real SQLite file, the book GroupWholeBook writes and reads in the test. */
    private void useBook()
    {
        appConnection = OrmaDatabase.sqldb;
        book = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "book.db"), null);
        book.execSQL(GroupWholeBook.SCHEMA_SQL);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(book, () -> {
        });
    }

    /**
     * LONG sent while the group takes its first part, and no part from the second on: its rest waits, and its rows
     * are one whole, the first part's gone, the others under PENDING, a ms apart.
     */
    private List<GroupMessage> restOfLongWaits(final GroupWholeSendTest.Wire wire, final List<String> parts)
    {
        assertEquals(3, parts.size());
        wire.waitsAt = parts.get(1);
        MediaSendPreviewHelper.sendGroupCaption(context, group, LONG);
        assertEquals(Arrays.asList("map " + String.join("|", parts), parts.get(0) + " (wakes)",
                                   "waits " + parts.get(1)), wire.events);
        final List<GroupMessage> rows = ownRows();
        assertEquals(parts, texts(rows));
        assertOneWhole(rows);
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(0).message_id_tox);
        for (int i = 1; i < rows.size(); i++)
        {
            assertEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(i).message_id_tox);
            assertEquals(rows.get(0).sent_timestamp + i, rows.get(i).sent_timestamp);
        }
        assertTrue(GroupWholeSend.restWaits(group));
        return rows;
    }

    /** KHANDAQ (GRP-16): the words of each part of text in a topic, cut in the 1348 bytes a part has after a block. */
    private static List<String> wordsOfTopic(final String text)
    {
        final List<String> out = new ArrayList<>();
        for (final int[] part : MessageSplitter.groupPartRanges(text, 0, AirGroupModel.COMPOSE_LIMIT_BYTES - 24))
        {
            out.add(text.substring(part[0], part[1]));
        }
        return out;
    }

    /** Each part as it goes in the topic: the block, then its words. */
    private static List<String> withBlock(final List<String> words)
    {
        final List<String> out = new ArrayList<>();
        for (final String part : words)
        {
            out.add(TOPIC_BLOCK + part);
        }
        return out;
    }

    /** The words of each part of message, cut from text. */
    private static List<String> partsOf(final String text, final MessageSplitter.GroupCut message)
    {
        final List<String> out = new ArrayList<>();
        for (final int[] part : message.parts)
        {
            out.add(text.substring(part[0], part[1]));
        }
        return out;
    }

    /** Our row of a text from the field, as the chat writes it (GroupMessageListActivity.own_group_text_row). */
    private GroupWholeSend.Rows fieldRows()
    {
        return (words, sentTimestamp, messageIdTox) -> {
            final GroupMessage m = new GroupMessage();
            m.is_new = false;
            m.tox_group_peer_pubkey = Tox.self.toUpperCase(Locale.ROOT);
            m.direction = 1;
            m.TOX_MESSAGE_TYPE = 0;
            m.read = true;
            m.private_message = 0;
            m.group_identifier = group;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.sent_timestamp = sentTimestamp;
            m.rcvd_timestamp = sentTimestamp;
            m.text = words;
            m.message_id_tox = messageIdTox;
            m.was_synced = false;
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
            return m;
        };
    }

    /** The map the wire of the test gives for these parts (GroupWholeSendTest.Wire.map). */
    private static byte[] mapOf(final List<String> parts)
    {
        return ("map " + String.join("|", parts)).getBytes(StandardCharsets.UTF_8);
    }

    /** What the wire of the test takes of a message the queue sends: its map when it has more parts, then its parts. */
    private static List<String> wentFromTheQueue(final List<String> parts)
    {
        final List<String> events = new ArrayList<>();
        if (parts.size() > 1)
        {
            events.add("map " + String.join("|", parts));
        }
        events.addAll(parts);
        return events;
    }

    /** The rows of one whole of ours, in their order: the first the first of the whole, each with its place. */
    private static void assertOneWhole(final List<GroupMessage> rows)
    {
        for (int i = 0; i < rows.size(); i++)
        {
            assertEquals("whole_first of part " + i, rows.get(0).id, rows.get(i).whole_first);
            assertEquals("whole_index of part " + i, i + 1, rows.get(i).whole_index);
        }
    }

    /** Rows of no whole: messages of their own. */
    private static void assertNoWhole(final List<GroupMessage> rows)
    {
        for (final GroupMessage row : rows)
        {
            assertEquals("whole_first of " + row.text, 0L, row.whole_first);
            assertEquals("whole_index of " + row.text, 0, row.whole_index);
        }
    }

    private static List<String> texts(final List<GroupMessage> rows)
    {
        final List<String> out = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            out.add(row.text);
        }
        return out;
    }

    /**
     * Until no pass of a queue that a send asked for runs (HelperGroup's threads "grp-pending-flush-"), so the pass
     * of the test runs on its own thread, alone.
     */
    private static void waitForThePasses() throws InterruptedException
    {
        waitFor(() -> {
            for (final Thread t : Thread.getAllStackTraces().keySet())
            {
                if (t.isAlive() && t.getName().startsWith("grp-pending-flush-")
                    && !t.getName().equals("grp-pending-flush-delay"))
                {
                    return false;
                }
            }
            return true;
        });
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
