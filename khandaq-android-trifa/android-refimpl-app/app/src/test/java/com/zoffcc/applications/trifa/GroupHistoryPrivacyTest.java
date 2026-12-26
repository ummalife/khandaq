package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (11.12.2026, rule 38 of docs/DESIGN-history-new-members.md): the 130 minutes of history sync are public
 * groups only, both ways.
 *
 * <p>Every path that serves them by itself (the resync of the group connecting, opened, back after a reconnect or the
 * network, the resync of media, the members its transport reaches again) served a private group: only the answer to
 * {@code 01 01} and a member who joins asked first. These run each path as it is, its database included
 * (InMemoryOrma), with toxcore the stand-in {@link Tox}: in a private group, or one whose privacy cannot be read, no
 * {@code 01 02} goes out; the same path in a public group serves. And the other side: a {@code 01 02} or a {@code 02 02}
 * in a group that is not public is dropped, unless it comes from the server of our open session (rule 27).
 *
 * <p>And the order of toxcore's events (12.12.2026): a member's {@code 01 01} comes as soon as it shook hands with us,
 * before the group's shared state (toxcore hands on a custom packet of a peer it has not confirmed, and sends the
 * state only in the answer to our sync request). Until then toxcore holds its defaults, public among them: a group
 * this device left with its history and was let into again, joined again by its ID or with a password, or restored,
 * answered the request with its last 130 minutes, a private group's too. The privacy is read only once the state came
 * (the group's name is known); before, it cannot be read, so nothing is served and nothing taken.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupHistoryPrivacyTest
{
    private static final long SELF = 0L;
    private static final long MEMBER = 5L;
    private static final long RELAY = 7L;
    private static final long SERVER = 8L;

    private static final String SELF_KEY = key("0E");
    private static final String MEMBER_KEY = key("A1");
    private static final String RELAY_KEY = key("C3");
    private static final String SERVER_KEY = key("D4");

    private static final byte[] MEMBER_HSK = filled(32, 0x7A);
    private static final byte[] GOOD_SIGNATURE = filled(64, 0x5A);

    private static final int PUBLIC = 0;
    private static final int PRIVATE = 1;

    /** How long a serve that should not come is waited for: a serve of one row takes 50 to 100 ms. */
    private static final long QUIET_MS = 1_500L;

    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private String group;
    private boolean wasStarted;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        NgcHistorySyncBudget.resetAllForTest();
        NgcHistoryServeLedger.reset();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x4E);
        chatId[31] = (byte) n;
        Tox.reset(300L + n, chatId);
        Tox.member(MEMBER, MEMBER_KEY, "Amina");
        Tox.member(RELAY, RELAY_KEY, "Relay");
        Tox.member(SERVER, SERVER_KEY, "Server");

        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Family";
        db.insertIntoGroupDB(g);
        // A text the member wrote ten minutes ago, which came to this phone live: first-hand, so servable.
        db.insertIntoGroupMessage(firstHand(0x0B000001, "Dinner at seven", System.currentTimeMillis() - 600_000L));
        final long now = System.currentTimeMillis();
        HelperGeneric.set_g_opts(NgcHskDirectory.rowKey(group, MEMBER_KEY),
                                 NgcHskDirectory.encode(new NgcHskDirectory.Record(MEMBER_HSK, now - 7_200_000L,
                                                                                   now - 60_000L)));
    }

    @After
    public void tearDown()
    {
        TrifaToxService.is_tox_started = wasStarted;
        TrifaToxService.orma = null;
        Tox.reset(-1L, new byte[32]);
    }

    // ---- what this phone serves ----

    @Test
    public void the_serve_of_one_member_goes_in_a_public_group_only()
    {
        servesOnlyWhenPublic(() -> HelperGroup.sync_group_message_history(Tox.group, RELAY));
    }

    @Test
    public void the_serve_of_every_member_goes_in_a_public_group_only()
    {
        servesOnlyWhenPublic(() -> HelperGroup.sync_group_message_history_to_all_peers(Tox.group));
    }

    @Test
    public void the_resync_of_a_group_connecting_opened_or_back_serves_a_public_group_only()
    {
        // on_group_connected, on_group_self_joined, on_group_chat_foreground, a reconnect, the network back, a gap in
        // the ids, an undelivered message: all schedule this resync, whose first serve is half a second on.
        Tox.privacy = PRIVATE;
        HelperGroup.schedule_group_message_resync(Tox.group);
        sleep(2_500L);
        assertEquals("no history in a private group", 0, Tox.history());
        Tox.privacy = PUBLIC;
        assertTrue("the next serve of the same resync, the group public now", Tox.awaitHistory(8_000L));
    }

    @Test
    public void the_resync_of_media_serves_a_public_group_only()
    {
        final GroupMessage file = new GroupMessage();
        file.group_identifier = group;
        servesOnlyWhenPublic(() -> HelperGroup.request_group_media_resync(file));
    }

    @Test
    public void the_members_reached_again_get_a_keepalive_but_history_in_a_public_group_only()
    {
        servesOnlyWhenPublic(() -> HelperGroup.request_history_sync_from_transport_peers(Tox.group, group));
    }

    @Test
    public void a_privacy_that_cannot_be_read_is_not_public()
    {
        for (final int unreadable : new int[]{-1, -2, -99})
        {
            Tox.privacy = unreadable;
            HelperGroup.sync_group_message_history_to_all_peers(Tox.group);
        }
        Tox.throwOnPrivacy = true;
        HelperGroup.sync_group_message_history_to_all_peers(Tox.group);
        sleep(QUIET_MS);
        assertEquals(0, Tox.history());
        assertFalse(NgcHistoryPrivacy.servesRecent(Tox.group));
        assertFalse(NgcHistoryPrivacy.servesRecent(-1L));
        assertEquals(NgcHistoryPrivacy.UNREADABLE, NgcHistoryPrivacy.stateOf(-1L));
        Tox.throwOnPrivacy = false;
        Tox.privacy = PUBLIC;
        assertTrue(NgcHistoryPrivacy.servesRecent(Tox.group));
    }

    @Test
    public void the_rule_takes_rows_of_a_public_group_and_of_the_open_session_alone()
    {
        assertTrue(NgcHistoryPrivacy.takesRecent(PUBLIC, false));
        assertTrue(NgcHistoryPrivacy.takesRecent(PRIVATE, true));
        assertFalse(NgcHistoryPrivacy.takesRecent(PRIVATE, false));
        assertFalse(NgcHistoryPrivacy.takesRecent(NgcHistoryPrivacy.UNREADABLE, false));
        assertFalse(NgcHistoryPrivacy.isPublic(-99));
    }

    @Test
    public void a_request_that_comes_before_the_group_state_is_answered_with_nothing()
    {
        // A member shook hands with us and asks (the member's own text goes to anyone but its author); toxcore holds no
        // state of the group yet: no name, its default privacy.
        Tox.name = "";
        Tox.privacy = PUBLIC;
        ask(RELAY);
        sleep(QUIET_MS);
        assertEquals("nothing before the state of the group came", 0, Tox.history());
        assertEquals(NgcHistoryPrivacy.UNREADABLE, NgcHistoryPrivacy.stateOf(Tox.group));
        assertFalse(NgcHistoryPrivacy.servesRecent(Tox.group));
        // The state came: the group is private.
        Tox.name = "Family";
        Tox.privacy = PRIVATE;
        ask(RELAY);
        sleep(QUIET_MS);
        assertEquals("nothing in the private group either", 0, Tox.history());
        // A public group whose state came answers the same request.
        Tox.privacy = PUBLIC;
        ask(RELAY);
        assertTrue("a public group with its state serves", Tox.awaitHistory(5_000L));
    }

    @Test
    public void the_serves_by_themselves_wait_for_the_group_state()
    {
        Tox.name = "";
        Tox.privacy = PUBLIC;
        HelperGroup.sync_group_message_history_to_all_peers(Tox.group);
        HelperGroup.sync_group_message_history(Tox.group, RELAY);
        sleep(QUIET_MS);
        assertEquals(0, Tox.history());
        Tox.name = "Family";
        HelperGroup.sync_group_message_history(Tox.group, RELAY);
        assertTrue(Tox.awaitHistory(5_000L));
    }

    @Test
    public void rows_of_history_that_come_before_the_group_state_are_dropped()
    {
        final long ts = System.currentTimeMillis() / 1000L - 1800L;
        Tox.name = "";
        Tox.privacy = PUBLIC;
        handOver(RELAY, MEMBER_KEY, 0x0F000001, ts, "Amina", "Before the state");
        assertTrue(rows(0x0F000001).isEmpty());
        assertFalse(NgcHistoryPrivacy.takesRecent(Tox.group, false));
        final byte[] msgId = bigEndian(0x0F000002);
        final String verdict = NgcSignedHistory.verifiedRowKey(group, msgId, HelperGeneric.hex_to_bytes(MEMBER_KEY));
        assertNotNull(verdict);
        signedCopy(RELAY, msgId, now() - 600L, "Signed before the state");
        assertNull("no verdict before the state", HelperGeneric.get_g_opts(verdict));
        Tox.name = "Family";
        handOver(RELAY, MEMBER_KEY, 0x0F000003, ts, "Amina", "After the state");
        assertEquals(1, rows(0x0F000003).size());
    }

    @Test
    public void a_member_who_joins_and_one_who_asks_go_through_the_rule() throws IOException
    {
        final String privacy = read("NgcHistoryPrivacy.java");
        final int state = privacy.indexOf("static int stateOf(final long groupNumber)");
        assertTrue(state > 0 && privacy.indexOf("!HelperGroup.group_synced(groupNumber)", state) > state);
        final String main = read("MainActivity.java");
        final int join = main.indexOf("static void android_tox_callback_group_peer_join_cb_method(");
        final int packet = main.indexOf("static void android_tox_callback_group_custom_private_packet_cb_method(");
        assertTrue(join > 0 && packet > 0);
        final int joinRule = main.indexOf("if (NgcHistoryPrivacy.servesRecent(group_number))", join);
        assertTrue(joinRule > join && joinRule < main.indexOf("send_ngch_request(temp_group_identifier", join));
        final int askRule = main.indexOf("if (NgcHistoryPrivacy.servesRecent(group_number))", packet);
        assertTrue(askRule > packet && askRule < main.indexOf("NgcHistoryServeLedger.onHistoryRequested(", packet));
        // No serve of the history reads toxcore's privacy by itself any more.
        assertEquals(-1, main.indexOf("int privacy_state = tox_group_get_privacy_state(group_number);"));
    }

    /** A member's 01 01, the request of the last 130 minutes, as toxcore hands it to the app. */
    private static void ask(final long fromPeer)
    {
        final byte[] packet = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 0x01, 0x01};
        MainActivity.android_tox_callback_group_custom_private_packet_cb_method(Tox.group, fromPeer, packet,
                                                                               packet.length);
    }

    // ---- what this phone takes ----

    @Test
    public void a_text_of_history_in_a_private_group_is_dropped_and_kept_in_a_public_one()
    {
        final long ts = System.currentTimeMillis() / 1000L - 1800L;
        Tox.privacy = PRIVATE;
        handOver(RELAY, MEMBER_KEY, 0x0C000001, ts, "Amina", "Private words");
        assertTrue(rows(0x0C000001).isEmpty());
        Tox.privacy = -1;
        handOver(RELAY, MEMBER_KEY, 0x0C000002, ts, "Amina", "Unknown privacy");
        assertTrue(rows(0x0C000002).isEmpty());
        Tox.privacy = PUBLIC;
        handOver(RELAY, MEMBER_KEY, 0x0C000003, ts, "Amina", "Public words");
        assertEquals(1, rows(0x0C000003).size());
    }

    @Test
    public void the_server_of_our_open_session_serves_a_private_group_made_visible()
    {
        // Rule 14: a private group whose founder made it Visible is served to a new member, in its session.
        Tox.privacy = PRIVATE;
        NewMemberHistoryClient.awaitAnswer(group, SERVER_KEY, new NewMemberHistory.Request(
                41, now() - NewMemberHistory.WINDOW_SECONDS, 0L, NewMemberHistory.MOST_ROWS, 0), 1_000L);
        assertTrue(NewMemberHistoryClient.answerCame(group, SERVER_KEY, NewMemberHistory.answer(
                41, NewMemberHistory.VERDICT_SERVING, now() - NewMemberHistory.WINDOW_SECONDS, 2, 100L), 1_200L));
        final long twoDaysAgo = now() - 2 * 86_400L;
        handOver(SERVER, MEMBER_KEY, 0x0D000001, twoDaysAgo, "Amina", "From the session");
        assertEquals(1, rows(0x0D000001).size());
        // Another member's row is no row of the session: dropped in the private group.
        handOver(RELAY, MEMBER_KEY, 0x0D000002, now() - 600L, "Amina", "From a relay");
        assertTrue(rows(0x0D000002).isEmpty());
    }

    @Test
    public void a_signed_copy_in_a_private_group_proves_nothing()
    {
        final long ts = now() - 600L;
        final byte[] msgId = bigEndian(0x0E000001);
        final String verdict = NgcSignedHistory.verifiedRowKey(group, msgId, HelperGeneric.hex_to_bytes(MEMBER_KEY));
        assertNotNull(verdict);
        Tox.privacy = PRIVATE;
        signedCopy(RELAY, msgId, ts, "Signed words");
        assertNull("no verdict in a private group", HelperGeneric.get_g_opts(verdict));
        Tox.privacy = PUBLIC;
        signedCopy(RELAY, msgId, ts, "Signed words");
        assertNotNull("the verdict in a public group", HelperGeneric.get_g_opts(verdict));
    }

    @Test
    public void the_file_of_history_asks_the_same_rule_before_anything_is_written() throws IOException
    {
        // A file of history (01 03) is written to the encrypted file system, which a unit test has not: the receive
        // path asks the rule right after it knows whether the row is one of the session, before the file is kept.
        final String helper = read("HelperGroup.java");
        final int start = helper.indexOf("static void handle_incoming_sync_group_file(");
        final int end = helper.indexOf("private static boolean group_file_add_from_sync(", start);
        assertTrue(start > 0 && end > start);
        final String file = helper.substring(start, end);
        final int session = file.indexOf("final boolean new_member_row = new_member_window == NewMemberHistory.ACCEPT_SESSION;");
        final int rule = file.indexOf("if (!NgcHistoryPrivacy.takesRecent(group_number, new_member_row))");
        final int kept = file.indexOf("group_file_add_from_sync(");
        assertTrue(session > 0 && rule > session && kept > rule);
    }

    @Test
    public void only_the_gated_serve_and_the_session_send_rows_of_history() throws IOException
    {
        // Every 01 02 and 01 03 this phone sends goes out of sync_group_message_history (the 130 minutes, behind the
        // rule), of NewMemberHistoryServer (a new member's session, section 3) or of serve_private_catch_up (the long
        // catch-up of a private group, docs/NETWORK.md rule 74, behind a rule of its own).
        int senders = 0;
        for (final File f : sources())
        {
            final String code = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            final int calls = count(code, "send_ngch_syncmsg(") + count(code, "send_ngch_syncfile(");
            if (calls == 0)
            {
                continue;
            }
            final String name = f.getName();
            assertTrue(name, name.equals("HelperGroup.java") || name.equals("NewMemberHistoryServer.java")
                             || name.equals("HelperFiletransfer.java"));
            senders += calls;
        }
        // HelperGroup: the two calls of the 130 minutes, the one of the long part (docs/NETWORK.md C6 rule 36), the one
        // of a private group's catch-up (rule 74) and the two definitions; the server's two; a comment of
        // HelperFiletransfer.
        assertEquals(9, senders);
        final String helper = read("HelperGroup.java");
        final int serve = helper.indexOf(
                "static void sync_group_message_history(final long group_number, final long peer_id,");
        assertTrue(serve > 0);
        final int gate = helper.indexOf("if (!NgcHistoryPrivacy.servesRecent(group_number))", serve);
        final int first = helper.indexOf("NgcHistoryRequestPolicy.allowRequest(", serve);
        assertTrue("the rule comes first, before the cooldown is spent", gate > serve && gate < first);
        // A private group's serve: the long form in a private group, to a member seen and not banned, before its 30
        // minutes are spent.
        final int privateServe = helper.indexOf(
                "static void serve_private_catch_up(final long group_number, final long peer_id, final long since)");
        assertTrue(privateServe > 0);
        final int privateGate = helper.indexOf("if (since < 0L || !NgcHistoryPrivacy.isPrivate(group_number))",
                                               privateServe);
        final int seenGate = helper.indexOf("GroupModeration.banned(group_identifier, peer_pubkey)", privateServe);
        final int spent = helper.indexOf("NgcHistoryRequestPolicy.allowLongPart(", privateServe);
        assertTrue("its rule comes first, before its 30 minutes are spent",
                   privateGate > privateServe && privateGate < seenGate && seenGate < spent);
    }

    // ---- the paths ----

    /** A path serves nothing in a private group, then serves the same group made public. */
    private void servesOnlyWhenPublic(final Runnable path)
    {
        Tox.privacy = PRIVATE;
        path.run();
        sleep(QUIET_MS);
        assertEquals("no history in a private group", 0, Tox.history());
        Tox.privacy = PUBLIC;
        path.run();
        assertTrue("the same path serves a public group", Tox.awaitHistory(5_000L));
    }

    private GroupMessage firstHand(final int msgId, final String text, final long sentMs)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = MEMBER_KEY;
        m.tox_group_peername = "Amina";
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.was_synced = false;
        m.message_id_tox = String.format(Locale.ROOT, "%08x", msgId);
        m.text = text;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = sentMs;
        return m;
    }

    /**
     * A text of the history, unsigned (0x01 0x02), as HelperGroup.send_ngch_syncmsg puts it together.
     * GroupLongCatchUpRequestTest hands one over too.
     */
    static void handOver(final long fromPeer, final String authorKey, final int msgId, final long tsSeconds,
                         final String name, final String text)
    {
        final byte[] body = text.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[73 + body.length];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35}, 0, packet, 0, 6);
        packet[6] = 0x01;
        packet[7] = 0x02;
        System.arraycopy(bigEndian(msgId), 0, packet, 8, 4);
        System.arraycopy(HelperGeneric.hex_to_bytes(authorKey), 0, packet, 12, 32);
        System.arraycopy(bigEndian((int) tsSeconds), 0, packet, 44, 4);
        final byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(nameBytes, 0, packet, 48, Math.min(25, nameBytes.length));
        System.arraycopy(body, 0, packet, 73, body.length);
        HelperGroup.handle_incoming_sync_group_message(Tox.group, fromPeer, packet, packet.length);
    }

    /** The member's signed copy of a text (0x02 0x02), signed with the key the group learned for the member. */
    private static void signedCopy(final long fromPeer, final byte[] msgId, final long tsSeconds, final String text)
    {
        final byte[] packet = NgcHistSigParser.buildSignedText(msgId, HelperGeneric.hex_to_bytes(MEMBER_KEY), tsSeconds,
                                                               new byte[NgcHistSigParser.PEERNAME_SIZE],
                                                               text.getBytes(StandardCharsets.UTF_8), GOOD_SIGNATURE);
        assertNotNull(packet);
        NgcSignedHistory.handleIncomingSignedText(Tox.group, fromPeer, packet, packet.length);
    }

    private List<GroupMessage> rows(final int msgId)
    {
        final String id = String.format(Locale.ROOT, "%08x", msgId);
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (id.equals(row.message_id_tox))
            {
                out.add(row);
            }
        }
        return out;
    }

    // ---- values ----

    private static long now()
    {
        return System.currentTimeMillis() / 1000L;
    }

    private static void sleep(final long ms)
    {
        try
        {
            Thread.sleep(ms);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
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

    private static byte[] bigEndian(final int v)
    {
        return new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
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

    private static File[] sources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File dir = new File(root + "src/main/java/com/zoffcc/applications/trifa/");
            if (dir.isDirectory())
            {
                final File[] files = dir.listFiles((d, name) -> name.endsWith(".java"));
                assertNotNull(files);
                return files;
            }
        }
        throw new AssertionError("the sources of the app are not here");
    }

    private static String read(final String name) throws IOException
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new IOException("not found: " + name);
    }

    // ---- toxcore ----

    /** toxcore, as far as the serve and the receive paths ask it: one group, its privacy, its members, what goes out. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static volatile long group = -1L;
        static volatile int privacy = PRIVATE;
        static volatile boolean throwOnPrivacy = false;
        /** The group's name: empty while toxcore has no shared state of the group (it holds its defaults then). */
        static volatile String name = "Family";
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> KEYS = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
        /** Members listed but not online: GroupLongCatchUpRequestTest has one. */
        private static final Set<Long> OFFLINE = ConcurrentHashMap.newKeySet();
        /** The rows of history that went out: 01 02 and 01 03, by packet. */
        private static final List<byte[]> HISTORY = new CopyOnWriteArrayList<>();
        /** Every packet that went to a member alone, with that member: GroupLongCatchUpServeTest reads them. */
        private static final List<Object[]> SENT = new CopyOnWriteArrayList<>();
        /** Runs once, as the next packet to a member alone goes: GroupLongCatchUpRequestTest answers with it. */
        static volatile Runnable onNextSent;

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            chatId = id.clone();
            privacy = PRIVATE;
            throwOnPrivacy = false;
            name = "Family";
            KEYS.clear();
            NAMES.clear();
            OFFLINE.clear();
            HISTORY.clear();
            SENT.clear();
            onNextSent = null;
        }

        static void member(final long peer, final String publicKey, final String name)
        {
            KEYS.put(peer, publicKey);
            NAMES.put(peer, name);
        }

        /** A member listed whose connection toxcore does not have. */
        static void offline(final long peer)
        {
            OFFLINE.add(peer);
        }

        /** A member listed whose connection toxcore has again. */
        static void online(final long peer)
        {
            OFFLINE.remove(peer);
        }

        static int history()
        {
            return HISTORY.size();
        }

        /** The packets that went to {@code peer} alone, in order. */
        static List<byte[]> packetsTo(final long peer)
        {
            final List<byte[]> out = new ArrayList<>();
            for (final Object[] sent : SENT)
            {
                if ((Long) sent[0] == peer)
                {
                    out.add((byte[]) sent[1]);
                }
            }
            return out;
        }

        static boolean awaitHistory(final long ms)
        {
            final long until = System.currentTimeMillis() + ms;
            while (HISTORY.isEmpty() && System.currentTimeMillis() < until)
            {
                sleep(25L);
            }
            return !HISTORY.isEmpty();
        }

        @Implementation
        protected static int tox_group_get_privacy_state(final long group_number)
        {
            if (throwOnPrivacy)
            {
                throw new IllegalStateException("toxcore is gone");
            }
            return group_number == group ? privacy : -1;
        }

        @Implementation
        protected static String tox_group_get_name(final long group_number)
        {
            return group_number == group ? name : null;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return group_number == group ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return group_number == group ? SELF_KEY : "-1";
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (group_number != group)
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
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (group_number != group)
            {
                return null;
            }
            return peer_id == SELF ? SELF_KEY : KEYS.get(peer_id);
        }

        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key)
        {
            for (final Map.Entry<Long, String> member : KEYS.entrySet())
            {
                if (group_number == group && member.getValue().equalsIgnoreCase(peer_public_key))
                {
                    return member.getKey();
                }
            }
            return -1L;
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return group_number == group ? KEYS.size() : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (group_number != group)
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

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            // Everyone online over UDP, but those set offline.
            return (group_number == group && KEYS.containsKey(peer_id) && !OFFLINE.contains(peer_id))
                   ? ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value : 0;
        }

        @Implementation
        protected static String tox_group_peer_get_name(final long group_number, final long peer_id)
        {
            return group_number == group ? NAMES.get(peer_id) : null;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            // TOX_GROUP_ROLE_USER
            return (group_number == group && KEYS.containsKey(peer_id)) ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id,
                                                                  final int lossless, final byte[] data,
                                                                  final int data_length)
        {
            if (group_number == group && data_length >= 8 && data[6] == 0x01 && (data[7] == 0x02 || data[7] == 0x03))
            {
                HISTORY.add(Arrays.copyOf(data, data_length));
            }
            if (group_number == group)
            {
                SENT.add(new Object[]{peer_id, Arrays.copyOf(data, data_length)});
                final Runnable then = onNextSent;
                onNextSent = null;
                if (then != null)
                {
                    then.run();
                }
            }
            return 1;
        }

        @Implementation
        protected static int khandaq_ed25519_verify(final byte[] message, final int messageLength,
                                                    final byte[] signature, final byte[] publicKey)
        {
            return Arrays.equals(signature, GOOD_SIGNATURE) && Arrays.equals(publicKey, MEMBER_HSK) ? 0 : -1;
        }
    }
}
