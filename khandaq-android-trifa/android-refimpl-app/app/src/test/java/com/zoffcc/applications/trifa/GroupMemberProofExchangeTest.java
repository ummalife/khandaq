package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md): the group exchange as it runs (GroupContactExchange's
 * receive path, its rows in an in-memory database, toxcore's stand-in of GroupRelayedHistoryTest) with the proof of
 * GroupMemberProof. A member whose offer names one of our contacts is linked to nobody, hears nothing, and the contact
 * is asked; only the contact's yes links them and sends the accept; their no drops the claim, keeps a quiet day, and
 * takes away a contact the exchange made. An accept never adds a contact; a member kept before the proof is a claim;
 * our new key in a group offers itself to the members we are linked with. GRP-23 (section 13): a contact who joins by
 * our invitation gets a silent offer to a contact (63) to the key they name, which only a member whose ID is a contact
 * takes, and our record of the invitation and that offer go with the group and with the contact.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupRelayedHistoryTest.Tox.class})
public class GroupMemberProofExchangeTest
{
    private static final long PERSON_E = 5L;
    private static final String PERSON_E_KEY = key("A1");
    /** Our ID: the key of 32 bytes 5A with the antispam DE AD BE EF and the check 60 42. */
    private static final String OWN = repeat("5A", 32) + "DEADBEEF6042";
    /** Carol, a contact of ours: the key 3C, the antispam 01 02 03 04 and the check 02 06. */
    private static final String CAROL = repeat("3C", 32);
    private static final String CAROL_ID = CAROL + "01020304" + "0206";
    private static final long CAROL_NUMBER = 11L;
    /** Dawud, another contact of ours. */
    private static final String DAWUD = key("D4");
    private static final long DAWUD_NUMBER = 12L;
    /** Our key in the group, and the one a join again gives us. */
    private static final String OUR_KEY = key("0E");
    private static final String OUR_NEW_KEY = key("0F");
    private static final byte[] NONCE = {1, 2, 3, 4, 5, 6, 7, 8};
    private static final byte[] NEXT_NONCE = {8, 7, 6, 5, 4, 3, 2, 1};

