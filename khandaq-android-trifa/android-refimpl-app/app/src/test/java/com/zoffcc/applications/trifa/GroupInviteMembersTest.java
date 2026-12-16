package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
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
 * KHANDAQ (29.11.2026, inbox #70): which contacts are already in a group, for its invite list
 * (DESIGN-group-invite-members.md). toxcore gives every member a key of the group's own, so "Invite to group" offered
 * contacts who were in the group already. Packet 162 tells the inviter which member the contact is; iOS and the
 * desktop build and read these same 69 bytes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupInviteMembersTest
{
    /** The contract's vector: the group of 32 bytes 0x11, the key of 32 bytes 0x22. */
    private static final String GROUP = repeat("11", 32);
    private static final String MEMBER = repeat("22", 32);
    /** Our own key in GROUP. */
    private static final String OWN = repeat("33", 32);
    private static final String GROUP_TWO = repeat("2a", 32);
    private static final String OWN_TWO = repeat("34", 32);
    /** A group we are not in. */
    private static final String STRANGE_GROUP = repeat("5e", 32);
    private static final String MEMBER_TWO = repeat("17", 32);
    private static final String OTHER_MEMBER = repeat("18", 32);

    private static final long FRIEND = 7L;
    private static final String CONTACT = repeat("0123456789ABCDEF", 4);
    private static final long OTHER_FRIEND = 8L;
    private static final String OTHER = repeat("44", 32);
    private static final long RELAY_FRIEND = 9L;
    private static final String RELAY = repeat("7C", 32);

    private static final long T0 = 1_000_000L;

    private GroupMessageTombstones.Rows appRows;
    private GroupInviteMembers.Groups appGroups;
    private OrmaDatabase appOrma;
    private MemoryRows rows;
    private FakeGroups groups;

    @Before
    public void useRowsAndAToxcoreOfItsOwn()
    {
        appRows = GroupInviteMembers.ROWS;
        appGroups = GroupInviteMembers.GROUPS;
        appOrma = TrifaToxService.orma;
        rows = new MemoryRows();
        groups = new FakeGroups();
        groups.group(GROUP, 3L, OWN);
        groups.group(GROUP_TWO, 4L, OWN_TWO);
        groups.friends.put(FRIEND, CONTACT);
        groups.friends.put(OTHER_FRIEND, OTHER);
        groups.friends.put(RELAY_FRIEND, RELAY);
        groups.relays.add(RELAY);
        GroupInviteMembers.ROWS = rows;
        GroupInviteMembers.GROUPS = groups;
        GroupInviteMembers.resetForTest();
    }

    @After
    public void putTheAppsBack()
    {
        GroupInviteMembers.ROWS = appRows;
        GroupInviteMembers.GROUPS = appGroups;
        TrifaToxService.orma = appOrma;
        GroupInviteMembers.resetForTest();
    }

    // ---- the packet ----

    @Test
    public void the_packet_is_the_contracts_69_bytes()
    {
        final byte[] packet = GroupInviteMembers.build(GroupInviteMembers.WHY_ALREADY_IN, GROUP, MEMBER);
        assertNotNull(packet);
        assertEquals(162, GroupInviteMembers.PKT_INVITE_MEMBER);
        assertEquals(69, GroupInviteMembers.LENGTH);
        assertEquals(69, packet.length);
        // Every byte of the vector: A2 4B 51 01 02, 32 x 11, 32 x 22.
        assertEquals((byte) 0xA2, packet[0]);
        assertEquals((byte) 0x4B, packet[1]);
        assertEquals((byte) 0x51, packet[2]);
        assertEquals((byte) 0x01, packet[3]);
        assertEquals((byte) 0x02, packet[4]);
        for (int i = 5; i < 37; i++)
        {
            assertEquals("byte " + i, (byte) 0x11, packet[i]);
        }
        for (int i = 37; i < 69; i++)
        {
            assertEquals("byte " + i, (byte) 0x22, packet[i]);
        }
        final byte[] expected = new byte[69];
        expected[0] = (byte) 0xA2;
        expected[1] = 0x4B;
        expected[2] = 0x51;
        expected[3] = 0x01;
        expected[4] = 0x02;
        Arrays.fill(expected, 5, 37, (byte) 0x11);
        Arrays.fill(expected, 37, 69, (byte) 0x22);
        assertArrayEquals(expected, packet);
        // Hex in either case is the same group and key.
        assertArrayEquals(expected, GroupInviteMembers.build(GroupInviteMembers.WHY_ALREADY_IN,
                                                             GROUP.toUpperCase(Locale.ROOT),
                                                             MEMBER.toLowerCase(Locale.ROOT)));
        // why 01 differs in that byte only.
        final byte[] joined = GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER);
        expected[4] = 0x01;
        assertArrayEquals(expected, joined);
        // Only why 01 and 02, a whole chat id and a whole key make a packet.
        assertNull(GroupInviteMembers.build((byte) 0x00, GROUP, MEMBER));
        assertNull(GroupInviteMembers.build((byte) 0x03, GROUP, MEMBER));
        assertNull(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP.substring(2), MEMBER));
        assertNull(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER + "00"));
        assertNull(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, null, MEMBER));
        assertNull(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP, "-1"));
    }

    @Test
    public void the_packet_reads_back()
    {
        final GroupInviteMembers.Packet read =
                GroupInviteMembers.read(GroupInviteMembers.build(GroupInviteMembers.WHY_ALREADY_IN, GROUP, MEMBER), 69);
        assertNotNull(read);
        assertEquals(GroupInviteMembers.WHY_ALREADY_IN, read.why);
        assertEquals(GROUP, read.groupId);
        assertEquals(MEMBER.toUpperCase(Locale.ROOT), read.memberKey);

        final GroupInviteMembers.Packet joined =
                GroupInviteMembers.read(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP_TWO, OTHER), 69);
        assertNotNull(joined);
        assertEquals(GroupInviteMembers.WHY_JOINED, joined.why);
        assertEquals(GROUP_TWO, joined.groupId);
        assertEquals(OTHER, joined.memberKey);
    }

    @Test
    public void each_wrong_packet_is_dropped_silently()
    {
        final byte[] good = GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER);
        assertNotNull(GroupInviteMembers.accepted(groups, good, 69));

        // 1. The length is 69: 68 and 70 are dropped.
        assertDropped(Arrays.copyOf(good, 68), 68);
        assertDropped(Arrays.copyOf(good, 70), 70);
        assertDropped(good, 68);
        assertDropped(good, 70);
        assertDropped(null, 69);
        // 2. "KQ" follows the id, and version 1: another magic, and version 2, which comes with rules of its own.
        assertDropped(with(good, 1, 0x4C), 69);
        assertDropped(with(good, 2, 0x52), 69);
        assertDropped(with(good, 3, 0x02), 69);
        // 3. why is 01 or 02.
        assertDropped(with(good, 4, 0x00), 69);
        assertDropped(with(good, 4, 0x03), 69);
        // 4. The group is one we are in.
        assertDropped(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, STRANGE_GROUP, MEMBER), 69);
        // 5. The key is not our own key in that group.
        assertDropped(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP, OWN), 69);
        assertDropped(GroupInviteMembers.build(GroupInviteMembers.WHY_ALREADY_IN, GROUP, OWN.toLowerCase(Locale.ROOT)),
                      69);
        // Our own key there unread: nothing tells the packet from one that names us, so it is dropped too.
        groups.own.remove(3L);
        assertDropped(good, 69);
        groups.own.put(3L, OWN);
        // A friend whose key toxcore does not give.
        assertFalse(GroupInviteMembers.onPacket(groups, 99L, good, 69, T0));
        assertNothingTaken();

        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, good, 69, T0));
        assertEquals(MEMBER, GroupInviteMembers.keptKey(GROUP, CONTACT));
    }

    // ---- receiving: the inviter ----

    @Test
    public void the_contacts_key_there_is_kept_in_place_of_an_earlier_one()
    {
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, packet(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER),
                                               69, T0));
        assertEquals(MEMBER, GroupInviteMembers.keptKey(GROUP, CONTACT));
        assertEquals(MEMBER, GroupInviteMembers.keptKey(GROUP.toUpperCase(Locale.ROOT),
                                                        CONTACT.toLowerCase(Locale.ROOT)));
        // The invitation of them there that waits for them to come online goes, and an open list reads again.
        assertEquals(Collections.singletonList(CONTACT + ":" + GROUP), groups.dropped);
        assertEquals(Collections.singletonList(GROUP), groups.changed);
        // why 01 says nothing.
        assertTrue(groups.said.isEmpty());

        // They joined again with a new key: it replaces the one kept.
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND,
                                               packet(GroupInviteMembers.WHY_ALREADY_IN, GROUP, MEMBER_TWO), 69, T0));
        assertEquals(MEMBER_TWO, GroupInviteMembers.keptKey(GROUP, CONTACT));
        assertEquals(1, GroupInviteMembers.kept(GROUP).size());
        // The same key again writes nothing.
        final int writes = rows.writes;
        assertFalse(GroupInviteMembers.keep(GROUP, CONTACT, MEMBER_TWO));
        assertEquals(writes, rows.writes);

        // Another contact, and another group, are kept beside it.
        assertTrue(GroupInviteMembers.onPacket(groups, OTHER_FRIEND,
                                               packet(GroupInviteMembers.WHY_JOINED, GROUP, OTHER_MEMBER), 69, T0));
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND,
                                               packet(GroupInviteMembers.WHY_JOINED, GROUP_TWO, MEMBER), 69, T0));
        final Map<String, String> kept = GroupInviteMembers.kept(GROUP);
        assertEquals(2, kept.size());
        assertEquals(MEMBER_TWO, kept.get(CONTACT));
        assertEquals(OTHER_MEMBER, kept.get(OTHER));
        assertEquals(MEMBER, GroupInviteMembers.keptKey(GROUP_TWO, CONTACT));
        assertNull(GroupInviteMembers.keptKey(GROUP_TWO, OTHER));
    }

    @Test
    public void why_02_says_the_contact_is_in_the_group_once_after_our_invitation_of_the_last_two_minutes()
    {
        final byte[] alreadyIn = packet(GroupInviteMembers.WHY_ALREADY_IN, GROUP, MEMBER);

        // No invitation of ours: kept, nothing said.
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, alreadyIn, 69, T0));
        assertTrue(groups.said.isEmpty());

        // Our invitation, answered within two minutes: said, with the contact.
        GroupInviteMembers.invited(GROUP, CONTACT.toLowerCase(Locale.ROOT), T0);
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, alreadyIn, 69, T0 + GroupInviteMembers.SAY_WITHIN_MS - 1));
        assertEquals(Collections.singletonList(CONTACT), groups.said);
        // Once per invitation.
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, alreadyIn, 69, T0 + GroupInviteMembers.SAY_WITHIN_MS - 1));
        assertEquals(1, groups.said.size());

        // Two minutes after the invitation is too late.
        GroupInviteMembers.invited(GROUP, CONTACT, T0);
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, alreadyIn, 69, T0 + GroupInviteMembers.SAY_WITHIN_MS));
        assertEquals(1, groups.said.size());

        // An invitation of another contact, or to another group, is not this one.
        GroupInviteMembers.invited(GROUP, OTHER, T0);
        GroupInviteMembers.invited(GROUP_TWO, CONTACT, T0);
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, alreadyIn, 69, T0 + 1));
        assertEquals(1, groups.said.size());

        // why 01 answers an invitation without a word, and leaves the mark for a why 02.
        GroupInviteMembers.invited(GROUP, CONTACT, T0);
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, packet(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER),
                                               69, T0 + 1));
        assertEquals(1, groups.said.size());
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, alreadyIn, 69, T0 + 2));
        assertEquals(2, groups.said.size());
    }

    @Test
    public void leaving_or_deleting_the_group_forgets_its_entries()
    {
        GroupInviteMembers.keep(GROUP, CONTACT, MEMBER);
        GroupInviteMembers.keep(GROUP, OTHER, OTHER_MEMBER);
        GroupInviteMembers.keep(GROUP_TWO, CONTACT, MEMBER_TWO);

        GroupInviteMembers.forgetGroup(GROUP.toUpperCase(Locale.ROOT));
        assertTrue(GroupInviteMembers.kept(GROUP).isEmpty());
        assertEquals(MEMBER_TWO, GroupInviteMembers.keptKey(GROUP_TWO, CONTACT));

        GroupInviteMembers.forgetGroup(GROUP_TWO);
        assertTrue(GroupInviteMembers.kept(GROUP_TWO).isEmpty());
        // Nothing is left behind in the profile.
        assertTrue(rows.rows.toString(), rows.rows.isEmpty());
    }

    @Test
    public void removing_a_contact_forgets_theirs_in_every_group()
    {
        GroupInviteMembers.keep(GROUP, CONTACT, MEMBER);
        GroupInviteMembers.keep(GROUP, OTHER, OTHER_MEMBER);
        GroupInviteMembers.keep(GROUP_TWO, CONTACT, MEMBER_TWO);

        GroupInviteMembers.forgetContact(CONTACT.toLowerCase(Locale.ROOT));
        assertNull(GroupInviteMembers.keptKey(GROUP, CONTACT));
        assertNull(GroupInviteMembers.keptKey(GROUP_TWO, CONTACT));
        assertEquals(OTHER_MEMBER, GroupInviteMembers.keptKey(GROUP, OTHER));

        GroupInviteMembers.forgetContact(OTHER);
        assertTrue(rows.rows.toString(), rows.rows.isEmpty());
    }

    // ---- our invitations (GRP-23, docs/DESIGN-group-member-proof.md section 13) ----

    /** When we invite, at 1797000000000 ms since 1970. */
    private static final long WALL = 1_797_000_000_000L;

    @Test
    public void the_first_why_01_takes_our_record_of_the_invitation_and_a_why_02_leaves_it()
    {
        assertTrue(GroupInviteMembers.recordInvitation(GROUP.toUpperCase(Locale.ROOT),
                                                       CONTACT.toLowerCase(Locale.ROOT), WALL));
        assertEquals(WALL, GroupInviteMembers.invitedAt(GROUP, CONTACT));

        // why 02: the record waits for a why 01.
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, packet(GroupInviteMembers.WHY_ALREADY_IN, GROUP, MEMBER),
                                               69, T0, WALL + 1_000L));
        assertTrue(groups.joined.isEmpty());
        assertEquals(WALL, GroupInviteMembers.invitedAt(GROUP, CONTACT));
        // A why 01 of another contact, or of this contact for another group, is not this record.
        assertTrue(GroupInviteMembers.onPacket(groups, OTHER_FRIEND,
                                               packet(GroupInviteMembers.WHY_JOINED, GROUP, OTHER_MEMBER), 69, T0,
                                               WALL + 2_000L));
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, packet(GroupInviteMembers.WHY_JOINED, GROUP_TWO, MEMBER),
                                               69, T0, WALL + 2_000L));
        assertTrue(groups.joined.isEmpty());

        // why 01: taken, with how long ago we invited.
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, packet(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER), 69,
                                               T0, WALL + 60_000L));
        assertEquals(Collections.singletonList(GROUP + ":" + CONTACT + ":" + MEMBER + ":60000"), groups.joined);
        assertEquals(-1L, GroupInviteMembers.invitedAt(GROUP, CONTACT));
        // A second why 01, a new key of theirs too: nothing more.
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, packet(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER_TWO),
                                               69, T0, WALL + 61_000L));
        assertEquals(1, groups.joined.size());
        // Nothing of the records is left behind.
        for (final String key : rows.rows.keySet())
        {
            assertFalse(key, key.startsWith("kq_group_invited"));
        }
    }

    @Test
    public void a_record_of_any_age_is_taken_and_a_clock_set_back_reads_as_now()
    {
        GroupInviteMembers.recordInvitation(GROUP, CONTACT, WALL);
        assertEquals(GroupMemberProof.INVITED_KEEP_MS,
                     GroupInviteMembers.takeInvitation(GROUP, CONTACT, WALL + GroupMemberProof.INVITED_KEEP_MS));
        assertEquals(-1L, GroupInviteMembers.takeInvitation(GROUP, CONTACT, WALL));
        GroupInviteMembers.recordInvitation(GROUP, CONTACT, WALL);
        assertEquals(0L, GroupInviteMembers.takeInvitation(GROUP, CONTACT, WALL - 5_000L));
    }

    @Test
    public void a_record_goes_with_its_group_with_its_contact_and_once_thirty_days_old_at_the_next_one()
    {
        GroupInviteMembers.recordInvitation(GROUP, CONTACT, WALL);
        GroupInviteMembers.recordInvitation(GROUP, OTHER, WALL);
        GroupInviteMembers.recordInvitation(GROUP_TWO, CONTACT, WALL);

        GroupInviteMembers.forgetGroup(GROUP);
        assertEquals(-1L, GroupInviteMembers.invitedAt(GROUP, CONTACT));
        assertEquals(-1L, GroupInviteMembers.invitedAt(GROUP, OTHER));
        assertEquals(WALL, GroupInviteMembers.invitedAt(GROUP_TWO, CONTACT));

        GroupInviteMembers.forgetContact(CONTACT);
        assertEquals(-1L, GroupInviteMembers.invitedAt(GROUP_TWO, CONTACT));
        assertTrue(rows.rows.toString(), rows.rows.isEmpty());

        // A record thirty days old goes when the group's next one is written; a younger one stays.
        GroupInviteMembers.recordInvitation(GROUP, CONTACT, WALL);
        GroupInviteMembers.recordInvitation(GROUP, OTHER, WALL + 1L);
        GroupInviteMembers.recordInvitation(GROUP, repeat("45", 32), WALL + GroupMemberProof.INVITED_KEEP_MS);
        assertEquals(-1L, GroupInviteMembers.invitedAt(GROUP, CONTACT));
        assertEquals(WALL + 1L, GroupInviteMembers.invitedAt(GROUP, OTHER));

        // Nothing is kept or taken while the profile's database is closed.
        rows.open = false;
        final int writes = rows.writes;
        assertFalse(GroupInviteMembers.recordInvitation(GROUP_TWO, CONTACT, WALL));
        assertEquals(-1L, GroupInviteMembers.takeInvitation(GROUP, OTHER, WALL));
        assertEquals(writes, rows.writes);
    }

    @Test
    public void nothing_is_kept_while_the_profiles_database_is_closed()
    {
        rows.open = false;
        assertFalse(GroupInviteMembers.keep(GROUP, CONTACT, MEMBER));
        assertTrue(GroupInviteMembers.kept(GROUP).isEmpty());
        GroupInviteMembers.forgetGroup(GROUP);
        GroupInviteMembers.forgetContact(CONTACT);
        assertEquals(0, rows.writes);
        // What came stays unkept, and the rest of the packet still holds.
        assertTrue(GroupInviteMembers.onPacket(groups, FRIEND, packet(GroupInviteMembers.WHY_JOINED, GROUP, MEMBER),
                                               69, T0));
        assertEquals(0, rows.writes);
        assertEquals(Collections.singletonList(CONTACT + ":" + GROUP), groups.dropped);

        rows.open = true;
        assertNull(GroupInviteMembers.keptKey(GROUP, CONTACT));
    }

    // ---- the invite list ----

    @Test
    public void the_invite_list_offers_a_contact_until_their_kept_key_is_listed_in_the_group()
    {
        GroupInviteMembers.keep(GROUP, CONTACT, MEMBER);
        final FriendSelectSingle contact = new FriendSelectSingle("Contact one", CONTACT);
        final FriendSelectSingle other = new FriendSelectSingle("Contact two", OTHER.toLowerCase(Locale.ROOT));
        final FriendSelectSingle group = new FriendSelectSingle("A group", CONTACT, 2);
        final List<FriendSelectSingle> read = Arrays.asList(contact, other, group);

        // Not listed in the group now (left it): offered.
        assertTrue(GroupInviteMembers.contactsInGroup(GROUP).isEmpty());
        List<FriendSelectSingle> rowsShown = FriendSelectSingleActivity.arrange_rows(read, GroupInviteMembers.contactsInGroup(GROUP));
        assertEquals(read, rowsShown);
        assertFalse(contact.already_member);

        // Listed, online or offline: in the group, read but not chosen, after the rows that can be.
        groups.listed.add(MEMBER.toLowerCase(Locale.ROOT));
        final Set<String> in = GroupInviteMembers.contactsInGroup(GROUP);
        assertEquals(Collections.singleton(CONTACT), in);
        rowsShown = FriendSelectSingleActivity.arrange_rows(read, in);
        assertEquals(Arrays.asList(other, group, contact), rowsShown);
        assertTrue(contact.already_member);
        assertFalse(other.already_member);
        // A row that is not a contact is never marked.
        assertFalse(group.already_member);

        final FriendSelectSingleAdapter adapter = new FriendSelectSingleAdapter(
                RuntimeEnvironment.getApplication(), R.layout.friend_select_single_single_list_item_view_custom,
                new ArrayList<>(rowsShown));
        assertTrue(adapter.isEnabled(0));
        assertTrue(adapter.isEnabled(1));
        assertFalse(adapter.isEnabled(2));
        assertFalse(adapter.areAllItemsEnabled());

        // Not listed any more: choosable again, in the order read.
        groups.listed.clear();
        groups.listed.add(OTHER_MEMBER);
        rowsShown = FriendSelectSingleActivity.arrange_rows(read, GroupInviteMembers.contactsInGroup(GROUP));
        assertEquals(read, rowsShown);
        assertFalse(contact.already_member);
        final FriendSelectSingleAdapter again = new FriendSelectSingleAdapter(
                RuntimeEnvironment.getApplication(), R.layout.friend_select_single_single_list_item_view_custom,
                new ArrayList<>(rowsShown));
        assertTrue(again.isEnabled(0));
        assertTrue(again.areAllItemsEnabled());
        // Another group's list knows nothing of it.
        assertTrue(GroupInviteMembers.contactsInGroup(GROUP_TWO).isEmpty());
    }

    @Test
    public void a_member_the_group_exchange_links_to_a_contact_is_in_the_group_too()
    {
        groups.exchanged.put(OTHER_MEMBER, OTHER);
        assertTrue(GroupInviteMembers.contactsInGroup(GROUP).isEmpty());
        groups.listed.add(OTHER_MEMBER);
        assertEquals(Collections.singleton(OTHER), GroupInviteMembers.contactsInGroup(GROUP));

        // The pure rule, both ways, in either case.
        final Map<String, String> kept = new HashMap<>();
        kept.put(CONTACT.toLowerCase(Locale.ROOT), MEMBER.toLowerCase(Locale.ROOT));
        final Map<String, String> exchanged = new HashMap<>();
        exchanged.put(MEMBER_TWO, OTHER.toLowerCase(Locale.ROOT));
        assertEquals(new HashSet<>(Arrays.asList(CONTACT, OTHER)),
                     GroupInviteMembers.alreadyIn(kept, Arrays.asList(MEMBER, MEMBER_TWO), exchanged));
        assertEquals(Collections.singleton(CONTACT), GroupInviteMembers.alreadyIn(kept, Arrays.asList(MEMBER), exchanged));
        assertTrue(GroupInviteMembers.alreadyIn(kept, Collections.<String>emptyList(), exchanged).isEmpty());
        assertTrue(GroupInviteMembers.alreadyIn(null, null, null).isEmpty());
    }

    @Test
    public void the_group_exchange_gives_the_contacts_behind_one_groups_members()
    {
        TrifaToxService.orma = new InMemoryOrma();
        // The rows of links as GroupContactExchange.confirmClaim writes them: the group in lower case, the member upper.
        final String head = "kq_group_contact_member:";
        HelperGeneric.set_g_opts(head + GROUP + ":" + MEMBER,
                                 "{\"key\":\"" + CONTACT + "\",\"address\":\"\",\"confirmed\":true}");
        HelperGeneric.set_g_opts(head + GROUP + ":" + OTHER_MEMBER,
                                 "{\"key\":\"" + OTHER.toLowerCase(Locale.ROOT) + "\",\"address\":\"\",\"confirmed\":true}");
        // Another group's member; a key a LIKE without its escapes would take ("_" is any character there); a row
        // that names no contact.
        HelperGeneric.set_g_opts(head + GROUP_TWO + ":" + MEMBER_TWO, "{\"key\":\"" + OTHER + "\",\"confirmed\":true}");
        HelperGeneric.set_g_opts("kqXgroupXcontactXmember:" + GROUP + ":" + MEMBER_TWO,
                                 "{\"key\":\"" + OTHER + "\",\"confirmed\":true}");
        HelperGeneric.set_g_opts(head + GROUP + ":" + repeat("19", 32), "{\"address\":\"\",\"confirmed\":true}");
        // KHANDAQ (SEC-08): a member kept before the proof, or a claim, is no contact of the group.
        HelperGeneric.set_g_opts(head + GROUP + ":" + repeat("1A", 32), "{\"key\":\"" + OTHER + "\",\"address\":\"\"}");
        HelperGeneric.set_g_opts("kq_group_contact_claim:" + GROUP + ":" + repeat("1B", 32), "{\"key\":\"" + OTHER + "\"}");

        final Map<String, String> contacts = GroupContactExchange.contactsOfMembers(GROUP.toUpperCase(Locale.ROOT));
        assertEquals(2, contacts.size());
        assertEquals(CONTACT, contacts.get(MEMBER));
        assertEquals(OTHER, contacts.get(OTHER_MEMBER));
        assertEquals(Collections.singletonMap(MEMBER_TWO, OTHER), GroupContactExchange.contactsOfMembers(GROUP_TWO));
        // Only a chat id goes into the pattern.
        assertTrue(GroupContactExchange.contactsOfMembers("%").isEmpty());
        assertTrue(GroupContactExchange.contactsOfMembers(null).isEmpty());
        TrifaToxService.orma = null;
        assertTrue(GroupContactExchange.contactsOfMembers(GROUP).isEmpty());
    }

    @Test
    public void the_words_name_the_contact_as_the_list_shows_them()
    {
        final InMemoryOrma db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final FriendList named = new FriendList();
        named.tox_public_key_string = CONTACT;
        named.name = "Contact one";
        named.alias_name = "";
        db.insertIntoFriendList(named);
        final FriendList aliased = new FriendList();
        aliased.tox_public_key_string = OTHER;
        aliased.name = "Contact two";
        aliased.alias_name = "Their alias";
        db.insertIntoFriendList(aliased);

        assertEquals("Contact one", FriendSelectSingleActivity.contact_name(CONTACT));
        assertEquals("Their alias", FriendSelectSingleActivity.contact_name(OTHER));
        // A contact the database does not know: the label of their key, as elsewhere (docs/NAMES.md §5.2).
        assertEquals(HelperFriend.contact_fallback_label(MEMBER), FriendSelectSingleActivity.contact_name(MEMBER));
        assertTrue(FriendSelectSingleActivity.contact_name(MEMBER)
                                             .endsWith("#" + MEMBER.substring(58).toUpperCase(Locale.ROOT)));
        // The words themselves are pinned on the strings files (GroupInviteMembersWiringTest): unit tests run
        // without the app's resources.
    }

    // ---- sending: the member ----

    @Test
    public void why_02_goes_to_the_inviter_with_our_key_in_the_group()
    {
        assertTrue(GroupInviteMembers.send(groups, FRIEND, GROUP.toUpperCase(Locale.ROOT),
                                           GroupInviteMembers.WHY_ALREADY_IN, T0));
        assertEquals(Collections.singletonList(FRIEND), groups.sentTo);
        assertArrayEquals(GroupInviteMembers.build(GroupInviteMembers.WHY_ALREADY_IN, GROUP, OWN), groups.sent.get(0));
        // What the inviter reads of it: us, in that group.
        final GroupInviteMembers.Packet read = GroupInviteMembers.read(groups.sent.get(0), 69);
        assertNotNull(read);
        assertEquals(GROUP, read.groupId);
        assertEquals(OWN, read.memberKey);
    }

    @Test
    public void why_01_goes_once_we_joined_by_the_invitation_and_the_entry_points_share_the_minute()
    {
        assertTrue(GroupInviteMembers.joined(FRIEND, GROUP));
        assertEquals(Collections.singletonList(FRIEND), groups.sentTo);
        assertEquals(GroupInviteMembers.WHY_JOINED, groups.sent.get(0)[4]);
        assertArrayEquals(GroupInviteMembers.build(GroupInviteMembers.WHY_JOINED, GROUP, OWN), groups.sent.get(0));
        // The same contact and group within the minute: nothing more, whatever the reason.
        assertFalse(GroupInviteMembers.alreadyIn(FRIEND, GROUP));
        assertEquals(1, groups.sent.size());
        // Another contact who invited us there gets theirs.
        assertTrue(GroupInviteMembers.alreadyIn(OTHER_FRIEND, GROUP));
        assertEquals(Arrays.asList(FRIEND, OTHER_FRIEND), groups.sentTo);
    }

    @Test
    public void at_most_one_packet_per_contact_and_group_in_a_minute()
    {
        assertTrue(GroupInviteMembers.send(groups, FRIEND, GROUP, GroupInviteMembers.WHY_ALREADY_IN, T0));
        assertFalse(GroupInviteMembers.send(groups, FRIEND, GROUP, GroupInviteMembers.WHY_ALREADY_IN,
                                            T0 + GroupInviteMembers.REPEAT_MS - 1));
        assertFalse(GroupInviteMembers.send(groups, FRIEND, GROUP, GroupInviteMembers.WHY_JOINED, T0 + 1));
        assertEquals(1, groups.attempts);
        // Another group, or another contact, is a minute of its own.
        assertTrue(GroupInviteMembers.send(groups, FRIEND, GROUP_TWO, GroupInviteMembers.WHY_ALREADY_IN, T0 + 1));
        assertTrue(GroupInviteMembers.send(groups, OTHER_FRIEND, GROUP, GroupInviteMembers.WHY_ALREADY_IN, T0 + 1));
        // A minute later the next invitation is answered again.
        assertTrue(GroupInviteMembers.send(groups, FRIEND, GROUP, GroupInviteMembers.WHY_ALREADY_IN,
                                           T0 + GroupInviteMembers.REPEAT_MS));
        assertEquals(Arrays.asList(FRIEND, FRIEND, OTHER_FRIEND, FRIEND), groups.sentTo);
    }

    @Test
    public void a_packet_toxcore_refused_is_not_retried_and_the_next_invitation_asks_again()
    {
        groups.takes = false;
        assertFalse(GroupInviteMembers.send(groups, FRIEND, GROUP, GroupInviteMembers.WHY_ALREADY_IN, T0));
        assertEquals(1, groups.attempts);
        assertTrue(groups.sent.isEmpty());
        // Nothing asks again on its own; the next invitation does, at once.
        groups.takes = true;
        assertTrue(GroupInviteMembers.send(groups, FRIEND, GROUP, GroupInviteMembers.WHY_ALREADY_IN, T0 + 1));
        assertEquals(2, groups.attempts);
        assertEquals(1, groups.sent.size());
    }

    @Test
    public void nothing_goes_to_a_relay_or_for_a_group_we_are_not_in_or_without_our_key_there()
    {
        // A push relay is a friend in toxcore, never a contact.
        assertFalse(GroupInviteMembers.send(groups, RELAY_FRIEND, GROUP, GroupInviteMembers.WHY_JOINED, T0));
        // A group we are not in (or left: toxcore keeps it only for the leave notice).
        assertFalse(GroupInviteMembers.send(groups, FRIEND, STRANGE_GROUP, GroupInviteMembers.WHY_JOINED, T0));
        // A friend toxcore gives no key for, or a chat id that is not one.
        assertFalse(GroupInviteMembers.send(groups, 99L, GROUP, GroupInviteMembers.WHY_JOINED, T0));
        assertFalse(GroupInviteMembers.send(groups, FRIEND, GROUP.substring(1), GroupInviteMembers.WHY_JOINED, T0));
        assertFalse(GroupInviteMembers.send(groups, FRIEND, null, GroupInviteMembers.WHY_JOINED, T0));
        // Our own key there unread.
        groups.own.put(3L, "-1");
        assertFalse(GroupInviteMembers.send(groups, FRIEND, GROUP, GroupInviteMembers.WHY_JOINED, T0));
        assertEquals(0, groups.attempts);
    }

    // ---- helpers ----

    private void assertDropped(final byte[] data, final long length)
    {
        assertNull(GroupInviteMembers.accepted(groups, data, length));
        assertFalse(GroupInviteMembers.onPacket(groups, FRIEND, data, length, T0));
        assertNothingTaken();
    }

    private void assertNothingTaken()
    {
        assertTrue(rows.rows.isEmpty());
        assertTrue(groups.dropped.isEmpty());
        assertTrue(groups.said.isEmpty());
        assertTrue(groups.changed.isEmpty());
    }

    private static byte[] packet(final byte why, final String groupId, final String key)
    {
        final byte[] packet = GroupInviteMembers.build(why, groupId, key);
        assertNotNull(packet);
        return packet;
    }

    private static byte[] with(final byte[] packet, final int index, final int value)
    {
        final byte[] changed = packet.clone();
        changed[index] = (byte) value;
        return changed;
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

    /** toxcore and the app, as far as packet 162 asks them. */
    private static final class FakeGroups implements GroupInviteMembers.Groups
    {
        final Map<String, Long> numbers = new HashMap<>();
        final Map<Long, String> own = new HashMap<>();
        final Map<Long, String> friends = new HashMap<>();
        final Set<String> relays = new HashSet<>();
        boolean takes = true;
        int attempts = 0;
        final List<Long> sentTo = new ArrayList<>();
        final List<byte[]> sent = new ArrayList<>();
        final List<String> dropped = new ArrayList<>();
        final List<String> said = new ArrayList<>();
        final List<String> changed = new ArrayList<>();
        /** The members listed in GROUP now. */
        final Set<String> listed = new HashSet<>();
        /** The group exchange's members of GROUP: member key -> contact key. */
        final Map<String, String> exchanged = new HashMap<>();

        void group(final String groupId, final long number, final String ownKey)
        {
            numbers.put(groupId, number);
            own.put(number, ownKey);
        }

        @Override
        public long groupNumber(final String groupId)
        {
            final Long number = numbers.get(groupId);
            return number == null ? -1L : number;
        }

        @Override
        public String ownKey(final long groupNum)
        {
            return own.get(groupNum);
        }

        @Override
        public String friendKey(final long friendNumber)
        {
            return friends.get(friendNumber);
        }

        @Override
        public boolean isRelay(final String friendKey)
        {
            return relays.contains(friendKey);
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            attempts++;
            if (!takes)
            {
                return false;
            }
            sentTo.add(friendNumber);
            sent.add(packet.clone());
            return true;
        }

        @Override
        public void dropWaitingInvitation(final String contactKey, final String groupId)
        {
            dropped.add(contactKey + ":" + groupId);
        }

        @Override
        public void sayAlreadyIn(final String contactKey)
        {
            said.add(contactKey);
        }

        @Override
        public void membersChanged(final String groupId)
        {
            changed.add(groupId);
        }

        @Override
        public Collection<String> listedMembers(final String groupId)
        {
            return GROUP.equals(groupId) ? new HashSet<>(listed) : new HashSet<String>();
        }

        @Override
        public Map<String, String> exchangedMembers(final String groupId)
        {
            return GROUP.equals(groupId) ? new HashMap<>(exchanged) : new HashMap<String, String>();
        }

        /** GRP-23: "group:contact:member:ms ago" of each contact who joined by our invitation. */
        final List<String> joined = new ArrayList<>();

        @Override
        public void joinedByInvitation(final String groupId, final String contactKey, final String memberKey,
                                       final long invitedMsAgo)
        {
            joined.add(groupId + ":" + contactKey + ":" + memberKey + ":" + invitedMsAgo);
        }
    }
}
