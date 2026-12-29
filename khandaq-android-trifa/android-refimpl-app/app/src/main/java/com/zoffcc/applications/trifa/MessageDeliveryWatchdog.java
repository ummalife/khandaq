package com.zoffcc.applications.trifa;

import android.os.Looper;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.zoffcc.applications.trifa.HelperFriend.get_friend_msgv3_capability;
import static com.zoffcc.applications.trifa.HelperFriend.is_friend_online_real;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.tox_friend_resend_msgv3_wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.tox_friend_send_message_wrapper;
import static com.zoffcc.applications.trifa.HelperMessage.update_message_in_db_messageid;
import static com.zoffcc.applications.trifa.HelperMessage.update_message_in_db_resend_count;
import static com.zoffcc.applications.trifa.HelperMessage.update_single_message;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TrifaToxService.is_tox_started;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * Detects undelivered direct/group text messages and retries delivery.
 */
final class MessageDeliveryWatchdog
{
    private static final String TAG = "MsgDeliveryWatchdog";

    static final long DELIVERY_TIMEOUT_MS = 10_000L;
    static final long WATCH_INTERVAL_MS = 5_000L;
    static final int MAX_SEND_RETRIES = 3;

    private static final int MAX_DIRECT_RETRIES_PER_TICK = 12;
    private static final int MAX_GROUP_RESYNC_PER_TICK = 6;

    /**
     * KHANDAQ (fix/android-refused-resend, 20.12.2026): a person who comes back gets one pass. Each text of ours to
     * them without a receipt goes once more, oldest first, under its msgV3 hash and time, and starts a new budget of
     * MAX_SEND_RETRIES attempts there, as on iOS (resendUndeliveredMessagesToFriend) and the desktop (resendWaiting).
     * One without a hash keeps the attempts of its life (run_return_pass).
     * A pass ends this time after the person's last return at most, and a return within this time of the last return
     * that began or kept a pass gives none: a link that comes and goes every few seconds gets one pass, whose texts go
     * once, and the attempts of the ticks.
     */
    static final long RETURN_PASS_MS = 30_000L;
    /** The texts the passes send on one tick, of all who came back; the rest go on the next ticks. */
    private static final int RETURN_PASS_PER_TICK = 20;
    /**
     * Resend counts from this one up mark our rows that never go by themselves: AutoDeleteFriend.LINE_RESEND_COUNT
     * (97), HelperCall.LOCAL_CALL_LOG_RESEND_COUNT and AndroidBackupImport's NEVER_RESENT (99). No pass takes them.
     */
    static final int RESEND_MARKS_FROM = AutoDeleteFriend.LINE_RESEND_COUNT;

    /** The wall clock of the returns (a test sets its own). */
    static java.util.function.LongSupplier return_clock = System::currentTimeMillis;
    /** The passes not over yet, by the person's key; guarded by itself. */
    private static final Map<String, ReturnPass> return_passes = new HashMap<>();
    /** The last return of each person that began or kept a pass, by key; guarded by return_passes. */
    private static final Map<String, Long> return_pass_last = new HashMap<>();
    /** One tick at a time runs the passes, whatever thread it is on. */
    private static final Object RETURN_PASS_RUN = new Object();

    /** One pass: the person's last return in it, and its texts that went (read by the retries of any tick). */
    private static final class ReturnPass
    {
        volatile long since;
        final Set<Long> went = java.util.concurrent.ConcurrentHashMap.newKeySet();

        ReturnPass(final long since)
        {
            this.since = since;
        }
    }

    /**
     * KHANDAQ (UX-1, NET-01): our own node was seen not online since the texts that waited for it last went
     * ({@link #own_node_seen}): the first tick with it online sends them.
     */
    private static final java.util.concurrent.atomic.AtomicBoolean own_node_was_away =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private MessageDeliveryWatchdog()
    {
    }