    /** The caches of the receive paths are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private GroupContactExchange.Groups appGroups;
    private GroupMemberProof.Native appNative;
    private Executor appWork;
    private GroupContactExchange.Scan appScan;
    private GroupInviteMembers.Groups appInviteGroups;
    private String group;
    private ToxGroups groups;
    private ToxFriends friends;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appGroups = GroupContactExchange.GROUPS;
        appNative = GroupMemberProof.NATIVE;
        appWork = GroupMemberProof.WORK;
        appScan = GroupContactExchange.SCAN;
        appInviteGroups = GroupInviteMembers.GROUPS;
        GroupInviteMembers.GROUPS = new InviteGroups();
        GroupMemberProof.WORK = Runnable::run;
        GroupMemberProof.forgetRun();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6E);
        chatId[31] = (byte) n;
        GroupRelayedHistoryTest.Tox.reset(800L + n, chatId);
        GroupRelayedHistoryTest.Tox.member(PERSON_E, PERSON_E_KEY, "Marble");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupRelayedHistoryTest.Tox.group).toLowerCase(Locale.ROOT);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);

        groups = new ToxGroups(group);
        GroupContactExchange.GROUPS = groups;
        friends = new ToxFriends(group);
        GroupMemberProof.NATIVE = friends;
        contact(CAROL, CAROL_NUMBER);
        contact(DAWUD, DAWUD_NUMBER);
    }

    @After
    public void tearDown() throws Exception
    {
        settle();
        GroupContactExchange.GROUPS = appGroups;
        GroupMemberProof.NATIVE = appNative;
        GroupMemberProof.WORK = appWork;
        GroupContactExchange.SCAN = appScan;
        GroupInviteMembers.GROUPS = appInviteGroups;
        TrifaToxService.orma = null;
        GroupRelayedHistoryTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void an_offer_naming_a_contact_links_nothing_tells_the_member_nothing_and_asks_the_contact() throws Exception
    {
        offerComes(CAROL_ID, NONCE);

        // Nothing shows PersonE as Carol.
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertNull(GroupContactExchange.idOfMember(group, PERSON_E_KEY));
        assertTrue(GroupContactExchange.contactsOfMembers(group).isEmpty());
        assertTrue(GroupContactExchange.membersOfContact(CAROL).isEmpty());
        assertNull(GroupContactExchange.contactOfMemberKey(PERSON_E_KEY));
        // PersonE hears nothing: neither an accept nor our ID.
        assertTrue(groups.sent.isEmpty());
        // The ID of her offer is not kept as Carol's.
        assertNull(ContactIds.addressOf(CAROL));
        // A claim, whose accept waits, and the question went to Carol.
        final List<GroupContactExchange.Claim> claims = GroupContactExchange.claimsOfContact(CAROL);
        assertEquals(1, claims.size());
        assertTrue(claims.get(0).acceptWaits);
        assertFalse(claims.get(0).confirmed);
        assertEquals(1, friends.sentTo(CAROL_NUMBER).size());
        assertArrayEquals(question(), friends.sentTo(CAROL_NUMBER).get(0));
        // Asked once a connection: a copy of the offer a minute later asks nothing more.
        aMinuteLater();
        offerComes(CAROL_ID, NEXT_NONCE);
        assertEquals(1, friends.sentTo(CAROL_NUMBER).size());
        // Her next connection asks again.
        GroupMemberProof.onConnectionChanged(CAROL, ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value,
                                             ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value);
        assertEquals(2, friends.sentTo(CAROL_NUMBER).size());
    }

    @Test
    public void the_contacts_yes_links_the_member_keeps_the_id_and_sends_the_waiting_accept() throws Exception
    {
        groups.online.add(PERSON_E_KEY);
        offerComes(CAROL_ID, NONCE);
        assertTrue(groups.sent.isEmpty());

        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);

        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertEquals(CAROL_ID, GroupContactExchange.idOfMember(group, PERSON_E_KEY));
        assertEquals(Collections.singletonMap(PERSON_E_KEY, CAROL), GroupContactExchange.contactsOfMembers(group));
        assertEquals(1, GroupContactExchange.membersOfContact(CAROL).size());
        assertEquals(CAROL_ID, ContactIds.addressOf(CAROL));
        assertTrue(GroupContactExchange.claimsOfContact(CAROL).isEmpty());
        // The accept that waited went: our ID and the nonce of her offer.
        assertEquals(1, groups.sent.size());
        final GroupContactPackets.Packet accept = GroupContactPackets.parse(groups.sent.get(0), groups.sent.get(0).length);
        assertNotNull(accept);
        assertFalse(accept.isOffer());
        assertEquals(OWN, accept.addressHex());
        assertEquals(GroupContactPackets.toHex(NONCE, 0, NONCE.length).toLowerCase(Locale.ROOT), accept.nonceHex());
        // The link keeps our key in the group.
        assertEquals(OUR_KEY, GroupContactExchange.linksOfGroup(group).get(0).selfKey);
        // Linked, a new offer of hers is answered at once and asks Carol nothing.
        aMinuteLater();
        final int asked = friends.sentTo(CAROL_NUMBER).size();
        offerComes(CAROL_ID, NEXT_NONCE);
        assertEquals(2, groups.sent.size());
        assertEquals(asked, friends.sentTo(CAROL_NUMBER).size());
    }

    @Test
    public void an_accept_that_waits_goes_when_the_member_comes_online() throws Exception
    {
        offerComes(CAROL_ID, NONCE);
        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);
        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertTrue(groups.sent.isEmpty());
        assertTrue(GroupContactExchange.linksOfGroup(group).get(0).acceptWaits);

        groups.online.add(PERSON_E_KEY);
        assertEquals(1, GroupContactExchange.sendWaitingAccepts(group));
        assertEquals(1, groups.sent.size());
        assertFalse(GroupContactExchange.linksOfGroup(group).get(0).acceptWaits);
        assertEquals(0, GroupContactExchange.sendWaitingAccepts(group));
    }

    @Test
    public void the_contacts_no_drops_the_claim_silently_and_keeps_a_quiet_day() throws Exception
    {
        groups.online.add(PERSON_E_KEY);
        offerComes(CAROL_ID, NONCE);
        answer(CAROL_NUMBER, GroupMemberProof.WHY_NO);

        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertTrue(GroupContactExchange.claimsOfContact(CAROL).isEmpty());
        assertTrue(groups.sent.isEmpty());
        assertTrue(friends.removed.isEmpty());
        // A contact the person added stays; her next offer that day asks nothing.
        aMinuteLater();
        offerComes(CAROL_ID, NEXT_NONCE);
        assertTrue(GroupContactExchange.claimsOfContact(CAROL).isEmpty());
        assertEquals(1, friends.sentTo(CAROL_NUMBER).size());
        assertTrue(GroupContactExchange.deniedMsAgo(group, PERSON_E_KEY, CAROL, System.currentTimeMillis()) >= 0);
    }

    @Test
    public void an_answer_of_another_contact_or_about_another_member_changes_nothing() throws Exception
    {
        offerComes(CAROL_ID, NONCE);
        answer(DAWUD_NUMBER, GroupMemberProof.WHY_YES);
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        GroupMemberProof.handle(CAROL_NUMBER, new GroupMemberProof.Packet(
                GroupMemberProof.WHY_YES, GroupMemberProof.subject(group, key("B2"))), 0L);
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertEquals(1, GroupContactExchange.claimsOfContact(CAROL).size());
    }

    @Test
    public void a_contact_the_exchange_made_goes_with_its_contacts_no_and_one_the_person_made_stays()
    {
        assertTrue(GroupContactExchange.keepClaim(group, PERSON_E_KEY, CAROL, null, "Marble", "0102030405060708",
                                                  false, true));
        answer(CAROL_NUMBER, GroupMemberProof.WHY_NO);
        assertEquals(Collections.singletonList(CAROL), friends.removed);

        // Behind a link elsewhere, the contact stays.
        friends.removed.clear();
        assertTrue(GroupContactExchange.keepClaim(group, key("B2"), DAWUD, null, "Birch", "", false, false));
        answer(DAWUD_NUMBER, GroupMemberProof.WHY_YES, key("B2"));
        assertEquals(DAWUD, GroupContactExchange.contactOfMember(group, key("B2")));
        assertTrue(GroupContactExchange.keepClaim(group, PERSON_E_KEY, DAWUD, null, "Marble", "", false, true));
        answer(DAWUD_NUMBER, GroupMemberProof.WHY_NO);
        assertTrue(friends.removed.isEmpty());
    }

    @Test
    public void an_accept_naming_a_key_that_is_no_contact_adds_nobody_and_the_offer_waits() throws Exception
    {
        groups.online.add(PERSON_E_KEY);
        assertEquals(GroupContactExchange.Offered.SENT,
                     GroupContactExchange.offer(group, PERSON_E_KEY, "Marble", System.currentTimeMillis()));
        final byte[] ours = groups.sent.get(0);
        final GroupContactPackets.Packet offer = GroupContactPackets.parse(ours, ours.length);
        assertNotNull(offer);
        final String stranger = repeat("77", 32);
        final String strangerId = stranger + "01020304" + checkOf(stranger, "01020304");
        acceptComes(strangerId, GroupContactPackets.fromHex(offer.nonceHex(), GroupContactPackets.NONCE_BYTES));

        assertNull(HelperFriend.lookup_friendlist_by_pubkey(stranger));
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertTrue(GroupContactExchange.claimsOfContact(stranger).isEmpty());
        assertNotNull(HelperGeneric.get_g_opts("kq_group_contact_offer:" + offer.nonceHex()));
    }

    @Test
    public void an_accept_to_our_offer_naming_a_contact_is_a_claim_until_they_say_yes() throws Exception
    {
        groups.online.add(PERSON_E_KEY);
        assertEquals(GroupContactExchange.Offered.SENT,
                     GroupContactExchange.offer(group, PERSON_E_KEY, "Marble", System.currentTimeMillis()));
        final GroupContactPackets.Packet offer = GroupContactPackets.parse(groups.sent.get(0), groups.sent.get(0).length);
        acceptComes(CAROL_ID, GroupContactPackets.fromHex(offer.nonceHex(), GroupContactPackets.NONCE_BYTES));

        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertEquals(1, GroupContactExchange.claimsOfContact(CAROL).size());
        assertFalse(GroupContactExchange.claimsOfContact(CAROL).get(0).acceptWaits);
        assertNull(HelperGeneric.get_g_opts("kq_group_contact_offer:" + offer.nonceHex()));
        assertArrayEquals(question(), friends.sentTo(CAROL_NUMBER).get(0));
        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);
        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        // No accept of ours answers their accept.
        assertEquals(1, groups.sent.size());
    }

    @Test
    public void a_member_kept_before_the_proof_is_a_claim_until_its_contact_says_yes()
    {
        HelperGeneric.set_g_opts("kq_group_contact_member:" + group + ":" + PERSON_E_KEY,
                                 "{\"key\":\"" + CAROL + "\",\"address\":\"" + CAROL_ID + "\"}");
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertTrue(GroupContactExchange.contactsOfMembers(group).isEmpty());
        final List<GroupContactExchange.Claim> claims = GroupContactExchange.claimsOfContact(CAROL);
        assertEquals(1, claims.size());
        assertEquals(0L, claims.get(0).since);
        // It waits for its answer for good, and is asked at Carol's connection.
        GroupContactExchange.pruneClaims(System.currentTimeMillis() + 400L * 24L * 60L * 60L * 1000L);
        assertEquals(1, GroupContactExchange.claimsOfContact(CAROL).size());
        assertEquals(1, GroupMemberProof.ask(CAROL));
        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);
        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
    }

    /**
     * KHANDAQ (inbox #161, section 8): a link kept before the proof waits for its contact while that contact is ours,
     * and the member's screen says so; a claim made since, a link, a member of no record and a link to someone who is
     * no contact of ours say nothing.
     */
    @Test
    public void a_link_kept_before_the_proof_waits_for_its_contact_while_they_are_ours()
    {
        HelperGeneric.set_g_opts("kq_group_contact_member:" + group + ":" + PERSON_E_KEY,
                                 "{\"key\":\"" + CAROL + "\",\"address\":\"" + CAROL_ID + "\"}");
        assertTrue(GroupContactExchange.keptLinkWaits(group, PERSON_E_KEY));
        assertTrue(GroupContactExchange.keptLinkWaits(group.toUpperCase(Locale.ROOT),
                                                      PERSON_E_KEY.toLowerCase(Locale.ROOT)));
        assertNull("it is no link", GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        // A claim made since, of the same contact: nothing, an impostor's included.
        final String personC = key("B2");
        assertTrue(GroupContactExchange.keepClaim(group, personC, CAROL, CAROL_ID, "Birch", "", false, false));
        assertFalse("a claim made since", GroupContactExchange.keptLinkWaits(group, personC));
        assertFalse("no record", GroupContactExchange.keptLinkWaits(group, key("C3")));
        HelperGeneric.set_g_opts("kq_group_contact_member:" + group + ":" + key("C3"),
                                 "{\"key\":\"" + key("E5") + "\",\"address\":\"\"}");
        assertFalse("a link to someone who is no contact of ours",
                    GroupContactExchange.keptLinkWaits(group, key("C3")));

        // Carol's yes: a link, the line goes.
        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);
        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertFalse("a link", GroupContactExchange.keptLinkWaits(group, PERSON_E_KEY));
    }

