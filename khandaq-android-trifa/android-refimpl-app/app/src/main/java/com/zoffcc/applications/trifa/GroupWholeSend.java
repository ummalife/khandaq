package com.zoffcc.applications.trifa;

import android.os.Looper;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): how one message of a text of ours goes to a group. One that fits
 * one message of the group goes as before. A longer one goes as its parts (7.2), one after the other, and right before
 * the first of them its map (02 6E, GroupWholeMap): toxcore's send runs the map once, after it found the group ready
 * and right before it takes the first part (HelperGroup.send_group_text_message_tries), so a first part that waits for
 * the group sends no map. The push wake goes with the first part alone. A message whose first part waits for the group
 * waits whole and is cut as it goes (waiting, partsOf). A whole whose map went is written as one (GroupWholeBook): the
 * row of its first part and, by it, those of its other parts. When a part after its first waits for the group, the
 * parts from it on wait, each a row of its own, bound to the whole: its rest, which goes before any other text of ours
 * to the group (restWaits, sendRest). A text sent now waits behind every text of ours that waits for the group and
 * that a pass of the queue would send (queueWaits), so the members get our texts in the order they were sent. What
 * toxcore refused waits on with its clock and holds no text back (GroupRefusedRows). The rows of a text are dated as
 * 7.1 says (dated).
 *
 * <p>The lane of a group. Between the map and the last part no other text of ours goes to the group (7.1): every text
 * of ours to a group goes in the lane of its group, held for all the parts of one message. Three senders take it: the
 * send of the chat (GroupMessageListActivity, on GROUP_TEXT_SENDER), a pass of the group's queue
 * (HelperGroup.flush_pending_group_messages_pass) and MediaSendPreviewHelper.sendGroupCaption; and the notice of a
 * large file, a text too (LargeFileOffer.sendNotice), as a caption with a file does (inLane). All take it in one
 * order: last, holding no other lock of the app (a pass holds its group's gate, which is a count and no lock), never
 * the lanes of two groups at once, and while they hold it they take no lock that a sender waiting for a lane may hold:
 * only the database's, the short locks of the packets that go with a text (GroupLiveSignature, GroupWrittenTime,
 * AutoDeleteGroup) and toxcore's. The main thread never takes a lane: sendGroupCaption leaves it first (offMain), a
 * flush asked for on it runs on a thread of its own, and send called on it sends nothing and returns at once
 * (LANE_IN_USE). A pass never waits for a lane, as it runs on toxcore's thread too: a lane in use ends the pass, and
 * another follows a moment later. The lane is fair: the senders that wait for it get it in the order they came.
 */
final class GroupWholeSend
{
    private static final String TAG = "trifa.GroupWholeSend";

    /** What a send was told that took no lane, on the main thread or while the lane was in use: nothing went. */
    static final long LANE_IN_USE = -1_000_001L;

    /** How a text goes to the group: toxcore through HelperGroup, or a test's own. */
    interface Wire
    {
        /**
         * Toxcore's message id of the words (above 0), HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED while the group
         * takes no text, or a refusal (any other). before, when there is one, runs once right before toxcore takes the
         * words, and never when they wait.
         */
        long text(String groupId, long groupNumber, String words, boolean wakes, @Nullable Runnable before);

        /** The map of these parts as it went to the group, or null when it did not go. */
        @Nullable
        byte[] map(String groupId, List<String> parts);

        /**
         * A text of ours that waits behind a text of ours that waits (queueWaits, restWaits), its first part words: it
         * wakes the members away now when wakes says so, as a text that waits for the group does.
         */
        default void waits(String groupId, String words, boolean wakes)
        {
        }
    }

    /**
     * What came of a part: once for every part tried, in their order, the lane held; and for the first, as one that
     * waits for the group, when the message waits behind a text of ours that waits (queueWaits, restWaits).
     */
    interface Went
    {
        void part(int index, long messageId);
    }

    /** The map of a message of more parts as it went, right before toxcore takes the first part, the lane held. */
    interface Mapped
    {
        void map(byte[] packet);
    }

