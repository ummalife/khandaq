package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): one message of a text of ours to a group (GroupWholeSend), on a
 * group of the test that takes texts and maps as toxcore does: one part goes as before; more go as their map right
 * before the first of them, then the parts, the push wake with the first alone; a first part that waits sends no map;
 * a refusal stops the rest. The lane of the group: no other text of ours between a map and its last part, a pass of
 * the queue never waits for it, and the main thread never takes it. What waits when a part waits, how a text that
 * waited is cut as it goes, and the in-place edit of a text that waits, held to 4096 characters of words.
 * GroupWholeSendToxTest sends the same through HelperGroup and the senders of the app.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupWholeSendTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final List<String> PARTS = Arrays.asList("Peace", "be", "upon you");
    private static final GroupWholeSend.Went NOTHING = (index, messageId) -> {
    };
    /** How long a lane is held elsewhere at most, so a sender that waited for it would have waited this long. */
    static final long HOLD_MS = 5_000L;
    /** A sender that does not wait for a held lane comes back well within this. */
    static final long AT_ONCE_MS = 1_000L;
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private Wire wire;
    private String group;
    private final List<Holder> holders = new ArrayList<>();
    private final List<ExecutorService> executors = new ArrayList<>();

    @Before
    public void setUp()
    {
        wire = new Wire();
        GroupWholeSend.useForTest(wire, () -> false, null);
        group = groupId();
    }

    @After
    public void tearDown() throws Exception
    {
        wire.release.countDown();
        for (final Holder holder : holders)
        {
            holder.release();
        }
        for (final ExecutorService executor : executors)
        {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
        GroupWholeSend.useForTest(null, null, null);
    }

    // ---- one message ----

    @Test
    public void a_message_of_more_parts_goes_as_its_map_right_before_its_first_part_then_its_parts()
    {
        final List<String> went = new ArrayList<>();
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, 7L, PARTS, () -> true, true,
                                                             (index, id) -> went.add(index + " " + (id > 0L)));
        assertEquals(3, stop.at);
        assertEquals(0L, stop.result);
        assertEquals(Arrays.asList("map Peace|be|upon you", "Peace (wakes)", "be", "upon you"), wire.events);
        assertEquals("each part tried, in order", Arrays.asList("0 true", "1 true", "2 true"), went);
    }

    @Test
    public void a_message_of_one_part_goes_with_no_map()
    {
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, 7L, Collections.singletonList("Salam"), () -> true,
                                                             true, NOTHING);
        assertEquals(1, stop.at);
        assertEquals(Collections.singletonList("Salam (wakes)"), wire.events);
        assertEquals("nothing to send", 0, GroupWholeSend.send(group, 7L, Collections.emptyList(), () -> true, true,
                                                                NOTHING).at);
        assertEquals(1, wire.events.size());
    }

    /** 7.1: the map goes when toxcore takes the first part; a first part that waits waits whole, with no map. */
    @Test
    public void a_message_whose_first_part_waits_sends_no_map_and_stops_there()
    {
        wire.waits = true;
        final List<String> went = new ArrayList<>();
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, 7L, PARTS, () -> true, true,
                                                             (index, id) -> went.add(index + " " + id));
        assertEquals(0, stop.at);
        assertEquals(HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED, stop.result);
        assertEquals(Collections.singletonList("waits Peace"), wire.events);
        assertEquals(Collections.singletonList("0 " + HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED), went);
    }

    @Test
    public void a_part_refused_stops_the_rest_of_its_message()
    {
        wire.refuses = "be";
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, 7L, PARTS, () -> true, true, NOTHING);
        assertEquals(1, stop.at);
        assertEquals(Wire.REFUSED, stop.result);
        assertEquals(Arrays.asList("map Peace|be|upon you", "Peace (wakes)", "refused be"), wire.events);
    }

    /** A member of a build before 7.3 drops the map; one that did not go leaves the parts as messages of their own. */
    @Test
    public void a_map_that_did_not_go_leaves_its_parts_to_go_as_messages_of_their_own()
    {
        wire.mapGoes = false;
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, 7L, PARTS, () -> true, true, NOTHING);
        assertEquals(3, stop.at);
        assertEquals(Arrays.asList("map Peace|be|upon you (did not go)", "Peace (wakes)", "be", "upon you"),
                     wire.events);
    }

    /** 7.1: the push wake goes with the first part, asked once the lane is held (a caption's wake is taken then). */
    @Test
    public void the_wake_is_asked_once_with_the_lane_held_and_goes_with_the_first_part_alone()
    {
        final AtomicInteger asked = new AtomicInteger();
        final AtomicReference<Boolean> held = new AtomicReference<>();
        GroupWholeSend.send(group, 7L, PARTS, () -> {
            asked.incrementAndGet();
            held.set(GroupWholeSend.lane(group).isHeldByCurrentThread());
            return true;
        }, true, NOTHING);
        assertEquals(1, asked.get());
        assertTrue("asked in the lane", held.get());
        assertEquals(Arrays.asList("map Peace|be|upon you", "Peace (wakes)", "be", "upon you"), wire.events);

        wire.events.clear();
        GroupWholeSend.send(group, 7L, PARTS, () -> false, true, NOTHING);
        assertEquals(Arrays.asList("map Peace|be|upon you", "Peace", "be", "upon you"), wire.events);
    }

    // ---- the lane of a group ----

    /**
     * 7.1: between the map and the last part no other text of ours goes to the group. A text of the chat and a caption
     * with its file that come while a whole goes wait for its last part, and go in the order they came; a pass of the
     * queue that comes meanwhile does not wait: nothing of it goes.
     */
    @Test(timeout = 30_000L)
    public void no_text_of_ours_goes_between_a_map_and_its_last_part() throws Exception
    {
        wire.holdsAt = "be";
        final ExecutorService senders = executor(Executors.newFixedThreadPool(3));
        final ReentrantLock lane = GroupWholeSend.lane(group);
        final Future<GroupWholeSend.Stop> whole = senders.submit(
                () -> GroupWholeSend.send(group, 7L, PARTS, () -> true, true, NOTHING));
        assertTrue("the second part goes", wire.held.await(5, TimeUnit.SECONDS));

        final Future<GroupWholeSend.Stop> text = senders.submit(
                () -> GroupWholeSend.send(group, 7L, Collections.singletonList("Salam"), () -> true, true, NOTHING));
        waitForQueue(lane, 1);
        final Future<?> caption = senders.submit(() -> GroupWholeSend.inLane(group, () -> wire.events.add("caption")));
        waitForQueue(lane, 2);
        final long start = System.nanoTime();
        final GroupWholeSend.Stop pass = GroupWholeSend.send(group, 7L, Collections.singletonList("Waited"),
                                                             () -> false, false, NOTHING);
        assertTrue("a pass does not wait", msSince(start) < AT_ONCE_MS);
        assertEquals(0, pass.at);
        assertEquals(GroupWholeSend.LANE_IN_USE, pass.result);
        assertEquals(Arrays.asList("map Peace|be|upon you", "Peace (wakes)"), wire.events);

        wire.release.countDown();
        assertEquals(3, whole.get(5, TimeUnit.SECONDS).at);
        assertEquals(1, text.get(5, TimeUnit.SECONDS).at);
        caption.get(5, TimeUnit.SECONDS);
        assertEquals(Arrays.asList("map Peace|be|upon you", "Peace (wakes)", "be", "upon you", "Salam (wakes)",
                                   "caption"), wire.events);
        assertFalse(lane.isLocked());
    }

    /**
     * The main thread never takes a lane: with the lane of the group held long elsewhere, a send there comes back at
     * once, sending nothing (LANE_IN_USE), and a block for the lane goes off it (offMain), to run once the lane is
     * free. GroupWholeSendToxTest asks the same of every sender of the app.
     */
    @Test(timeout = 30_000L)
    public void the_main_thread_comes_back_at_once_while_the_lane_is_held_long() throws Exception
    {
        final Thread main = Thread.currentThread();
        final ExecutorService off = executor(Executors.newSingleThreadExecutor());
        GroupWholeSend.useForTest(wire, () -> Thread.currentThread() == main, off);
        final Holder holder = hold(group);
        final AtomicReference<Thread> ranOn = new AtomicReference<>();
        final CountDownLatch ran = new CountDownLatch(1);

        final long start = System.nanoTime();
        final GroupWholeSend.Stop stop = GroupWholeSend.send(group, 7L, PARTS, () -> true, true, NOTHING);
        GroupWholeSend.inLane(group, () -> {
            ranOn.set(Thread.currentThread());
            ran.countDown();
        });
        final long ms = msSince(start);
        assertTrue("the main thread waited " + ms + " ms", ms < AT_ONCE_MS);
        assertEquals(0, stop.at);
        assertEquals(GroupWholeSend.LANE_IN_USE, stop.result);
        assertTrue("nothing went", wire.events.isEmpty());
        assertTrue("the lane still held elsewhere", holder.holds());
        assertEquals("the block waits for the lane, off the main thread", 1L, ran.getCount());

        holder.release();
        assertTrue(ran.await(5, TimeUnit.SECONDS));
        assertNotSame(main, ranOn.get());
        // Nothing is sent from the main thread even with the lane free.
        assertEquals(GroupWholeSend.LANE_IN_USE, GroupWholeSend.send(group, 7L, PARTS, () -> true, true, NOTHING)
                                                               .result);
        assertTrue(wire.events.isEmpty());
    }

    @Test(timeout = 30_000L)
    public void each_group_has_its_lane_whatever_the_case_of_its_id() throws Exception
    {
        assertSame(GroupWholeSend.lane(group.toLowerCase(Locale.ROOT)),
                   GroupWholeSend.lane(group.toUpperCase(Locale.ROOT)));
        final String other = groupId();
        assertNotSame(GroupWholeSend.lane(group), GroupWholeSend.lane(other));
        hold(group);
        final long start = System.nanoTime();
        assertEquals(GroupWholeSend.LANE_IN_USE, GroupWholeSend.send(group.toLowerCase(Locale.ROOT), 7L,
                                                                     Collections.singletonList("Waited"), () -> false,
                                                                     false, NOTHING).result);
        assertEquals("another group goes", 1, GroupWholeSend.send(other, 8L, Collections.singletonList("Salam"),
                                                                  () -> true, true, NOTHING).at);
        assertTrue(msSince(start) < AT_ONCE_MS);
        assertEquals(Collections.singletonList("Salam (wakes)"), wire.events);
    }

    // ---- what waits, and how it goes ----

    /**
     * 7.1: when a part waits, the rest of its message waits part by part if its first part went, the message whole if
     * not; each message after it whole. Messages of 3, 1 and 2 parts, the place of each in chars and the part each row
     * is dated by.
     */
    @Test
    public void what_waits_is_the_rest_part_by_part_or_the_message_whole()
    {
        final List<MessageSplitter.GroupCut> messages = Arrays.asList(
                new MessageSplitter.GroupCut(0, 30, Arrays.asList(new int[]{0, 10}, new int[]{10, 20},
                                                                  new int[]{20, 30})),
                new MessageSplitter.GroupCut(31, 40, Collections.singletonList(new int[]{31, 40})),
                new MessageSplitter.GroupCut(41, 60, Arrays.asList(new int[]{41, 50}, new int[]{50, 60})));
        assertEquals("[0, 30, 0][31, 40, 3][41, 60, 4]", describe(GroupWholeSend.waiting(messages, 0)));
        assertEquals("[10, 20, 1][20, 30, 2][31, 40, 3][41, 60, 4]", describe(GroupWholeSend.waiting(messages, 1)));
        assertEquals("[20, 30, 2][31, 40, 3][41, 60, 4]", describe(GroupWholeSend.waiting(messages, 2)));
        assertEquals("[31, 40, 3][41, 60, 4]", describe(GroupWholeSend.waiting(messages, 3)));
        assertEquals("[41, 60, 4]", describe(GroupWholeSend.waiting(messages, 4)));
        assertEquals("[50, 60, 5]", describe(GroupWholeSend.waiting(messages, 5)));
        assertEquals("", describe(GroupWholeSend.waiting(messages, 6)));
    }

    /**
     * 7.1 and 7.2: a text that waited is cut as it goes: the parts put together are the text, none over 1372 bytes,
     * what opens it (the header of a reply, else the header lines of a forward) whole in the first part. A message that
     * waited whole is cut as it was at Send, so it goes as it would have.
     */
    @Test
    public void a_text_that_waited_is_cut_as_it_goes_as_it_was_at_send()
    {
        assertTrue(GroupWholeSend.partsOf(null).isEmpty());
        assertTrue(GroupWholeSend.partsOf("").isEmpty());
        final String plain = "Is the lesson at five?";
        assertEquals(Collections.singletonList(plain), GroupWholeSend.partsOf(plain));
        assertEquals(0, GroupWholeSend.headOf(plain));

        final String lines = AirForward.MARK + "Forwarded from Family\n" + AirForward.MARK + "Maryam\n";
        final String forward = lines + repeat("Peace be upon you all. ", 130);
        assertEquals(lines.length(), GroupWholeSend.headOf(forward));
        final List<String> forwardParts = GroupWholeSend.partsOf(forward);
        assertEquals(3, forwardParts.size());
        assertTrue(forwardParts.get(0).startsWith(lines));
        assertCutWhole(forward, forwardParts);

        final String header = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n";
        final String body = repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ", 1200);
        final String wire = header + body;
        assertEquals(header.length(), GroupWholeSend.headOf(wire));
        final List<MessageSplitter.GroupCut> messages = AirGroupModel.textMessages(wire);
        assertEquals("as messages of 4096 characters", 4, messages.size());
        for (final MessageSplitter.GroupCut message : messages)
        {
            final List<String> atSend = new ArrayList<>();
            for (final int[] part : message.parts)
            {
                atSend.add(wire.substring(part[0], part[1]));
            }
            final List<String> asItGoes = GroupWholeSend.partsOf(wire.substring(message.start, message.end));
            assertEquals(atSend, asItGoes);
            assertCutWhole(wire.substring(message.start, message.end), asItGoes);
        }
        assertTrue(GroupWholeSend.partsOf(wire.substring(messages.get(0).start, messages.get(0).end)).get(0)
                                 .startsWith(header));
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3, docs/LONG-TEXTS.md 7.1): a text of a topic that
     * waited is cut as it goes without its block, in the 1348 bytes a part leaves after it, and every part opens with
     * it: each holds at most 1372 bytes, block and all. What opens its words, the header of a reply, stays whole in the
     * first part, after the block. One that fits one message goes as it is; a block that has no line feed after it is
     * kept as the text holds it.
     */
    @Test
    public void a_text_of_a_topic_that_waited_is_cut_without_its_block_and_every_part_opens_with_it()
    {
        final String block = "[KQ|t|91afa260d5159acd]\n";
        final String words = repeat("Peace be upon you all. ", 130);
        final List<String> parts = GroupWholeSend.partsOf(block + words);
        assertEquals(topicParts(block, words, 0), parts);
        assertEquals(3, parts.size());
        for (final String part : parts)
        {
            assertTrue(part.getBytes(StandardCharsets.UTF_8).length <= AirGroupModel.COMPOSE_LIMIT_BYTES);
        }

        final String header = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n";
        final String reply = header + repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ", 200);
        final List<String> replyParts = GroupWholeSend.partsOf(block + reply);
        assertEquals(topicParts(block, reply, header.length()), replyParts);
        assertTrue(replyParts.get(0).startsWith(block + header));
        assertFalse(replyParts.get(1).contains(header));
        // A head of 1030 bytes and more changes the cut (7.2): it stays whole in the first part, after the block, with
        // words after it.
        final String mentions = GroupTextCutTest.mentionHead(1100);
        final String withMentions = mentions + words;
        final List<String> mentionParts = GroupWholeSend.partsOf(block + withMentions);
        assertEquals(topicParts(block, withMentions, mentions.length()), mentionParts);
        assertNotEquals(topicParts(block, withMentions, 0), mentionParts);
        assertTrue(mentionParts.get(0).startsWith(block + mentions));
        assertTrue(mentionParts.get(0).length() > block.length() + mentions.length());

        final String one = block + "Is the lesson at five?";
        assertEquals(Collections.singletonList(one), GroupWholeSend.partsOf(one));
        final String noLineFeed = "[KQ|t|91afa260d5159acd]";
        assertEquals(topicParts(noLineFeed, words, 0), GroupWholeSend.partsOf(noLineFeed + words));
    }

    /** The parts of words in a topic, as 7.2 cuts them in the room block leaves, each opening with block. */
    private static List<String> topicParts(final String block, final String words, final int head)
    {
        final int room = AirGroupModel.COMPOSE_LIMIT_BYTES - block.getBytes(StandardCharsets.UTF_8).length;
        final List<String> out = new ArrayList<>();
        for (final int[] part : MessageSplitter.groupPartRanges(words, head, room))
        {
            out.add(block + words.substring(part[0], part[1]));
        }
        return out;
    }

    @Test
    public void the_row_of_a_part_after_the_first_is_that_of_the_first_with_its_own_words_time_and_id()
    {
        final GroupMessage first = new GroupMessage();
        first.tox_group_peer_pubkey = "0E0E";
        first.tox_group_peername = "Maryam";
        first.group_identifier = group.toLowerCase(Locale.ROOT);
        first.tox_group_peer_role = 2;
        first.sent_timestamp = 1_766_000_000_000L;
        first.text = "Peace";
        first.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        final GroupMessage row = GroupWholeSend.partRow(first, "be", first.sent_timestamp + 1L, "0a000021");
        assertEquals("be", row.text);
        assertEquals(first.sent_timestamp + 1L, row.sent_timestamp);
        assertEquals(row.sent_timestamp, row.rcvd_timestamp);
        assertEquals("0a000021", row.message_id_tox);
        assertEquals(first.tox_group_peer_pubkey, row.tox_group_peer_pubkey);
        assertEquals(first.tox_group_peername, row.tox_group_peername);
        assertEquals(first.group_identifier, row.group_identifier);
        assertEquals(first.tox_group_peer_role, row.tox_group_peer_role);
        assertEquals(1, row.direction);
        assertEquals(0, row.private_message);
        assertTrue(row.read);
        assertFalse(row.is_new);
        assertFalse(row.was_synced);
        assertEquals(TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, row.TRIFA_MESSAGE_TYPE);
        assertEquals(TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value, row.TRIFA_SYNC_TYPE);
    }

    /**
     * 7.6 rule 2: a text of ours that waits for the group changes where it waits, its words held to the 4096 characters
     * of a new message, the reply header and the mention block it keeps not counted; it goes whole or as its parts, as
     * a new one does. It was held to the 1372 bytes of one message of the group. The counter under the field counts so.
     */
    @Test
    public void a_text_that_waits_changes_in_place_up_to_4096_characters_of_words()
    {
        final String header = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n";
        final String limit = repeat("\u0443", HelperMessageEdit.MAX_EDIT_TEXT_CHARS);
        assertFalse(HelperMessageEdit.isGroupInPlaceEditTooLong(limit));
        assertFalse("the header not counted", HelperMessageEdit.isGroupInPlaceEditTooLong(header + limit));
        assertTrue(HelperMessageEdit.isGroupInPlaceEditTooLong(limit + "y"));
        assertTrue(HelperMessageEdit.isGroupInPlaceEditTooLong(header + limit + "y"));
        assertFalse(HelperMessageEdit.isGroupInPlaceEditTooLong(null));
        assertTrue("more than one message of the group", GroupWholeSend.partsOf(header + limit).size() > 1);

        final String edit = bare(read(JAVA + "HelperMessageEdit.java"));
        assertInOrder(edit, "caseIN_PLACE:{", "if(isGroupInPlaceEditTooLong(newText)){returnSaveOutcome.TOO_LONG;}");
        assertFalse(edit.contains("if(utf8(newText)>AirConversationModel.COMPOSE_LIMIT_BYTES)"));
        final String counter = bare(body(read(JAVA + "AirGroupPanel.java"), "void updateCounter()"));
        assertInOrder(counter, "if(!body.isEmpty()&&ChatReplyPreviewController.isEditActive()&&editsInPlace()){",
                      "finalAirConversationModel.TextCountersaid=AirConversationModel.textCounter(body,0,true);",
                      "R.plurals.air_compose_chars_over_edit,said.n",
                      "elseif(!body.isEmpty()&&ChatReplyPreviewController.isEditActive()){");
    }

    /**
     * Which way a text with no file goes: a forwarded text, the location pin and a caption whose files were all refused
     * go to MediaSendPreviewHelper.sendGroupCaption with no file (0): a text, as one from the field goes, by
     * GroupWholeSend. A caption with its file goes as before, in the lane (AirGroupModel.textParts, R7).
     * GroupWholeSendToxTest sends each.
     */
    @Test
    public void a_text_with_no_file_goes_as_a_text_and_a_caption_with_its_file_as_before()
    {
        // KHANDAQ (GRP-16, decision 6, docs/DESIGN-forward-multi.md section 8): a forwarded text goes with no file (0)
        // into the place chosen for its group in the picker, never the topic it came from; General, and a group without
        // topics, write no block.
        assertInOrder(bare(body(read(JAVA + "AirForwardSend.java"), "private AirForwardTargets.Outcome toGroup(")),
                      "finalStringtopic=chat.topic();", "newAppGroupWire(app,groupId,topic)");
        assertTrue(bare(body(read(JAVA + "AirForwardSend.java"), "public void text(final String text)")).contains(
                "OutgoingAttachmentQueue.inGroupOrder(()->MediaSendPreviewHelper.sendGroupCaption(app,groupId,text,"
                + "0L,topic));"));
        final AirForwardTargets.Chat group = new AirForwardTargets.Chat(
                AirRepository.GROUP_PREFIX + "5717d1e0", AirForwardTargets.Kind.GROUP, "Lessons", false, -1, 0L, "",
                AirForwardTargets.Gone.NONE, null);
        assertNull(group.topic());
        assertNull(group.in(ForumTopicPlace.GENERAL, "General").topic());
        assertEquals("91afa260d5159acd", group.in(ForumTopicPlace.ofTopic("91afa260d5159acd"), "Fiqh").topic());
        assertTrue(bare(read(JAVA + "GroupMessageListActivity.java")).contains(
                "finalStringpin=HelperLocationMessage.encode(latitude,longitude);"));
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): the pin goes into the place on screen, with the
        // block of its topic; a caption whose files were all refused into the topic the files would have gone into; a
        // caption with its file into the topic its file stands in; a forwarded text as above (decision 6).
        assertTrue(bare(read(JAVA + "GroupMessageListActivity.java")).contains(
                "finalStringtopic=forum_place.sendsInto(null);"));
        assertTrue(bare(read(JAVA + "GroupMessageListActivity.java")).contains(
                "newThread(()->MediaSendPreviewHelper.sendGroupCaption(app,gid,pin,0L,topic),\"grp-location-send\");"));
        final String preview = read(JAVA + "MediaSendPreviewHelper.java");
        assertTrue(bare(preview).contains("elseif(captionText!=null){sendGroupCaption(context,groupId,captionText,0L,"
                                          + "activityPeer?HelperFileReply.topicForGroupSend(groupId):topic);return;}"));
        assertTrue(bare(body(read(JAVA + "OutgoingAttachmentQueue.java"), "private static void stageGroupBatch("))
                           .contains("MediaSendPreviewHelper.sendGroupCaption(appContext,groupId,caption,0L,"
                                     + "(reply==null)?null:reply.topic);"));
        assertTrue(bare(body(read(JAVA + "OutgoingAttachmentQueue.java"), "void send()")).contains(
                "MediaSendPreviewHelper.sendGroupCaption(appContext,groupId,text,"
                + "fileSentTimestamp(groupId,msgIdHash),ForumTopicRules.fileTopic(msgIdHash,true));"));

        assertTrue(bare(body(preview, "static void sendGroupCaption(final Context context, final String groupId, "
                                      + "final String caption)"))
                           .contains("sendGroupCaption(context,groupId,caption,0L,null);"));
        final String caption = bare(body(preview, "static void sendGroupCaption(final Context context, final String "
                                                  + "groupId, final String caption,\n"));
        assertInOrder(caption, "if(GroupWholeSend.onMainThread()){GroupWholeSend.offMain().execute(",
                      "if(fileSentTimestamp<=0L){sendGroupText(groupId,trimmed,topic);return;}",
                      "finalList<int[]>parts=AirGroupModel.textParts(trimmed,trimmed,topic);",
                      "GroupWholeSend.inLane(groupId,()->sendCaptionParts(groupId,group_num,trimmed,parts,");
        final String text = bare(body(preview, "private static void sendGroupText("));
        assertInOrder(text, "finalList<MessageSplitter.GroupCut>messages=AirGroupModel.textMessages(text,topic);",
                      "GroupWholeSend.sendText(groupId,group_num,text,messages,GroupWholeSend.dated(groupId,"
                      + "messages.size()),", "message_id_tox),topic);");
        assertFalse(text.contains("send_group_text_message_resilient("));
        assertFalse(text.contains("AirGroupModel.textParts("));
    }

    /**
     * The three senders take the lane: the send of the chat on its sender thread, a pass of the queue (never waiting
     * for it), a caption; the notice of a large file too. The main thread asks for a pass on a thread of its own.
     */
    @Test
    public void every_text_of_ours_to_a_group_goes_in_its_lane()
    {
        final String activity = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                          "synchronized public void send_message_onclick(View view)"));
        assertInOrder(activity, "finallongt=GroupWholeSend.dated(group_id,messages.size());",
                      "GROUP_TEXT_SENDER.execute(()->{",
                      "GroupWholeSend.sendText(send_group_id,group_num,wire,messages,t,");
        final String helper = read(JAVA + "HelperGroup.java");
        assertInOrder(bare(body(helper, "static void flush_pending_group_messages(@NonNull final String")),
                      "if(GroupWholeSend.onMainThread()){schedule_pending_group_message_flush(group_identifier);"
                      + "return;}", "pending_group_flush_gate.run(");
        final String pass = bare(body(helper, "private static void flush_pending_group_messages_pass("));
        assertInOrder(pass, "finaljava.util.List<String>parts=GroupWholeSend.partsOf(pending_msg.text);",
                      "pending_msg.sent_timestamp),false,",
                      "if(stop.result==GroupWholeSend.LANE_IN_USE){schedule_pending_group_message_flush("
                      + "group_identifier,PENDING_FLUSH_LANE_RETRY_MS);break;}");
        assertFalse(pass.contains("send_group_text_message_resilient("));
        assertTrue(bare(body(read(JAVA + "LargeFileOffer.java"), "static void sendNotice(")).contains(
                "GroupWholeSend.inLane(groupId,()->sendNoticeNow(groupNum,groupId,notice));"));
        final String whole = bare(read(JAVA + "GroupWholeSend.java"));
        assertEquals("one lane a group, fair", 1, count(whole, "newReentrantLock(true)"));
        assertTrue(whole.contains("returnLANES.computeIfAbsent(groupId.toLowerCase(Locale.ROOT),"));
    }

    // ---- the group of the test ----

    /**
     * toxcore as far as one group goes: what it took, in order; it waits, refuses or holds a part as a test says. From
     * the part of the words waitsAt on, every part waits, as the group takes no text from then until a test says so.
     */
    static final class Wire implements GroupWholeSend.Wire
    {
        static final long REFUSED = -3L;

        final List<String> events = new CopyOnWriteArrayList<>();
        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile boolean waits;
        volatile String waitsAt;
        volatile boolean mapGoes = true;
        volatile String refuses;
        volatile String holdsAt;
        private final AtomicLong ids = new AtomicLong(0x0A000020L);

        @Override
        public long text(final String groupId, final long groupNumber, final String words, final boolean wakes,
                         final Runnable before)
        {
            if (words.equals(waitsAt))
            {
                waits = true;
            }
            if (waits)
            {
                events.add("waits " + words);
                return HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
            }
            if (before != null)
            {
                before.run();
            }
            if (words.equals(holdsAt))
            {
                held.countDown();
                try
                {
                    release.await(20, TimeUnit.SECONDS);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                }
            }
            if (words.equals(refuses))
            {
                events.add("refused " + words);
                return REFUSED;
            }
            events.add(words + (wakes ? " (wakes)" : ""));
            return ids.getAndIncrement();
        }

        @Override
        public byte[] map(final String groupId, final List<String> parts)
        {
            events.add("map " + String.join("|", parts) + (mapGoes ? "" : " (did not go)"));
            return mapGoes ? ("map " + String.join("|", parts)).getBytes(StandardCharsets.UTF_8) : null;
        }

        @Override
        public void waits(final String groupId, final String words, final boolean wakes)
        {
            events.add("behind the rest " + words + (wakes ? " (wakes)" : ""));
        }
    }

    /** Another thread that holds the lane of a group, for HOLD_MS at most. */
    static final class Holder
    {
        /** A holder of the lane of the group, once it holds it. */
        static Holder start(final String groupId) throws InterruptedException
        {
            final Holder holder = new Holder(groupId);
            holder.thread.start();
            assertTrue("the lane taken", holder.taken.await(5, TimeUnit.SECONDS));
            return holder;
        }

        private final CountDownLatch taken = new CountDownLatch(1);
        private final CountDownLatch done = new CountDownLatch(1);
        private final Thread thread;
        private volatile boolean holds;

        private Holder(final String groupId)
        {
            thread = new Thread(() -> {
                final ReentrantLock lane = GroupWholeSend.lane(groupId);
                lane.lock();
                try
                {
                    holds = true;
                    taken.countDown();
                    done.await(HOLD_MS, TimeUnit.MILLISECONDS);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                }
                finally
                {
                    holds = false;
                    lane.unlock();
                }
            }, "lane-holder");
            thread.setDaemon(true);
        }

        boolean holds()
        {
            return holds;
        }

        void release() throws InterruptedException
        {
            done.countDown();
            thread.join(10_000L);
        }
    }

    private Holder hold(final String groupId) throws InterruptedException
    {
        final Holder holder = Holder.start(groupId);
        holders.add(holder);
        return holder;
    }

    private ExecutorService executor(final ExecutorService executor)
    {
        executors.add(executor);
        return executor;
    }

    /** Until n senders wait for the lane. */
    private static void waitForQueue(final ReentrantLock lane, final int n) throws InterruptedException
    {
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (lane.getQueueLength() < n)
        {
            assertTrue("senders waiting for the lane: " + lane.getQueueLength(), System.nanoTime() < until);
            Thread.sleep(5L);
        }
    }

    static long msSince(final long startNanos)
    {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    /** A group id of its own for every test, as the app writes it. */
    private static String groupId()
    {
        return String.format(Locale.ROOT, "%060X%04X", 0x5A0E50L, GROUPS.incrementAndGet());
    }

    private static void assertCutWhole(final String text, final List<String> parts)
    {
        assertEquals("the parts put together are the text", text, String.join("", parts));
        for (final String part : parts)
        {
            assertTrue(part.getBytes(StandardCharsets.UTF_8).length <= AirGroupModel.COMPOSE_LIMIT_BYTES);
        }
    }

    private static String describe(final List<int[]> ranges)
    {
        final StringBuilder out = new StringBuilder();
        for (final int[] range : ranges)
        {
            out.append(Arrays.toString(range));
        }
        return out.toString();
    }

    static String repeat(final String piece, final int times)
    {
        final StringBuilder out = new StringBuilder(piece.length() * times);
        for (int i = 0; i < times; i++)
        {
            out.append(piece);
        }
        return out.toString();
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }
}