    @Test
    public void a_claim_goes_after_thirty_days_and_with_its_contact()
    {
        assertTrue(GroupContactExchange.keepClaim(group, PERSON_E_KEY, CAROL, CAROL_ID, "Marble", "", false, false));
        GroupContactExchange.pruneClaims(System.currentTimeMillis() + GroupMemberProof.CLAIM_KEEP_MS - 60_000L);
        assertEquals(1, GroupContactExchange.claimsOfContact(CAROL).size());
        GroupContactExchange.pruneClaims(System.currentTimeMillis() + GroupMemberProof.CLAIM_KEEP_MS + 60_000L);
        assertTrue(GroupContactExchange.claimsOfContact(CAROL).isEmpty());

        assertTrue(GroupContactExchange.keepClaim(group, PERSON_E_KEY, CAROL, CAROL_ID, "Marble", "", false, false));
        GroupContactExchange.forgetClaimsOf(CAROL);
        assertTrue(GroupContactExchange.claimsOfContact(CAROL).isEmpty());
    }

    @Test
    public void our_new_key_in_the_group_offers_itself_silently_to_the_members_we_are_linked_with() throws Exception
    {
        assertTrue(GroupContactExchange.keepClaim(group, PERSON_E_KEY, CAROL, CAROL_ID, "Marble", "", false, false));
        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);
        assertEquals(OUR_KEY, GroupContactExchange.linksOfGroup(group).get(0).selfKey);