    /** A row of ours of these words, dated sentTimestamp, under messageIdTox (PENDING while it waits): sendText. */
    interface Rows
    {
        GroupMessage row(String words, long sentTimestamp, String messageIdTox);
    }

    /** Where a message stopped: the first part that did not go (their count when all of them went), and why. */
    static final class Stop
    {
        final int at;
        final long result;

        Stop(final int at, final long result)
        {
            this.at = at;
            this.result = result;
        }
    }

    static final Wire TOXCORE = new Wire()
    {
        @Override
        public long text(final String groupId, final long groupNumber, final String words, final boolean wakes,
                         @Nullable final Runnable before)
        {
            return HelperGroup.send_group_text_message_resilient(groupId, groupNumber, words, wakes, before);
        }

        @Nullable
        @Override
        public byte[] map(final String groupId, final List<String> parts)
        {
            return GroupWholeMap.sent(groupId, parts);
        }

        @Override
        public void waits(final String groupId, final String words, final boolean wakes)
        {
            // As HelperGroup.send_group_text_message_resilient wakes them for a text the group took not.
            if (wakes)
            {
                PushPreviewSender.wakeForWaitingGroupText(groupId, words);
            }
        }
    };

    /**
     * The ms from a message of a text of ours to the next in their rows (docs/LONG-TEXTS.md 7.1): the most parts a map
     * names, so no row of another message stands among the parts of one, however many a change in place gives it.
     */
    static final long MESSAGE_MS = GroupWholeMap.COUNT_MAX;

    private static final Executor IN_GROUP_ORDER = OutgoingAttachmentQueue::inGroupOrder;
    private static final ConcurrentHashMap<String, ReentrantLock> LANES = new ConcurrentHashMap<>();
    /** By group: the earliest t of the next text or file of ours to it (dated, datedFile). */
    private static final ConcurrentHashMap<String, Long> FLOORS = new ConcurrentHashMap<>();
    /** The rows of the caption of the batch whose files this thread writes (filesWithCaption), null outside one. */
    private static final ThreadLocal<Integer> CAPTION_ROWS = new ThreadLocal<>();
    private static final Object LOCK = new Object();
    private static Wire wire = TOXCORE;
    @Nullable
    private static LongSupplier clock = null;
    @Nullable
    private static BooleanSupplier mainThread = null;
    @Nullable
    private static Executor offMain = null;

    private GroupWholeSend()
    {
    }

    /**
     * A test's wire, its word on the main thread and its thread off it, or the app's again with null; and what toxcore
     * refused is forgotten, as at a start of the app (GroupRefusedRows).
     */
    static void useForTest(@Nullable final Wire testWire, @Nullable final BooleanSupplier testMainThread,
                           @Nullable final Executor testOffMain)
    {
        synchronized (LOCK)
        {
            wire = (testWire != null) ? testWire : TOXCORE;
            mainThread = testMainThread;
            offMain = testOffMain;
        }
        GroupRefusedRows.forgetAll();
    }

    /** A test's clock of the dates of texts (dated), or the system's again with null. */
    static void useClockForTest(@Nullable final LongSupplier testClock)
    {
        synchronized (LOCK)
        {
            clock = testClock;
        }
    }

    /**
     * 7.1: the time t of a text of ours to the group, of messages messages, written now: its message m is dated
     * t + 16m and the part k of that message t + 16m + k (MESSAGE_MS). t is now, and at least 16 ms for each message
     * after the t of the text of ours to the group before it, so the rows of two texts never stand among each other.
     */
    static long dated(final String groupId, final int messages)
    {
        return datedWith(groupId, MESSAGE_MS * Math.max(1, messages));
    }

