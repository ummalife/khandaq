package com.zoffcc.applications.trifa;

import android.os.Looper;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): how one message of a text of ours goes to a group. One that fits
 * one message of the group goes as before. A longer one goes as its parts (7.2), one after the other, and right before
 * the first of them its map (02 6E, GroupWholeMap): toxcore's send runs the map once, after it found the group ready
 * and right before it takes the first part (HelperGroup.send_group_text_message_tries), so a first part that waits for
 * the group sends no map. The push wake goes with the first part alone. A message whose first part waits for the group
 * waits whole and is cut as it goes (waiting, partsOf).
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

        /** The map of these parts to the group; false when it did not go. */
        boolean map(String groupId, List<String> parts);
    }

    /** What came of a part: once for every part tried, in their order, the lane held. */
    interface Went
    {
        void part(int index, long messageId);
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

        @Override
        public boolean map(final String groupId, final List<String> parts)
        {
            return GroupWholeMap.send(groupId, parts);
        }
    };

    private static final Executor IN_GROUP_ORDER = OutgoingAttachmentQueue::inGroupOrder;
    private static final ConcurrentHashMap<String, ReentrantLock> LANES = new ConcurrentHashMap<>();
    private static final Object LOCK = new Object();
    private static Wire wire = TOXCORE;
    @Nullable
    private static BooleanSupplier mainThread = null;
    @Nullable
    private static Executor offMain = null;

    private GroupWholeSend()
    {
    }

    /** A test's wire, its word on the main thread and its thread off it, or the app's again with null. */
    static void useForTest(@Nullable final Wire testWire, @Nullable final BooleanSupplier testMainThread,
                           @Nullable final Executor testOffMain)
    {
        synchronized (LOCK)
        {
            wire = (testWire != null) ? testWire : TOXCORE;
            mainThread = testMainThread;
            offMain = testOffMain;
        }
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
     */
    static Stop send(final String groupId, final long groupNumber, final List<String> parts,
                     final BooleanSupplier wakes, final boolean waitForLane, final Went went)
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
            for (int i = 0; i < all.size(); i++)
            {
                final Runnable before = (i == 0 && all.size() > 1) ? () -> {
                    if (!w.map(groupId, all))
                    {
                        Log.i(TAG, "send:no map, its parts go as messages of their own");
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
     * block it keeps, else the header lines of a forward).
     */
    static List<String> partsOf(@Nullable final String text)
    {
        final List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty())
        {
            return out;
        }
        for (final int[] part : MessageSplitter.groupPartRanges(text, headOf(text), AirGroupModel.COMPOSE_LIMIT_BYTES))
        {
            out.add(text.substring(part[0], part[1]));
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
