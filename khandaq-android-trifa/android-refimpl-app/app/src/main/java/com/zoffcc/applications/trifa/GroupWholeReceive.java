package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.HelperMsgNotification.change_msg_notification;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_ADD;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the live path of the wholes of a group, between the callbacks of
 * toxcore and the receiver of each group (GroupWholeReceiver), in memory alone. A map (02 6E) is taken from the member
 * toxcore names as its sender, who is its author (7.3), after the check of the observers (MainActivity): not from us,
 * nor from a member whose messages the moderation of the group keeps out, whose maps would push out those of others.
 * A text of a member, once stored, goes to the receiver of its group while a map of the group waits, and one a map
 * takes holds what it would notify with (Alert) until a notice of the receiver names it. A whole binds its rows
 * (GroupWholeBook.theirs) and notifies once, with its words and as the event of its first part, when any of its parts
 * would have; a text given back notifies then as it would have when it came. A row gone by then notifies nothing,
 * and a whole with a row gone is none: its texts that are there are messages of their own. One timer at a time, a
 * pass of the tox thread, ends the maps at their 60 s; the end of the session ends them all (TrifaToxService), and
 * none waits after it.
 */
final class GroupWholeReceive
{
    private static final String TAG = "trifa.GroupWholeReceive";

    /** What a text a map took would notify with, as the receive path notifies a text of its own (HelperGroup). */
    static final class Alert
    {
        /** Whether it would notify as a message of its own: by the mutes of its author and its group, and a mention. */
        final boolean notifies;
        /** The group's name, the title of its notification. */
        @Nullable
        final String title;
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 61): the topic its row stands in, the place of its
         * notification; null for General. A whole notifies in its first part's, every part opening with its block.
         */
        @Nullable
        final String topic;
        /** Its author's key in the group. */
        final String peerKey;
        /** Its words as toxcore gave them, as stored. */
        final String text;
        /** Its time, as stored. */
        final long sentAt;
        /** Toxcore's id of it, the event of a push that woke for it (PushPreviewSeen). */
        final long messageId;

