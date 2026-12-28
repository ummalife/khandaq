package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NETWORK.md rule 74): the long catch-up of a private group through the app's own paths, its database
 * included (InMemoryOrma), with toxcore the stand-in GroupHistoryPrivacyTest.Tox and the client's thread and clock
 * those of the test. A member back after more than 60 s asks two members online whose history-signing key it knows
 * with the long form, from its newest row less 5 minutes; a member it saw there serves it the signed rows it missed, up
 * to now; it takes them from a member it asked while the catch-up is open. Case by case, the rules are those of the
 * shared vectors (ngc_histsync_vectors.py, private-*).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupPrivateCatchUpTest
{
    private static final long UNKNOWN = 5L;
    private static final long FIRST = 6L;
    private static final long SECOND = 7L;
    private static final long THIRD = 8L;
    /** Its key known, not online. */
    private static final long AWAY = 9L;
    private static final String UNKNOWN_KEY = key("A5");
    private static final String FIRST_KEY = key("B6");
    private static final String SECOND_KEY = key("C7");
    private static final String THIRD_KEY = key("D8");
    private static final String AWAY_KEY = key("E9");
    /** The history-signing key and the signature the stand-in toxcore verifies (GroupHistoryPrivacyTest). */
    private static final byte[] FIRST_HSK = filled(32, 0x7A);
    private static final byte[] GOOD_SIGNATURE = filled(64, 0x5A);
    private static final int PRIVATE = 1;
    private static final long SECOND_MS = 1_000L;
    private static final long MINUTE_MS = 60L * SECOND_MS;
    private static final long HOUR_MS = 60L * MINUTE_MS;
    private static final long DAY_MS = 24L * HOUR_MS;
    /** How long a packet that should not come is waited for: a packet of the history waits 50 to 100 ms. */
    private static final long QUIET_MS = 1_500L;
    /**
     * At most how long the packets that should come are waited for; the wait ends once they are all there. KHANDAQ
     * (28.12.2026): Robolectric runs every SQLite call of the JVM on one thread under one lock, and on a busy machine
     * one read of a serve of the history waited there more than 11 s, longer than its test waited.
     */
    private static final long WAIT_MS = 60_000L;

    private static final int RECENT = 0x0A000001;
    private static final int THREE_HOURS = 0x0A000003;
    private static final int UNSIGNED = 0x0A000004;
    private static final int PAST_A_DAY = 0x0A00001E;
    /** The text a member asked serves this device, 3 hours old. */
    private static final int MISSED = 0x0A000033;
    /** A text whose 02 02 comes from a member asked, and its 01 02 from one not asked. */
    private static final int HALF_ASKED = 0x0A000034;
    /**
     * KHANDAQ (GRP-28): the first member's files this device got live, by the first four bytes of their ids: of one
     * packet, its author's signature kept; of one packet, none kept; in chunks, its author's signature kept.
     */
    private static final int ONE_PACKET_FILE = 0x0F000001;
    private static final int UNSIGNED_FILE = 0x0F000002;
    private static final int CHUNKED_FILE = 0x0F000003;

    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private String group;
    private boolean wasStarted;
    /** The client's thread and clock; what it reads of toxcore and the database is the app's. */
    private NgcHistoryCatchUpTest.Phone phone;
    /** The phone's clock as the test began, a whole second. */
    private long now;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        NgcHistorySyncBudget.resetAllForTest();
        NgcHistoryServeLedger.reset();
        NgcHistoryRequestPolicy.resetAllForTest();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x7E);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(900L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PRIVATE;
        GroupHistoryPrivacyTest.Tox.member(UNKNOWN, UNKNOWN_KEY, "Unknown");
        GroupHistoryPrivacyTest.Tox.member(FIRST, FIRST_KEY, "First");
        GroupHistoryPrivacyTest.Tox.member(SECOND, SECOND_KEY, "Second");
        GroupHistoryPrivacyTest.Tox.member(AWAY, AWAY_KEY, "Away");
        GroupHistoryPrivacyTest.Tox.offline(AWAY);
        GroupHistoryPrivacyTest.Tox.member(THIRD, THIRD_KEY, "Third");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Family";
        db.insertIntoGroupDB(g);
        // Their history-signing keys, learned live; not the first member's.
        final long learned = System.currentTimeMillis();
        for (final String member : new String[]{FIRST_KEY, SECOND_KEY, THIRD_KEY, AWAY_KEY})
        {
            final byte[] hsk = FIRST_KEY.equals(member) ? FIRST_HSK : filled(32, member.charAt(0));
            HelperGeneric.set_g_opts(NgcHskDirectory.rowKey(group, member),
                                     NgcHskDirectory.encode(new NgcHskDirectory.Record(hsk, learned - 2L * DAY_MS,
                                                                                       learned - MINUTE_MS)));
        }

        now = System.currentTimeMillis() / 1000L * 1000L;
        phone = new NgcHistoryCatchUpTest.Phone();
        phone.nowMs = now;
        NgcHistoryCatchUpClient.useForTest(device(phone));
    }

    @After
    public void tearDown()
    {
        NgcHistoryCatchUpClient.useForTest(null);
        GroupModeration.use(null);
        NgcHistoryRequestPolicy.resetAllForTest();
        TrifaToxService.is_tox_started = wasStarted;
        TrifaToxService.orma = null;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
    }

    // ---- what this device serves ----

    @Test
    public void a_member_seen_gets_the_signed_rows_up_to_now_for_the_long_form() throws Exception
    {
        serverRows();
        seen(SECOND_KEY, now - 2L * DAY_MS);
        askedBy(SECOND, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals(Arrays.asList("02 02 " + id(RECENT), "01 02 " + id(RECENT),
                                   "02 02 " + id(THREE_HOURS), "01 02 " + id(THREE_HOURS)),
                     served(SECOND, 4));
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): each file goes as its signed record alone,
     * in its place among the texts, newest first, never as its 01 03, a file of one packet too; one whose record would
     * go unsigned goes not at all.
     */
    @Test
    public void a_member_seen_gets_the_signed_records_of_the_files_in_their_places_and_never_their_bytes()
            throws Exception
    {
        serverRows();
        db.insertIntoGroupMessage(file(ONE_PACKET_FILE, HOUR_MS, 1_000L, true));
        db.insertIntoGroupMessage(file(UNSIGNED_FILE, 90L * MINUTE_MS, 1_000L, false));
        db.insertIntoGroupMessage(file(CHUNKED_FILE, 2L * HOUR_MS, 400_000L, true));
        seen(SECOND_KEY, now - 2L * DAY_MS);
        askedBy(SECOND, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals(Arrays.asList("02 02 " + id(RECENT), "01 02 " + id(RECENT),
                                   "02 53 " + id(ONE_PACKET_FILE), "02 53 " + id(CHUNKED_FILE),
                                   "02 02 " + id(THREE_HOURS), "01 02 " + id(THREE_HOURS)),
                     served(SECOND, 6));
    }

    /** KHANDAQ (GRP-28, section 12 rule 4): nor a file written before the member that serves first saw the asker. */
    @Test
    public void only_the_files_written_after_the_first_sight_of_the_asker_go() throws Exception
    {
        serverRows();
        db.insertIntoGroupMessage(file(ONE_PACKET_FILE, HOUR_MS, 1_000L, true));
        db.insertIntoGroupMessage(file(CHUNKED_FILE, 2L * HOUR_MS, 400_000L, true));
        seen(SECOND_KEY, now - 90L * MINUTE_MS);
        askedBy(SECOND, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals(Arrays.asList("02 02 " + id(RECENT), "01 02 " + id(RECENT), "02 53 " + id(ONE_PACKET_FILE)),
                     served(SECOND, 3));
    }

    @Test
    public void the_8_bytes_get_nothing() throws Exception
    {
        serverRows();
        seen(SECOND_KEY, now - 2L * DAY_MS);
        askedBy(SECOND, Arrays.copyOf(NgcHistoryCatchUp.longRequest(0L), NgcHistoryCatchUp.PLAIN_REQUEST_LENGTH));
        assertEquals(Collections.emptyList(), served(SECOND, 0));
    }

    @Test
    public void a_member_never_seen_or_banned_gets_nothing() throws Exception
    {
        serverRows();
        seen(SECOND_KEY, 0L);
        askedBy(SECOND, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals(Collections.emptyList(), served(SECOND, 0));

        seen(THIRD_KEY, now - 2L * DAY_MS);
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.now = now;
        GroupModerationAdmitsTest.hold(world, group, GroupModerationRules.Entry.ban(
                GroupContactPackets.fromHex(THIRD_KEY, GroupModerationRules.KEY_SIZE), (now - HOUR_MS) / 1000L));
        askedBy(THIRD, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals(Collections.emptyList(), served(THIRD, 0));
    }

    @Test
    public void one_serve_in_30_minutes_and_none_while_the_privacy_cannot_be_read() throws Exception
    {
        serverRows();
        seen(SECOND_KEY, now - 2L * DAY_MS);
        askedBy(SECOND, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals(4, served(SECOND, 4).size());
        askedBy(SECOND, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals("the same member again within 30 minutes", 4, served(SECOND, 4).size());

        seen(THIRD_KEY, now - 2L * DAY_MS);
        GroupHistoryPrivacyTest.Tox.throwOnPrivacy = true;
        askedBy(THIRD, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        assertEquals(Collections.emptyList(), served(THIRD, 0));
    }

    /**
     * docs/GROUP-MODERATION.md section 6 and rule 37: an entry takes effect when it is taken, in the middle of a serve
     * too. The serve chooses its rows first and asks of each again as it goes, as the long part of a public group does:
     * a ban of the first member taken as its first text goes, dated before its row that follows, stops that row. What
     * went stays, and the texts of another member go.
     */
    @Test
    public void a_ban_taken_during_the_serve_stops_the_rows_of_its_member_that_follow() throws Exception
    {
        final int others = 0x0A000035;
        final int othersOlder = 0x0A000036;
        serverRows();
        db.insertIntoGroupMessage(text(others, THIRD_KEY, 2L * HOUR_MS, true));
        db.insertIntoGroupMessage(text(othersOlder, THIRD_KEY, 5L * HOUR_MS, true));
        seen(SECOND_KEY, now - 2L * DAY_MS);
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.now = now;
        // Nothing is held as the serve chooses its rows.
        GroupModerationAdmitsTest.hold(world, group);
        takenAs(SECOND, "01 02 " + id(RECENT), world, GroupModerationRules.Entry.ban(
                GroupContactPackets.fromHex(FIRST_KEY, GroupModerationRules.KEY_SIZE), (now - 5L * HOUR_MS) / 1000L));
        askedBy(SECOND, NgcHistoryCatchUp.longRequest(now / 1000L - DAY_MS / 1000L));
        // Without a check as each row goes, the first member's THREE_HOURS goes after the ban too.
        assertEquals(Arrays.asList("02 02 " + id(RECENT), "01 02 " + id(RECENT),
                                   "02 02 " + id(others), "01 02 " + id(others),
                                   "02 02 " + id(othersOlder), "01 02 " + id(othersOlder)),
                     served(SECOND, 6));
    }

    // ---- whom this device serves: its first sight of a member ----

    @Test
    public void a_kick_a_removal_by_this_device_or_a_ban_forgets_the_first_sight_and_a_quit_does_not()
    {
        final long twoDaysAgo = now - 2L * DAY_MS;
        // private-sight-quit: a quit forgets nothing, and the next sight is not the first.
        seen(SECOND_KEY, twoDaysAgo);
        HelperGroup.remove_group_peer_from_db_on_exit(GroupHistoryPrivacyTest.Tox.group, group, SECOND_KEY,
                                                      ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_QUIT.value,
                                                      false);
        joins(SECOND, SECOND_KEY);
        assertEquals(Long.valueOf(twoDaysAgo), firstSeen(SECOND_KEY));

        // private-sight-kick: toxcore's kick naming the key forgets it; the next sight is the first.
        MainActivity.android_tox_callback_group_moderation_cb_method(
                GroupHistoryPrivacyTest.Tox.group, FIRST, SECOND, ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_KICK.value);
        assertEquals(Long.valueOf(0L), firstSeen(SECOND_KEY));
        final long kicked = System.currentTimeMillis();
        joins(SECOND, SECOND_KEY);
        assertTrue(firstSeen(SECOND_KEY) >= kicked);

        // private-sight-removed: a removal by this device, which toxcore reports by no event, takes its row.
        seen(THIRD_KEY, twoDaysAgo);
        HelperGroup.forget_group_member_we_removed(group, THIRD_KEY);
        assertNull(firstSeen(THIRD_KEY));
        final long removed = System.currentTimeMillis();
        joins(THIRD, THIRD_KEY);
        assertTrue(firstSeen(THIRD_KEY) >= removed);

        // private-sight-ban: a ban that comes to hold, whatever way it came (GroupModerationTest: its platform is
        // told), forgets it; an unban gives nothing back, and the next sight is the first.
        seen(FIRST_KEY, twoDaysAgo);
        new GroupModeration.AppPlatform().banHeld(group, FIRST_KEY.toLowerCase(Locale.ROOT));
        assertEquals(Long.valueOf(0L), firstSeen(FIRST_KEY));
        final long banned = System.currentTimeMillis();
        joins(FIRST, FIRST_KEY);
        assertTrue(firstSeen(FIRST_KEY) >= banned);

        // private-sight-never: a key never seen online has none.
        assertNull(firstSeen(AWAY_KEY));
    }

    // ---- what this device asks ----

    @Test
    public void a_client_asks_from_its_newest_row_as_the_private_since_cases_say()
    {
        assertPrivateSince("private-since-no-rows", "none");
        assertPrivateSince("private-since-60-s", "none", text(0x0C000001, THIRD_KEY, 60L * SECOND_MS, false));
        assertPrivateSince("private-since-61-s", "since now - 361", text(0x0C000002, THIRD_KEY, 61L * SECOND_MS, false),
                           text(0x0C000003, THIRD_KEY, 5L * HOUR_MS, false));
        assertPrivateSince("private-since-130-minutes", "since now - 8100",
                           text(0x0C000004, THIRD_KEY, 130L * MINUTE_MS, false));
        assertPrivateSince("private-since-a-day", "since now - 86400",
                           text(0x0C000005, THIRD_KEY, 30L * HOUR_MS, false));
        final GroupMessage system = text(0x0C000006, THIRD_KEY, 30L * SECOND_MS, false);
        system.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        assertPrivateSince("private-since-system", "since now - 18300", system,
                           text(0x0C000007, THIRD_KEY, 5L * HOUR_MS, false));
        final GroupMessage privately = text(0x0C000008, THIRD_KEY, 30L * SECOND_MS, false);
        privately.private_message = 1;
        final GroupMessage file = text(0x0C000009, THIRD_KEY, 5L * HOUR_MS, false);
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.direction = 1;
        assertPrivateSince("private-since-private", "since now - 18300", privately, file);
    }

    @Test
    public void a_member_who_joins_a_private_group_is_a_moment_of_its_catch_up()
    {
        assertInOrder(bare(body(read("src/main/java/com/zoffcc/applications/trifa/MainActivity.java"),
                                "static void android_tox_callback_group_peer_join_cb_method(")),
                      "if(NgcHistoryPrivacy.servesRecent(group_number)){",
                      "elseif(NgcHistoryPrivacy.isPrivate(group_number)){"
                      + "NgcHistoryCatchUpClient.requested(temp_group_identifier);}");
    }

    @Test
    public void back_after_more_than_60_s_it_asks_two_members_it_knows_with_the_long_form()
    {
        db.insertIntoGroupMessage(text(0x0B000001, THIRD_KEY, 61L * SECOND_MS, false));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
        final byte[] asked = NgcHistoryCatchUp.longRequest((now - 61L * SECOND_MS) / 1000L - 5L * 60L);
        assertEquals(1, longRequests(FIRST));
        assertEquals(1, longRequests(SECOND));
        assertArrayEquals(asked, lastLongRequest(FIRST));
        assertArrayEquals(asked, lastLongRequest(SECOND));
        assertEquals(0, longRequests(THIRD) + longRequests(UNKNOWN) + longRequests(AWAY));
    }

    @Test
    public void a_newest_row_60_s_old_asks_nothing()
    {
        db.insertIntoGroupMessage(text(0x0B000002, THIRD_KEY, 60L * SECOND_MS, false));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        phone.runUntil(now + 5L * MINUTE_MS);
        assertEquals(0, longRequests(FIRST) + longRequests(SECOND) + longRequests(THIRD) + longRequests(UNKNOWN));
    }

    // ---- what this device takes ----

    @Test
    public void a_signed_row_from_a_member_it_asked_is_taken_and_ends_the_catch_up()
    {
        askFirstAndSecond();
        phone.runUntil(phone.nowMs + 30L * SECOND_MS);
        servedBy(FIRST, MISSED, (now - 3L * HOUR_MS) / 1000L, "What you missed");
        assertEquals(1, rows(MISSED).size());
        // The first row taken answers: no next pair a minute on.
        phone.runUntil(phone.nowMs + 2L * NgcHistoryCatchUp.ASK_WAIT_MS);
        assertEquals(0, longRequests(THIRD));
        assertEquals(Collections.singletonList("answered"), phone.ended);
    }

    @Test
    public void a_row_from_a_member_it_did_not_ask_or_after_its_60_s_is_dropped()
    {
        askFirstAndSecond();
        servedBy(UNKNOWN, MISSED, (now - 3L * HOUR_MS) / 1000L, "Not asked");
        assertTrue(rows(MISSED).isEmpty());
        // Its 02 02 verified from a member asked does not let its 01 02 in from one not asked.
        signedCopyBy(FIRST, HALF_ASKED, (now - 3L * HOUR_MS) / 1000L, "Half asked");
        rowBy(UNKNOWN, HALF_ASKED, (now - 3L * HOUR_MS) / 1000L, "Half asked");
        assertTrue(rows(HALF_ASKED).isEmpty());
        phone.runUntil(phone.nowMs + NgcHistoryCatchUp.ASK_WAIT_MS + SECOND_MS);
        servedBy(SECOND, MISSED, (now - 3L * HOUR_MS) / 1000L, "Too late");
        assertTrue(rows(MISSED).isEmpty());
    }

    // ---- the paths ----

    /**
     * The client's device: its thread, its clock and the ends it tells are the phone's; everything else, by name, the
     * app's, so that what the code reads of toxcore and the database is what the app reads.
     */
    private static NgcHistoryCatchUpClient.Device device(final NgcHistoryCatchUpTest.Phone phone)
    {
        final NgcHistoryCatchUpClient.Device app = NgcHistoryCatchUpClient.APP;
        return (NgcHistoryCatchUpClient.Device) Proxy.newProxyInstance(
                NgcHistoryCatchUpClient.Device.class.getClassLoader(),
                new Class<?>[]{NgcHistoryCatchUpClient.Device.class}, (proxy, method, args) -> {
                    final String name = method.getName();
                    final Object to = ("nowMs".equals(name) || "schedule".equals(name) || "ended".equals(name))
                                      ? phone : app;
                    try
                    {
                        return method.invoke(to, args);
                    }
                    catch (InvocationTargetException e)
                    {
                        throw e.getCause();
                    }
                });
    }

    /** The newest row here 5 hours old; the request goes and the client looks: the first two get the long form. */
    private void askFirstAndSecond()
    {
        db.insertIntoGroupMessage(text(0x0B000003, THIRD_KEY, 5L * HOUR_MS, false));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
    }

    /** The rows this device serves from: the first member's texts it got live, signed or not. */
    private void serverRows()
    {
        db.insertIntoGroupMessage(text(RECENT, FIRST_KEY, 10L * MINUTE_MS, true));
        db.insertIntoGroupMessage(text(THREE_HOURS, FIRST_KEY, 3L * HOUR_MS, true));
        db.insertIntoGroupMessage(text(UNSIGNED, FIRST_KEY, 4L * HOUR_MS, false));
        db.insertIntoGroupMessage(text(PAST_A_DAY, FIRST_KEY, 30L * HOUR_MS, true));
    }

    /**
     * These entries taken as the packet {@code said} goes to {@code member}, as {@link #history} names it: on the
     * serve's thread, before it asks of the next row.
     */
    private void takenAs(final long member, final String said, final GroupModerationTest.World world,
                         final GroupModerationRules.Entry... entries)
    {
        GroupHistoryPrivacyTest.Tox.onNextSent = new Runnable()
        {
            /** How many packets of the history had gone to the member at the last packet. */
            private int named = 0;

            @Override
            public void run()
            {
                final List<String> h = history(member);
                final boolean it = h.size() > named && said.equals(h.get(h.size() - 1));
                named = h.size();
                if (it)
                {
                    GroupModerationAdmitsTest.hold(world, group, entries);
                }
                else
                {
                    GroupHistoryPrivacyTest.Tox.onNextSent = this;
                }
            }
        };
    }

    /** A member's request for the history, as toxcore hands it to the app. */
    private static void askedBy(final long member, final byte[] request)
    {
        MainActivity.android_tox_callback_group_custom_private_packet_cb_method(GroupHistoryPrivacyTest.Tox.group,
                                                                                member, request, request.length);
    }

    /** A member serves a text of the first member's: its 02 02, signed with the key learned here, then its 01 02. */
    private static void servedBy(final long member, final int msgId, final long tsSeconds, final String words)
    {
        signedCopyBy(member, msgId, tsSeconds, words);
        rowBy(member, msgId, tsSeconds, words);
    }

    /** The 02 02 of a text of the first member's from a member, signed with the key learned here. */
    private static void signedCopyBy(final long member, final int msgId, final long tsSeconds, final String words)
    {
        final byte[] signed = NgcHistSigParser.buildSignedText(bigEndian(msgId), HelperGeneric.hex_to_bytes(FIRST_KEY),
                                                               tsSeconds, new byte[NgcHistSigParser.PEERNAME_SIZE],
                                                               words.getBytes(StandardCharsets.UTF_8), GOOD_SIGNATURE);
        assertNotNull(signed);
        NgcSignedHistory.handleIncomingSignedText(GroupHistoryPrivacyTest.Tox.group, member, signed, signed.length);
    }

    /** The 01 02 of a text of the first member's from a member. */
    private static void rowBy(final long member, final int msgId, final long tsSeconds, final String words)
    {
        final byte[] body = words.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[73 + body.length];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35}, 0, packet, 0, 6);
        packet[6] = 0x01;
        packet[7] = 0x02;
        System.arraycopy(bigEndian(msgId), 0, packet, 8, 4);
        System.arraycopy(HelperGeneric.hex_to_bytes(FIRST_KEY), 0, packet, 12, 32);
        System.arraycopy(bigEndian((int) tsSeconds), 0, packet, 44, 4);
        final byte[] name = "First".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, packet, 48, name.length);
        System.arraycopy(body, 0, packet, 73, body.length);
        HelperGroup.handle_incoming_sync_group_message(GroupHistoryPrivacyTest.Tox.group, member, packet,
                                                       packet.length);
    }

    /** As the case writes it: the since of the long request from the newest row of the database it holds. */
    private void assertPrivateSince(final String name, final String want, final GroupMessage... rows)
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        for (final GroupMessage m : rows)
        {
            db.insertIntoGroupMessage(m);
        }
        final long since = NgcHistoryCatchUp.privateSince(NgcHistoryCatchUpClient.APP.newestMs(group), now);
        assertEquals(name, want, (since == NgcHistoryCatchUp.PLAIN) ? "none" : "since now - " + (now / 1000L - since));
    }

    /** The member comes online in the group, as toxcore's join writes it. */
    private void joins(final long member, final String key)
    {
        HelperGroup.record_group_peer_on_join(GroupHistoryPrivacyTest.Tox.group, group, member, key,
                                              ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value);
    }

    /** When this device first saw the member in the group, as its row says it; null for no row. */
    private Long firstSeen(final String member)
    {
        final GroupPeerDB row = HelperGroup.lookup_group_peer_by_pubkey(group, member);
        return (row == null) ? null : row.first_join_timestamp;
    }

    /** When this device first saw the member in the group, 0 for never. */
    private void seen(final String member, final long firstSeenMs)
    {
        final GroupPeerDB p = new GroupPeerDB();
        p.group_identifier = group;
        p.tox_group_peer_pubkey = member;
        p.peer_name = "Member";
        p.first_join_timestamp = firstSeenMs;
        db.insertIntoGroupPeerDB(p);
    }

    /** The long requests (01 01 of 16 bytes) that went to the member. */
    private static int longRequests(final long member)
    {
        int n = 0;
        for (final byte[] p : GroupHistoryPrivacyTest.Tox.packetsTo(member))
        {
            n += (p.length == NgcHistoryCatchUp.LONG_REQUEST_LENGTH && p[6] == 0x01 && p[7] == 0x01) ? 1 : 0;
        }
        return n;
    }

    private static byte[] lastLongRequest(final long member)
    {
        byte[] last = null;
        for (final byte[] p : GroupHistoryPrivacyTest.Tox.packetsTo(member))
        {
            if (p.length == NgcHistoryCatchUp.LONG_REQUEST_LENGTH && p[6] == 0x01 && p[7] == 0x01)
            {
                last = p;
            }
        }
        return last;
    }

    /**
     * What went to the member of the history, once there is as much as expected and a while longer for any that should
     * not have gone: a 01 02 and a 02 02 by the message id of their text, a 02 53 by the first four bytes of the id of
     * its file, a 01 03 by its two bytes.
     */
    private static List<String> served(final long member, final int expected) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (history(member).size() < expected && System.currentTimeMillis() < until)
        {
            Thread.sleep(25L);
        }
        Thread.sleep(QUIET_MS);
        return history(member);
    }

    private static List<String> history(final long member)
    {
        final List<String> out = new ArrayList<>();
        for (final byte[] p : GroupHistoryPrivacyTest.Tox.packetsTo(member))
        {
            if (p.length >= 12 && (p[6] == 0x01 || p[6] == 0x02) && p[7] == 0x02)
            {
                out.add(String.format(Locale.ROOT, "%02x 02 %02x%02x%02x%02x", p[6], p[8], p[9], p[10], p[11]));
            }
            else if (p.length >= 12 && p[6] == 0x02 && p[7] == 0x53)
            {
                out.add(String.format(Locale.ROOT, "02 53 %02x%02x%02x%02x", p[8], p[9], p[10], p[11]));
            }
            else if (p.length >= 8 && p[6] == 0x01 && p[7] == 0x03)
            {
                out.add("01 03");
            }
        }
        return out;
    }

    private List<GroupMessage> rows(final int msgId)
    {
        final String id = id(msgId);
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

    /** A text of a member that came to this device live, {@code agoMs} ago, with its author's signature or not. */
    private GroupMessage text(final int msgId, final String author, final long agoMs, final boolean signed)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.tox_group_peername = "Author";
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.was_synced = false;
        m.message_id_tox = id(msgId);
        m.text = "Text " + id(msgId);
        m.sent_timestamp = now - agoMs;
        m.rcvd_timestamp = m.sent_timestamp;
        if (signed)
        {
            m.author_sig = hex(GOOD_SIGNATURE);
            m.author_sig_ts = m.sent_timestamp / 1000L;
        }
        return m;
    }

    /**
     * KHANDAQ (GRP-28): a file of the first member's that came to this device live, {@code agoMs} ago, of {@code size}
     * bytes and no tail, with its author's signature (02 52) kept or none; the first four bytes of its id are
     * {@code fileId}'s.
     */
    private GroupMessage file(final int fileId, final long agoMs, final long size, final boolean signed)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = FIRST_KEY;
        m.tox_group_peername = "Author";
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.was_synced = false;
        m.message_id_tox = id(fileId);
        m.msg_id_hash = (id(fileId) + "6f".repeat(28)).toUpperCase(Locale.ROOT);
        m.file_name = "report-" + id(fileId) + ".pdf";
        m.file_name_came = m.file_name;
        m.filesize = size;
        m.sent_timestamp = now - agoMs;
        m.rcvd_timestamp = m.sent_timestamp;
        if (signed)
        {
            m.file_sig_ts = m.sent_timestamp / 1000L;
            m.file_sha256 = hex(filled(32, 0x3C));
            m.file_sig = hex(GOOD_SIGNATURE);
            m.file_tail_sha256 = hex(NgcHistSig.sha256Public(new byte[0]));
        }
        return m;
    }

    private static String id(final int msgId)
    {
        return String.format(Locale.ROOT, "%08x", msgId);
    }

    private static byte[] bigEndian(final int v)
    {
        return new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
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

    private static byte[] filled(final int n, final int b)
    {
        final byte[] out = new byte[n];
        Arrays.fill(out, (byte) b);
        return out;
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder sb = new StringBuilder();
        for (final byte x : bytes)
        {
            sb.append(String.format(Locale.ROOT, "%02x", x));
        }
        return sb.toString();
    }
}
