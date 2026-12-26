package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 35): the long request as the app sends it, its database included (InMemoryOrma),
 * with toxcore the stand-in GroupHistoryPrivacyTest.Tox and the client's thread run by hand. A client back after more
 * than 130 minutes asks the first two members online whose history-signing key it knows with the long request, from
 * its newest row less 5 minutes, and the next two a minute on; the others get the plain request alone. Whom a catch-up
 * asks, case by case, is NgcHistoryCatchUpTest's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupLongCatchUpRequestTest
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
    private static final int PUBLIC = 0;
    private static final int PRIVATE = 1;
    private static final long MINUTE = 60L;
    private static final long HOUR = 60L * MINUTE;

    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private String group;
    private boolean wasStarted;
    private AppPhone phone;
    /** The phone's clock as the test began, a whole second. */
    private long now;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        NgcHistoryRequestPolicy.resetAllForTest();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x7D);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(800L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PUBLIC;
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
        for (final String member : new String[]{FIRST_KEY, SECOND_KEY, THIRD_KEY, AWAY_KEY})
        {
            final byte[] hsk = new byte[32];
            Arrays.fill(hsk, (byte) member.charAt(0));
            HelperGeneric.set_g_opts(NgcHskDirectory.rowKey(group, member),
                                     NgcHskDirectory.encode(new NgcHskDirectory.Record(hsk, 1L, 2L)));
        }

        phone = new AppPhone();
        now = System.currentTimeMillis() / 1000L * 1000L;
        phone.nowMs = now;
        NgcHistoryCatchUpClient.useForTest(phone);
    }

    @After
    public void tearDown()
    {
        NgcHistoryCatchUpClient.useForTest(null);
        NgcHistoryRequestPolicy.resetAllForTest();
        TrifaToxService.is_tox_started = wasStarted;
        TrifaToxService.orma = null;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_client_asks_from_its_newest_row_as_the_since_cases_say()
    {
        assertSince("catchup-since-no-rows", "none");
        assertSince("catchup-since-130-minutes", "none", text(130L * MINUTE));
        assertSince("catchup-since-away", "since now - 8101", text(130L * MINUTE + 1L), text(5L * HOUR));
        assertSince("catchup-since-a-day", "since now - 86400", text(30L * HOUR));
        final GroupMessage system = text(10L * MINUTE);
        system.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        assertSince("catchup-since-system", "since now - 18300", system, text(5L * HOUR));
        final GroupMessage privately = text(10L * MINUTE);
        privately.private_message = 1;
        final GroupMessage file = text(5L * HOUR);
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.direction = 1;
        assertSince("catchup-since-private", "since now - 18300", privately, file);
    }

    @Test
    public void the_first_two_members_whose_key_is_known_get_the_long_request_and_the_others_the_plain_one()
    {
        db.insertIntoGroupMessage(text(5L * HOUR));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        for (final long member : new long[]{UNKNOWN, FIRST, SECOND, THIRD})
        {
            assertEquals(Collections.singletonList(8), requests(member));
        }

        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
        final byte[] asked = NgcHistoryCatchUp.longRequest((now - 5L * HOUR * 1000L) / 1000L - 5L * MINUTE);
        assertEquals(Arrays.asList(8, 16), requests(FIRST));
        assertEquals(Arrays.asList(8, 16), requests(SECOND));
        assertEquals(Collections.singletonList(8), requests(THIRD));
        assertArrayEquals(asked, lastRequest(FIRST));

        // A minute on with no answer: the next one online whose key is known, then nobody is left.
        phone.runUntil(phone.nowMs + NgcHistoryCatchUp.ASK_WAIT_MS);
        assertEquals(Arrays.asList(8, 16), requests(THIRD));
        assertArrayEquals(asked, lastRequest(THIRD));
        phone.runUntil(phone.nowMs + NgcHistoryCatchUp.ASK_WAIT_MS);
        assertEquals(Collections.singletonList(8), requests(UNKNOWN));
        assertTrue(requests(AWAY).isEmpty());
        assertEquals(Collections.singletonList("no one left"), phone.ended);
    }

    @Test
    public void a_member_that_comes_back_asks_with_the_long_request_too()
    {
        db.insertIntoGroupMessage(text(5L * HOUR));
        HelperGroup.send_ngch_request(group, SECOND_KEY);
        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
        assertEquals(16, (int) requests(FIRST).get(0));
        assertTrue(requests(SECOND).contains(16));
    }

    @Test
    public void rows_of_the_130_minutes_that_come_before_the_client_looks_do_not_hide_its_absence()
    {
        // Its newest row 5 hours old as it asks. Within the 10 s before the client looks, a member's serve of the 130
        // minutes brings a row 10 minutes old, which the path of every row of the history stores with its own time.
        db.insertIntoGroupMessage(text(5L * HOUR));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        GroupHistoryPrivacyTest.handOver(SECOND, UNKNOWN_KEY, 0x0E000001, now / 1000L - 10L * MINUTE, "Unknown",
                                         "Within the 130 minutes");
        assertEquals(now - 10L * MINUTE * 1000L, NgcHistoryCatchUpClient.APP.newestMs(group));

        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
        assertEquals(Arrays.asList(8, 16), requests(FIRST));
        assertEquals(Arrays.asList(8, 16), requests(SECOND));
        assertArrayEquals(NgcHistoryCatchUp.longRequest((now - 5L * HOUR * 1000L) / 1000L - 5L * MINUTE),
                          lastRequest(FIRST));
    }

    @Test
    public void a_row_served_as_the_requests_still_go_out_does_not_hide_the_absence_either()
    {
        // The first member asked serves a row 10 minutes old at once, as its request goes and before the others get
        // theirs: the newest row is the one before the requests.
        db.insertIntoGroupMessage(text(5L * HOUR));
        GroupHistoryPrivacyTest.Tox.onNextSent = () -> GroupHistoryPrivacyTest.handOver(
                UNKNOWN, UNKNOWN_KEY, 0x0E000002, now / 1000L - 10L * MINUTE, "Unknown", "Served at once");
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        assertEquals(now - 10L * MINUTE * 1000L, NgcHistoryCatchUpClient.APP.newestMs(group));

        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
        assertEquals(Arrays.asList(8, 16), requests(FIRST));
        assertEquals(Arrays.asList(8, 16), requests(SECOND));
        assertArrayEquals(NgcHistoryCatchUp.longRequest((now - 5L * HOUR * 1000L) / 1000L - 5L * MINUTE),
                          lastRequest(FIRST));
    }

    @Test
    public void a_look_after_one_that_found_nobody_to_ask_starts_from_the_row_that_one_read()
    {
        // As the client asks, only the member whose key it does not know is online; it serves a row 10 minutes old.
        for (final long member : new long[]{FIRST, SECOND, THIRD})
        {
            GroupHistoryPrivacyTest.Tox.offline(member);
        }
        db.insertIntoGroupMessage(text(5L * HOUR));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        GroupHistoryPrivacyTest.handOver(UNKNOWN, UNKNOWN_KEY, 0x0E000003, now / 1000L - 10L * MINUTE, "Unknown",
                                         "Served by the one online");
        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
        assertEquals(Collections.singletonList("no one left"), phone.ended);

        // A minute on, a member whose key it knows comes online and is asked, as the app asks a member that joins.
        GroupHistoryPrivacyTest.Tox.online(FIRST);
        phone.runUntil(phone.nowMs + 60_000L);
        HelperGroup.send_ngch_request(group, FIRST_KEY);
        phone.runUntil(phone.nowMs + NgcHistoryCatchUpClient.START_DELAY_MS);
        assertTrue("the gap of 5 hours is asked for", requests(FIRST).contains(16));
        assertArrayEquals(NgcHistoryCatchUp.longRequest((now - 5L * HOUR * 1000L) / 1000L - 5L * MINUTE),
                          lastRequest(FIRST));
    }

    @Test
    public void a_group_that_is_not_public_or_a_newest_row_of_the_130_minutes_gets_no_long_request()
    {
        db.insertIntoGroupMessage(text(5L * HOUR));
        GroupHistoryPrivacyTest.Tox.privacy = PRIVATE;
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        phone.runUntil(phone.nowMs + 5L * MINUTE * 1000L);
        // Public, its newest row 115 minutes old as the test began: some 2 hours as the client looks.
        GroupHistoryPrivacyTest.Tox.privacy = PUBLIC;
        db.insertIntoGroupMessage(text(115L * MINUTE));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        phone.runUntil(phone.nowMs + 5L * MINUTE * 1000L);
        for (final long member : new long[]{UNKNOWN, FIRST, SECOND, THIRD})
        {
            assertFalse(requests(member).contains(16));
        }
        assertTrue(phone.ended.isEmpty());
    }

    @Test
    public void a_record_that_verifies_answers_it_as_a_text_does()
    {
        db.insertIntoGroupMessage(text(5L * HOUR));
        HelperGroup.request_history_sync_from_transport_peers(GroupHistoryPrivacyTest.Tox.group, group);
        phone.runUntil(now + NgcHistoryCatchUpClient.START_DELAY_MS);
        GroupFileRecordClient.APP.proved(group, SECOND_KEY, 3L * HOUR);
        phone.runUntil(phone.nowMs + NgcHistoryCatchUp.ASK_WAIT_MS);
        assertEquals(Collections.singletonList("answered"), phone.ended);
        assertEquals(Collections.singletonList(8), requests(THIRD));
    }

    // ---- the paths ----

    /** A case of catchup-since: its rows alone in the group, and what the client asks from as it looks. */
    private void assertSince(final String name, final String want, final GroupMessage... rows)
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        for (final GroupMessage m : rows)
        {
            db.insertIntoGroupMessage(m);
        }
        final long since = NgcHistoryCatchUp.since(NgcHistoryCatchUpClient.APP.newestMs(group), now);
        assertEquals(name, want, (since == NgcHistoryCatchUp.PLAIN) ? "none" : "since now - " + (now / 1000L - since));
    }

    /** The lengths of the requests for the history (01 01) that went to the member, in order. */
    private static List<Integer> requests(final long member)
    {
        final List<Integer> out = new ArrayList<>();
        for (final byte[] p : GroupHistoryPrivacyTest.Tox.packetsTo(member))
        {
            if (p.length >= 8 && p[6] == 0x01 && p[7] == 0x01)
            {
                out.add(p.length);
            }
        }
        return out;
    }

    private static byte[] lastRequest(final long member)
    {
        byte[] last = null;
        for (final byte[] p : GroupHistoryPrivacyTest.Tox.packetsTo(member))
        {
            if (p.length >= 8 && p[6] == 0x01 && p[7] == 0x01)
            {
                last = p;
            }
        }
        return last;
    }

    /** A text of the first member's that came to this device live, {@code agoSeconds} before the test began. */
    private GroupMessage text(final long agoSeconds)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = FIRST_KEY;
        m.tox_group_peername = "First";
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.message_id_tox = String.format(Locale.ROOT, "%08x", 0x0D000000 + (int) (agoSeconds & 0xFFFFF));
        m.text = "Text " + agoSeconds;
        m.sent_timestamp = now - agoSeconds * 1000L;
        m.rcvd_timestamp = m.sent_timestamp;
        return m;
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

    /** The app's device for the client, its thread and its clock those of the test (NgcHistoryCatchUpTest.Phone). */
    private static final class AppPhone extends NgcHistoryCatchUpTest.Phone
    {
        @Override
        public boolean isPublic(final String groupId)
        {
            return NgcHistoryCatchUpClient.APP.isPublic(groupId);
        }

        @Override
        public long newestMs(final String groupId)
        {
            return NgcHistoryCatchUpClient.APP.newestMs(groupId);
        }

        @Override
        public List<String> online(final String groupId)
        {
            return NgcHistoryCatchUpClient.APP.online(groupId);
        }

        @Override
        public boolean knows(final String groupId, final String member)
        {
            return NgcHistoryCatchUpClient.APP.knows(groupId, member);
        }

        @Override
        public void ask(final String groupId, final String member, final long since)
        {
            super.ask(groupId, member, since);
            NgcHistoryCatchUpClient.APP.ask(groupId, member, since);
        }
    }
}