    static void tick()
    {
        // KHANDAQ (UX-1, NET-01): the waits of the groups' queues see our own node come back (GroupResendSettle).
        HelperGroup.observe_own_node();
        if (!is_tox_started)
        {
            return;
        }

        // KHANDAQ (UX-1, NET-01): a person's texts go only while our own node is online (head-and-field, "Our own
        // node is off or connecting"): toxcore keeps her link for a while after the network goes, and a text whose
        // receipt was due then went again into nothing and spent an attempt, three of them a "not sent". Once our node
        // is back, the texts toxcore took before go again (their receipts are due by then), and after them, in their
        // order, the ones that waited on this device, within a tick: her link may never have dropped for toxcore,
        // and nothing else would send them before resend_unsent_text_messages' own round.
        if (HelperGroup.own_node_online_now())
        {
            watch_undelivered_direct_messages();
            if (own_node_was_away.getAndSet(false))
            {
                TrifaToxService.resend_unsent_text_messages();
            }
        }
        watch_undelivered_group_messages();
        flush_all_pending_group_messages();
    }

    /**
     * KHANDAQ (UX-1, NET-01): our own node seen online or not, by the ticks, toxcore's self connection and Android's
     * network (HelperGroup.observe_own_node). Seen again after it was away, the outbox's passes run at once.
     */
    static void own_node_seen(final boolean online)
    {
        if (!online)
        {
            own_node_was_away.set(true);
        }
        else if (own_node_was_away.get())
        {
            TrifaToxService.outbox_gate.wake();
        }
    }

    private static void flush_all_pending_group_messages()
    {
        try
        {
            // KHANDAQ (task 50, MSG-44): every group with a text of ours waiting, up to 20, by the oldest of each, read
            // in rounds past the groups found (HelperGroup.pending_group_rounds): 20 texts of one group, of an observer
            // for one, hide no other. With fewer than 20 waiting, one read, as before.
            final java.util.List<String> groups = new java.util.ArrayList<>();
            HelperGroup.pending_group_rounds(past -> {
                final GroupMessage round = orma.selectFromGroupMessage().
                        directionWithIdEq(1).
                        message_id_toxEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX).
                        orderBySent_timestampAsc().
                        limit(20);
                for (final String seen : past)
                {
                    round.group_identifierNotEq(seen);
                }
                return round.toList();
            }, group_identifier -> {
                groups.add(group_identifier.toLowerCase(java.util.Locale.ENGLISH));
                return false;
            });
            for (String gid : groups)
            {
                HelperGroup.flush_pending_group_messages(gid);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "flush_all_pending_group_messages:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (fix/android-refused-resend): the person came back, from none to online (MainActivity's connection
     * callback, by HelperMessage.rearm_unacked_direct_messages_on_reconnect). Nothing is read here: the pass runs on
     * the next ticks, off the main thread. A text keeps its marks until it goes in the pass: a "Not sent" one turns
     * back only once toxcore took the text again, and stays as it is when the person leaves again before that.
     */
    static void friend_came_back(final String friend_pubkey)
    {
        if (friend_pubkey == null)
        {
            return;
        }
        final long now = return_clock.getAsLong();
        synchronized (return_passes)
        {
            final ReturnPass pass = return_passes.get(friend_pubkey);
            if (pass != null)
            {
                // Back before the pass could send all it has: it goes on, its texts that went do not go again.
                pass.since = now;
            }
            else
            {
                final Long last = return_pass_last.get(friend_pubkey);
                if ((last != null) && (now >= last) && (now - last < RETURN_PASS_MS))
                {
                    Log.i(TAG, "return_pass:again_after_ms=" + (now - last));
                    return;
                }
                return_passes.put(friend_pubkey, new ReturnPass(now));
            }
            return_pass_last.put(friend_pubkey, now);
        }
        TrifaToxService.outbox_gate.wake();
    }

    /**
     * The passes of those who came back, on a tick before its retries; never on the main thread (the chat's Retry may
     * run a tick there), where a read waited for the database's lock (ANR, 16.12.2026). Gives the texts that went in
     * them on this tick: the retries leave those for the next one.
     */
    private static Set<Long> run_return_passes()
    {
        final Set<Long> went_now = new HashSet<>();
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            return went_now;
        }
        final List<String> keys;
        synchronized (return_passes)
        {
            if (return_passes.isEmpty())
            {
                return went_now;
            }
            keys = new ArrayList<>(return_passes.keySet());
        }
        synchronized (RETURN_PASS_RUN)
        {
            int left = RETURN_PASS_PER_TICK;
            for (final String key : keys)
            {
                final long fn = tox_friend_by_public_key__wrapper(key);
                final ReturnPass pass;
                synchronized (return_passes)
                {
                    // Under the lock of the returns: a return now keeps the pass instead of losing it here.
                    pass = return_passes.get(key);
                    if (pass == null)
                    {
                        continue;
                    }
                    final long now = return_clock.getAsLong();
                    if ((fn < 0) || (now < pass.since) || (now - pass.since >= RETURN_PASS_MS))
                    {
                        return_passes.remove(key);
                        continue;
                    }
                }
                // Away again: the pass waits for them, the marks of its texts as they are.
                if ((is_friend_online_real(fn) == 0) || (left <= 0))
                {
                    continue;
                }
                try
                {
                    left = run_return_pass(key, pass, left, went_now);
                }
                catch (Exception e)
                {
                    // One pass that fails ends: the others and the retries of the tick go on.
                    Log.i(TAG, "return_pass:EE:" + e.getMessage());
                    end_return_pass(key, pass);
                }
            }
        }
        return went_now;
    }

