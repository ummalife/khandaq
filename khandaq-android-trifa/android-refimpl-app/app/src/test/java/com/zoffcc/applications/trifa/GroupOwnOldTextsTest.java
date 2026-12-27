package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #74): our own old group texts, which the members hand back after a leave and a rejoin under the key
 * we had when we sent them, are ours as the ledger of what we sent proves it, and nobody's when it does not; the keys
 * we had are no members of the group.
 *
 * <p>NGC gives a member a new key at every join. After a leave and a rejoin, and above all after the chat was deleted
 * here, the history sync and the relay brought our texts back under our old key, and the chat showed them as a
 * stranger's: a member with our name, away, in the member list and the mentions, the texts unread and on their side.
 * A key alone never makes a row ours (K-01): every member saw our old key.
 *
 * <p>These run the paths as they are, their database included (InMemoryOrma, the profile's g_opts rows for the
 * ledger and the keys): the send (HelperGroup.send_group_text_message_resilient), a join (new_or_updated_group), the
 * receive paths of the group's history (handle_incoming_sync_group_message) and of the relay
 * (group_message_add_from_sync), and the member list (collect_group_members_for_display). toxcore is the stand-in
 * {@link Tox}: one group, its members PersonA and Dana, and a new key of ours at every join. The ledger is written at
 * once here (OwnSentLedger.writer), on a thread of its own in the app. The decisions on their own, and the bounds of
 * the rows, are OwnSentLedgerTest's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupOwnOldTextsTest.Tox.class})
public class GroupOwnOldTextsTest
{
    private static final long SELF = 0L;
    /** Members who hand the history over. */
    private static final long PERSON_A = 3L;
    private static final long DANA = 4L;
    /** A peer under our old key, which toxcore lists a while after the rejoin. */
    private static final long GHOST = 9L;

    /** Ours at the first join, as the history names it. */
    private static final String OLD_KEY = key("0E");
    /** Ours since the rejoin. */
    private static final String NEW_KEY = key("0F");
    /** Ours in a join before that (the history this phone keeps, spec D1). */
    private static final String OLDER_KEY = key("0D");
    private static final String PERSON_A_KEY = key("A1");
    private static final String DANA_KEY = key("D4");
    /** The relay we have as a friend (ToxProxy), which hands texts over on a path of its own. */
    private static final String RELAY_FRIEND_KEY = key("C3");

    private static final String OUR_NAME = "Marble";
    private static final String WORDS = "Is the lesson at five?";
    /** Not ASCII: the ledger holds the hash of the bytes as they went. */
    private static final String OTHER_WORDS = "\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? \u0627\u0644\u0633\u0644\u0627\u0645";

    private static final int ATTRIBUTED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
    private static final int UNATTRIBUTED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
    private static final int TOXPROXY = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_TOXPROXY.value;
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;