    /**
     * 7.1: the time t of a file of ours to the group, its row written now: dated as a text of one message, so it
     * stands among no messages of a text. The rows of a caption with it stand at t + 1 + j, j from 0
     * (MediaSendPreviewHelper.captionFirstTimestamp); in a batch with one (filesWithCaption) the next text or file
     * of ours is also 2 ms past the last of them: at least 1 ms, as 7.1 says, and never the 1 ms after it at which
     * a row of ours would be taken for one more row of the caption (7.6 rule 2).
     */
    static long datedFile(final String groupId)
    {
        final Integer rows = CAPTION_ROWS.get();
        final long room = ((rows == null) || (rows <= 0)) ? MESSAGE_MS : Math.max(MESSAGE_MS, rows + 2L);
        return datedWith(groupId, room);
    }

    /**
     * 7.1: runs write, which writes on this thread the rows of the files of a batch whose caption of captionRows rows
     * goes with the last of them: each file is dated with the room of that caption after it (datedFile), so a text
     * of ours dated meanwhile, on any thread as the files copy, stands after the caption whichever file it goes
     * with. The room ends with write, and one around it is the batch's again.
     */
    static void filesWithCaption(final int captionRows, final Runnable write)
    {
        final Integer before = CAPTION_ROWS.get();
        CAPTION_ROWS.set(captionRows);
        try
        {
            write.run();
        }
        finally
        {
            if (before == null)
            {
                CAPTION_ROWS.remove();
            }
            else
            {
                CAPTION_ROWS.set(before);
            }
        }
    }

    /** The t of a row of ours to the group written now: now, or its floor when later; the floor then room past t. */
    private static long datedWith(final String groupId, final long room)
    {
        final LongSupplier c;
        synchronized (LOCK)
        {
            c = clock;
        }
        final long now = (c != null) ? c.getAsLong() : System.currentTimeMillis();
        final long[] t = new long[1];
        FLOORS.compute(groupId.toLowerCase(Locale.ROOT), (k, floor) -> {
            t[0] = (floor == null) ? now : Math.max(now, floor);
            return t[0] + room;
        });
        return t[0];
    }

    /** Whether this is the main thread, where no lane is ever taken. */
    static boolean onMainThread()
    {
        final BooleanSupplier said;
        synchronized (LOCK)
        {
            said = mainThread;
        }
        if (said != null)
        {
            return said.getAsBoolean();
        }
        try
        {
            return Looper.myLooper() == Looper.getMainLooper();
        }
        catch (RuntimeException e)
        {
            return false;
        }
    }

    /**
     * The thread a text of a group sent on the main thread goes on: the one the attachments' queue hands a group its
     * texts on (OutgoingAttachmentQueue.inGroupOrder), after the files handed to it before.
     */
    static Executor offMain()
    {
        synchronized (LOCK)
        {
            return (offMain != null) ? offMain : IN_GROUP_ORDER;
        }
    }

    /** The lane of a group (see the class). */
    static ReentrantLock lane(final String groupId)
    {
        return LANES.computeIfAbsent(groupId.toLowerCase(Locale.ROOT), k -> new ReentrantLock(true));
    }

    /**
     * Sends one message of a text of ours to the group, parts its words in their order (one when it fits one message
     * of the group), in the lane of the group: the map right before toxcore takes the first part when there are more,
     * the push wake with the first part when wakes says so (asked once the lane is held). went hears of every part
     * tried. waitForLane false: a lane in use sends nothing (LANE_IN_USE); on the main thread nothing is sent either.
     * waitForLane true is a text sent now: while a text of ours waits that a pass of the queue would send (queueWaits),
     * nothing goes, and the message waits behind it, as one the group takes not (GROUP_SEND_QUEUE_WHEN_UNCONNECTED,
     * which went hears for its first part), and wakes the members away so (Wire.waits). waitForLane false is a pass of
     * the queue, which sends what waits in its order: its message waits so behind the rest of a whole of ours alone
     * (restWaits).
     */
    static Stop send(final String groupId, final long groupNumber, final List<String> parts,
                     final BooleanSupplier wakes, final boolean waitForLane, final Went went)
    {
        return send(groupId, groupNumber, parts, wakes, waitForLane, went, null);
    }