    /**
     * One person's pass, as far as {@code left} sends go on this tick: their texts without a receipt whose receipt is
     * due, by index_transit_on_Message (schema 10256). Those that went: a number toxcore gave, or the error of a
     * resend toxcore refused, which the ticks no longer take; not -1, the texts that wait for their first send
     * (TrifaToxService.resend_unsent_text_messages and the chat's tray). One that toxcore takes goes as the first
     * attempt of a new budget; one without a msgV3 hash as one of the attempts of its life. One that does not go now
     * (its chunks wait for the person's keepalive, toxcore refused it) keeps its marks and waits for the next tick of
     * the pass. Gives the sends left.
     */
    private static int run_return_pass(final String key, final ReturnPass pass, int left, final Set<Long> went_now)
    {
        final List<Message> texts = orma.selectFromMessage().
                directionInTransitEq(1).
                TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                readEq(false).
                tox_friendpubkeyEq(key).
                message_idNotEq(-1L).
                sent_timestampLt(System.currentTimeMillis() - DELIVERY_TIMEOUT_MS).
                resend_countLt(RESEND_MARKS_FROM).
                orderBySent_timestampAsc().
                toList();
        boolean all_went = true;
        for (final Message m : texts)
        {
            if ((m == null) || pass.went.contains(m.id) || !can_resend(m))
            {
                continue;
            }
            // KHANDAQ (fix/android-refused-resend, 20.12.2026): one without a msgV3 hash goes anew, under a new number,
            // and the person's client (another Tox client, with no msgV3) cannot tell a copy of it: no return gives it
            // attempts, it has the three resends of its life (MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION), as before.
            final boolean hashed = has_msgv3_hash(m);
            if (!hashed && (m.resend_count >= MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION))
            {
                continue;
            }
            if (left <= 0)
            {
                all_went = false;
                break;
            }
            left--;
            final long message_id = m.message_id;
            final int resend_count = m.resend_count;
            if (!resend_direct(m))
            {
                all_went = false;
                continue;
            }
            if (!HelperFriend.is_dm_message_send_success(m.message_id))
            {
                // toxcore did not take it: the row as it was, for the next tick of the pass.
                m.message_id = message_id;
                m.resend_count = resend_count;
                orma.updateMessage().idEq(m.id).message_id(message_id).resend_count(resend_count).execute();
                update_single_message(m, true);
                all_went = false;
                continue;
            }
            if (hashed)
            {
                // The first attempt of the budget this return gives (resend_count 1 is a text that went once).
                m.send_retries = 1;
                m.resend_count = 2;
            }
            else
            {
                // One of the attempts of its life, which the send counted: the ticks have the rest, and it says "Not
                // sent" once they are spent, as a text that never met a return.
                m.send_retries = Math.max(0, MAX_SEND_RETRIES - (MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION
                                                                 - m.resend_count));
            }
            orma.updateMessage().idEq(m.id).send_retries(m.send_retries).resend_count(m.resend_count).execute();
            update_single_message(m, true);
            pass.went.add(m.id);
            went_now.add(m.id);
            TrifaToxService.wakeup_tox_thread();
            Log.i(TAG, "return_pass:id=" + m.id + " resend_count=" + m.resend_count);
        }
        if (all_went)
        {
            end_return_pass(key, pass);
        }
        return left;
    }

