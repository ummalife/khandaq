package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in groups, on this device. Each member who may write has a timer
 * of their own for their own messages in a group (section 5.2); nobody sets one for others and the roles change nothing.
 *
 * <ul>
 *   <li>Our own timer: its period alone, kept with the profile (AutoDeleteBook); a change goes nowhere and shows a
 *   service line on this device only. The default timer of new chats applies to a group this device creates or
 *   joins.</li>
 *   <li>The end of each message of ours sent under it goes as {@code 02 68} right after the text (toxcore gives its
 *   message id when it sends it), after a waiting text once it went, and after each BEGIN of a file (section 6, rule
 *   2), and again to each member who joins: the newest 32 of the last 7 days with more than 60 s left, 5 to 11 s after
 *   the join. A private message of ours: toxcore gives it no id, so it gets one of ours under a timer, and its end
 *   (kind 3) goes to its member alone right after it, never again at a join (section 6, rule 2).</li>
 *   <li>The end of a member's message: the author's own (first hand) is final; one a member relays before the row it
 *   serves stands until the author's comes; one that comes before its message waits 10 minutes, at most 256 a group.
 *   A member's message without an end never goes (section 6, rule 5). Khandaq Community has none. A member's end of
 *   kind 3 names the private text it came after: the newest from that member without an anchor, at most 60 s old,
 *   which takes the anchor (section 6, rule 3a); it never waits.</li>
 *   <li>The history: a member never serves a row that ended or has 60 s or less left, and sends the end it holds
 *   before the row (section 8).</li>
 *   <li>The deletion: at its end, by the one sweep of AutoDeleteFriend, as a delete for everyone goes here
 *   (HelperMessageDelete.deleteGroupMessageHere); a message past its end is shown nowhere before that.</li>
 * </ul>
 * The rules are {@link AutoDelete}'s; the book is AutoDeleteFriend's, under its lock.
 */
final class AutoDeleteGroup
{
    private static final String TAG = "trifa.AutoDeleteGroup";
    /** Ends that wait for their message: at most this many a group, for at most this long (section 6, rule 3). */
    static final int PENDING_MOST = 256;
    static final long PENDING_MS = 10L * 60L * 1000L;
    /** The ends sent again to a member who joins go 5 + random(0..6) s after the join (section 6, rule 2). */
    static final long RESEND_AFTER_MS = 5_000L;
    static final int RESEND_SPREAD_MS = 6_000;

    /** How many of our own rows a join looks at for the ends to send again (of which the newest 32 with an end go). */
    static final int OURS_MOST = 256;
    private static final int KEY_HEX = 64;
    private static final int MESSAGE_ID_HEX = 8;

    /** The rows of groups as the engine reads them: the database, or a test's own. */
    interface Rows
    {
        @Nullable
        GroupMessage byId(long id);

        /** A member's message by its author and anchor: a text by its message id, a file by its 32-byte id. */
        @Nullable
        GroupMessage theirs(String groupId, String author, int kind, String anchorHex);

        /** Our own messages of a group sent at or after sinceMs, the newest {@link #OURS_MOST} (a busy group's week). */
        List<GroupMessage> ours(String groupId, long sinceMs);

        /** Our own file of a group by its 32-byte id. */
        @Nullable
        GroupMessage ourFile(String groupId, String msgIdHash);

        /** The private texts a member sent us in a group that came at or after sinceMs, in the order they came. */
        List<GroupMessage> privateFrom(String groupId, String author, long sinceMs);

        /** A private text of a member takes the id the anchor of its end gives it (section 6, rule 3a). */
        void name(long id, String messageIdTox);
    }

    /** How a packet goes: to the group, or to one member privately; toxcore, or a test's own. */
    interface Sender
    {
        boolean toGroup(String groupId, byte[] packet);

        boolean toMember(String groupId, String peerKey, byte[] packet);
    }

    /** Where the service line of a change of our own timer goes (the group's chat, on this device only). */
    interface Lines
    {
        void line(String groupId, String key, long period);
    }

    private static final Rows DATABASE = new Rows()
    {
        @Override
        public GroupMessage byId(final long id)
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
            return rows == null || rows.isEmpty() ? null : rows.get(0);
        }

        @Override
        public GroupMessage theirs(final String groupId, final String author, final int kind, final String anchorHex)
        {
            // A text of the group (kind 1) and a private text (kind 3) never name each other (section 6, rule 3a).
            final List<GroupMessage> rows = kind == AutoDelete.KIND_FILE
                                            ? orma.selectFromGroupMessage()
                                                  .group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                                                  .msg_id_hashEq(anchorHex.toUpperCase(Locale.ROOT)).directionEq(0)
                                                  .orderByIdDesc().toList()
                                            : orma.selectFromGroupMessage()
                                                  .group_identifierWithIdEq(groupId.toLowerCase(Locale.ROOT))
                                                  .tox_group_peer_pubkeyWithIdEq(author.toUpperCase(Locale.ROOT))
                                                  .message_id_toxEq(textId(anchorHex)).directionWithIdEq(0)
                                                  .private_messageWithIdEq(kind == AutoDelete.KIND_PRIVATE ? 1 : 0)
                                                  .orderByIdDesc().toList();
            if (rows != null)
            {
                for (final GroupMessage m : rows)
                {
                    if (m != null && author.equalsIgnoreCase(m.tox_group_peer_pubkey))
                    {
                        return m;
                    }
                }
            }
            return null;
        }