        // The same key: nothing.
        assertEquals(0, GroupContactExchange.ownKeyChanged(group, OUR_KEY, System.currentTimeMillis()));
        assertTrue(groups.sent.isEmpty());
        // A join again: PersonE hears our offer from the new key once online.
        groups.ownKey = OUR_NEW_KEY;
        assertEquals(1, GroupContactExchange.ownKeyChanged(group, OUR_NEW_KEY, System.currentTimeMillis()));
        assertTrue(groups.sent.isEmpty());
        assertTrue(GroupContactExchange.waitsFor(group, PERSON_E_KEY, System.currentTimeMillis()));
        assertEquals(OUR_NEW_KEY, GroupContactExchange.linksOfGroup(group).get(0).selfKey);
        groups.online.add(PERSON_E_KEY);
        assertEquals(1, GroupContactExchange.tryWaitingOffers(group, System.currentTimeMillis()));
        final GroupContactPackets.Packet offer = GroupContactPackets.parse(groups.sent.get(0), groups.sent.get(0).length);
        assertNotNull(offer);
        assertTrue(offer.isOffer());
        // Her accept finds her linked to Carol already: the offer is done, nothing is asked.
        final int asked = friends.sentTo(CAROL_NUMBER).size();
        acceptComes(CAROL_ID, GroupContactPackets.fromHex(offer.nonceHex(), GroupContactPackets.NONCE_BYTES));
        assertNull(HelperGeneric.get_g_opts("kq_group_contact_offer:" + offer.nonceHex()));
        assertEquals(asked, friends.sentTo(CAROL_NUMBER).size());
        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        // A link whose contact is gone offers nothing.
        db.deleteFromFriendList().tox_public_key_stringEq(CAROL).execute();
        assertEquals(0, GroupContactExchange.ownKeyChanged(group, key("10"), System.currentTimeMillis()));
    }

    @Test
    public void we_answer_only_about_ourselves_and_at_most_thirty_times_a_minute()
    {
        final byte[] ours = GroupMemberProof.subject(group, OUR_KEY);
        final byte[] personEs = GroupMemberProof.subject(group, PERSON_E_KEY);
        GroupMemberProof.handle(DAWUD_NUMBER, new GroupMemberProof.Packet(GroupMemberProof.WHY_QUESTION, ours), 0L);
        GroupMemberProof.handle(DAWUD_NUMBER, new GroupMemberProof.Packet(GroupMemberProof.WHY_QUESTION, personEs), 1L);
        assertArrayEquals(GroupMemberProof.build(GroupMemberProof.WHY_YES, ours), friends.sentTo(DAWUD_NUMBER).get(0));
        assertArrayEquals(GroupMemberProof.build(GroupMemberProof.WHY_NO, personEs), friends.sentTo(DAWUD_NUMBER).get(1));
        // A key we had in the group before is ours too.
        friends.former.add(key("0D"));
        GroupMemberProof.handle(DAWUD_NUMBER, new GroupMemberProof.Packet(
                GroupMemberProof.WHY_QUESTION, GroupMemberProof.subject(group, key("0D"))), 2L);
        assertEquals(GroupMemberProof.WHY_YES, friends.sentTo(DAWUD_NUMBER).get(2)[4]);
        for (long t = 3L; t < 40L; t++)
        {
            GroupMemberProof.handle(DAWUD_NUMBER, new GroupMemberProof.Packet(GroupMemberProof.WHY_QUESTION, ours), t);
        }
        assertEquals(GroupMemberProof.ANSWER_LIMIT, friends.sentTo(DAWUD_NUMBER).size());
    }

    @Test
    public void the_proof_is_wired_where_the_app_meets_toxcore()
    {
        final String main = read("MainActivity.java");
        final int ids = main.indexOf("ContactIds.onConnectionChanged(friend_number, f.tox_public_key_string,");
        assertTrue(ids > 0);
        assertTrue(main.indexOf("GroupMemberProof.onConnectionChanged(f.tox_public_key_string, f.TOX_CONNECTION_real, "
                                + "a_TOX_CONNECTION);", ids) > ids);
        final String invite = read("GroupInviteMembers.java");
        final int first = invite.indexOf("static void onPacket(final long friendNumber, @Nullable final byte[] data, "
                                         + "final long length)");
        assertTrue(first > 0);
        final int proof = invite.indexOf("if (GroupMemberProof.onPacket(friendNumber, data, length))", first);
        final int older = invite.indexOf("onPacket(GROUPS, friendNumber, data, length, SystemClock.elapsedRealtime());",
                                         first);
        assertTrue(proof > first && older > proof);
        assertTrue(read("HelperFriend.java").contains("GroupContactExchange.forgetClaimsOf(friend_pubkey);"));
        assertTrue(read("OwnGroupKeys.java").contains("GroupContactExchange.ownKeyChangedLater(groupIdentifier, key);"));
        final String exchange = read("GroupContactExchange.java");
        final String accept = method(exchange, "static boolean accept(final Context context, final AirRequestStore.Pending");
        final int claim = accept.indexOf("keepClaim(offer.groupId, offer.memberKey, pending.publicKey, offer.address,");
        final int request = accept.indexOf("HelperFriend.add_friend_real(offer.address,");
        assertTrue(claim > 0 && request > claim);
        assertFalse(accept.contains("rememberMember("));
        assertEquals(1, count(accept, "ContactIds.learn(offer.address);"));
        assertTrue(accept.indexOf("if (actions.keepId)") < accept.indexOf("ContactIds.learn(offer.address);"));
        assertFalse(exchange.contains("rememberMember("));
        final String onAccept = method(exchange, "private static void onAccept(final String gid, final String member,");
        assertFalse(onAccept.contains("addAsked("));
        // GRP-23: toxcore's invitation keeps our record, the app's 162 starts the offer, removing a contact drops it.
        final String invited = method(invite, "static void invited(@Nullable final String groupId, "
                                              + "@Nullable final String contactKey)");
        assertTrue(invited.contains("recordInvitation(groupId, contactKey, System.currentTimeMillis());"));
        assertTrue(invite.contains("GroupContactExchange.offerToContactLater(groupId, memberKey, contactKey, "
                                   + "invitedMsAgo);"));
        assertTrue(read("HelperFriend.java").contains("GroupContactExchange.forgetOffersFor(friend_pubkey);"));
        final String helperGroup = read("HelperGroup.java");
        assertEquals(2, count(helperGroup, "GroupInviteMembers.invited(group_identifier, friend_public_key);"));
        assertEquals(2, count(helperGroup, "GroupInviteMembers.forgetGroup(group_identifier);"));
        assertEquals(2, count(helperGroup, "GroupContactExchange.groupLeft(group_identifier);"));
    }

    // ---- GRP-23: a contact who joins by our invitation (section 13) ----

    /** The mutant of record: a 63 of a member whose ID is no contact must never show a card. */
    @Test
    public void an_offer_to_a_contact_from_a_member_whose_id_is_no_contact_shows_no_card_and_sends_nothing()
            throws Exception
    {
        final String stranger = repeat("77", 32);
        final String strangerId = stranger + "01020304" + checkOf(stranger, "01020304");
        groups.online.add(PERSON_E_KEY);
        offerToContactComes(strangerId, NONCE);

        assertNull(AirRequestStore.find(stranger));
        assertTrue(AirRequestStore.snapshot().isEmpty());
        assertTrue(GroupContactExchange.claimsOfContact(stranger).isEmpty());
        assertNull(HelperFriend.lookup_friendlist_by_pubkey(stranger));
        assertTrue(groups.sent.isEmpty());
        assertTrue(friends.sent.isEmpty());
        // The same member's offer to anyone (61) is the request card, as before.
        aMinuteLater();
        offerComes(strangerId, NEXT_NONCE);
        assertNotNull(AirRequestStore.find(stranger));
    }

    @Test
    public void an_offer_to_a_contact_from_a_member_whose_id_is_a_contact_is_their_offer() throws Exception
    {
        groups.online.add(PERSON_E_KEY);
        offerToContactComes(CAROL_ID, NONCE);

        assertTrue(AirRequestStore.snapshot().isEmpty());
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertTrue(groups.sent.isEmpty());
        final List<GroupContactExchange.Claim> claims = GroupContactExchange.claimsOfContact(CAROL);
        assertEquals(1, claims.size());
        assertTrue(claims.get(0).acceptWaits);
        assertArrayEquals(question(), friends.sentTo(CAROL_NUMBER).get(0));
        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);
        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertEquals(1, groups.sent.size());
        final GroupContactPackets.Packet accept = sentToMember(0);
        assertNotNull(accept);
        assertFalse(accept.isOffer());
        assertEquals(GroupContactPackets.toHex(NONCE, 0, NONCE.length).toLowerCase(Locale.ROOT), accept.nonceHex());
    }

    @Test
    public void a_contact_who_joins_by_our_invitation_gets_a_silent_offer_to_a_contact_and_both_end_linked()
            throws Exception
    {
        assertTrue(GroupInviteMembers.recordInvitation(group, CAROL, System.currentTimeMillis() - 60_000L));
        joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, PERSON_E_KEY);

        // PersonE, the key Carol named, is not online: the offer waits; nothing is said or shown.
        assertTrue(GroupContactExchange.waitsFor(group, PERSON_E_KEY, System.currentTimeMillis()));
        assertTrue(groups.sent.isEmpty());
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertEquals(-1L, GroupInviteMembers.invitedAt(group, CAROL));
        // A second why 01 of Carol makes nothing more: the first took the record.
        final String offered = offerTo(PERSON_E_KEY);
        assertNotNull(offered);
        joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, PERSON_E_KEY);
        assertEquals(offered, offerTo(PERSON_E_KEY));

        // Once she is online it goes as an offer to a contact, with our ID.
        groups.online.add(PERSON_E_KEY);
        assertEquals(1, GroupContactExchange.tryWaitingOffers(group, System.currentTimeMillis()));
        final GroupContactPackets.Packet offer = sentToMember(0);
        assertNotNull(offer);
        assertTrue(offer.isToContact());
        assertEquals(OWN, offer.addressHex());

        // Her accept names Carol: a claim and the question to Carol, whose yes links them.
        acceptComes(CAROL_ID, GroupContactPackets.fromHex(offer.nonceHex(), GroupContactPackets.NONCE_BYTES));
        assertNull(GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertArrayEquals(question(), friends.sentTo(CAROL_NUMBER).get(0));
        answer(CAROL_NUMBER, GroupMemberProof.WHY_YES);
        assertEquals(CAROL, GroupContactExchange.contactOfMember(group, PERSON_E_KEY));
        assertNull(offerTo(PERSON_E_KEY));
    }

    @Test
    public void no_offer_to_a_contact_without_a_fresh_record_or_for_a_member_linked_blocked_hidden_or_offered()
    {
        final long now = System.currentTimeMillis();
        // No record of ours.
        joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, PERSON_E_KEY);
        assertNull(offerTo(PERSON_E_KEY));
        // A why 02: nothing, and the record stays.
        GroupInviteMembers.recordInvitation(group, CAROL, now);
        joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_ALREADY_IN, PERSON_E_KEY);
        assertNull(offerTo(PERSON_E_KEY));
        assertEquals(now, GroupInviteMembers.invitedAt(group, CAROL));
        // A record thirty days old: taken, and nothing more.
        GroupInviteMembers.recordInvitation(group, CAROL, now - GroupMemberProof.INVITED_KEEP_MS - 1_000L);
        joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, PERSON_E_KEY);
        assertNull(offerTo(PERSON_E_KEY));
        assertEquals(-1L, GroupInviteMembers.invitedAt(group, CAROL));

        // A member linked already, to anyone.
        final String personC = key("B2");
        assertTrue(GroupContactExchange.keepClaim(group, personC, DAWUD, null, "Birch", "", false, false));
        answer(DAWUD_NUMBER, GroupMemberProof.WHY_YES, personC);
        GroupInviteMembers.recordInvitation(group, CAROL, now);
        joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, personC);
        assertNull(offerTo(personC));
        assertEquals(-1L, GroupInviteMembers.invitedAt(group, CAROL));

        // Carol blocked here.
        final String c3 = key("C3");
        assertTrue(AirBlockList.block(CAROL, now));
        try
        {
            GroupInviteMembers.recordInvitation(group, CAROL, now);
            joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, c3);
            assertNull(offerTo(c3));
        }
        finally
        {
            AirBlockList.unblock(CAROL);
        }

        // The member hidden in the group.
        final String e5 = key("E5");
        final String[] hiddenList = {null};
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return hiddenList[0];
            }

            @Override
            public void write(final String value)
            {
                hiddenList[0] = value;
            }
        });
        try
        {
            assertTrue(GroupHiddenMembers.setHidden(group, e5, true));
            GroupInviteMembers.recordInvitation(group, CAROL, now);
            joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, e5);
            assertNull(offerTo(e5));
        }
        finally
        {
            GroupHiddenMembers.useStoreForTest(null);
        }

        // An offer of ours to the member waits: it stays as it was, an offer to anyone.
        final String f6 = key("F6");
        assertEquals(GroupContactExchange.Offered.WAITING, GroupContactExchange.offer(group, f6, "Faris", now));
        final String waiting = offerTo(f6);
        assertNotNull(waiting);
        GroupInviteMembers.recordInvitation(group, CAROL, now);
        joinSays(CAROL_NUMBER, GroupInviteMembers.WHY_JOINED, f6);
        assertEquals(waiting, offerTo(f6));
        assertFalse(HelperGeneric.get_g_opts("kq_group_contact_offer:" + waiting).contains("\"for\""));

        assertTrue(groups.sent.isEmpty());
    }

    /** The "forgets" of tools/group-contacts (grp23): what leaving, deleting, removing and blocking take. */
    @Test
    public void our_record_and_our_offer_to_a_contact_go_with_their_group_and_their_contact() throws IOException
    {
        final String otherGroup = repeat("6f", 32);
        final String json = new String(Files.readAllBytes(new File(VECTORS).toPath()), StandardCharsets.UTF_8);
        final JsonArray all = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("grp23")
                                        .getAsJsonArray("forgets");
        assertEquals(8, all.size());
        groups.online.add(PERSON_E_KEY);
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final boolean ours = one.get("ours").getAsBoolean();
            final long now = System.currentTimeMillis();
            // Our record of inviting Carol, and our offer to a contact made for that invitation, which went to PersonE.
            GroupInviteMembers.recordInvitation(group, CAROL, now);
            assertTrue(name, GroupContactExchange.offerToContact(group, PERSON_E_KEY, CAROL, 60_000L, now));
            final String nonce = offerTo(PERSON_E_KEY);
            assertNotNull(name, nonce);
            assertTrue(name, groups.sent.size() > 0);
            assertNotNull(name, HelperGeneric.get_g_opts("kq_group_contact_offer:" + nonce));

            switch (one.get("event").getAsString())
            {
                case "groupLeft":
                case "groupDeleted":
                    // HelperGroup leaves and deletes a group with these two, at both of its places.
                    GroupInviteMembers.forgetGroup(ours ? group : otherGroup);
                    GroupContactExchange.groupLeft(ours ? group : otherGroup);
                    break;
                default:
                    // Remove and Block both end in HelperFriend.delete_friend, which calls these two.
                    GroupInviteMembers.forgetContact(ours ? CAROL : DAWUD);
                    GroupContactExchange.forgetOffersFor(ours ? CAROL : DAWUD);
                    break;
            }

            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(name, expect.get("record").getAsBoolean(), GroupInviteMembers.invitedAt(group, CAROL) < 0);
            final boolean offerGone = offerTo(PERSON_E_KEY) == null
                                      && HelperGeneric.get_g_opts("kq_group_contact_offer:" + nonce) == null;
            assertEquals(name, expect.get("offer").getAsBoolean(), offerGone);
            // The next case starts from nothing.
            GroupInviteMembers.forgetGroup(group);
            GroupContactExchange.groupLeft(group);
            assertNull(name, offerTo(PERSON_E_KEY));
        }
    }

    /** A marked request with the nonce of an offer to a contact adds nobody: that offer asked nobody to be one. */
    @Test
    public void a_marked_request_with_the_nonce_of_an_offer_to_a_contact_is_an_ordinary_request() throws Exception
    {
        groups.online.add(PERSON_E_KEY);
        assertTrue(GroupContactExchange.offerToContact(group, PERSON_E_KEY, CAROL, 60_000L, System.currentTimeMillis()));
        final GroupContactPackets.Packet offer = sentToMember(0);
        assertNotNull(offer);
        final String stranger = repeat("77", 32);
        assertFalse(GroupContactExchange.onFriendRequest(stranger, GroupContactPackets.requestMessage(offer.nonceHex(),
                                                                                                       "hello")));
        settle();
        assertNull(HelperFriend.lookup_friendlist_by_pubkey(stranger));
        assertNotNull(HelperGeneric.get_g_opts("kq_group_contact_offer:" + offer.nonceHex()));
    }

    // ---- what a member and a contact send ----

    private static final String VECTORS = "../../../tools/group-contacts/member_proof_vectors.json";

    /** PersonE's offer to a contact (0x63) with this ID and nonce. */
    private void offerToContactComes(final String id, final byte[] nonce) throws Exception
    {
        final byte[] address = GroupContactPackets.fromHex(id, GroupContactPackets.ADDRESS_BYTES);
        final byte[] packet = GroupContactPackets.build(GroupContactPackets.PKT_OFFER_TO_CONTACT, address, nonce);
        assertNotNull(packet);
        GroupContactExchange.onPacket(GroupRelayedHistoryTest.Tox.group, PERSON_E, packet, packet.length);
        settle();
    }

    /** A packet 162 of the contact with this friend number: why, and the key they name as theirs in the group. */
    private void joinSays(final long friendNumber, final byte why, final String memberKey)
    {
        final byte[] packet = GroupInviteMembers.build(why, group, memberKey);
        assertNotNull(packet);
        assertTrue(GroupInviteMembers.onPacket(GroupInviteMembers.GROUPS, friendNumber, packet, packet.length, 0L,
                                               System.currentTimeMillis()));
    }

    /** The nonce of our offer to the member in the group, waiting or gone; null for none. */
    private String offerTo(final String memberKey)
    {
        return HelperGeneric.get_g_opts("kq_group_contact_offer_to:" + group + ":" + memberKey);
    }

    /** The i-th packet that went to a member of the group, read back; null for one that is not an offer or accept. */
    private GroupContactPackets.Packet sentToMember(final int i)
    {
        final byte[] packet = groups.sent.get(i);
        return GroupContactPackets.parse(packet, packet.length);
    }

    /** PersonE's offer (0x61) with this ID and nonce, as GroupContactExchange.offer sends it. */
    private void offerComes(final String id, final byte[] nonce) throws Exception
    {
        final byte[] packet = GroupContactPackets.build(GroupContactPackets.PKT_OFFER,
                                                        GroupContactPackets.fromHex(id, GroupContactPackets.ADDRESS_BYTES),
                                                        nonce);
        assertNotNull(packet);
        GroupContactExchange.onPacket(GroupRelayedHistoryTest.Tox.group, PERSON_E, packet, packet.length);
        settle();
    }

    /** PersonE's accept (0x62) with this ID and nonce. */
    private void acceptComes(final String id, final byte[] nonce) throws Exception
    {
        final byte[] packet = GroupContactPackets.build(GroupContactPackets.PKT_ACCEPT,
                                                        GroupContactPackets.fromHex(id, GroupContactPackets.ADDRESS_BYTES),
                                                        nonce);
        assertNotNull(packet);
        GroupContactExchange.onPacket(GroupRelayedHistoryTest.Tox.group, PERSON_E, packet, packet.length);
        settle();
    }

    private void answer(final long friendNumber, final byte why)
    {
        answer(friendNumber, why, PERSON_E_KEY);
    }

    private void answer(final long friendNumber, final byte why, final String member)
    {
        GroupMemberProof.handle(friendNumber, new GroupMemberProof.Packet(why, GroupMemberProof.subject(group, member)),
                                0L);
    }

    private byte[] question()
    {
        return GroupMemberProof.build(GroupMemberProof.WHY_QUESTION, GroupMemberProof.subject(group, PERSON_E_KEY));
    }

    private void contact(final String key, final long number)
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = key;
        friend.name = "contact";
        db.insertIntoFriendList(friend);
        friends.numbers.put(key, number);
        friends.online.add(key);
    }

    /** The offers and the answers handled: the work of the exchange. */
    private static void settle() throws Exception
    {
        final Field f = GroupContactExchange.class.getDeclaredField("WORK");
        f.setAccessible(true);
        final ExecutorService executor = (ExecutorService) f.get(null);
        executor.submit(() -> {
        }).get(5L, TimeUnit.SECONDS);
    }

    /** The repeats of a member within a minute (REPEAT_OFFER_MS) are behind. */
    private static void aMinuteLater() throws Exception
    {
        final Field f = GroupContactExchange.class.getDeclaredField("LAST_OFFER_FROM");
        f.setAccessible(true);
        ((Map<?, ?>) f.get(null)).clear();
    }

    // ---- toxcore ----

    /** toxcore for the exchange: our ID, the group, who is online in it, what goes to its members. */
    private static final class ToxGroups implements GroupContactExchange.Groups
    {
        final String group;
        final Set<String> online = new HashSet<>();
        final List<byte[]> sent = new ArrayList<>();
        String ownKey = OUR_KEY;

        ToxGroups(final String group)
        {
            this.group = group;
        }

        @Override
        public String ownAddress()
        {
            return OWN;
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return group.equalsIgnoreCase(groupId) ? GroupRelayedHistoryTest.Tox.group : -1L;
        }

        @Override
        public long onlinePeer(final long groupNum, final String groupId, final String memberKey)
        {
            return online.contains(memberKey.toUpperCase(Locale.ROOT)) ? PERSON_E : -1L;
        }

        @Override
        public boolean send(final long groupNum, final long peerId, final byte[] packet)
        {
            sent.add(packet.clone());
            return true;
        }

        @Override
        public String ownKey(final long groupNum)
        {
            return groupNum == GroupRelayedHistoryTest.Tox.group ? ownKey : null;
        }
    }

    /**
     * toxcore and the app as packet 162 asks them (GroupInviteMembers): a join by our invitation offers itself at once,
     * where the app hands it to the exchange's thread (GroupContactExchange.offerToContactLater).
     */
    private final class InviteGroups implements GroupInviteMembers.Groups
    {
        @Override
        public long groupNumber(final String groupId)
        {
            return groups.groupNumber(groupId);
        }

        @Override
        public String ownKey(final long groupNum)
        {
            return groups.ownKey(groupNum);
        }

        @Override
        public String friendKey(final long friendNumber)
        {
            return friends.friendKey(friendNumber);
        }

        @Override
        public boolean isRelay(final String friendKey)
        {
            return false;
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            return true;
        }

        @Override
        public void dropWaitingInvitation(final String contactKey, final String groupId)
        {
        }

        @Override
        public void sayAlreadyIn(final String contactKey)
        {
        }

        @Override
        public void membersChanged(final String groupId)
        {
        }

        @Override
        public Collection<String> listedMembers(final String groupId)
        {
            return Collections.emptySet();
        }

        @Override
        public Map<String, String> exchangedMembers(final String groupId)
        {
            return Collections.emptyMap();
        }

        @Override
        public void joinedByInvitation(final String groupId, final String contactKey, final String memberKey,
                                       final long invitedMsAgo)
        {
            final long now = System.currentTimeMillis();
            GroupContactExchange.offerToContact(groupId, memberKey, contactKey, invitedMsAgo, now);
        }
    }

    /** toxcore for the proof: our contacts, who is online, what goes to them, the group we hold. */
    private final class ToxFriends implements GroupMemberProof.Native
    {
        final String group;
        final Map<String, Long> numbers = new HashMap<>();
        final Set<String> online = new HashSet<>();
        final Map<Long, List<byte[]>> sent = new HashMap<>();
        final List<String> removed = new ArrayList<>();
        final List<String> former = new ArrayList<>();

        ToxFriends(final String group)
        {
            this.group = group;
        }

        List<byte[]> sentTo(final long friendNumber)
        {
            final List<byte[]> packets = sent.get(friendNumber);
            return packets == null ? Collections.<byte[]>emptyList() : packets;
        }

        @Override
        public String friendKey(final long friendNumber)
        {
            for (final Map.Entry<String, Long> e : numbers.entrySet())
            {
                if (e.getValue() == friendNumber)
                {
                    return e.getKey();
                }
            }
            return null;
        }

        @Override
        public long friendNumber(final String contactKey)
        {
            final Long number = numbers.get(contactKey.toUpperCase(Locale.ROOT));
            return number == null ? -1L : number;
        }

        @Override
        public boolean online(final String contactKey)
        {
            return online.contains(contactKey.toUpperCase(Locale.ROOT));
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            sent.computeIfAbsent(friendNumber, k -> new ArrayList<>()).add(packet.clone());
            return true;
        }

        @Override
        public Map<String, List<String>> heldGroups()
        {
            final List<String> keys = new ArrayList<>();
            keys.add(groups.ownKey);
            keys.addAll(former);
            return Collections.singletonMap(group, keys);
        }

        @Override
        public void removeContact(final String contactKey)
        {
            removed.add(contactKey);
        }
    }

    // ---- the sources ----

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String read(final String name)
    {
        final String path = "src/main/java/com/zoffcc/applications/trifa/" + name;
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(path + ": " + e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }

    // ---- values ----

    private static String key(final String twoHex)
    {
        return repeat(twoHex, 32).toUpperCase(Locale.ROOT);
    }

    private static String repeat(final String text, final int times)
    {
        final StringBuilder sb = new StringBuilder(text.length() * times);
        for (int i = 0; i < times; i++)
        {
            sb.append(text);
        }
        return sb.toString();
    }

    /** The check of an ID: the XOR of the even bytes and of the odd bytes of the key and the antispam. */
    private static String checkOf(final String key, final String antispam)
    {
        final byte[] bytes = GroupContactPackets.fromHex(key + antispam, 36);
        final byte[] check = new byte[2];
        for (int i = 0; i < bytes.length; i++)
        {
            check[i % 2] ^= bytes[i];
        }
        return GroupContactPackets.toHex(check, 0, 2);
    }
}