        Alert(final boolean notifies, @Nullable final String title, @Nullable final String topic,
              final String peerKey, final String text, final long sentAt, final long messageId)
        {
            this.notifies = notifies;
            this.title = title;
            this.topic = topic;
            this.peerKey = peerKey;
            this.text = text;
            this.sentAt = sentAt;
            this.messageId = messageId;
        }
    }

    /** The app's clock, its timer and its notification of a text; a test puts its own (useForTest). */
    interface Wire
    {
        /** The time of the maps: a clock that counts the sleep too, as their 60 s do. */
        long now();

        /** A pass of the tox thread after delayMs; dropped runs instead when the session ended meanwhile. */
        void after(long delayMs, Runnable onToxThread, Runnable dropped);

        /** A message of the group notifies with these words, as the text that first held notifies. */
        void alert(String groupId, Alert first, String words);
    }

    static final Wire APP = new Wire()
    {
        @Override
        public long now()
        {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public void after(final long delayMs, final Runnable onToxThread, final Runnable dropped)
        {
            final Handler handler = (main_handler_s != null) ? main_handler_s : new Handler(Looper.getMainLooper());
            final Runnable pass = () -> TrifaToxService.tox_thread_tasks.run("ngc_whole_maps", onToxThread, dropped);
            if (!handler.postDelayed(pass, delayMs))
            {
                dropped.run();
            }
        }

        @Override
        public void alert(final String groupId, final Alert first, final String words)
        {
            // As android_tox_callback_group_message_cb_method_wrapper notifies a text (HelperGroup), with these words.
            String shown = GroupMentionHelper.notificationPreviewText(words);
            if (GroupMentionHelper.isSelfMentioned(words, groupId))
            {
                shown = context_s.getString(R.string.group_mention_notification_prefix) + shown;
            }
            final PushPreviewSeen.Event event = PushPreviewSeen.forGroupText(first.messageId, first.peerKey,
                                                                             PushPreviewSender.previewText(first.text),
                                                                             first.text);
            change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,
                                    ForumTopicPlace.ofTopic(first.topic).chatId(groupId), first.title, shown,
                                    first.sentAt, first.peerKey, event);
        }
    };

    /** A notice of a receiver, its group, and what each text it names held, held no more. */
    private static final class Due
    {
        final String group;
        final GroupWholeReceiver.Notice notice;
        final Alert[] alerts;

        Due(final String group, final GroupWholeReceiver.Notice notice, final Alert[] alerts)
        {
            this.group = group;
            this.notice = notice;
            this.alerts = alerts;
        }
    }

    private static final Object LOCK = new Object();
    /** The receiver of each group a map of which waits, by the group's id in lower case. */
    private static final Map<String, GroupWholeReceiver> RECEIVERS = new HashMap<>();
    /** What each text a map took holds, by its row. */
    private static final Map<Long, Alert> HELD = new HashMap<>();
    private static Wire wire = APP;
    /** A pass of the timer was asked for, and has neither run nor been dropped. */
    private static boolean timerSet;

    private GroupWholeReceive()
    {
    }

    /** A test's wire, or the app's again with null: no receiver, no text held and no timer set either way. */
    static void useForTest(@Nullable final Wire testWire)
    {
        synchronized (LOCK)
        {
            wire = (testWire != null) ? testWire : APP;
            RECEIVERS.clear();
            HELD.clear();
            timerSet = false;
        }
    }

    /** The packet callback of a group (MainActivity): a map from the member toxcore names as its sender. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        try
        {
            map(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),
                HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId),
                HelperGroup.resolve_group_self_pubkey(groupNumber), data, length);
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /**
     * A map of the group, the first length bytes of data, from sender, the member toxcore names; self is our key in the
     * group. Dropped when it is ours, when the moderation of the group keeps out what its author sends live (a ban, a
     * purge ahead of now: GroupModeration.admitsLive), when it has fewer bytes than length, and by the receiver when
     * its form is wrong or its signature does not verify with its author's key (7.3).
     */
    static void map(@Nullable final String groupId, @Nullable final String sender, @Nullable final String self,
                    @Nullable final byte[] data, final long length)
    {
        if (groupId == null || sender == null || data == null || length < 0 || length > data.length
            || sender.equalsIgnoreCase(self)
            || !GroupModeration.admitsLive(groupId, sender, GroupModerationRules.WHAT_MESSAGE, null))
        {
            return;
        }
        final String group = groupId.toLowerCase(Locale.ROOT);
        final Wire w;
        final List<Due> due;
        synchronized (LOCK)
        {
            w = wire;
            GroupWholeReceiver receiver = RECEIVERS.get(group);
            if (receiver == null)
            {
                receiver = new GroupWholeReceiver(group);
                RECEIVERS.put(group, receiver);
            }
            due = take(group, receiver.map(sender, data, (int) length, w.now()));
            if (receiver.firstEnd() < 0)
            {
                RECEIVERS.remove(group);
            }
            schedule(w);
        }
        act(w, due, -1L);
    }

    /**
     * A text of member to the group, stored at row by the receive path (HelperGroup), its words as toxcore gave them;
     * notifies, title, topic (the place it stands in, null for General), sentAt and messageId are what it would notify
     * with as a message of its own. False when a map of its author takes it, its notification held, and when it is a
     * part of the whole it made, which notified here; true when it is a message of its own now, which the receive path
     * notifies as before.
     */
    static boolean text(@Nullable final String groupId, final long row, @Nullable final String member,
                        @Nullable final String words, final boolean notifies, @Nullable final String title,
                        @Nullable final String topic, final long sentAt, final long messageId)
    {
        if (groupId == null || row < 0 || member == null || words == null)
        {
            return true;
        }
        final String group = groupId.toLowerCase(Locale.ROOT);
        final Wire w;
        final List<Due> due;
        synchronized (LOCK)
        {
            final GroupWholeReceiver receiver = RECEIVERS.get(group);
            if (receiver == null)
            {
                return true;
            }
            w = wire;
            HELD.put(row, new Alert(notifies, title, topic, member, words, sentAt, messageId));
            due = take(group, receiver.text(row, member, GroupTextBytes.of(words), w.now()));
            if (receiver.firstEnd() < 0)
            {
                RECEIVERS.remove(group);
            }
        }
        return act(w, due, row);
    }

    /** The session ends (TrifaToxService): every map ends now, as at its 60 s, and the texts it took notify now. */
    static void sessionEnds()
    {
        final Wire w;
        final List<Due> due = new ArrayList<>();
        synchronized (LOCK)
        {
            w = wire;
            final long now = w.now();
            for (final Map.Entry<String, GroupWholeReceiver> e : RECEIVERS.entrySet())
            {
                due.addAll(take(e.getKey(), e.getValue().ends(now)));
            }
            RECEIVERS.clear();
            HELD.clear();
        }
        act(w, due, -1L);
    }

    /**
     * KHANDAQ (docs/LONG-TEXTS.md 7.5): whether a map of the group that waits took the text stored at row, its
     * notification held: a map of the history makes no whole of it (GroupWholeRelayed).
     */
    static boolean holds(final long row)
    {
        synchronized (LOCK)
        {
            return HELD.containsKey(row);
        }
    }

    /** The pass of the timer, on the tox thread: the maps past their 60 s end, and the timer is set for the next. */
    private static void timer()
    {
        final Wire w;
        final List<Due> due = new ArrayList<>();
        synchronized (LOCK)
        {
            timerSet = false;
            w = wire;
            final long now = w.now();
            final Iterator<Map.Entry<String, GroupWholeReceiver>> it = RECEIVERS.entrySet().iterator();
            while (it.hasNext())
            {
                final Map.Entry<String, GroupWholeReceiver> e = it.next();
                due.addAll(take(e.getKey(), e.getValue().tick(now)));
                if (e.getValue().firstEnd() < 0)
                {
                    it.remove();
                }
            }
            schedule(w);
        }
        act(w, due, -1L);
    }

    /** A pass of the timer dropped, its session ended: the next map sets the timer again. */
    private static void timerDropped()
    {
        synchronized (LOCK)
        {
            timerSet = false;
        }
    }

    /** Under LOCK: the timer is set for the first map to end, when one waits and the timer is not set. */
    private static void schedule(final Wire w)
    {
        if (timerSet)
        {
            return;
        }
        long first = -1L;
        for (final GroupWholeReceiver receiver : RECEIVERS.values())
        {
            final long end = receiver.firstEnd();
            if (end >= 0 && (first < 0 || end < first))
            {
                first = end;
            }
        }
        if (first < 0)
        {
            return;
        }
        timerSet = true;
        w.after(Math.max(0L, first - w.now()), GroupWholeReceive::timer, GroupWholeReceive::timerDropped);
    }

    /** Under LOCK: what the notices of a group ask, each with what the texts it names held, held no more. */
    private static List<Due> take(final String group, final List<GroupWholeReceiver.Notice> notices)
    {
        final List<Due> due = new ArrayList<>(notices.size());
        for (final GroupWholeReceiver.Notice notice : notices)
        {
            final Alert[] alerts = new Alert[notice.rows.length];
            for (int i = 0; i < alerts.length; i++)
            {
                alerts[i] = HELD.remove(notice.rows[i]);
            }
            due.add(new Due(group, notice, alerts));
        }
        return due;
    }

    /**
     * What the notices ask, in their order: a whole binds its rows and notifies when any of its parts would have; a
     * text of its own notifies as it would have, but for row, the text in hand, which the receive path notifies itself
     * (true). A row gone notifies nothing, and a whole with a row gone gives its texts back as messages of their own.
     */
    private static boolean act(final Wire w, final List<Due> due, final long row)
    {
        boolean now = false;
        for (final Due d : due)
        {
            final long[] rows = d.notice.rows;
            if (d.notice.words != null && d.alerts[0] != null
                && GroupWholeBook.theirs(d.group, d.alerts[0].peerKey, rows, d.notice.words, d.notice.map))
            {
                boolean notifies = false;
                for (final Alert alert : d.alerts)
                {
                    notifies |= (alert != null) && alert.notifies;
                }
                if (notifies)
                {
                    w.alert(d.group, d.alerts[0], d.notice.words);
                }
                continue;
            }
            for (int i = 0; i < rows.length; i++)
            {
                if (rows[i] == row)
                {
                    now = true;
                }
                else if (d.alerts[i] != null && d.alerts[i].notifies && stored(rows[i]))
                {
                    w.alert(d.group, d.alerts[i], d.alerts[i].text);
                }
            }
        }
        return now;
    }

    /** Whether the row is still there: one deleted, its history cleared or its group left notifies nothing. */
    private static boolean stored(final long row)
    {
        try
        {
            return TrifaToxService.orma != null
                   && TrifaToxService.orma.selectFromGroupMessage().idEq(row).count() > 0;
        }
        catch (Exception e)
        {
            Log.i(TAG, "stored:EE:" + e.getMessage());
            return false;
        }
    }
}