    /** As send; mapped, when there is one, hears of the map of the parts as it went (7.9: GroupWholeBook keeps it). */
    static Stop send(final String groupId, final long groupNumber, final List<String> parts,
                     final BooleanSupplier wakes, final boolean waitForLane, final Went went,
                     @Nullable final Mapped mapped)
    {
        return send(groupId, groupNumber, parts, wakes, waitForLane, went, mapped, "");
    }

    /**
     * As send, for parts that each open with block, "" for none. KHANDAQ (GRP-16, 7.1, docs/DESIGN-group-topics.md
     * 12.2 rule 2): the block of a topic opens every part, and the map is of the parts without it, its lengths and its
     * hash those of the words alone.
     */
    static Stop send(final String groupId, final long groupNumber, final List<String> parts,
                     final BooleanSupplier wakes, final boolean waitForLane, final Went went,
                     @Nullable final Mapped mapped, final String block)
    {
        return go(groupId, groupNumber, parts, wakes, waitForLane, went, mapped, false, block);
    }

    /**
     * 7.1: the rest of a whole of ours, the parts after its first that waited for the group, words in their order: in
     * one hold of the lane of the group, with no map and no wake (both went with its first part), before any other
     * text of ours to the group. As a pass sends it, it never waits for the lane (LANE_IN_USE).
     */
    static Stop sendRest(final String groupId, final long groupNumber, final List<String> words, final Went went)
    {
        return go(groupId, groupNumber, words, () -> false, false, went, null, true, "");
    }

    private static Stop go(final String groupId, final long groupNumber, final List<String> parts,
                           final BooleanSupplier wakes, final boolean waitForLane, final Went went,
                           @Nullable final Mapped mapped, final boolean rest, final String block)
    {
        if (parts.isEmpty())
        {
            return new Stop(0, 0L);
        }
        if (onMainThread())
        {
            Log.w(TAG, "send:the main thread takes no lane, nothing sent");
            return new Stop(0, LANE_IN_USE);
        }
        final ReentrantLock lane = lane(groupId);
        if (waitForLane)
        {
            lane.lock();
        }
        else if (!lane.tryLock())
        {
            return new Stop(0, LANE_IN_USE);
        }
        try
        {
            final Wire w;
            synchronized (LOCK)
            {
                w = wire;
            }
            final boolean wake = wakes.getAsBoolean();
            final List<String> all = Collections.unmodifiableList(new ArrayList<>(parts));
            if (!rest && (waitForLane ? queueWaits(groupId) : restWaits(groupId)))
            {
                w.waits(groupId, all.get(0), wake);
                went.part(0, HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED);
                return new Stop(0, HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED);
            }
            for (int i = 0; i < all.size(); i++)
            {
                final Runnable before = (!rest && i == 0 && all.size() > 1) ? () -> {
                    final byte[] packet = w.map(groupId, without(all, block));
                    if (packet == null)
                    {
                        Log.i(TAG, "send:no map, its parts go as messages of their own");
                    }
                    else if (mapped != null)
                    {
                        mapped.map(packet);
                    }
                } : null;
                final long messageId = w.text(groupId, groupNumber, all.get(i), wake && (i == 0), before);
                went.part(i, messageId);
                if (!HelperFriend.is_group_text_send_success(messageId))
                {
                    return new Stop(i, messageId);
                }
            }
            return new Stop(all.size(), 0L);
        }
        finally
        {
            lane.unlock();
        }
    }

    /**
     * Runs block in the lane of the group, waiting for it on the caller's thread: the parts of a caption with a file,
     * cut as before (MediaSendPreviewHelper.sendGroupCaption). Called on the main thread, block runs off it (offMain),
     * after the texts handed there before.
     */
    static void inLane(final String groupId, final Runnable block)
    {
        if (onMainThread())
        {
            offMain().execute(() -> inLane(groupId, block));
            return;
        }
        final ReentrantLock lane = lane(groupId);
        lane.lock();
        try
        {
            block.run();
        }
        finally
        {
            lane.unlock();
        }
    }

