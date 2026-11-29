package com.zoffcc.applications.trifa;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (29.11.2026): an offer to a member who is not online in the group waits for them there and goes the first
 * time they are (DESIGN-contact-ids.md §3). Before, "Add to contacts" on such a member only said "ask again when they
 * are back", and New contact said nothing better for their key.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupContactExchangeWaitingTest
{
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String OTHER_GROUP = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String MEMBER_B = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
    private static final String MEMBER_C = "89ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF01234567";
    /** Our ID: the contract's vector, the key of 32 bytes 5A with the antispam DE AD BE EF and the check 60 42. */
    private static final String OWN = repeat("5A", 32) + "DEADBEEF6042";
    private static final long MADE = 1_764_000_000_000L;
    private static final long DAY = 24L * 60L * 60L * 1000L;

    private static final String OFFER = "kq_group_contact_offer:";
    private static final String OFFER_TO = "kq_group_contact_offer_to:";
    private static final String WAITING = "kq_group_contact_waiting:";

    private GroupMessageTombstones.Rows appRows;
    private GroupContactExchange.Groups appGroups;
    private final Map<String, String> rows = new HashMap<>();
    private FakeGroups groups;

    @Before
    public void useRowsAndAToxcoreOfItsOwn()
    {
        appRows = GroupContactExchange.ROWS;
        appGroups = GroupContactExchange.GROUPS;
        groups = new FakeGroups();
        GroupContactExchange.GROUPS = groups;
        GroupContactExchange.ROWS = new GroupMessageTombstones.Rows()
        {
            @Override
            public boolean ready()
            {
                return true;
            }

            @Override
            public String get(final String key)
            {
                return rows.get(key);
            }

            @Override
            public void put(final String key, final String value)
            {
                rows.put(key, value);
            }

            @Override
            public void remove(final String key)
            {
                rows.remove(key);
            }
        };
    }

    @After
    public void putTheAppsBack()
    {
        GroupContactExchange.ROWS = appRows;
        GroupContactExchange.GROUPS = appGroups;
    }

    @Test
    public void a_member_online_in_the_group_gets_the_offer_at_once()
    {
        groups.online.add(MEMBER_B);
        assertEquals(GroupContactExchange.Offered.SENT, GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE));
        assertEquals(1, groups.sent.size());
        final GroupContactPackets.Packet packet = GroupContactPackets.parse(groups.sent.get(0), 54);
        assertNotNull(packet);
        assertTrue(packet.isOffer());
        assertEquals(OWN, packet.addressHex());
        // A pending offer, with the nonce that went.
        final JsonObject offer = offerTo(GROUP, MEMBER_B);
        assertEquals(packet.nonceHex(), rows.get(OFFER_TO + GROUP + ":" + MEMBER_B));
        assertFalse(offer.has("waiting"));
        assertEquals(MADE, offer.get("at").getAsLong());
        assertFalse(GroupContactExchange.waitsFor(GROUP, MEMBER_B, MADE));
        assertNull(rows.get(WAITING + GROUP));
    }

    @Test
    public void a_member_not_online_there_gets_a_waiting_offer_and_nothing_is_sent()
    {
        assertEquals(GroupContactExchange.Offered.WAITING, GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE));
        assertTrue(groups.sent.isEmpty());
        final JsonObject offer = offerTo(GROUP, MEMBER_B);
        assertTrue(offer.get("waiting").getAsBoolean());
        assertEquals(GROUP, offer.get("group").getAsString());
        assertEquals(MEMBER_B, offer.get("member").getAsString());
        assertEquals("B", offer.get("name").getAsString());
        assertEquals(MADE, offer.get("at").getAsLong());
        assertTrue(GroupContactExchange.waitsFor(GROUP, MEMBER_B.toLowerCase(java.util.Locale.ROOT), MADE));
        // Still waiting while they are not there.
        assertEquals(0, GroupContactExchange.tryWaitingOffers(GROUP, MADE + DAY));
        assertTrue(groups.sent.isEmpty());
        assertTrue(GroupContactExchange.waitsFor(GROUP, MEMBER_B, MADE + DAY));
    }

    @Test
    public void the_waiting_offer_goes_when_the_member_is_online_and_counts_its_days_from_then()
    {
        GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE);
        final String nonce = rows.get(OFFER_TO + GROUP + ":" + MEMBER_B);
        groups.online.add(MEMBER_B);
        final long went = MADE + 3 * DAY;
        assertEquals(1, GroupContactExchange.tryWaitingOffers(GROUP, went));
        assertEquals(1, groups.sent.size());
        final GroupContactPackets.Packet packet = GroupContactPackets.parse(groups.sent.get(0), 54);
        assertNotNull(packet);
        assertTrue(packet.isOffer());
        assertEquals(OWN, packet.addressHex());
        // The nonce kept is the one that went: their accept or request names it.
        assertEquals(nonce, packet.nonceHex());
        // An ordinary pending offer now, with the time it went.
        final JsonObject offer = offerTo(GROUP, MEMBER_B);
        assertFalse(offer.has("waiting"));
        assertEquals(went, offer.get("at").getAsLong());
        assertFalse(GroupContactExchange.waitsFor(GROUP, MEMBER_B, went));
        assertNull(rows.get(WAITING + GROUP));
        // It went once.
        assertEquals(0, GroupContactExchange.tryWaitingOffers(GROUP, went + 1));
        assertEquals(1, groups.sent.size());
    }

    @Test
    public void toxcore_refusing_it_keeps_it_waiting_from_when_it_was_made()
    {
        GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE);
        groups.online.add(MEMBER_B);
        groups.takes = false;
        assertEquals(0, GroupContactExchange.tryWaitingOffers(GROUP, MADE + DAY));
        final JsonObject offer = offerTo(GROUP, MEMBER_B);
        assertTrue(offer.get("waiting").getAsBoolean());
        assertEquals(MADE, offer.get("at").getAsLong());
        groups.takes = true;
        assertEquals(1, GroupContactExchange.tryWaitingOffers(GROUP, MADE + 2 * DAY));
    }

    @Test
    public void a_waiting_offer_is_dropped_after_thirty_days_from_when_it_was_made()
    {
        assertEquals(GroupContactExchange.Offered.WAITING, GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE));
        final String nonce = rows.get(OFFER_TO + GROUP + ":" + MEMBER_B);
        assertNotNull(rows.get(OFFER + nonce));
        final long late = MADE + GroupContactExchange.OFFER_LIFETIME_MS + 1;
        assertTrue(GroupContactExchange.waitsFor(GROUP, MEMBER_B, late - 1));
        assertFalse(GroupContactExchange.waitsFor(GROUP, MEMBER_B, late));
        // Back after thirty days: it is dropped, silently, and does not go.
        groups.online.add(MEMBER_B);
        assertEquals(0, GroupContactExchange.tryWaitingOffers(GROUP, late));
        assertTrue(groups.sent.isEmpty());
        assertNull(rows.get(OFFER + nonce));
        assertNull(rows.get(OFFER_TO + GROUP + ":" + MEMBER_B));
        assertNull(rows.get(WAITING + GROUP));
    }

    @Test
    public void leaving_the_group_drops_its_waiting_offers_and_keeps_the_pending_ones()
    {
        GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE);
        groups.online.add(MEMBER_C);
        GroupContactExchange.offer(GROUP, MEMBER_C, "C", MADE);
        final String waitingNonce = rows.get(OFFER_TO + GROUP + ":" + MEMBER_B);
        final String pendingNonce = rows.get(OFFER_TO + GROUP + ":" + MEMBER_C);
        groups.knownGroups.add(OTHER_GROUP);
        GroupContactExchange.offer(OTHER_GROUP, MEMBER_B, "B", MADE);

        GroupContactExchange.groupLeft(GROUP.toUpperCase(java.util.Locale.ROOT));
        assertNull(rows.get(OFFER + waitingNonce));
        assertNull(rows.get(OFFER_TO + GROUP + ":" + MEMBER_B));
        assertNull(rows.get(WAITING + GROUP));
        assertFalse(GroupContactExchange.waitsFor(GROUP, MEMBER_B, MADE));
        // The marked contact request of the member still answers the offer that went.
        assertNotNull(rows.get(OFFER + pendingNonce));
        assertEquals(pendingNonce, rows.get(OFFER_TO + GROUP + ":" + MEMBER_C));
        // Another group's waiting offer stays.
        assertTrue(GroupContactExchange.waitsFor(OTHER_GROUP, MEMBER_B, MADE));
    }

    @Test
    public void a_new_offer_to_the_same_member_replaces_the_waiting_one()
    {
        GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE);
        final String first = rows.get(OFFER_TO + GROUP + ":" + MEMBER_B);
        GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE + DAY);
        final String second = rows.get(OFFER_TO + GROUP + ":" + MEMBER_B);
        assertNotEquals(first, second);
        assertNull(rows.get(OFFER + first));
        assertEquals(MADE + DAY, offerTo(GROUP, MEMBER_B).get("at").getAsLong());
        assertEquals("[\"" + second + "\"]", rows.get(WAITING + GROUP));
        // Online now, the next one goes and the waiting one is gone.
        groups.online.add(MEMBER_B);
        assertEquals(GroupContactExchange.Offered.SENT,
                     GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE + 2 * DAY));
        assertNull(rows.get(OFFER + second));
        assertNull(rows.get(WAITING + GROUP));
        assertEquals(0, GroupContactExchange.tryWaitingOffers(GROUP, MADE + 3 * DAY));
        assertEquals(1, groups.sent.size());
    }

    @Test
    public void a_request_naming_a_waiting_offer_ends_nothing()
    {
        GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE);
        final String nonce = rows.get(OFFER_TO + GROUP + ":" + MEMBER_B);
        assertFalse(GroupContactExchange.onFriendRequest(MEMBER_C, GroupContactPackets.requestMessage(nonce, "hello")));
        assertTrue(GroupContactExchange.waitsFor(GROUP, MEMBER_B, MADE));
        assertNotNull(rows.get(OFFER + nonce));
    }

    @Test
    public void without_our_id_or_the_group_nothing_is_kept()
    {
        groups.own = null;
        assertEquals(GroupContactExchange.Offered.FAILED, GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE));
        groups.own = OWN;
        assertEquals(GroupContactExchange.Offered.FAILED,
                     GroupContactExchange.offer(OTHER_GROUP, MEMBER_B, "B", MADE));
        groups.online.add(MEMBER_B);
        groups.takes = false;
        assertEquals(GroupContactExchange.Offered.FAILED, GroupContactExchange.offer(GROUP, MEMBER_B, "B", MADE));
        assertTrue(rows.isEmpty());
    }

    @Test
    public void a_group_without_a_name_goes_by_the_start_of_its_id()
    {
        assertEquals("G", GroupContactExchange.groupLabel(GROUP, "G"));
        assertEquals("01234567", GroupContactExchange.groupLabel(GROUP, ""));
        assertEquals("01234567", GroupContactExchange.groupLabel(GROUP, null));
    }

    // ---- helpers ----

    private JsonObject offerTo(final String gid, final String member)
    {
        final String nonce = rows.get(OFFER_TO + gid + ":" + member);
        assertNotNull(nonce);
        final String json = rows.get(OFFER + nonce);
        assertNotNull(json);
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static String repeat(final String part, final int times)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            out.append(part);
        }
        return out.toString();
    }

    private static final class FakeGroups implements GroupContactExchange.Groups
    {
        String own = OWN;
        boolean takes = true;
        final Set<String> knownGroups = new HashSet<>(Arrays.asList(GROUP));
        final Set<String> online = new HashSet<>();
        final List<byte[]> sent = new ArrayList<>();

        @Override
        public String ownAddress()
        {
            return own;
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return knownGroups.contains(groupId) ? 3 : -1;
        }

        @Override
        public long onlinePeer(final long groupNum, final String groupId, final String memberKey)
        {
            return online.contains(memberKey) ? 7 : -1;
        }

        @Override
        public boolean send(final long groupNum, final long peerId, final byte[] packet)
        {
            if (!takes)
            {
                return false;
            }
            assertEquals(3, groupNum);
            assertEquals(7, peerId);
            sent.add(packet.clone());
            return true;
        }
    }
}
