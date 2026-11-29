package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (29.11.2026): each contact's whole ID (DESIGN-contact-ids.md). The owner copied a contact and got 64
 * characters New contact cannot complete: toxcore keeps only the key. Packet 161 brings the whole ID; iOS and the
 * desktop build and read these same 42 bytes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ContactIdsTest
{
    private static final String VECTOR_KEY = repeat("5A", 32);
    /** The contract's vector: the key of 32 bytes 5A with the antispam DE AD BE EF has the check 60 42. */
    private static final String VECTOR_ID = VECTOR_KEY + "DEADBEEF" + "6042";
    /** A contact's key, and their whole ID: the antispam 0A 0B 0C 0D and its check 06 06. */
    private static final String CONTACT_KEY = repeat("0123456789ABCDEF", 4);
    private static final String CONTACT_ID = CONTACT_KEY + "0A0B0C0D" + "0606";
    private static final String RELAY_KEY = repeat("7C", 32);
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    private static final int TCP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value;
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;

    private GroupMessageTombstones.Rows appRows;
    private ContactIds.Friends appFriends;
    private MemoryRows rows;
    private FakeFriends friends;

    @Before
    public void useRowsAndAToxcoreOfItsOwn()
    {
        appRows = ContactIds.ROWS;
        appFriends = ContactIds.FRIENDS;
        rows = new MemoryRows();
        friends = new FakeFriends();
        ContactIds.ROWS = rows;
        ContactIds.FRIENDS = friends;
    }

    @After
    public void putTheAppsBack()
    {
        ContactIds.ROWS = appRows;
        ContactIds.FRIENDS = appFriends;
    }

    // ---- the packet ----

    @Test
    public void the_packet_is_the_contracts_42_bytes()
    {
        final byte[] packet = ContactIds.build(VECTOR_ID);
        assertNotNull(packet);
        final byte[] expected = new byte[42];
        expected[0] = (byte) 0xA1;
        expected[1] = 0x4B;
        expected[2] = 0x51;
        expected[3] = 0x01;
        Arrays.fill(expected, 4, 36, (byte) 0x5A);
        expected[36] = (byte) 0xDE;
        expected[37] = (byte) 0xAD;
        expected[38] = (byte) 0xBE;
        expected[39] = (byte) 0xEF;
        expected[40] = 0x60;
        expected[41] = 0x42;
        assertArrayEquals(expected, packet);
        assertEquals(161, ContactIds.PKT_CONTACT_ID);
        assertEquals(42, ContactIds.LENGTH);
        // The check is toxcore's: the vector's own one, and lower case is the same ID.
        assertArrayEquals(expected, ContactIds.build(VECTOR_ID.toLowerCase(Locale.ROOT)));
        // Only a whole ID whose check holds goes.
        assertNull(ContactIds.build(VECTOR_KEY + "DEADBEEF" + "6043"));
        assertNull(ContactIds.build(VECTOR_KEY));
        assertNull(ContactIds.build(null));
    }

    @Test
    public void the_packet_reads_back_and_each_wrong_one_is_dropped()
    {
        final byte[] packet = ContactIds.build(VECTOR_ID);
        assertEquals(VECTOR_ID, ContactIds.read(packet, 42, VECTOR_KEY));
        assertEquals(VECTOR_ID, ContactIds.read(packet, 42, VECTOR_KEY.toLowerCase(Locale.ROOT)));

        // 1. The length is 42: 41 and 43 are dropped.
        assertNull(ContactIds.read(Arrays.copyOf(packet, 41), 41, VECTOR_KEY));
        assertNull(ContactIds.read(Arrays.copyOf(packet, 43), 43, VECTOR_KEY));
        assertNull(ContactIds.read(packet, 41, VECTOR_KEY));
        // 2. "KQ" and version 1: another magic, and version 2, which comes with rules of its own.
        final byte[] magic = packet.clone();
        magic[2] = 0x52;
        assertNull(ContactIds.read(magic, 42, VECTOR_KEY));
        final byte[] version = packet.clone();
        version[3] = 0x02;
        assertNull(ContactIds.read(version, 42, VECTOR_KEY));
        // 3. The check of the address holds.
        final byte[] check = packet.clone();
        check[41] = 0x43;
        assertNull(ContactIds.read(check, 42, VECTOR_KEY));
        // 4. Its key is the one of the contact it came from.
        assertNull(ContactIds.read(packet, 42, CONTACT_KEY));
        assertNull(ContactIds.read(packet, 42, null));
        assertNull(ContactIds.read(null, 42, VECTOR_KEY));
    }

    // ---- sending ----

    @Test
    public void our_id_goes_once_per_connection()
    {
        friends.own = VECTOR_ID;
        assertTrue(ContactIds.onConnectionChanged(1, CONTACT_KEY, NONE, TCP));
        assertEquals(1, friends.sent.size());
        assertEquals(1L, (long) friends.sentTo.get(0));
        assertArrayEquals(ContactIds.build(VECTOR_ID), friends.sent.get(0));
        // TCP to UDP and back is the same connection; going offline sends nothing.
        assertFalse(ContactIds.onConnectionChanged(1, CONTACT_KEY, TCP, UDP));
        assertFalse(ContactIds.onConnectionChanged(1, CONTACT_KEY, UDP, TCP));
        assertFalse(ContactIds.onConnectionChanged(1, CONTACT_KEY, TCP, NONE));
        assertEquals(1, friends.sent.size());
        // The next connection is a new one.
        assertTrue(ContactIds.onConnectionChanged(1, CONTACT_KEY, NONE, UDP));
        assertEquals(2, friends.sent.size());
    }

    @Test
    public void a_relay_gets_nothing_and_a_refused_packet_waits_for_the_next_connection()
    {
        friends.own = VECTOR_ID;
        friends.relays.add(RELAY_KEY);
        assertFalse(ContactIds.onConnectionChanged(2, RELAY_KEY, NONE, TCP));
        assertTrue(friends.sent.isEmpty());

        friends.takes = false;
        assertFalse(ContactIds.onConnectionChanged(1, CONTACT_KEY, NONE, TCP));
        friends.takes = true;
        // Nothing is retried on the same connection.
        assertFalse(ContactIds.onConnectionChanged(1, CONTACT_KEY, TCP, UDP));
        assertTrue(friends.sent.isEmpty());
        assertTrue(ContactIds.onConnectionChanged(1, CONTACT_KEY, NONE, TCP));
        // No ID of our own while Tox is not up: nothing goes.
        friends.own = null;
        assertFalse(ContactIds.onConnectionChanged(1, CONTACT_KEY, NONE, TCP));
        assertEquals(1, friends.sent.size());
    }

    @Test
    public void after_a_new_antispam_our_new_id_goes_to_every_contact_online()
    {
        final String newId = VECTOR_ID;
        friends.own = newId;
        friends.add(1, CONTACT_KEY, TCP);
        friends.add(2, repeat("3B", 32), NONE);
        friends.add(3, RELAY_KEY, UDP);
        friends.relays.add(RELAY_KEY);
        friends.add(4, repeat("4D", 32), UDP);

        assertEquals(2, ContactIds.sendToOnline());
        assertEquals(Arrays.asList(1L, 4L), friends.sentTo);
        for (final byte[] packet : friends.sent)
        {
            assertEquals(newId, ContactIds.read(packet, packet.length, VECTOR_KEY));
        }
    }

    // ---- keeping ----

    @Test
    public void the_id_is_kept_for_its_contact_replaced_by_a_newer_one_and_gone_with_them()
    {
        assertNull(ContactIds.addressOf(CONTACT_KEY));
        assertTrue(ContactIds.learn(CONTACT_ID));
        assertEquals(CONTACT_ID, ContactIds.addressOf(CONTACT_KEY));
        assertEquals(CONTACT_ID, ContactIds.addressOf(CONTACT_KEY.toLowerCase(Locale.ROOT)));
        // The same ID again changes nothing.
        final int writes = rows.writes;
        assertFalse(ContactIds.learn(CONTACT_ID.toLowerCase(Locale.ROOT)));
        assertEquals(writes, rows.writes);
        // A new antispam of theirs replaces the old ID.
        final String newer = withAntispam(CONTACT_KEY, "01020304");
        assertTrue(ContactIds.learn(newer));
        assertEquals(newer, ContactIds.addressOf(CONTACT_KEY));
        // Anything that is no whole ID is not kept.
        assertFalse(ContactIds.learn(CONTACT_KEY));
        assertFalse(ContactIds.learn(CONTACT_ID.substring(0, 75) + "0"));
        assertFalse(ContactIds.learn(null));
        assertEquals(newer, ContactIds.addressOf(CONTACT_KEY));
        // Removing the contact removes it.
        ContactIds.forget(CONTACT_KEY.toLowerCase(Locale.ROOT));
        assertNull(ContactIds.addressOf(CONTACT_KEY));
        // A closed profile keeps and tells nothing.
        rows.open = false;
        assertFalse(ContactIds.learn(CONTACT_ID));
        assertNull(ContactIds.addressOf(CONTACT_KEY));
    }

    @Test
    public void a_packet_keeps_the_id_of_the_contact_who_sent_it_and_no_other()
    {
        friends.add(5, VECTOR_KEY, TCP);
        friends.add(6, CONTACT_KEY, TCP);
        final byte[] packet = ContactIds.build(VECTOR_ID);
        // From another contact: their key is not the one in the ID, dropped.
        ContactIds.onPacket(6, packet, packet.length);
        assertNull(ContactIds.addressOf(VECTOR_KEY));
        assertNull(ContactIds.addressOf(CONTACT_KEY));
        // From the contact whose ID it is.
        ContactIds.onPacket(5, packet, packet.length);
        assertEquals(VECTOR_ID, ContactIds.addressOf(VECTOR_KEY));
    }

    @Test
    public void only_a_whole_id_given_is_kept_as_the_id_they_were_added_by()
    {
        // normalize_tox_address completes 64 characters with an antispam of 0: an ID nobody has.
        assertTrue(HelperFriend.is_whole_tox_id_input(CONTACT_ID));
        assertTrue(HelperFriend.is_whole_tox_id_input("tox:" + CONTACT_ID.toLowerCase(Locale.ROOT)));
        assertTrue(HelperFriend.is_whole_tox_id_input(CONTACT_ID.substring(0, 40) + "\n " + CONTACT_ID.substring(40)));
        assertFalse(HelperFriend.is_whole_tox_id_input(CONTACT_KEY));
        assertFalse(HelperFriend.is_whole_tox_id_input(""));
        assertFalse(HelperFriend.is_whole_tox_id_input(null));
    }

    // ---- what Copy puts ----

    @Test
    public void copy_puts_the_whole_id_once_known_and_the_key_with_the_line_until_then()
    {
        final ContactIds.Copy id = ContactIds.copyFor(CONTACT_KEY.toLowerCase(Locale.ROOT), CONTACT_ID);
        assertTrue(id.wholeId);
        assertEquals(CONTACT_ID, id.text);
        assertEquals(76, id.text.length());
        assertEquals(R.string.air_you_copy, id.label());
        assertEquals(R.string.air_nc_copied, id.done());
        assertEquals(R.string.air_nc_id_label, id.clipName());

        final ContactIds.Copy key = ContactIds.copyFor(CONTACT_KEY, null);
        assertFalse(key.wholeId);
        assertEquals(CONTACT_KEY, key.text);
        assertEquals(64, key.text.length());
        assertEquals(R.string.air_dossier_copy_key, key.label());
        assertEquals(R.string.air_dossier_key_copied, key.done());
        assertEquals(R.string.air_dossier_key_title, key.clipName());

        // An ID that is not theirs is never put for them.
        assertFalse(ContactIds.copyFor(CONTACT_KEY, VECTOR_ID).wholeId);
        assertEquals("", ContactIds.copyFor(null, null).text);
    }

    // ---- helpers ----

    private static String repeat(final String part, final int times)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            out.append(part);
        }
        return out.toString();
    }

    /** The ID of this key with another antispam and its check. */
    private static String withAntispam(final String key, final String antispam)
    {
        final String body = key + antispam;
        final int[] check = {0, 0};
        for (int i = 0; i < body.length() / 2; i++)
        {
            check[i % 2] ^= Integer.parseInt(body.substring(2 * i, 2 * i + 2), 16);
        }
        return body + String.format(Locale.ROOT, "%02X%02X", check[0], check[1]);
    }

    private static final class MemoryRows implements GroupMessageTombstones.Rows
    {
        final Map<String, String> rows = new HashMap<>();
        boolean open = true;
        int writes = 0;

        @Override
        public boolean ready()
        {
            return open;
        }

        @Override
        public String get(final String key)
        {
            return rows.get(key);
        }

        @Override
        public void put(final String key, final String value)
        {
            writes++;
            rows.put(key, value);
        }

        @Override
        public void remove(final String key)
        {
            writes++;
            rows.remove(key);
        }
    }

    private static final class FakeFriends implements ContactIds.Friends
    {
        String own = null;
        boolean takes = true;
        final Map<Long, String> keys = new HashMap<>();
        final Map<Long, Integer> connections = new HashMap<>();
        final Set<String> relays = new HashSet<>();
        final List<byte[]> sent = new ArrayList<>();
        final List<Long> sentTo = new ArrayList<>();

        void add(final long friendNumber, final String key, final int connection)
        {
            keys.put(friendNumber, key);
            connections.put(friendNumber, connection);
        }

        @Override
        public String ownAddress()
        {
            return own;
        }

        @Override
        public long[] friends()
        {
            final long[] numbers = new long[keys.size()];
            int i = 0;
            for (final long number : new java.util.TreeSet<>(keys.keySet()))
            {
                numbers[i++] = number;
            }
            return numbers;
        }

        @Override
        public int connection(final long friendNumber)
        {
            final Integer connection = connections.get(friendNumber);
            return connection == null ? NONE : connection;
        }

        @Override
        public String keyOf(final long friendNumber)
        {
            return keys.get(friendNumber);
        }

        @Override
        public boolean isRelay(final String friendKey)
        {
            return relays.contains(friendKey);
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            if (!takes)
            {
                return false;
            }
            sent.add(packet.clone());
            sentTo.add(friendNumber);
            return true;
        }
    }
}