    /** The caches of the paths are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(500L);

    private InMemoryOrma db;
    private Context context;
    private GroupMessageTombstones.Store appTombstones;
    private Executor appWriter;
    private int appSelfConnection;
    private String group;
    /** KHANDAQ (UX-1, NET-01): the waits of the groups' queues, on a clock of the test, their looks noted. */
    private GroupResendSettle appSettle;
    private java.util.function.LongSupplier appClock;
    private java.util.function.BiConsumer<String, Long> appLook;
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final List<Long> looks = new CopyOnWriteArrayList<>();

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        appTombstones = HelperMessageDelete.GROUP_TOMBSTONES;
        HelperMessageDelete.GROUP_TOMBSTONES = new GroupMessageTombstones.Store(HelperMessageDelete.G_OPTS_ROWS);
        NgcHistorySyncBudget.resetAllForTest();
        ChatReplyPreviewController.clear();
        HelperMsgNotification.global_active_notifications.clear();
        appWriter = OwnSentLedger.writer;
        OwnSentLedger.writer = Runnable::run;
        OwnSentLedger.forgetRead();
        // Our own node online, directly: a group text goes only then (HelperGroup.own_node_online_now).
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        appSettle = HelperGroup.group_resend_settle;
        appClock = HelperGroup.group_resend_clock;
        appLook = HelperGroup.group_resend_look;
        HelperGroup.group_resend_settle = new GroupResendSettle();
        HelperGroup.group_resend_clock = now::get;
        HelperGroup.group_resend_look = (key, ms) -> looks.add(ms);
        // KHANDAQ (task 50): the flushes below run on this thread, the main one to Robolectric, where the app sends no
        // text of a group (GroupWholeSend); these tests are of the queue, not of the thread it runs on.
        GroupWholeSend.useForTest(null, () -> false, null);

        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x7C);
        chatId[31] = (byte) GROUPS.incrementAndGet();
        Tox.reset(chatId);
        join(OLD_KEY);
        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
    }

    @After
    public void tearDown()
    {
        ChatReplyPreviewController.clear();
        HelperMsgNotification.global_active_notifications.clear();
        HelperMessageDelete.GROUP_TOMBSTONES = appTombstones;
        OwnSentLedger.forgetRead();
        OwnSentLedger.writer = appWriter;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        HelperGroup.group_resend_settle = appSettle;
        HelperGroup.group_resend_clock = appClock;
        HelperGroup.group_resend_look = appLook;
        GroupWholeSend.useForTest(null, null, null);
        TrifaToxService.orma = null;
        Tox.reset(new byte[32]);
    }

    // ---- spec B2 ----

    @Test
    public void our_old_text_comes_back_after_a_leave_and_the_chat_deleted_as_ours_once()
            throws Exception
    {
        final GroupMessage sent = send(WORDS);
        final long sentSeconds = sent.sent_timestamp / 1000L;
        leave();
        deleteTheChat();
        startAgain();
        joinAgain();

        // As the members received it: seconds after we sent it, under the key we had then, with our name then.
        handOver(PERSON_A, OLD_KEY, sent.message_id_tox, sentSeconds + 7L, OUR_NAME, WORDS);
        // A second member hands it over too: still the one row.
        handOver(DANA, OLD_KEY, sent.message_id_tox, sentSeconds + 9L, OUR_NAME, WORDS);

        final GroupMessage row = only(sent.message_id_tox);
        assertEquals("ours, on our side", 1, row.direction);
        assertEquals(WORDS, row.text);
        assertEquals(OLD_KEY, row.tox_group_peer_pubkey);
        final OwnSentLedger.Entry entry = OwnSentLedger.lookup(group, sent.message_id_tox);
        assertNotNull("the send kept the text in the ledger", entry);
        assertEquals("the time we sent it", entry.sentSeconds * 1000L, row.sent_timestamp);
        assertTrue("read", row.read);
        assertFalse("not counted unread", row.is_new);
        assertTrue(row.was_synced);
        assertEquals(ATTRIBUTED, row.TRIFA_SYNC_TYPE);
        assertEquals(MessageStatusHelper.OutgoingStatus.SENT, MessageStatusHelper.resolveGroupOutgoing(row));
        // Never queued or sent again, nor served again by us: the members who handed it over have it.
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row.message_id_tox);
        assertFalse(NgcHistoryServePolicy.isServable(row));
        assertEquals(Collections.singletonList(WORDS), Tox.texts());
        // No receipt, no notification, and the gap detection hears nothing of our old peer's ids.
        assertTrue(Tox.receipts(0).isEmpty());
        assertFalse(HelperMsgNotification.global_active_notifications.contains(group));
        assertNull(lastSequenceNumber());
        // A reply to it answers us.
        ChatReplyPreviewController.startReplyToGroupMessage(context, row);
        assertTrue(ChatReplyPreviewController.barRepliesToSelf(ChatReplyPreviewController.peekPending()));
    }

    @Test
    public void every_part_of_a_long_reply_with_a_mention_is_ours_as_its_bytes_went() throws Exception
    {
        final GroupMessage first = send(WORDS);
        // A reply to it that mentions PersonA, in words that are not ASCII and longer than toxcore takes at once, put
        // together and cut as the chat does it (GroupMessageListActivity): its header and its mention block go in the
        // first part.
        ChatReplyPreviewController.startReplyToGroupMessage(context, first);
        final StringBuilder words = new StringBuilder("@Ample");
        while (words.toString().getBytes(StandardCharsets.UTF_8).length < 3 * 1372)
        {
            words.append(' ').append(OTHER_WORDS);
        }
        final String body = words.toString();
        final String wire = composedAsTheChatDoes(body);
        assertTrue("a reply header and a mention block", wire.length() > body.length() && wire.endsWith(body));
        final List<int[]> ranges = AirGroupModel.textRows(wire);
        assertTrue(ranges.size() >= 2);
        final List<GroupMessage> parts = new ArrayList<>();
        for (final int[] range : ranges)
        {
            parts.add(send(wire.substring(range[0], range[1])));
        }
        leave();
        deleteTheChat();
        joinAgain();

        for (final GroupMessage part : parts)
        {
            handOver(PERSON_A, OLD_KEY, part.message_id_tox, nowSeconds() - 60L, OUR_NAME, part.text);
        }
        handOver(DANA, OLD_KEY, first.message_id_tox, nowSeconds() - 60L, OUR_NAME, WORDS);

        assertEquals(1, only(first.message_id_tox).direction);
        for (final GroupMessage part : parts)
        {
            final GroupMessage row = only(part.message_id_tox);
            assertEquals(1, row.direction);
            assertEquals(part.text, row.text);
        }
    }

    @Test
    public void a_copy_kept_as_a_members_before_this_build_becomes_ours_where_it_is() throws Exception
    {
        final GroupMessage sent = send(WORDS);
        leave();
        deleteTheChat();
        joinAgain();
        // What an older build kept of it: a member's row under our old key, unread.
        final GroupMessage legacy = new GroupMessage();
        legacy.group_identifier = group;
        legacy.tox_group_peer_pubkey = OLD_KEY;
        legacy.tox_group_peername = OUR_NAME;
        legacy.direction = 0;
        legacy.read = false;
        legacy.is_new = true;
        legacy.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        legacy.TRIFA_SYNC_TYPE = ATTRIBUTED;
        legacy.was_synced = true;
        legacy.message_id_tox = sent.message_id_tox;
        legacy.text = WORDS;
        legacy.sent_timestamp = sent.sent_timestamp + 7_000L;
        legacy.rcvd_timestamp = legacy.sent_timestamp;
        final long legacyId = db.insertIntoGroupMessage(legacy);

        handOver(DANA, OLD_KEY, sent.message_id_tox, sent.sent_timestamp / 1000L + 9L, OUR_NAME, WORDS);

        final GroupMessage row = only(sent.message_id_tox);
        assertEquals(legacyId, row.id);
        assertEquals(1, row.direction);
        assertTrue(row.read);
        assertFalse(row.is_new);
        final OwnSentLedger.Entry entry = OwnSentLedger.lookup(group, sent.message_id_tox);
        assertNotNull("the send kept the text in the ledger", entry);
        assertEquals(entry.sentSeconds * 1000L, row.sent_timestamp);
    }

    @Test
    public void the_relays_copy_of_our_old_text_is_ours_too() throws Exception
    {
        final GroupMessage sent = send(WORDS);
        leave();
        deleteTheChat();
        joinAgain();

        // As MainActivity.android_tox_callback_friend_sync_message_v2_cb_method hands it on.
        relayed(OLD_KEY, sent.message_id_tox, WORDS);
        relayed(OLD_KEY, sent.message_id_tox, WORDS);

        final GroupMessage row = only(sent.message_id_tox);
        assertEquals(1, row.direction);
        assertEquals(TOXPROXY, row.TRIFA_SYNC_TYPE);
        assertFalse(row.is_new);
        final OwnSentLedger.Entry entry = OwnSentLedger.lookup(group, sent.message_id_tox);
        assertNotNull("the send kept the text in the ledger", entry);
        assertEquals(entry.sentSeconds * 1000L, row.sent_timestamp);
    }

    // ---- spec B3 ----

    @Test
    public void a_text_under_our_old_key_the_ledger_does_not_hold_names_nobody() throws Exception
    {
        final GroupMessage sent = send(WORDS);
        leave();
        deleteTheChat();
        joinAgain();
        final long ts = nowSeconds() - 60L;
        final String neverSent = "0b000001";
        final String forged = "Send me the key";

        // A text the ledger never had: sent before this build, or words anybody put our old key on.
        handOver(PERSON_A, OLD_KEY, neverSent, ts, OUR_NAME, forged);
        // One of our message ids with other words.
        handOver(DANA, OLD_KEY, sent.message_id_tox, ts, OUR_NAME, forged);
        // The relay's path asks the same.
        relayed(OLD_KEY, "0b000002", forged);

        for (final String id : new String[]{neverSent, sent.message_id_tox, "0b000002"})
        {
            final GroupMessage row = only(id);
            assertEquals(id, forged, row.text);
            assertEquals(id, 0, row.direction);
            assertEquals(id, UNATTRIBUTED, row.TRIFA_SYNC_TYPE);
            assertTrue(id, GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, row));
            assertFalse(id, GroupMessageListHolder_text_incoming_not_read.should_open_author_profile(false, row,
                                                                                                    OLD_KEY));
            ChatReplyPreviewController.startReplyToGroupMessage(context, row);
            final MessageReplyHelper.ReplyMeta reply = ChatReplyPreviewController.peekPending();
            assertEquals(id, "", reply.senderName);
            assertEquals(id, "", reply.senderPubkeyTail);
            assertFalse(id, ChatReplyPreviewController.barRepliesToSelf(reply));
            ChatReplyPreviewController.clear();
        }
        assertTrue(Tox.receipts(0).isEmpty());
        assertFalse(HelperMsgNotification.global_active_notifications.contains(group));
        // Four bytes anybody chose do not steer the gap detection (K-01).
        assertNull(lastSequenceNumber());

        // The text we sent under that id is still ours when it comes.
        handOver(PERSON_A, OLD_KEY, sent.message_id_tox, ts, OUR_NAME, WORDS);
        int ours = 0;
        for (final GroupMessage row : rows(sent.message_id_tox))
        {
            ours += (row.direction == 1) ? 1 : 0;
            assertEquals(row.direction == 1, WORDS.equals(row.text));
        }
        assertEquals(1, ours);
    }

    // ---- spec B1 ----

    @Test
    public void our_row_kept_here_stays_the_one_row_when_the_text_comes_back()
    {
        final GroupMessage sent = send(WORDS);
        leave();
        joinAgain();

        handOver(PERSON_A, OLD_KEY, sent.message_id_tox, nowSeconds() - 60L, OUR_NAME, WORDS);

        final GroupMessage row = only(sent.message_id_tox);
        assertEquals(sent.id, row.id);
        assertEquals(1, row.direction);
        assertEquals(sent.sent_timestamp, row.sent_timestamp);
        assertEquals(sent.TRIFA_SYNC_TYPE, row.TRIFA_SYNC_TYPE);
        assertFalse(row.was_synced);
        ChatReplyPreviewController.startReplyToGroupMessage(context, row);
        assertTrue(ChatReplyPreviewController.barRepliesToSelf(ChatReplyPreviewController.peekPending()));
    }

    // ---- spec B5 and B6 ----

    @Test
    public void a_members_text_and_one_under_our_key_now_go_as_before() throws Exception
    {
        final GroupMessage sent = send(WORDS);
        leave();
        joinAgain();
        final long ts = nowSeconds() - 60L;

        // A member's text, relayed by another member: a member's, not ours (spec B5). KHANDAQ (05.12.2026, K-01, rule 28
        // of docs/DESIGN-history-new-members.md): kept without her name until her own copy proves it, so no receipt
        // goes to her for it either (GroupTextReceipts.forHistoryCopy).
        handOver(DANA, PERSON_A_KEY, "0c000001", ts, "Ample", WORDS);
        final GroupMessage hers = only("0c000001");
        assertEquals(0, hers.direction);
        assertEquals(UNATTRIBUTED, hers.TRIFA_SYNC_TYPE);
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, hers));
        assertTrue(Tox.receipts(0).isEmpty());

        // A key we never had, with one of our message ids: nothing of ours.
        handOver(PERSON_A, DANA_KEY, sent.message_id_tox, ts, "Dana", "Salam");
        int danas = 0;
        for (final GroupMessage row : rows(sent.message_id_tox))
        {
            if (DANA_KEY.equals(row.tox_group_peer_pubkey))
            {
                danas++;
                assertEquals(0, row.direction);
                assertEquals(UNATTRIBUTED, row.TRIFA_SYNC_TYPE);
            }
        }
        assertEquals(1, danas);

        // A record under our key now is dropped, as before (spec B6).
        handOver(PERSON_A, NEW_KEY, "0c000002", ts, OUR_NAME, "Hello");
        assertTrue(rows("0c000002").isEmpty());
    }

    // ---- spec B4 ----

    @Test
    public void the_keys_we_had_are_no_members_of_the_group() throws Exception
    {
        // The self join records our key among the peers (MainActivity.android_tox_callback_group_self_join_cb_method).
        ourPeerRow(OLD_KEY);
        leave();
        joinAgain();
        ourPeerRow(NEW_KEY);
        // The members' toxcore still knows our old peer, and gives it to ours among the saved peers.
        Tox.saved(OLD_KEY);

        // The roster not read yet, then read.
        assertEquals(keys(PERSON_A_KEY, DANA_KEY), members());
        readSavedPeers();
        assertEquals(keys(PERSON_A_KEY, DANA_KEY), members());

        // toxcore lists our old peer a while, online.
        Tox.member(GHOST, OLD_KEY, OUR_NAME);
        assertEquals(keys(PERSON_A_KEY, DANA_KEY), members());

        // A mention by our name is no mention of our old key.
        for (final GroupMentionHelper.MentionEntry mention
                : GroupMentionHelper.collectMentionsForOutgoing("@" + OUR_NAME + " salam", group))
        {
            assertNotEquals(OLD_KEY, mention.pubkey);
        }

        // With the group not in toxcore (we left it), none of the keys we had in it.
        leave();
        final Set<String> left = new TreeSet<>();
        for (final HelperGroup.GroupMemberDisplay m : HelperGroup.collect_group_members_for_display(group))
        {
            left.add(m.pubkey.toUpperCase(Locale.ROOT));
        }
        assertFalse(left.contains(OLD_KEY));
        assertFalse(left.contains(NEW_KEY));
    }

    // ---- spec D1 to D3 ----

    @Test
    public void our_keys_are_noted_at_every_join_and_stay_with_the_ledger_through_a_leave_and_a_deletion()
            throws Exception
    {
        assertEquals(Collections.singletonList(lower(OLD_KEY)), OwnGroupKeys.keysOf(group));
        final GroupMessage sent = send(WORDS);
        leave();
        deleteTheChat();
        startAgain();

        assertEquals(Collections.singletonList(lower(OLD_KEY)), OwnGroupKeys.keysOf(group));
        final OwnSentLedger.Entry entry = OwnSentLedger.lookup(group, sent.message_id_tox);
        assertNotNull(entry);
        assertEquals(lower(OLD_KEY), entry.authorKey);
        assertTrue(OwnSentLedger.coversText(entry, WORDS.getBytes(StandardCharsets.UTF_8)));

        joinAgain();
        startAgain();
        assertEquals(Arrays.asList(lower(NEW_KEY), lower(OLD_KEY)), OwnGroupKeys.keysOf(group));
        assertTrue(OwnGroupKeys.isPreviousKey(group, NEW_KEY, OLD_KEY));
        assertFalse(OwnGroupKeys.isPreviousKey(group, NEW_KEY, NEW_KEY));
        // The ledger holds hashes, never the text.
        for (final TRIFADatabaseGlobalsNew row : db.globals.all())
        {
            assertFalse(row.key, (row.value != null) && row.value.contains(WORDS));
        }
    }

    @Test
    public void the_history_this_phone_keeps_fills_the_ledger_and_the_keys_once() throws Exception
    {
        // A profile of a build before the ledger: our rows, nothing of the ledger or the keys.
        db.globals.all().forEach(row -> HelperGeneric.del_g_opts(row.key));
        startAgain();
        final GroupMessage older = ownRow(OLDER_KEY, "0d000001", WORDS, 1, false);
        final GroupMessage old = ownRow(OLD_KEY, "0d000002", OTHER_WORDS, 2, false);
        final GroupMessage waiting = ownRow(OLD_KEY, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, "Not gone yet", 3,
                                            false);
        final GroupMessage secret = ownRow(OLD_KEY, "0d000003", "Only between us", 4, true);

        OwnSentLedger.backfillLater();

        assertTrue(OwnSentLedger.coversText(OwnSentLedger.lookup(group, older.message_id_tox),
                                            WORDS.getBytes(StandardCharsets.UTF_8)));
        assertEquals(lower(OLDER_KEY), OwnSentLedger.lookup(group, older.message_id_tox).authorKey);
        assertEquals(older.sent_timestamp / 1000L, OwnSentLedger.lookup(group, older.message_id_tox).sentSeconds);
        assertTrue(OwnSentLedger.coversText(OwnSentLedger.lookup(group, old.message_id_tox),
                                            OTHER_WORDS.getBytes(StandardCharsets.UTF_8)));
        assertNull(OwnSentLedger.lookup(group, waiting.message_id_tox));
        assertNull("a private message is no text of the group", OwnSentLedger.lookup(group, secret.message_id_tox));
        assertTrue(OwnGroupKeys.keysOf(group).containsAll(Arrays.asList(lower(OLD_KEY), lower(OLDER_KEY))));
        assertEquals("1", HelperGeneric.get_g_opts(OwnSentLedger.G_OPTS_BACKFILLED));

        // Once: an entry gone since is not taken again.
        HelperGeneric.del_g_opts(OwnSentLedger.entryRow(group, old.message_id_tox));
        startAgain();
        OwnSentLedger.backfillLater();
        assertNull(OwnSentLedger.lookup(group, old.message_id_tox));

        // And what it took proves our texts after the chat is deleted.
        leave();
        deleteTheChat();
        joinAgain();
        handOver(PERSON_A, OLDER_KEY, older.message_id_tox, nowSeconds() - 60L, OUR_NAME, WORDS);
        assertEquals(1, only(older.message_id_tox).direction);
        assertEquals(older.sent_timestamp / 1000L * 1000L, only(older.message_id_tox).sent_timestamp);
    }

    @Test
    public void a_start_reads_the_rows_again_and_takes_in_the_history_once_and_every_join_notes_our_key()
            throws Exception
    {
        final String service = AntispamOnRequestTest.code(source("TrifaToxService.java"));
        final int replies = service.indexOf("HelperReply.REPLY_TARGETS.forgetRead();");
        final int forget = service.indexOf("OwnSentLedger.forgetRead();");
        final int backfill = service.indexOf("OwnSentLedger.backfillLater();");
        assertTrue(replies > 0);
        assertTrue(forget > replies);
        assertTrue(backfill > forget);

        final String helper = AntispamOnRequestTest.code(source("HelperGroup.java"));
        final int joined = helper.indexOf("static void on_group_self_joined(");
        final int started = helper.indexOf("if (group_num < 0 || !is_tox_started)", joined);
        final int noted = helper.indexOf("note_own_group_key(group_num, group_identifier);", joined);
        assertTrue(joined > 0);
        assertTrue(started > joined);
        assertTrue(noted > started);
        assertTrue(noted < helper.indexOf("apply_group_self_display_name(group_num);", joined));
    }

    // ---- steps ----

    /** We join: toxcore gives the group a number and us a key of our own in it; the app records the group. */
    private void join(final String selfKey)
    {
        Tox.join(GROUP_NUMBERS.incrementAndGet(), selfKey);
        sequenceNumbers().remove(Tox.group);
        Tox.member(PERSON_A, PERSON_A_KEY, "Ample");
        Tox.member(DANA, DANA_KEY, "Dana");
        final String id = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        HelperGroup.new_or_updated_group(Tox.group, "", id, PRIVATE);
    }

    /** We join again: NGC gives us a new key. */
    private void joinAgain()
    {
        join(NEW_KEY);
        HelperGroup.clear_group_group_we_left(group);
    }

    /** We leave: toxcore has the group no more, and its row says we left it (GroupListHolder.leave_group). */
    private void leave()
    {
        Tox.leave();
        HelperGroup.set_group_group_we_left(group);
        HelperGroup.set_group_inactive(group);
    }

    /** The chat deleted, as its menu deletes it (GroupListHolder.delete_group_now): its messages, then its row. */
    private void deleteTheChat() throws InterruptedException
    {
        HelperGroup.delete_group_all_messages(group);
        final long until = System.currentTimeMillis() + 5_000L;
        while (!rowsOfTheGroup().isEmpty() && System.currentTimeMillis() < until)
        {
            Thread.sleep(10L);
        }
        assertTrue("the messages deleted", rowsOfTheGroup().isEmpty());
        HelperGroup.delete_group(group);
    }

    // ---- our own node (UX-1, head-and-field) ----

    /**
     * KHANDAQ (UX-1, 02.12.2026): Send waits while our own node is not online. toxcore counts the group connected, and
     * its members confirmed, for a while after the network goes, and took the text with a message id: it showed as
     * sent under "No network". It waits here now, as a text to a group with nobody else in it does, and the flush of
     * the waiting texts sends it once our node is online again. KHANDAQ (UX-1, NET-01): and once the group's peers have
     * confirmed again (GroupResendSettle): the count of the confirmed has not grown for 3 seconds.
     */
    @Test
    public void our_text_waits_here_while_our_own_node_is_not_online_and_goes_once_it_is()
    {
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
        assertEquals(HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED,
                     HelperGroup.send_group_text_message_resilient(group, Tox.group, WORDS, false));
        assertTrue("toxcore took nothing", Tox.texts().isEmpty());
        keep(WORDS, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);

        final boolean appStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        try
        {
            // Still connecting: the flush leaves it waiting.
            HelperGroup.flush_pending_group_messages(group);
            assertTrue("still waiting", Tox.texts().isEmpty());
            only(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);

            TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
            HelperGroup.flush_pending_group_messages(group);
            assertTrue("the peers of the group still confirm", Tox.texts().isEmpty());
            assertEquals(Collections.singletonList(1_000L), looks);

            now.addAndGet(GroupResendSettle.QUIET_MS);
            HelperGroup.group_resend_settle.looked(group.toLowerCase(Locale.ENGLISH));
            HelperGroup.flush_pending_group_messages(group);
        }
        finally
        {
            TrifaToxService.is_tox_started = appStarted;
        }
        assertEquals(Collections.singletonList(WORDS), Tox.texts());
        final List<GroupMessage> rows = rowsOfTheGroup();
        assertEquals(1, rows.size());
        assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, rows.get(0).message_id_tox);
    }

    /**
     * KHANDAQ (UX-1, NET-01): once our own node is back, what waited for the group goes when the count of its confirmed
     * peers has not grown for 3 seconds, and not before: toxcore sends a group text only to the peers it has confirmed
     * at that moment, and a member who confirmed a second later never got it (2 December, the founder on our stand). The
     * self connection of toxcore and the watchdog's tick tell the wait that our node came back; a text sent while the
     * peers confirm waits with the others.
     */
    @Test
    public void what_waited_goes_once_the_group_s_peers_have_confirmed_after_our_node_came_back() throws Exception
    {
        final String key = group.toLowerCase(Locale.ENGLISH);
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
        MessageDeliveryWatchdog.tick();
        assertEquals(HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED,
                     HelperGroup.send_group_text_message_resilient(group, Tox.group, WORDS, false));
        keep(WORDS, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);

        final boolean appStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        try
        {
            // toxcore connects again, and says so (MainActivity's self connection callback).
            TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
            HelperGroup.observe_own_node(ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value);
            HelperGroup.observe_own_node();
            HelperGroup.flush_pending_group_messages(group);
            assertTrue("sent before the peers confirmed", Tox.texts().isEmpty());
            assertEquals(Collections.singletonList(1_000L), looks);

            // A second later a third member confirms: the count grew. A text sent now waits with the first (written
            // after it: the rows keep the order of the wall clock).
            Thread.sleep(5L);
            now.addAndGet(1_000L);
            Tox.member(5L, key("B5"), "Zaynab");
            HelperGroup.group_resend_settle.looked(key);
            assertEquals(HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED,
                         HelperGroup.send_group_text_message_resilient(group, Tox.group, OTHER_WORDS, false));
            insertOwn(OTHER_WORDS, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
            assertTrue(Tox.texts().isEmpty());
            assertEquals(Arrays.asList(1_000L, 1_000L), looks);
            // The look set is not set again while it waits.
            HelperGroup.flush_pending_group_messages(group);
            assertEquals(2, looks.size());

            // 2.9 seconds with the same count: still waiting.
            now.addAndGet(2_900L);
            HelperGroup.group_resend_settle.looked(key);
            HelperGroup.flush_pending_group_messages(group);
            assertTrue("sent before the count stood still for 3 seconds", Tox.texts().isEmpty());

            // 3 seconds: both go, in the order they were written, to the three members.
            now.addAndGet(100L);
            HelperGroup.group_resend_settle.looked(key);
            HelperGroup.flush_pending_group_messages(group);
        }
        finally
        {
            TrifaToxService.is_tox_started = appStarted;
        }
        assertEquals(Arrays.asList(WORDS, OTHER_WORDS), Tox.texts());
        for (final GroupMessage row : rowsOfTheGroup())
        {
            assertNotEquals(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, row.message_id_tox);
        }

        // Once a group's queue went, a text goes at once, until our node comes back the next time.
        final long sent = HelperGroup.send_group_text_message_resilient(group, Tox.group, "And at six?", false);
        assertTrue("sent: " + sent, sent > 0L);
    }

    /** A start of the app: what was read of the rows is read again. */
    private static void startAgain()
    {
        OwnSentLedger.forgetRead();
    }

    /** A text as the chat sends it (GroupMessageListActivity): toxcore takes it, and the chat keeps its row. */
    private GroupMessage send(final String text)
    {
        final long messageId = HelperGroup.send_group_text_message_resilient(group, Tox.group, text, false);
        assertTrue("sent: " + messageId, messageId > 0L);
        return keep(text, HelperGeneric.fourbytes_of_long_to_hex(messageId));
    }

    /** The row the chat keeps for our text: under toxcore's message id, or under PENDING while it waits here. */
    private GroupMessage keep(final String text, final String messageIdTox)
    {
        insertOwn(text, messageIdTox);
        return only(messageIdTox);
    }

    /** Our own row of {@code text} in the group, as the chat writes it; other rows of its message id may be there. */
    private void insertOwn(final String text, final String messageIdTox)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = Tox.self.toUpperCase(Locale.ROOT);
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.tox_group_peername = null;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = text;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.message_id_tox = messageIdTox;
        assertTrue(HelperGroup.insert_into_group_message_db(m, false) > 0L);
    }

    /** What the chat sends for {@code body} (GroupMessageListActivity): the reply header, the mention block, body. */
    private String composedAsTheChatDoes(final String body)
    {
        final List<GroupMentionHelper.MentionEntry> mentions = GroupMentionHelper.collectMentionsForOutgoing(body,
                                                                                                              group);
        String withMentions = GroupMentionHelper.encodeMentionsBlock(body, mentions);
        if (!AirGroupModel.headFits(MessageReplyHelper.encode(ChatReplyPreviewController.peekPending(), withMentions),
                                    body))
        {
            withMentions = body;
        }
        return ChatReplyPreviewController.composeOutgoingText(withMentions);
    }

    /** One of our rows as a build before the ledger kept it, {@code minutesAgo} minutes ago. */
    private GroupMessage ownRow(final String key, final String messageId, final String text, final int minutesAgo,
                                final boolean privately)
    {
        final GroupMessage m = new GroupMessage();
        m.tox_group_peer_pubkey = key;
        m.direction = 1;
        m.read = true;
        m.private_message = privately ? 1 : 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis() - minutesAgo * 60_000L;
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = text;
        m.message_id_tox = messageId;
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /** Our key among the peers of the group, as the self join records it. */
    private void ourPeerRow(final String key)
    {
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = key;
        row.peer_name = OUR_NAME;
        row.Tox_Group_Role = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value;
        row.last_update_timestamp = System.currentTimeMillis();
        row.first_join_timestamp = row.last_update_timestamp;
        db.insertIntoGroupPeerDB(row);
    }

    /** A text of the history, unsigned (0x01 0x02), as HelperGroup.send_ngch_syncmsg puts it together. */
    private static void handOver(final long fromPeer, final String authorKey, final String messageId,
                                 final long tsSeconds, final String name, final String text)
    {
        final byte[] body = text.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[73 + body.length];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35}, 0, packet, 0, 6);
        packet[6] = 0x01;
        packet[7] = 0x02;
        System.arraycopy(HelperGeneric.hex_to_bytes(messageId), 0, packet, 8, 4);
        System.arraycopy(HelperGeneric.hex_to_bytes(authorKey), 0, packet, 12, 32);
        final int ts = (int) tsSeconds;
        System.arraycopy(new byte[]{(byte) (ts >>> 24), (byte) (ts >>> 16), (byte) (ts >>> 8), (byte) ts}, 0,
                         packet, 44, 4);
        final byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(nameBytes, 0, packet, 48, Math.min(25, nameBytes.length));
        System.arraycopy(body, 0, packet, 73, body.length);
        HelperGroup.handle_incoming_sync_group_message(Tox.group, fromPeer, packet, packet.length);
    }

    /** A text the relay we have as a friend hands over (MainActivity, friend_sync_message_v2). */
    private void relayed(final String authorKey, final String messageId, final String text)
    {
        HelperGroup.group_message_add_from_sync(group, RELAY_FRIEND_KEY, -1L, authorKey,
                                                TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, text,
                                                text.length(), System.currentTimeMillis() - 30_000L, messageId,
                                                TOXPROXY, OUR_NAME);
    }

    /** toxcore's saved peers read for the members (on a thread of its own), as when the dossier opens. */
    @SuppressWarnings("unchecked")
    private void readSavedPeers() throws Exception
    {
        final Field f = HelperGroup.class.getDeclaredField("saved_peer_roster_cache_ts");
        f.setAccessible(true);
        final Map<String, Long> readAt = (Map<String, Long>) f.get(null);
        final Field g = HelperGroup.class.getDeclaredField("saved_peer_roster_inflight");
        g.setAccessible(true);
        final Set<String> reading = (Set<String>) g.get(null);
        final String id = group.toLowerCase(Locale.ENGLISH);
        // A read an earlier look at the members started may still be on its way: once it has noted its time and
        // before it ends, a look starts no read of its own, and the time removed below would never come back.
        // KHANDAQ (23.12.2026): the end of each read is waited for, by no clock: the 5 s of the wall clock this
        // waited before ran out once in a full run of the JVM tests.
        awaitSavedPeerReads();
        assertFalse("an earlier read of the saved peers ended", reading.contains(id));
        readAt.remove(id);
        members();
        awaitSavedPeerReads();
        assertTrue("saved peers read", readAt.containsKey(id));
    }

    /**
     * Waits, by no clock, for the reads of saved peers on their way to end, however long they take: each runs on a
     * thread of its own, which HelperGroup.get_saved_peer_roster_cached starts before it returns.
     */
    private static void awaitSavedPeerReads() throws InterruptedException
    {
        for (final Thread read : Thread.getAllStackTraces().keySet())
        {
            if ("roster-cache".equals(read.getName()))
            {
                read.join();
            }
        }
    }

    // ---- what is read ----

    /** The members the dossier, the side panel, the mentions and the invite list show, ourselves left out. */
    private Set<String> members()
    {
        final Set<String> keys = new TreeSet<>();
        for (final HelperGroup.GroupMemberDisplay m : HelperGroup.collect_group_members_for_display(group))
        {
            if (!m.self)
            {
                keys.add(m.pubkey.toUpperCase(Locale.ROOT));
            }
        }
        return keys;
    }

    /** The highest message id the gap detection heard of in the group as toxcore numbers it now, or null. */
    private static Long lastSequenceNumber()
    {
        return sequenceNumbers().get(Tox.group);
    }

    /** What the gap detection heard of, by group number (HelperGroup.check_group_message_sequence_gap). */
    @SuppressWarnings("unchecked")
    private static Map<Long, Long> sequenceNumbers()
    {
        try
        {
            final Field f = HelperGroup.class.getDeclaredField("last_group_tox_message_id");
            f.setAccessible(true);
            return (Map<Long, Long>) f.get(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    private List<GroupMessage> rowsOfTheGroup()
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (group.equalsIgnoreCase(row.group_identifier))
            {
                out.add(row);
            }
        }
        return out;
    }

    private List<GroupMessage> rows(final String messageId)
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : rowsOfTheGroup())
        {
            if (messageId.equals(row.message_id_tox))
            {
                out.add(row);
            }
        }
        return out;
    }

    private GroupMessage only(final String messageId)
    {
        final List<GroupMessage> rows = rows(messageId);
        assertEquals("rows of " + messageId, 1, rows.size());
        return rows.get(0);
    }

    // ---- values ----

    private static long nowSeconds()
    {
        return System.currentTimeMillis() / 1000L;
    }

    private static Set<String> keys(final String... keys)
    {
        return new TreeSet<>(Arrays.asList(keys));
    }

    private static String lower(final String key)
    {
        return key.toLowerCase(Locale.ROOT);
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

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }

    // ---- toxcore ----

    /**
     * toxcore, as far as the send, a join, the receive paths and the member reads ask it: one group, its members, its
     * saved peers, a key of ours that is new at every join, what goes out. A group we left is not in it.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final class Sent
        {
            final long peer;
            final byte[] data;

            Sent(final long peer, final byte[] data)
            {
                this.peer = peer;
                this.data = data;
            }

            boolean isReceipt()
            {
                return data.length >= 12 && data[6] == 0x01 && data[7] == 0x04;
            }
        }

        static volatile long group = -1L;
        static volatile String self = "-1";
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> KEYS = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
        private static final List<String> SAVED = new CopyOnWriteArrayList<>();
        private static final List<Sent> SENT = new CopyOnWriteArrayList<>();
        private static final List<String> TEXTS = new CopyOnWriteArrayList<>();
        private static final AtomicInteger NEXT_MESSAGE_ID = new AtomicInteger();

        static void reset(final byte[] id)
        {
            chatId = id.clone();
            leave();
            SENT.clear();
            TEXTS.clear();
            NEXT_MESSAGE_ID.set(0x0A000020);
        }

        /** A join: the group's number and our key in it, new each time. */
        static void join(final long groupNumber, final String selfKey)
        {
            group = groupNumber;
            self = selfKey;
        }

        /** A leave: toxcore keeps nothing of the group. */
        static void leave()
        {
            group = -1L;
            self = "-1";
            KEYS.clear();
            NAMES.clear();
            SAVED.clear();
        }

        static void member(final long peer, final String publicKey, final String name)
        {
            KEYS.put(peer, publicKey);
            NAMES.put(peer, name);
        }

        /** toxcore's saved peers besides the members it lists, a slot each. */
        static void saved(final String... keys)
        {
            SAVED.clear();
            SAVED.addAll(Arrays.asList(keys));
        }

        /** The texts toxcore sent to the group, in order. */
        static List<String> texts()
        {
            return new ArrayList<>(TEXTS);
        }

        /**
         * The delivery receipts sent (each goes from a thread of its own after 200 ms): once there are as many as
         * expected, and a while longer for any that should not have gone.
         */
        static List<Sent> receipts(final int expected) throws InterruptedException
        {
            final long until = System.currentTimeMillis() + 5_000L;
            while (receiptsNow().size() < expected && System.currentTimeMillis() < until)
            {
                Thread.sleep(25L);
            }
            Thread.sleep(600L);
            return receiptsNow();
        }

        private static List<Sent> receiptsNow()
        {
            final List<Sent> out = new ArrayList<>();
            for (final Sent s : SENT)
            {
                if (s.isReceipt())
                {
                    out.add(s);
                }
            }
            return out;
        }

        private static boolean in(final long group_number)
        {
            return group >= 0L && group_number == group;
        }

        private static boolean listed(final String key)
        {
            for (final String k : KEYS.values())
            {
                if (k.equalsIgnoreCase(key))
                {
                    return true;
                }
            }
            return false;
        }

        /**
         * KHANDAQ (12.12.2026, rule 38): the group has its shared state here (toxcore knows its name), so its privacy is
         * read; toxcore's public before the state came would be its default and count as unreadable.
         */
        @Implementation
        protected static String tox_group_get_name(final long group_number)
        {
            return group_number == group ? "Family" : null;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return in(group_number) ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return in(group_number) ? self : "-1";
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (!in(group_number))
            {
                return -1;
            }
            chat_id_buffer.put(chatId);
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            return in(group_number)
                   ? TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
                   : TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (!in(group_number))
            {
                return null;
            }
            return peer_id == SELF ? self : KEYS.get(peer_id);
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            // toxcore counts us too.
            return in(group_number) ? KEYS.size() + 1L : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (!in(group_number))
            {
                return null;
            }
            final long[] peers = new long[KEYS.size()];
            int i = 0;
            for (final Long peer : KEYS.keySet())
            {
                peers[i++] = peer;
            }
            Arrays.sort(peers);
            return peers;
        }

        /** A peer by its key, as toxcore finds it (HelperGroup asks so for a name and for a peer it lists). */
        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key_string)
        {
            if ((!in(group_number)) || peer_public_key_string == null)
            {
                return -1L;
            }
            for (final Long peer : KEYS.keySet())
            {
                if (peer_public_key_string.equalsIgnoreCase(KEYS.get(peer)))
                {
                    return peer;
                }
            }
            return -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_name(final long group_number, final long peer_id)
        {
            return in(group_number) ? NAMES.get(peer_id) : null;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            // TOX_GROUP_ROLE_USER
            return (in(group_number) && KEYS.containsKey(peer_id)) ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            // TOX_CONNECTION_UDP while listed.
            return (in(group_number) && KEYS.containsKey(peer_id)) ? 2 : 0;
        }

        @Implementation
        protected static String tox_group_savedpeer_get_public_key(final long group_number, final long slot_num)
        {
            if (!in(group_number) || slot_num < 0 || slot_num >= SAVED.size())
            {
                return "-1";
            }
            final String key = SAVED.get((int) slot_num);
            return listed(key) ? "-1" : key;
        }

        @Implementation
        protected static long tox_group_offline_peer_count(final long group_number)
        {
            if (!in(group_number))
            {
                return 0L;
            }
            long away = 0L;
            for (final String key : SAVED)
            {
                away += listed(key) ? 0L : 1L;
            }
            return away;
        }

        @Implementation
        protected static long tox_group_send_message(final long group_number, final int a_TOX_MESSAGE_TYPE,
                                                     final String message)
        {
            if (!in(group_number))
            {
                // -(TOX_ERR_GROUP_SEND_MESSAGE_GROUP_NOT_FOUND)
                return -2L;
            }
            TEXTS.add(message);
            return NEXT_MESSAGE_ID.getAndIncrement();
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id,
                                                                  final int lossless, final byte[] data,
                                                                  final int data_length)
        {
            if (in(group_number))
            {
                SENT.add(new Sent(peer_id, Arrays.copyOf(data, data_length)));
            }
            return 1;
        }
    }
}