    private static void end_return_pass(final String key, final ReturnPass pass)
    {
        synchronized (return_passes)
        {
            return_passes.remove(key, pass);
        }
    }

    /** Whether the pass of the person's return, not over yet, has still to send this text: the retries leave it. */
    private static boolean waits_for_return_pass(final Message m)
    {
        synchronized (return_passes)
        {
            final ReturnPass pass = return_passes.get(m.tox_friendpubkey);
            return (pass != null) && !pass.went.contains(m.id);
        }
    }

    /** Whether a text can go again as it went: under its msgV3 hash, else to a person without msgV3, anew. */
    private static boolean can_resend(final Message m)
    {
        return has_msgv3_hash(m) || (get_friend_msgv3_capability(m.tox_friendpubkey) != 1);
    }

    /** Whether a text went under a msgV3 hash, which it goes under again: the person's client drops a copy it has. */
    private static boolean has_msgv3_hash(final Message m)
    {
        return (m.msg_idv3_hash != null) && (m.msg_idv3_hash.length() >= ToxVars.TOX_HASH_LENGTH);
    }

    /**
     * Sends a text of ours again as it went: under its msgV3 hash and time (its chunks, its end of the timer first,
     * nothing while our own node is not online: HelperGeneric.tox_friend_resend_msgv3_wrapper), else, to a person
     * without msgV3, anew. True once it was handed to toxcore.
     */
    private static boolean resend_direct(final Message m)
    {
        if (has_msgv3_hash(m))
        {
            return tox_friend_resend_msgv3_wrapper(m);
        }
        if (get_friend_msgv3_capability(m.tox_friendpubkey) != 1)
        {
            // KHANDAQ (task 31): with its row, whose end goes before it (the audit of MSG-34, 2f).
            final MainActivity.send_message_result result = tox_friend_send_message_wrapper(
                    m.tox_friendpubkey, 0, m.text, (m.sent_timestamp / 1000), true, null, m.id);
            if (result != null && HelperFriend.is_dm_message_send_success(result.msg_num))
            {
                m.message_id = result.msg_num;
                m.resend_count++;
                update_message_in_db_messageid(m);
                update_message_in_db_resend_count(m);
                return true;
            }
        }
        return false;
    }