    /** The parts without the block each opens with, "" for none, in their order: those its map names (7.1). */
    static List<String> without(final List<String> parts, final String block)
    {
        if (block.isEmpty())
        {
            return parts;
        }
        final List<String> out = new ArrayList<>(parts.size());
        for (final String part : parts)
        {
            out.add(part.startsWith(block) ? part.substring(block.length()) : part);
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * 7.4: the words of a whole of ours that went as parts, each opening with block ("" for none): the block of its
     * first part, then the parts put together without theirs (GroupWholeBook keeps them).
     */
    static String wholeWords(final List<String> parts, final String block)
    {
        return block + String.join("", without(parts, block));
    }

    /**
     * 7.1: whether the rest of a whole of ours waits for the group, a part after the first of a whole whose map went
     * that has not gone yet (isRest), and that toxcore did not refuse (GroupRefusedRows): no other text of ours goes to
     * the group before it. Asked in the lane of the group, where the rows of a rest are written (sendText,
     * HelperGroup's pass), of the rows of ours that wait for the group (waitingRows); isRest tells the rest among them.
     */
    static boolean restWaits(final String groupId)
    {
        for (final GroupMessage m : waitingRows(groupId))
        {
            if (isRest(m) && !GroupRefusedRows.refused(groupId, m))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * 7.1: whether a text of ours waits for the group that a pass of the queue would send: a row of ours under PENDING
     * with its words, not past its auto-delete end, not a caption held for its file's offer (GroupCaptionHold) and not
     * refused by toxcore (GroupRefusedRows), the rest of a whole among them. A text sent now goes after it, so it waits
     * behind it. Asked in the lane of the group, where the rows that wait are written (waitingRows).
     */
    static boolean queueWaits(final String groupId)
    {
        for (final GroupMessage m : waitingRows(groupId))
        {
            if ((m.text != null) && !m.text.isEmpty() && !AutoDeleteGroup.hidden(m)
                && !GroupCaptionHold.holds(groupId, m.sent_timestamp) && !GroupRefusedRows.refused(groupId, m))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * The rows of ours that wait for the group, those a pass of the queue reads (HelperGroup), in no order; none when
     * the database is not there or cannot be read.
     */
    private static List<GroupMessage> waitingRows(final String groupId)
    {
        final OrmaDatabase orma = TrifaToxService.orma;
        if (orma == null)
        {
            return Collections.emptyList();
        }
        try
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage()
                                                .group_identifierWithIdEq(groupId.toLowerCase(Locale.ROOT))
                                                .directionWithIdEq(1)
                                                .message_id_toxEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)
                                                .toList();
            return (rows != null) ? rows : Collections.<GroupMessage>emptyList();
        }
        catch (Exception e)
        {
            Log.i(TAG, "waitingRows:EE:" + e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * A text of ours that waits behind a text of ours that waits (queueWaits), words its first part: it wakes the
     * members away when wakes says so, as one the group takes not does (Wire.waits).
     */
    static void waits(final String groupId, final String words, final boolean wakes)
    {
        final Wire w;
        synchronized (LOCK)
        {
            w = wire;
        }
        w.waits(groupId, words, wakes);
    }

    /** A row of the rest of a whole of ours that waits to go (7.1): with its words, not past its auto-delete end. */
    static boolean isRest(@Nullable final GroupMessage m)
    {
        return m != null && m.direction == 1 && m.whole_first > 0L && m.whole_index > 1
               && HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(m.message_id_tox) && m.text != null
               && !m.text.isEmpty() && !AutoDeleteGroup.hidden(m);
    }

    /**
     * 7.1: a text of ours to the group with no file (from the field, a forwarded text, the location pin, a caption
     * whose files were all refused), its messages as MessageSplitter.groupMessages cut them from text, dated t (dated):
     * each message by send, the members away woken with its first part, and each row written by rows in the lane of
     * the group as its part comes back. A part that went is a row of its own with toxcore's id; when the map of its
     * message went, the row of its first part is the first of the whole (GroupWholeBook) and each part after it one of
     * its parts. When a part waits for the group, or its message behind a text of ours that waits (queueWaits), what
     * waits is written there (writeWaiting) and a pass of the queue is asked for. A refusal stops the text, and the
     * parts of its message that went are messages of their own. Gives where the text stopped, its parts counted over
     * all its messages (their count when all of them went).
     */
    static Stop sendText(final String groupId, final long groupNumber, final String text,
                         final List<MessageSplitter.GroupCut> messages, final long t, final Rows rows)
    {
        return sendText(groupId, groupNumber, text, messages, t, rows, null);
    }

    /**
     * As sendText, into the topic topic, null for none. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and
     * 3): text is the words without the block, its messages cut in the room each part has after it
     * (AirGroupModel.textMessages), and the block of the topic opens every part of every message: as it goes, in its
     * row, its signature and what waits. The map of a message is of its parts without it, and the words of a whole
     * are the block, then its parts put together without theirs (7.4).
     */
    static Stop sendText(final String groupId, final long groupNumber, final String text,
                         final List<MessageSplitter.GroupCut> messages, final long t, final Rows rows,
                         @Nullable final String topic)
    {
        final String block = ForumTopicRules.blockFor(topic);
        int first = 0;
        for (int m = 0; m < messages.size(); m++)
        {
            final MessageSplitter.GroupCut message = messages.get(m);
            final int index = m;
            final long at = t + MESSAGE_MS * m;
            final List<String> words = new ArrayList<>(message.parts.size());
            for (final int[] part : message.parts)
            {
                words.add(block + text.substring(part[0], part[1]));
            }
            // The map of the message as it went, and the row of its first part once that is the first of the whole.
            final byte[][] map = new byte[1][];
            final long[] whole = new long[1];
            final Stop stop = send(groupId, groupNumber, words, () -> true, true, (k, messageId) -> {
                final long sent = at + k;
                // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5 rule 2): a part that went more than 10 s
                // after it was written says when, right after it.
                GroupWrittenTime.afterText(groupId, messageId, sent, System.currentTimeMillis());
                // KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11 rule 1): and each part's signature,
                // which a member that serves it later sends as ours.
                GroupLiveSignature.afterText(groupId, messageId, sent, words.get(k));
                if (HelperFriend.is_group_text_send_success(messageId))
                {
                    final GroupMessage row = rows.row(words.get(k), sent,
                                                      HelperGeneric.fourbytes_of_long_to_hex(messageId));
                    if (whole[0] > 0L)
                    {
                        GroupWholeBook.partOf(row, whole[0], k);
                    }
                    row.id = HelperGroup.insert_into_group_message_db(row, true);
                    if ((k == 0) && (map[0] != null) && (row.id > 0L))
                    {
                        GroupWholeBook.ourFirst(row, wholeWords(words, block), map[0]);
                        whole[0] = row.id;
                    }
                }
                else if (messageId == HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED)
                {
                    writeWaiting(text, block, messages, index, k, t, whole[0], rows);
                }
            }, packet -> map[0] = packet, block);
            if (stop.at < words.size())
            {
                if (stop.result == LANE_IN_USE)
                {
                    // Nothing went, nor was written: sent on the main thread, which takes no lane. It waits whole.
                    writeWaiting(text, block, messages, index, 0, t, 0L, rows);
                }
                else if ((stop.result != HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED) && (whole[0] > 0L))
                {
                    // A refusal: the parts of the whole that went are messages of their own.
                    GroupWholeBook.unbind(groupId, whole[0]);
                }
                if ((stop.result == LANE_IN_USE) || (stop.result == HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED))
                {
                    HelperGroup.schedule_pending_group_message_flush(groupId);
                }
                return new Stop(first + stop.at, stop.result);
            }
            first += words.size();
        }
        return new Stop(first, 0L);
    }

    /**
     * What waits when the part k of the message m of a text waits for the group (waiting), written in the lane of the
     * group: the rest of message m when k is not its first part, each part a row bound to the whole whose first part's
     * row is whole (0 when its map did not go: rows that wait as any does), else message m whole; each message after
     * it whole. Each row dated as its part would have gone (sendText), its words opening with block, "" for none.
     */
    private static void writeWaiting(final String text, final String block,
                                     final List<MessageSplitter.GroupCut> messages, final int m, final int k,
                                     final long t, final long whole, final Rows rows)
    {
        int first = 0;
        for (int i = 0; i < m; i++)
        {
            first += messages.get(i).parts.size();
        }
        int message = 0;
        int base = 0;
        for (final int[] waits : waiting(messages, first + k))
        {
            while (waits[2] >= base + messages.get(message).parts.size())
            {
                base += messages.get(message).parts.size();
                message++;
            }
            final int part = waits[2] - base;
            final GroupMessage row = rows.row(block + text.substring(waits[0], waits[1]),
                                              t + MESSAGE_MS * message + part,
                                              HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
            if ((part > 0) && (whole > 0L))
            {
                GroupWholeBook.partOf(row, whole, part);
            }
            HelperGroup.insert_into_group_message_db(row, true);
        }
    }

    /**
     * What waits for the group when the part at of a text waits (its parts counted over all its messages, in their
     * order): of its message the rest, part by part, when it is not the first part, the message whole otherwise; each
     * message after it whole. Each as {start, end} in chars of the text and the part its row is dated by, the first it
     * holds. The parts before at went; nothing waits for at past the last part.
     */
    static List<int[]> waiting(final List<MessageSplitter.GroupCut> messages, final int at)
    {
        final List<int[]> out = new ArrayList<>();
        int first = 0;
        for (final MessageSplitter.GroupCut message : messages)
        {
            final int count = message.parts.size();
            if (at < first + count)
            {
                if (at > first)
                {
                    for (int g = at; g < first + count; g++)
                    {
                        final int[] part = message.parts.get(g - first);
                        out.add(new int[]{part[0], part[1], g});
                    }
                }
                else
                {
                    out.add(new int[]{message.start, message.end, first});
                }
            }
            first += count;
        }
        return out;
    }

    /**
     * The parts of a text of ours that waited for the group, cut as it goes (7.1): one when it fits one message of the
     * group, else cut as 7.2 says, what opens it before its words in the first (the header of a reply and the mention
     * block it keeps, else the header lines of a forward). KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2
     * and 3): a text of a topic is cut without its block, in the room a part has after it, and every part opens with
     * the block as the text holds it.
     */
    static List<String> partsOf(@Nullable final String text)
    {
        final List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty())
        {
            return out;
        }
        final String block = ForumTopicRules.blockOf(text);
        final String words = text.substring(block.length());
        if (words.isEmpty())
        {
            out.add(text);
            return out;
        }
        for (final int[] part : MessageSplitter.groupPartRanges(words, headOf(words), AirGroupModel.roomAfter(block)))
        {
            out.add(block + words.substring(part[0], part[1]));
        }
        return out;
    }

    /** The chars that open a text of ours before its words: its markup, else the header lines of a forward. */
    static int headOf(final String text)
    {
        final String markup = HelperMessageEdit.keptMarkup(text, HelperMessageEdit.groupEditBody(text));
        if (markup != null && !markup.isEmpty())
        {
            return markup.length();
        }
        return MessageSplitter.forwardHeadChars(text);
    }

    /** Our row of a part after the first of a text that waited: as that row, with its own words, time and id. */
    static GroupMessage partRow(final GroupMessage first, final String words, final long sentTimestamp,
                                final String messageIdTox)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = first.tox_group_peer_pubkey;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.tox_group_peername = first.tox_group_peername;
        m.private_message = 0;
        m.group_identifier = first.group_identifier;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.text = words;
        m.message_id_tox = messageIdTox;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.tox_group_peer_role = first.tox_group_peer_role;
        return m;
    }
}