        @Override
        public List<GroupMessage> ours(final String groupId, final long sinceMs)
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage()
                                                .group_identifierEq(groupId.toLowerCase(Locale.ROOT)).directionEq(1)
                                                .sent_timestampGe(sinceMs).orderBySent_timestampDesc()
                                                .limit(OURS_MOST).toList();
            return rows == null ? new ArrayList<>() : rows;
        }

        @Override
        public GroupMessage ourFile(final String groupId, final String msgIdHash)
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage()
                                                .group_identifierEq(groupId.toLowerCase(Locale.ROOT)).directionEq(1)
                                                .msg_id_hashEq(msgIdHash.toUpperCase(Locale.ROOT)).orderByIdDesc()
                                                .toList();
            return rows == null || rows.isEmpty() ? null : rows.get(0);
        }

        @Override
        public List<GroupMessage> privateFrom(final String groupId, final String author, final long sinceMs)
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage()
                                                .group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                                                .tox_group_peer_pubkeyEq(author.toUpperCase(Locale.ROOT))
                                                .directionEq(0).private_messageEq(1)
                                                .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                                                .rcvd_timestampGe(sinceMs).orderByIdAsc().toList();
            return rows == null ? new ArrayList<>() : rows;
        }

        @Override
        public void name(final long id, final String messageIdTox)
        {
            orma.updateGroupMessage().idEq(id).message_id_tox(messageIdTox).execute();
        }
    };

    private static final Sender TOXCORE = new Sender()
    {
        @Override
        public boolean toGroup(final String groupId, final byte[] packet)
        {
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            return groupNumber >= 0 && HelperGroup.is_ngc_custom_packet_send_ok(
                    MainActivity.tox_group_send_custom_packet(groupNumber, 1, packet, packet.length));
        }

        @Override
        public boolean toMember(final String groupId, final String peerKey, final byte[] packet)
        {
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            final long peerId = HelperGroup.get_group_peernum_from_peer_pubkey(groupId, peerKey);
            return groupNumber >= 0 && peerId >= 0 && HelperGroup.is_ngc_custom_packet_send_ok(
                    MainActivity.tox_group_send_custom_private_packet(groupNumber, peerId, 1, packet, packet.length));
        }
    };

    /**
     * The mark of a service line of our own timer: a line of the app (the system's key) whose message id is this, so
     * that the chat shows it although the lines of members coming and going are hidden (they are by default).
     */
    static final String LINE_MARK = "kq-autodelete";

    /** Whether a row of a group is a service line of our own timer (section 5.2, rule 3). */
    static boolean isLine(@Nullable final GroupMessage m)
    {
        return m != null && TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey)
               && LINE_MARK.equals(m.message_id_tox);
    }

    private static final Lines CHAT = (groupId, key, period) -> {
        final android.content.Context context = MainActivity.context_s;
        if (context == null)
        {
            return;
        }
        final long now = System.currentTimeMillis();
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.read = true;
        m.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        m.tox_group_peername = "System";
        m.direction = 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.private_message = 0;
        m.group_identifier = groupId.toLowerCase(Locale.ROOT);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.rcvd_timestamp = now;
        m.sent_timestamp = now;
        m.text = lineWords(context, key, period);
        m.message_id_tox = LINE_MARK;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        HelperGroup.insert_into_group_message_db(m, HelperGroup.is_viewing_group_message_list(groupId));
    };

    private static Rows rows = DATABASE;
    private static Sender sender = TOXCORE;
    private static Lines lines = CHAT;
    private static Consumer<GroupMessage> deleter = HelperMessageDelete::deleteGroupMessageHere;

    /** An end that came before its message. */
    private static final class Waiting
    {
        final AutoDelete.EndPacket end;
        final boolean firstHand;
        final long heldAtMs;
        /** The member that sent it: for a relayed end, the only one whose serve of the row may take it (2.1). */
        final String senderKey;

        Waiting(final AutoDelete.EndPacket end, final boolean firstHand, final long heldAtMs, final String senderKey)
        {
            this.end = end;
            this.firstHand = firstHand;
            this.heldAtMs = heldAtMs;
            this.senderKey = senderKey;
        }

        /** The author's waits 10 minutes; a relayed one only for the row its sender serves now (version 2.1). */
        boolean stale(final long nowMs)
        {
            return nowMs - heldAtMs > (firstHand ? PENDING_MS : AutoDelete.RELAY_WINDOW_MS);
        }
    }

    /** group id (lower case) -> (author/kind/anchor -> end), oldest first. Under AutoDeleteFriend.LOCK. */
    private static final Map<String, LinkedHashMap<String, Waiting>> pending = new HashMap<>();

    private static final ScheduledExecutorService later = Executors.newSingleThreadScheduledExecutor(r -> {
        final Thread t = new Thread(r, "kq-autodelete-g");
        t.setDaemon(true);
        return t;
    });
    private static final Random RANDOM = new Random();

    private AutoDeleteGroup()
    {
    }

    static void useForTest(@Nullable final Rows r, @Nullable final Sender s, @Nullable final Lines l,
                           @Nullable final Consumer<GroupMessage> d)
    {
        synchronized (AutoDeleteFriend.LOCK)
        {
            rows = r == null ? DATABASE : r;
            sender = s == null ? TOXCORE : s;
            lines = l == null ? CHAT : l;
            deleter = d == null ? HelperMessageDelete::deleteGroupMessageHere : d;
            pending.clear();
        }
    }

    // =============================================================================================
    // Our own timer (section 5.2)
    // =============================================================================================

    /** Khandaq Community has no timer and takes no end (section 2, rule 3). */
    private static boolean noTimer(@Nullable final String groupId)
    {
        return groupId == null || groupId.length() != KEY_HEX || KhandaqCommunity.isCommunity(groupId);
    }

    /** Our own period in the group, 0 for off. KHANDAQ (SYS-08): 0 too while it does not read. */
    static long ownPeriod(@Nullable final String groupId)
    {
        if (noTimer(groupId))
        {
            return 0L;
        }
        try
        {
            return ownPeriodRead(groupId, false);
        }
        catch (AutoDeleteBook.NotRead e)
        {
            return 0L;
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): ownPeriod for a backup, read now; a timer that does not read throws
     * AutoDeleteBook.NotRead.
     */
    static long ownPeriodOrFail(@Nullable final String groupId)
    {
        return noTimer(groupId) ? 0L : ownPeriodRead(groupId, true);
    }

    /** KHANDAQ (SYS-08): our own period, read now ({@code now}) or past the pause; unread, it throws NotRead. */
    private static long ownPeriodRead(final String groupId, final boolean now)
    {
        synchronized (AutoDeleteFriend.LOCK)
        {
            final String chat = AutoDeleteBook.groupChat(groupId);
            return AutoDeleteBook.decodeOwn(now ? AutoDeleteFriend.store.timerNow(chat)
                                                : AutoDeleteFriend.store.timer(chat));
        }
    }

    /**
     * Whether the group's settings offer our own timer: a member who may write (no observer), of a group we did not
     * leave, never Khandaq Community. role: ours as toxcore gives it, -1 while it does not say.
     */
    static boolean offers(@Nullable final String groupId, final int role, final boolean weLeft)
    {
        return !noTimer(groupId) && AutoDelete.offersTimer(false, false, false, false, false, !weLeft,
                                                           role == AirGroupModel.ROLE_OBSERVER
                                                           ? AutoDelete.ROLE_OBSERVER : "member");
    }

    /**
     * A change of our own timer made here (the row of the group, Apply to chats, the default, the debug hook): it
     * applies to the messages we send from now on, the service line stands on this device only, nothing goes. The key
     * of the line, or null when nothing changed. KHANDAQ (SYS-08): a timer that does not read, read again now, throws
     * AutoDeleteBook.NotRead: nothing is kept and no line stands.
     */
    @Nullable
    static String setOwn(final String groupId, final long period, final boolean byDefault)
    {
        if (noTimer(groupId) || (period != 0 && !AutoDelete.validPeriod(period)))
        {
            return null;
        }
        final String line;
        synchronized (AutoDeleteFriend.LOCK)
        {
            final String chat = AutoDeleteBook.groupChat(groupId);
            line = AutoDelete.ownLine(AutoDeleteBook.decodeOwn(AutoDeleteFriend.store.timerNow(chat)), period,
                                      byDefault);
            if (line == null)
            {
                return null;
            }
            AutoDeleteFriend.store.putTimer(chat, Long.toString(period));
        }
        try
        {
            lines.line(groupId, line, period);
        }
        catch (Exception e)
        {
            Log.i(TAG, "setOwn:line:EE:" + e.getMessage());
        }
        return line;
    }

    /**
     * A group this device created or joined (one it did not hold) begins with the default timer as our own. KHANDAQ
     * (SYS-08): while the default or our own timer does not read, it waits, and begins once they read.
     */
    static void beginsWithDefault(final String groupId)
    {
        try
        {
            if (!noTimer(groupId))
            {
                beginsWith(groupId, AutoDeleteFriend.defaultPeriodOrFail());
            }
        }
        catch (AutoDeleteBook.NotRead e)
        {
            AutoDeleteFriend.waitForTimer(AutoDeleteBook.groupChat(groupId), "default",
                                          () -> beginsWithDefault(groupId));
        }
        catch (Exception e)
        {
            Log.i(TAG, "beginsWithDefault:EE:" + e.getMessage());
        }
    }

    /** The default given: our own timer of a group that begins here, unless one was kept for it. The line, or null. */
    @Nullable
    static String beginsWith(final String groupId, final long defaultPeriod)
    {
        final long period = AutoDelete.defaultOwn(AutoDelete.BEGINS_GROUP_JOINED, defaultPeriod);
        if (period == 0 || noTimer(groupId))
        {
            return null;
        }
        synchronized (AutoDeleteFriend.LOCK)
        {
            if (AutoDeleteFriend.store.timer(AutoDeleteBook.groupChat(groupId)) != null)
            {
                return null;
            }
        }
        return setOwn(groupId, period, true);
    }

    /** The words of a service line of our own timer, in the app's language now. */
    static String lineWords(final android.content.Context context, final String key, final long period)
    {
        switch (key)
        {
            case AutoDelete.OWN_OFF:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_own_off);
            case AutoDelete.OWN_DEFAULT:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_own_default,
                                         AutoDeleteWords.name(context, period));
            case AutoDelete.OWN_SET:
            default:
                return context.getString(org.khandaq.messenger.R.string.air_autodelete_line_own_set,
                                         AutoDeleteWords.name(context, period));
        }
    }

    // =============================================================================================
    // The ends of our own messages (section 6, rule 2)
    // =============================================================================================

    private static boolean realKey(@Nullable final String key)
    {
        return key != null && key.length() == KEY_HEX && key.matches("[0-9A-Fa-f]+");
    }

    /** A text's message id as toxcore gave it: 8 hexadecimal digits, not the mark of a text that waits. */
    private static boolean realId(@Nullable final String messageIdTox)
    {
        return messageIdTox != null && messageIdTox.length() == MESSAGE_ID_HEX && messageIdTox.matches("[0-9A-Fa-f]+")
               && !HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageIdTox);
    }

    /** The message id of a text anchor (its first 4 bytes), as rows keep it. */
    static String textId(final String anchorHex)
    {
        return anchorHex.substring(0, MESSAGE_ID_HEX).toLowerCase(Locale.ROOT);
    }

    /** A service line of the app (a member came, a timer changed): no message, no end. */
    private static boolean serviceRow(final GroupMessage m)
    {
        return TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey);
    }

    /** The anchor of a row (docs/PUSH_PREVIEWS.md, "Event key"), or null when it has none yet. */
    @Nullable
    static byte[] anchorOf(final GroupMessage m)
    {
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            return realKey(m.msg_id_hash) ? AutoDelete.unhex(m.msg_id_hash) : null;
        }
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value && realId(m.message_id_tox))
        {
            return AutoDelete.textAnchor(Long.parseLong(m.message_id_tox, 16));
        }
        return null;
    }

    private static int kindOf(final GroupMessage m)
    {
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            return AutoDelete.KIND_FILE;
        }
        return m.private_message != 0 ? AutoDelete.KIND_PRIVATE : AutoDelete.KIND_TEXT;
    }

    /**
     * The id a private text of ours takes as it goes (section 6, rule 2): toxcore gives it none, and only its end needs
     * one, so it is given under our own timer alone; null without one (the row keeps the empty id it had).
     */
    @Nullable
    static String privateIdFor(@Nullable final String groupId)
    {
        if (noTimer(groupId) || ownPeriod(groupId) == 0)
        {
            return null;
        }
        return String.format(Locale.ROOT, "%08x", AutoDelete.newPrivateId(RANDOM));
    }

    /**
     * The 02 68 of a row: its author, its anchor, and the sent time and period of the end held (for ours, as the row
     * says them). Null when it has none to send.
     */
    @Nullable
    static byte[] packetOf(final GroupMessage m, @Nullable final long[] facts, final long expiresMs)
    {
        final byte[] anchor = anchorOf(m);
        if (anchor == null || !realKey(m.tox_group_peer_pubkey))
        {
            return null;
        }
        long sent;
        long period;
        if (facts != null)
        {
            sent = facts[0];
            period = facts[1];
        }
        else if (m.direction == 1)
        {
            sent = m.sent_timestamp / 1000L;
            period = (expiresMs - sent * 1000L) / 1000L;
        }
        else
        {
            return null;
        }
        if (sent <= 0 || !AutoDelete.validPeriod(period))
        {
            return null;
        }
        return AutoDelete.groupEndPacket(kindOf(m), anchor, AutoDelete.unhex(m.tox_group_peer_pubkey), sent, period);
    }

    /** The end of a message of ours sent under our own timer: its sending, to the second, and the period. */
    static long ownEnd(final GroupMessage m, final long period)
    {
        return period == 0 ? 0L : (m.sent_timestamp / 1000L) * 1000L + period * 1000L;
    }

    @Nullable
    private static byte[] ownPacket(final GroupMessage m, final long rowId)
    {
        final long[] end;
        final long[] facts;
        synchronized (AutoDeleteFriend.LOCK)
        {
            final String chat = AutoDeleteBook.groupChat(m.group_identifier);
            end = AutoDeleteFriend.store.end(chat, rowId);
            facts = AutoDeleteFriend.store.facts(chat, rowId);
        }
        return end == null ? null : packetOf(m, facts, end[0]);
    }

    /** A text of ours that went now and was given its id: its end goes to the group right after it. */
    static void afterText(final String groupId, final long rowId)
    {
        try
        {
            final GroupMessage m = rows.byId(rowId);
            if (m == null || m.direction != 1 || m.private_message != 0 || noTimer(groupId))
            {
                return;
            }
            final byte[] packet = ownPacket(m, rowId);
            if (packet != null)
            {
                sender.toGroup(groupId, packet);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "afterText:EE:" + e.getMessage());
        }
    }

    /** A file of ours went to the group in one packet: its end follows it to the group. */
    static void afterFile(final GroupMessage g)
    {
        afterFile(g, null);
    }

    /** The BEGIN of a file of ours went to a member: its end follows it to that member (peerKey null: the group). */
    static void afterFile(final GroupMessage g, @Nullable final String peerKey)
    {
        try
        {
            if (g == null || g.direction != 1 || noTimer(g.group_identifier) || !realKey(g.msg_id_hash))
            {
                return;
            }
            // The row as stored: the one in hand may be a copy made before its id was known.
            final GroupMessage row = g.id > 0 ? g : rows.ourFile(g.group_identifier, g.msg_id_hash);
            if (row == null)
            {
                return;
            }
            final byte[] packet = ownPacket(row, row.id);
            if (packet == null)
            {
                return;
            }
            if (peerKey == null)
            {
                sender.toGroup(g.group_identifier, packet);
            }
            else
            {
                sender.toMember(g.group_identifier, peerKey, packet);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "afterFile:EE:" + e.getMessage());
        }
    }

    /** The peer key of the member a BEGIN went to, for {@link #afterFile(GroupMessage, String)}. */
    static void afterFileToMember(final long groupNumber, final long peerId, final GroupMessage g)
    {
        try
        {
            final String key = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
            if (realKey(key))
            {
                afterFile(g, key);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "afterFileToMember:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // Where a message is stored
    // =============================================================================================

    private static long arrived(final GroupMessage m)
    {
        return m.rcvd_timestamp > 0 ? m.rcvd_timestamp : m.sent_timestamp;
    }

    private static String waitKey(final String author, final int kind, final String anchorHex)
    {
        return author.toUpperCase(Locale.ROOT) + "/" + kind + "/" + anchorHex.toUpperCase(Locale.ROOT);
    }

    @Nullable
    private static Waiting pendingFor(final GroupMessage m, final boolean remove, final long nowMs)
    {
        final byte[] anchor = anchorOf(m);
        if (anchor == null || !realKey(m.tox_group_peer_pubkey) || m.group_identifier == null)
        {
            return null;
        }
        synchronized (AutoDeleteFriend.LOCK)
        {
            final LinkedHashMap<String, Waiting> map = pending.get(m.group_identifier.toLowerCase(Locale.ROOT));
            if (map == null)
            {
                return null;
            }
            final String key = waitKey(m.tox_group_peer_pubkey, kindOf(m), AutoDelete.hex(anchor));
            final Waiting w = remove ? map.remove(key) : map.get(key);
            return w == null || w.stale(nowMs) ? null : w;
        }
    }

    /**
     * Whether a relayed end that waited may go to the member's row {@code m}, stored at {@code storedMs}: only when the
     * serve of its sender brought that row (its syncer), within a minute (section 8, rule 1; version 2.1). The author's
     * own always. Logs, naming nothing, what it refuses.
     */
    private static boolean waitedFor(final Waiting w, final GroupMessage m, final long storedMs)
    {
        if (w.firstHand)
        {
            return true;
        }
        return relayedTaken(w.senderKey, m, w.heldAtMs, storedMs);
    }

    /** A relayed end from {@code senderKey} that came at {@code arrivedMs} for the row {@code m} (version 2.1). */
    private static boolean relayedTaken(final String senderKey, final GroupMessage m, final long arrivedMs,
                                        final long storedMs)
    {
        final String servedBy = m.was_synced ? m.tox_group_peer_pubkey_syncer_01 : null;
        if (AutoDelete.takesGroupEnd(senderKey, m.tox_group_peer_pubkey, true, arrivedMs, servedBy, storedMs))
        {
            return true;
        }
        Log.i(TAG, "a relayed end of a group from a member whose serve did not store its row, ignored");
        return false;
    }

    /**
     * Before a member's text is stored: true when it came after its end, which waited for it (section 6, rule 4). It
     * is acknowledged by the caller and never stored, shown, notified or counted. A file is stored with its transfer, as
     * the paths of an offer expect a row, and goes at once by the sweep.
     */
    static boolean refuses(@Nullable final GroupMessage m)
    {
        try
        {
            if (m == null || m.direction != 0 || m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value
                || noTimer(m.group_identifier) || serviceRow(m))
            {
                return false;
            }
            final long now = System.currentTimeMillis();
            final Waiting w = pendingFor(m, false, now);
            // A relayed end refuses only the row its sender's serve brings now (version 2.1).
            if (w != null && !AutoDelete.keeps(AutoDelete.groupEnd(false, arrived(m), w.end), now)
                && waitedFor(w, m, now))
            {
                pendingFor(m, true, now);
                return true;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "refuses:EE:" + e.getMessage());
        }
        return false;
    }

    /**
     * Once a message of a group is stored with its row id: ours, sent under our own timer, takes its end and a text
     * that has its id sends it to the group now; a member's takes the end that waited for it.
     */
    static void inserted(@Nullable final GroupMessage m, final long rowId)
    {
        try
        {
            if (m == null || rowId < 0 || noTimer(m.group_identifier) || serviceRow(m))
            {
                return;
            }
            final String chat = AutoDeleteBook.groupChat(m.group_identifier);
            if (m.direction == 1)
            {
                // Ours as sent here now (a row of history or of a backup is not: it keeps no end it did not carry).
                if (m.was_synced)
                {
                    return;
                }
                final long period;
                try
                {
                    period = ownPeriodRead(m.group_identifier, false);
                }
                catch (AutoDeleteBook.NotRead e)
                {
                    // KHANDAQ (SYS-08): its end, and the packet of a text that has its id, wait for our own timer.
                    AutoDeleteFriend.waitForTimer(chat, "row:" + rowId, () -> inserted(m, rowId));
                    return;
                }
                if (period == 0)
                {
                    return;
                }
                final long expires = ownEnd(m, period);
                synchronized (AutoDeleteFriend.LOCK)
                {
                    AutoDeleteFriend.store.putEnd(chat, rowId, expires, true, m.sent_timestamp / 1000L, period);
                }
                AutoDeleteFriend.kick(expires);
                if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value && realId(m.message_id_tox))
                {
                    final byte[] packet = packetOf(m, new long[]{m.sent_timestamp / 1000L, period}, expires);
                    if (packet != null && m.private_message == 0)
                    {
                        sender.toGroup(m.group_identifier, packet);
                    }
                    else if (packet != null && realKey(m.sent_privately_to_tox_group_peer_pubkey))
                    {
                        // A private text of ours: its end (kind 3) to its member alone, right after it.
                        sender.toMember(m.group_identifier, m.sent_privately_to_tox_group_peer_pubkey, packet);
                    }
                }
                return;
            }
            final long now = System.currentTimeMillis();
            final Waiting w = pendingFor(m, true, now);
            // A relayed end that waited goes to this row only when its sender's serve stored it (version 2.1).
            if (w == null || !waitedFor(w, m, m.rcvd_timestamp > 0 ? m.rcvd_timestamp : now))
            {
                return;
            }
            final long expires = AutoDelete.groupEnd(false, arrived(m), w.end);
            synchronized (AutoDeleteFriend.LOCK)
            {
                AutoDeleteFriend.store.putEnd(chat, rowId, expires, w.firstHand, w.end.sentSeconds, w.end.period);
            }
            AutoDeleteFriend.kick(expires);
        }
        catch (Exception e)
        {
            Log.i(TAG, "inserted:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // The ends of members' messages (section 6, rules 1 and 3)
    // =============================================================================================

    /** Whether a packet of a group is an end (02 68), of the right length or not: it goes nowhere else. */
    static boolean isEnd(@Nullable final byte[] data, final long length)
    {
        return data != null && length >= 8 && data.length >= 8 && data[0] == 0x66 && data[1] == 0x77
               && data[2] == (byte) 0x88 && data[3] == 0x11 && data[4] == 0x34 && data[5] == 0x35 && data[6] == 0x02
               && data[7] == AutoDelete.NGC_PKT_END;
    }

    /** The packet callbacks: an end from a member of the group, to the group or to us alone. */
    static void onEndPacket(final long groupNumber, final long peerId, final byte[] data, final long length,
                            final boolean privately)
    {
        try
        {
            final AutoDelete.EndPacket end = AutoDelete.readGroupEnd(data, (int) length);
            if (end == null)
            {
                return;
            }
            final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
            take(groupId, HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId),
                 HelperGroup.resolve_group_self_pubkey(groupNumber), end, privately, System.currentTimeMillis());
        }
        catch (Exception e)
        {
            Log.i(TAG, "onEndPacket:EE:" + e.getMessage());
        }
    }

    /**
     * An end that came from senderKey: first hand when the sender is the author; relayed only privately, from the
     * member whose serve stored that row here, within a minute (section 8, rule 1; version 2.1). An end of a message of
     * ours is dropped. One whose message is not here waits for it: a relayed one a minute, for the row its sender
     * serves.
     */
    static void take(@Nullable final String groupId, @Nullable final String senderKey, @Nullable final String ourKey,
                     final AutoDelete.EndPacket end, final boolean privately, final long nowMs)
    {
        if (noTimer(groupId) || !realKey(senderKey))
        {
            return;
        }
        final String author = end.authorHex();
        if (ourKey != null && author.equalsIgnoreCase(ourKey))
        {
            return;
        }
        final boolean firstHand = author.equalsIgnoreCase(senderKey);
        if (!firstHand && !privately)
        {
            Log.i(TAG, "a relayed end of a group sent to the group, ignored");
            return;
        }
        GroupMessage row;
        if (end.kind == AutoDelete.KIND_PRIVATE)
        {
            // Section 6, rule 3a: from the author to us alone; the text it names, or the one it came right after.
            if (!privately || !firstHand)
            {
                return;
            }
            row = rows.theirs(groupId, author, end.kind, end.anchorHex());
            if (row == null)
            {
                row = bindPrivate(groupId, author, end, nowMs);
            }
            if (row == null)
            {
                return;
            }
        }
        else
        {
            row = rows.theirs(groupId, author, end.kind, end.anchorHex());
            if (row == null)
            {
                hold(groupId, end, firstHand, senderKey, nowMs);
                return;
            }
            // A row already here takes a relayed end only from the member whose serve stored it, within the window.
            if (!firstHand && !relayedTaken(senderKey, row, nowMs, row.rcvd_timestamp))
            {
                return;
            }
        }
        final long kept;
        synchronized (AutoDeleteFriend.LOCK)
        {
            final String chat = AutoDeleteBook.groupChat(groupId);
            final long[] held = AutoDeleteFriend.store.end(chat, row.id);
            final AutoDelete.HeldEnd before = held == null ? null : new AutoDelete.HeldEnd(held[1] == 1, held[0]);
            final AutoDelete.HeldEnd after = AutoDelete.takeEnd(before, new AutoDelete.HeldEnd(
                    firstHand, AutoDelete.groupEnd(false, arrived(row), end)));
            if (after == before)
            {
                return;
            }
            AutoDeleteFriend.store.putEnd(chat, row.id, after.expiresMs, after.firstHand, end.sentSeconds, end.period);
            kept = after.expiresMs;
        }
        AutoDeleteFriend.kick(kept);
    }

    /**
     * The private text an end of kind 3 came after (section 6, rule 3a): the newest the author sent us without an
     * anchor, at most 60 s before it, named now by the end's anchor; null when there is none, and the end is dropped.
     */
    @Nullable
    private static GroupMessage bindPrivate(final String groupId, final String author, final AutoDelete.EndPacket end,
                                            final long nowMs)
    {
        final List<GroupMessage> recent = rows.privateFrom(groupId, author, nowMs - AutoDelete.PRIVATE_BIND_MS);
        final List<AutoDelete.PrivateText> texts = new ArrayList<>();
        for (final GroupMessage m : recent)
        {
            texts.add(new AutoDelete.PrivateText(arrived(m), realId(m.message_id_tox) ? AutoDelete.hex(
                    AutoDelete.textAnchor(Long.parseLong(m.message_id_tox, 16))) : null));
        }
        final int at = AutoDelete.bindPrivate(texts, end.anchorHex(), nowMs, true, true);
        if (at < 0)
        {
            return null;
        }
        final GroupMessage row = recent.get(at);
        if (texts.get(at).anchorHex == null)
        {
            final String id = textId(end.anchorHex());
            rows.name(row.id, id);
            row.message_id_tox = id;
        }
        return row;
    }

    private static void hold(final String groupId, final AutoDelete.EndPacket end, final boolean firstHand,
                             final String senderKey, final long nowMs)
    {
        synchronized (AutoDeleteFriend.LOCK)
        {
            final String group = groupId.toLowerCase(Locale.ROOT);
            LinkedHashMap<String, Waiting> map = pending.get(group);
            if (map == null)
            {
                map = new LinkedHashMap<>();
                pending.put(group, map);
            }
            final String key = waitKey(end.authorHex(), end.kind, end.anchorHex());
            final Waiting there = map.get(key);
            if (there != null && there.firstHand && !firstHand && nowMs - there.heldAtMs <= PENDING_MS)
            {
                // The author's own waits already: a relayed one does not replace it.
                return;
            }
            map.remove(key);
            map.put(key, new Waiting(end, firstHand, nowMs, senderKey));
            final Iterator<Waiting> oldest = map.values().iterator();
            while (oldest.hasNext())
            {
                final Waiting w = oldest.next();
                if (map.size() > PENDING_MOST || w.stale(nowMs))
                {
                    oldest.remove();
                }
            }
        }
    }

    /** How many ends wait in a group (for the tests). */
    static int waiting(final String groupId)
    {
        synchronized (AutoDeleteFriend.LOCK)
        {
            final LinkedHashMap<String, Waiting> map = pending.get(groupId.toLowerCase(Locale.ROOT));
            return map == null ? 0 : map.size();
        }
    }

    // =============================================================================================
    // A member who joins, and the history (sections 6 rule 2 and 8)
    // =============================================================================================

    /** A member joined the group: the ends of our own messages go to it a few seconds on. */
    static void onPeerJoined(@Nullable final String groupId, @Nullable final String peerKey)
    {
        if (noTimer(groupId) || !realKey(peerKey))
        {
            return;
        }
        try
        {
            later.schedule(() -> {
                try
                {
                    final int sent = resendTo(groupId, peerKey, System.currentTimeMillis());
                    if (sent > 0)
                    {
                        Log.i(TAG, "ends sent again to a member who joined: " + sent);
                    }
                }
                catch (Exception e)
                {
                    Log.i(TAG, "resend:EE:" + e.getMessage());
                }
            }, RESEND_AFTER_MS + RANDOM.nextInt(RESEND_SPREAD_MS + 1), TimeUnit.MILLISECONDS);
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPeerJoined:EE:" + e.getMessage());
        }
    }

    /** The ends of our own messages sent again to one member (AutoDelete.resend), oldest first. How many went. */
    static int resendTo(final String groupId, final String peerKey, final long nowMs)
    {
        final String chat = AutoDeleteBook.groupChat(groupId);
        final Map<String, GroupMessage> byId = new HashMap<>();
        final List<AutoDelete.Own> own = new ArrayList<>();
        for (final GroupMessage m : rows.ours(groupId, nowMs - AutoDelete.RESEND_WINDOW_MS))
        {
            if (m == null || anchorOf(m) == null)
            {
                continue;
            }
            final long[] end;
            synchronized (AutoDeleteFriend.LOCK)
            {
                end = AutoDeleteFriend.store.end(chat, m.id);
            }
            if (end != null)
            {
                // A private message's end never goes again (AutoDelete.resend).
                own.add(new AutoDelete.Own(Long.toString(m.id), m.sent_timestamp / 1000L, end[0],
                                           m.private_message != 0));
                byId.put(Long.toString(m.id), m);
            }
        }
        int sent = 0;
        for (final AutoDelete.Own o : AutoDelete.resend(own, nowMs))
        {
            final GroupMessage m = byId.get(o.id);
            final byte[] packet = ownPacket(m, m.id);
            if (packet != null && sender.toMember(groupId, peerKey, packet))
            {
                sent++;
            }
        }
        return sent;
    }

    /** Whether a member serves a row of the history: it has no end, or more than 60 s left (section 8, rule 1). */
    static boolean serves(@Nullable final GroupMessage m)
    {
        return m == null || AutoDelete.serves(expiresOf(m), System.currentTimeMillis());
    }

    /** Before a row of the history it serves, a member sends the end it holds for it, privately to the asker. */
    static void beforeServe(final String groupId, final String peerKey, @Nullable final GroupMessage m)
    {
        try
        {
            if (m == null || noTimer(groupId) || !realKey(peerKey))
            {
                return;
            }
            final byte[] packet = ownPacket(m, m.id);
            if (packet != null)
            {
                sender.toMember(groupId, peerKey, packet);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "beforeServe:EE:" + e.getMessage());
        }
    }

    // =============================================================================================
    // What is shown (section 6 rule 8), and the deletion
    // =============================================================================================

    /** Whether a message of a group is past its end: shown nowhere, whether the sweep took it yet or not. */
    static boolean hidden(@Nullable final GroupMessage m)
    {
        if (m == null || noTimer(m.group_identifier))
        {
            return false;
        }
        try
        {
            synchronized (AutoDeleteFriend.LOCK)
            {
                return AutoDeleteFriend.store.ended(AutoDeleteBook.groupChat(m.group_identifier), m.id,
                                                    System.currentTimeMillis());
            }
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * KHANDAQ (docs/AUTO-DELETE.md section 15; the audit of MSG-34, 3c): whether a member's file stored as rowId may be
     * told of. Not one that was not stored (-1), nor one that came after its end (its end came first, from the member
     * or with a serve of the history): such a file is taken as a transfer and goes at the sweep, never notified.
     */
    static boolean fileTold(@Nullable final String groupId, final long rowId)
    {
        if (rowId < 0)
        {
            return false;
        }
        if (noTimer(groupId))
        {
            return true;
        }
        try
        {
            synchronized (AutoDeleteFriend.LOCK)
            {
                return !AutoDeleteFriend.store.ended(AutoDeleteBook.groupChat(groupId), rowId,
                                                     System.currentTimeMillis());
            }
        }
        catch (Exception e)
        {
            return true;
        }
    }

    /** The end of a message of a group (Unix ms), or 0 when it has none. */
    static long expiresOf(@Nullable final GroupMessage m)
    {
        if (m == null || noTimer(m.group_identifier))
        {
            return 0L;
        }
        try
        {
            synchronized (AutoDeleteFriend.LOCK)
            {
                final long[] end = AutoDeleteFriend.store.end(AutoDeleteBook.groupChat(m.group_identifier), m.id);
                return end == null ? 0L : end[0];
            }
        }
        catch (Exception e)
        {
            return 0L;
        }
    }

    /** The rows of a read without those past their end. */
    static List<GroupMessage> shown(@Nullable final List<GroupMessage> list)
    {
        if (list == null)
        {
            return null;
        }
        final List<GroupMessage> out = new ArrayList<>(list.size());
        for (final GroupMessage m : list)
        {
            if (!hidden(m))
            {
                out.add(m);
            }
        }
        return out;
    }

    /** An unread count of a group without the unread messages past their end. */
    static int unread(@Nullable final String groupId, final int counted)
    {
        if (counted <= 0 || noTimer(groupId))
        {
            return counted;
        }
        try
        {
            synchronized (AutoDeleteFriend.LOCK)
            {
                return Math.max(0, counted - AutoDeleteFriend.store.endedUnread(
                        AutoDeleteBook.groupChat(groupId), groupId.toLowerCase(Locale.ROOT),
                        System.currentTimeMillis()));
            }
        }
        catch (Exception e)
        {
            return counted;
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the unread messages of the group past their end and here
     * still, by the place each stands in (its forum_topic as kept, null for General): what the unread of each place
     * counts less, as {@link #unread} does for the group's. Empty for none, and for Khandaq Community, which has none.
     */
    static Map<String, Integer> endedUnreadByPlace(@Nullable final String groupId)
    {
        if (noTimer(groupId))
        {
            return new HashMap<>();
        }
        try
        {
            synchronized (AutoDeleteFriend.LOCK)
            {
                return AutoDeleteFriend.store.endedUnreadByPlace(AutoDeleteBook.groupChat(groupId),
                                                                 groupId.toLowerCase(Locale.ROOT),
                                                                 System.currentTimeMillis());
            }
        }
        catch (Exception e)
        {
            return new HashMap<>();
        }
    }

    /** The sweep of AutoDeleteFriend found an end of a group due: its message goes from this device. */
    static void goes(final long messageId)
    {
        final GroupMessage m = rows.byId(messageId);
        if (m != null)
        {
            deleter.accept(m);
        }
    }
}