    private static void watch_undelivered_direct_messages()
    {
        try
        {
            // KHANDAQ (fix/android-refused-resend): the passes of those who came back go before the retries.
            final Set<Long> went_in_pass = run_return_passes();
            final long deadline = System.currentTimeMillis() - DELIVERY_TIMEOUT_MS;
            // KHANDAQ (ANR, 16.12.2026): every tick (5 s) while our node is online, so by index_transit_on_Message
            // (schema 10256), not by the index of TRIFA_MESSAGE_TYPE, which holds nearly every row of Message.
            final List<Message> stale = orma.selectFromMessage().
                    directionInTransitEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                    readEq(false).
                    message_idGt(-1L).
                    sent_timestampLt(deadline).
                    resend_countLt(MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION).
                    orderBySent_timestampAsc().
                    limit(MAX_DIRECT_RETRIES_PER_TICK).
                    toList();

            if ((stale == null) || stale.isEmpty())
            {
                return;
            }

            int retried = 0;
            final Iterator<Message> it = stale.iterator();
            while (it.hasNext())
            {
                final Message m = it.next();
                if (m == null)
                {
                    continue;
                }

                // KHANDAQ (fix/android-refused-resend): one attempt a tick; a pass not over yet sends its own first.
                if (went_in_pass.contains(m.id) || waits_for_return_pass(m))
                {
                    continue;
                }

                if (m.send_retries >= MAX_SEND_RETRIES)
                {
                    Log.i(TAG, "direct_give_up:id=" + m.id + " retries=" + m.send_retries);
                    continue;
                }

                final long fn = tox_friend_by_public_key__wrapper(m.tox_friendpubkey);
                final boolean friend_online = (fn >= 0) && (is_friend_online_real(fn) != 0);

                // KHANDAQ: only burn a retry when the friend is actually reachable. Previously the
                // counter was bumped every tick even while the friend was OFFLINE (no real send
                // happened — we just continue below), so a message to an offline contact hit
                // MAX_SEND_RETRIES and showed a red "failed" indicator after ~15s without a single real
                // delivery attempt. Offline messages must simply wait for the friend to come online.
                if (!friend_online)
                {
                    continue;
                }

                m.send_retries++;
                orma.updateMessage().idEq(m.id).send_retries(m.send_retries).execute();
                update_single_message(m, true);

                final boolean did_retry = resend_direct(m);

                if (did_retry)
                {
                    retried++;
                    TrifaToxService.wakeup_tox_thread();
                    Log.i(TAG, "direct_retry:id=" + m.id + " fn=" + fn + " resend_count=" + m.resend_count);
                }
            }

            if (retried > 0)
            {
                Log.i(TAG, "direct_retry:batch=" + retried);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "watch_undelivered_direct_messages:EE:" + e.getMessage());
        }
    }

    private static void watch_undelivered_group_messages()
    {
        try
        {
            final long deadline = System.currentTimeMillis() - DELIVERY_TIMEOUT_MS;
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, The mark): the rows of a caption of ours in the fields
            // of its file's BEGIN, and of one that did not go, ask no sync, and take no place of the 40 here.
            final List<GroupMessage> stale = orma.selectFromGroupMessage().
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                    sync_confirmationsEq(0).
                    sent_timestampLt(deadline).
                    orderBySent_timestampAsc().
                    limit(40).
                    begin_captionIsNull().
                    toList();

            if ((stale == null) || stale.isEmpty())
            {
                return;
            }

            final Set<Long> resynced_groups = new HashSet<>();
            // KHANDAQ (task 50, MSG-44): the groups where we are an observer, asked our role once a look.
            final Set<Long> observed_groups = new HashSet<>();
            int resync_count = 0;

            for (GroupMessage gm : stale)
            {
                if (gm == null || gm.group_identifier == null)
                {
                    continue;
                }

                final long group_num = HelperGroup.tox_group_by_groupid__wrapper(gm.group_identifier);
                if (group_num < 0)
                {
                    continue;
                }

                if (resynced_groups.contains(group_num) || observed_groups.contains(group_num))
                {
                    continue;
                }

                // KHANDAQ (task 50, MSG-44): toxcore takes no packet of a sync of history from an observer: a group
                // where we are one, connected, is asked no sync (HelperGroup.group_we_observe).
                if (HelperGroup.group_we_observe(gm.group_identifier, group_num))
                {
                    observed_groups.add(group_num);
                    continue;
                }

                if (resync_count >= MAX_GROUP_RESYNC_PER_TICK)
                {
                    break;
                }

                resynced_groups.add(group_num);
                HelperGroup.schedule_group_message_resync(group_num);
                resync_count++;
                Log.i(TAG, "group_resync:gn=" + group_num + " gid=" + HelperGroup.group_identifier_short(
                        gm.group_identifier, false) + " msg_db_id=" + gm.id);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "watch_undelivered_group_messages:EE:" + e.getMessage());
        }
    }
}
