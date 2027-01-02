package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026): toxcore may hand a custom packet of a group over again, later: after newer ones of the same
 * kind, after a restart. Its copy changes nothing the packet did not change the first time it came: a reaction no
 * newer than the newest of its member (0x43), an offer of a contact declined or accepted here, or one that waits
 * already (0x61).
 *
 * <p>These run the receive paths as they are (HelperMessageReaction.handleIncomingGroupReaction,
 * GroupContactExchange.onPacket), their database included (InMemoryOrma), with toxcore's stand-in of
 * GroupRelayedHistoryTest.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupRelayedHistoryTest.Tox.class})
public class GroupPacketCopiesTest
{
    private static final long PERSON_E = 5L;
    private static final long PERSON_D = 6L;
    private static final long HAFSA = 7L;
    private static final String PERSON_E_KEY = key("A1");
    private static final String PERSON_D_KEY = key("B2");
    private static final String HAFSA_KEY = key("C3");

    /** PersonD's text the members react to. */
    private static final int TEXT_ID = 61;
    /** When PersonE reacts first, in seconds. */
    private static final long T = 1_795_867_300L;

    /** Our ID: the key of 32 bytes 5A with the antispam DE AD BE EF and the check 60 42. */
    private static final String OWN = repeat("5A", 32) + "DEADBEEF6042";
    /** The key of PersonE's ID, which their offer carries: 3C, the antispam 01 02 03 04 and the check 02 06. */
    private static final String OFFERER = repeat("3C", 32);
    private static final String OFFERER_ID = OFFERER + "01020304" + "0206";
    private static final byte[] NONCE = {1, 2, 3, 4, 5, 6, 7, 8};
    private static final byte[] NEXT_NONCE = {8, 7, 6, 5, 4, 3, 2, 1};

    /** The caches of the receive paths are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private GroupContactExchange.Groups appGroups;
    private String group;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appGroups = GroupContactExchange.GROUPS;
        GroupContactExchange.GROUPS = new Groups();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6D);
        chatId[31] = (byte) n;
        GroupRelayedHistoryTest.Tox.reset(700L + n, chatId);
        GroupRelayedHistoryTest.Tox.member(PERSON_E, PERSON_E_KEY, "Marble");
        GroupRelayedHistoryTest.Tox.member(PERSON_D, PERSON_D_KEY, "Yucca");
        GroupRelayedHistoryTest.Tox.member(HAFSA, HAFSA_KEY, "Hafsa");

        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupRelayedHistoryTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);
    }

    @After
    public void tearDown() throws Exception
    {
        settle();
        GroupContactExchange.GROUPS = appGroups;
        TrifaToxService.orma = null;
        GroupRelayedHistoryTest.Tox.reset(-1L, new byte[32]);
    }

    // ---- 0x43: a reaction ----

    @Test
    public void a_reaction_that_comes_again_changes_nothing_after_newer_ones_and_a_restart() throws Exception
    {
        db.insertIntoGroupMessage(textOfPersonD(null));

        react(PERSON_E, "👍", true, T);
        assertEquals("👍", reactionOf(PERSON_E_KEY));
        react(PERSON_E, "❤️", true, T + 5);
        assertEquals("❤️", reactionOf(PERSON_E_KEY));
        // The first comes again: older than her newest, it changes nothing.
        react(PERSON_E, "👍", true, T);
        assertEquals("❤️", reactionOf(PERSON_E_KEY));

        // She takes it back. Her reactions come again, the removal too: nothing either.
        react(PERSON_E, "❤️", false, T + 9);
        assertNull(reactionOf(PERSON_E_KEY));
        react(PERSON_E, "❤️", true, T + 5);
        react(PERSON_E, "👍", true, T);
        react(PERSON_E, "❤️", false, T + 9);
        assertNull(reactionOf(PERSON_E_KEY));
        // The time kept is no reaction to show.
        assertEquals(0, chips());

        // A restart keeps the row and nothing else: the copies change nothing then either.
        final String kept = row().reactions;
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        db.insertIntoGroupMessage(textOfPersonD(kept));
        react(PERSON_E, "❤️", true, T + 5);
        react(PERSON_E, "👍", true, T);
        assertNull(reactionOf(PERSON_E_KEY));

        // Another member is not held by her time, and a newer reaction of hers counts.
        react(HAFSA, "👍", true, T);
        assertEquals("👍", reactionOf(HAFSA_KEY));
        react(PERSON_E, "🔥", true, T + 20);
        assertEquals("🔥", reactionOf(PERSON_E_KEY));
        assertEquals(2, chips());
        // A reaction without a time (0) goes as before.
        react(HAFSA, "😂", true, 0L);
        assertEquals("😂", reactionOf(HAFSA_KEY));

        // A copy of her newest, once another member followed her under its emoji, leaves the row as it is.
        react(HAFSA, "🔥", true, T + 30);
        final String before = row().reactions;
        react(PERSON_E, "🔥", true, T + 20);
        assertEquals(before, row().reactions);
        // Two quick taps of a build before 01.12.2026 come in one second: the second, another state, goes as it
        // came, and its copy changes nothing.
        react(PERSON_E, "🔥", false, T + 20);
        assertNull(reactionOf(PERSON_E_KEY));
        react(PERSON_E, "🔥", false, T + 20);
        assertNull(reactionOf(PERSON_E_KEY));
        assertEquals("🔥", reactionOf(HAFSA_KEY));

        // Three quick taps of a build since then go with times that grow: each counts, and late copies of the
        // first two take nothing back.
        final long first = HelperMessageReaction.nextReactionTime(0L, T + 40);
        final long second = HelperMessageReaction.nextReactionTime(first, T + 40);
        final long third = HelperMessageReaction.nextReactionTime(second, T + 40);
        react(PERSON_E, "👍", true, first);
        react(PERSON_E, "👍", false, second);
        assertNull(reactionOf(PERSON_E_KEY));
        react(PERSON_E, "❤️", true, third);
        react(PERSON_E, "👍", true, first);
        react(PERSON_E, "👍", false, second);
        assertEquals("❤️", reactionOf(PERSON_E_KEY));
    }

    /**
     * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): a reaction keeps when it was given, as the list Who reacted
     * shows it: the time its packet carried, never later than it came here, and the time it came for a packet without
     * one. A copy of it and a newer packet of the same reaction leave it; another reaction takes its own.
     */
    @Test
    public void a_reaction_keeps_when_it_was_given_and_its_copies_leave_it() throws Exception
    {
        final long[] now = {T + 100};
        WhoReactedApi.clock(() -> now[0]);
        try
        {
            db.insertIntoGroupMessage(textOfPersonD(null));
            react(PERSON_E, "👍", true, T);
            assertEquals(T, givenOf(PERSON_E_KEY));
            // Its copy, later, and a newer packet of the same reaction: the time it was given stays.
            now[0] = T + 500;
            react(PERSON_E, "👍", true, T);
            assertEquals(T, givenOf(PERSON_E_KEY));
            react(PERSON_E, "👍", true, T + 50);
            assertEquals(T + 50, HelperMessageReaction.groupReactionTime(row().reactions, PERSON_E_KEY));
            assertEquals(T, givenOf(PERSON_E_KEY));
            // Another reaction of hers: when it was sent.
            react(PERSON_E, "❤️", true, T + 400);
            assertEquals(T + 400, givenOf(PERSON_E_KEY));
            // A clock ahead: when it came here.
            react(HAFSA, "🔥", true, T + 9000);
            assertEquals(T + 500, givenOf(HAFSA_KEY));
            // A build before 01.12.2026 sends no time: when it came here.
            now[0] = T + 600;
            react(PERSON_D, "👍", true, 0L);
            assertEquals(T + 600, givenOf(PERSON_D_KEY));
            // Taken back, it is on the list no more.
            react(PERSON_E, "❤️", false, T + 450);
            assertNull(reactionOf(PERSON_E_KEY));

            // The list, in the order of the chips: hers came before his.
            final List<AirReactionWho.Person> people = WhoReactedApi.people(row().reactions, T + 700, null);
            assertEquals(2, people.size());
            assertEquals(HAFSA_KEY, people.get(0).key);
            assertEquals(T + 500, WhoReactedApi.at(people.get(0)));
            assertEquals(PERSON_D_KEY, people.get(1).key);
            assertEquals(T + 600, WhoReactedApi.at(people.get(1)));
        }
        finally
        {
            WhoReactedApi.clock(null);
        }
    }

    /**
     * KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): a reaction is given only when it shows anew. A newer packet of
     * the same reaction, which only puts its member after those who followed under its emoji, and an emoji the message
     * has no room for, a 13th, which takes the member's reaction away, leave when it was given.
     */
    @Test
    public void a_newer_packet_of_the_same_reaction_and_a_13th_emoji_leave_when_it_was_given() throws Exception
    {
        final long[] now = {T + 100};
        WhoReactedApi.clock(() -> now[0]);
        try
        {
            // Eleven emoji of others on the text, then hers and Hafsa's under a twelfth.
            final String[] others = {"❤️", "👎", "😂", "😮", "😢", "🔥", "🙏", "👏", "🎉", "💯", "🤝"};
            String eleven = null;
            for (int i = 0; i < others.length; i++)
            {
                eleven = HelperMessageReaction.applyActor(eleven, key(String.format(Locale.ROOT, "%02X", 0xD0 + i)),
                                                          others[i], true);
            }
            db.insertIntoGroupMessage(textOfPersonD(eleven));
            react(PERSON_E, "👍", true, T);
            react(HAFSA, "👍", true, T + 10);
            assertEquals(T, givenOf(PERSON_E_KEY));
            assertEquals(T + 10, givenOf(HAFSA_KEY));

            // A newer packet of hers, the same reaction: she follows Hafsa under it now, and gave it at T still.
            now[0] = T + 500;
            react(PERSON_E, "👍", true, T + 50);
            assertEquals("👍", reactionOf(PERSON_E_KEY));
            assertEquals(T + 50, HelperMessageReaction.groupReactionTime(row().reactions, PERSON_E_KEY));
            assertEquals(T, givenOf(PERSON_E_KEY));
            assertEquals(T, WhoReactedApi.at(personOf(PERSON_E_KEY)));

            // A 13th emoji of hers finds no room: her reaction goes and nothing of hers is given. The time of her
            // packet is kept, so that its copies change nothing.
            now[0] = T + 600;
            react(PERSON_E, "🌙", true, T + 60);
            assertNull(reactionOf(PERSON_E_KEY));
            assertEquals(12, chips());
            assertEquals(T + 60, HelperMessageReaction.groupReactionTime(row().reactions, PERSON_E_KEY));
            assertEquals(T, givenOf(PERSON_E_KEY));

            // Her next reaction that shows is given anew.
            react(PERSON_E, "👍", true, T + 70);
            assertEquals(T + 70, givenOf(PERSON_E_KEY));
            assertEquals(T + 70, WhoReactedApi.at(personOf(PERSON_E_KEY)));
        }
        finally
        {
            WhoReactedApi.clock(null);
        }
    }

    /**
     * KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): a newer packet of the reaction a member shows is no new
     * reaction. The member stays where they are under its emoji, and its chip where it is, so the list keeps its
     * order: under one emoji in the order they reacted. Only the time of the packet is kept.
     */
    @Test
    public void a_newer_packet_of_the_same_reaction_leaves_its_member_and_its_chip_where_they_were() throws Exception
    {
        final long[] now = {T + 100};
        WhoReactedApi.clock(() -> now[0]);
        try
        {
            db.insertIntoGroupMessage(textOfPersonD(null));
            react(PERSON_D, "❤️", true, T);
            react(PERSON_E, "👍", true, T + 5);
            react(HAFSA, "👍", true, T + 10);
            assertEquals(Arrays.asList("❤️", "👍"), chipOrder());
            assertEquals(Arrays.asList(PERSON_D_KEY, PERSON_E_KEY, HAFSA_KEY), whoOrder());

            // A newer packet of hers, whom Hafsa followed under her emoji: she stays first under it.
            now[0] = T + 500;
            react(PERSON_E, "👍", true, T + 50);
            assertEquals(Arrays.asList(PERSON_D_KEY, PERSON_E_KEY, HAFSA_KEY), whoOrder());
            assertEquals(T + 50, HelperMessageReaction.groupReactionTime(row().reactions, PERSON_E_KEY));
            assertEquals(T + 5, givenOf(PERSON_E_KEY));

            // A newer packet of his, alone under his emoji: his chip stays first.
            react(PERSON_D, "❤️", true, T + 60);
            assertEquals(Arrays.asList("❤️", "👍"), chipOrder());
            assertEquals(Arrays.asList(PERSON_D_KEY, PERSON_E_KEY, HAFSA_KEY), whoOrder());
            assertEquals(T + 60, HelperMessageReaction.groupReactionTime(row().reactions, PERSON_D_KEY));
            assertEquals(T, givenOf(PERSON_D_KEY));

            // Another reaction of hers is a new one: it goes after him under his emoji, given now.
            react(PERSON_E, "❤️", true, T + 70);
            assertEquals("❤️", reactionOf(PERSON_E_KEY));
            assertEquals(T + 70, givenOf(PERSON_E_KEY));
            assertEquals(Arrays.asList(PERSON_D_KEY, PERSON_E_KEY, HAFSA_KEY), whoOrder());
        }
        finally
        {
            WhoReactedApi.clock(null);
        }
    }

    /**
     * KHANDAQ (MSG-46): only a reaction that shows anew marks the chat for a reaction to ours (ChatBadgeBook), as only
     * it notifies. A newer packet of the same reaction marks nothing again once the mark was seen; an emoji the
     * message has no room for, which takes the member's reaction away, makes no mark of it.
     */
    @Test
    public void only_a_reaction_that_shows_anew_marks_the_chat_of_ours() throws Exception
    {
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        try
        {
            // Eleven emoji of others on our text, then hers and Hafsa's under a twelfth, each mark seen.
            final String[] others = {"❤️", "👎", "😂", "😮", "😢", "🔥", "🙏", "👏", "🎉", "💯", "🤝"};
            String eleven = null;
            for (int i = 0; i < others.length; i++)
            {
                eleven = HelperMessageReaction.applyActor(eleven, key(String.format(Locale.ROOT, "%02X", 0xD0 + i)),
                                                          others[i], true);
            }
            db.insertIntoGroupMessage(textOfOurs(eleven));
            final String chat = ChatBadgeBook.groupChat(group);
            final List<String> entry = Collections.singletonList(ChatBadgeBook.entryOf(row().id));
            reactToOurs(PERSON_E, "👍", T);
            assertEquals(1, marks());
            ChatBadgeBook.get().seen(chat, entry);
            assertEquals(0, marks());
            reactToOurs(HAFSA, "👍", T + 10);
            assertEquals(1, marks());
            ChatBadgeBook.get().seen(chat, entry);

            // A newer packet of her reaction, once Hafsa followed her under its emoji: no new reaction, no mark.
            reactToOurs(PERSON_E, "👍", T + 50);
            assertEquals(0, marks());

            // A 13th emoji of hers finds no room: her reaction goes, and nothing marks the chat.
            reactToOurs(PERSON_E, "🌙", T + 60);
            assertNull(reactionOf(PERSON_E_KEY));
            assertEquals(0, marks());

            // Her next reaction that shows marks it again.
            reactToOurs(PERSON_E, "👍", T + 70);
            assertEquals(1, marks());
        }
        finally
        {
            ChatBadgeBook.useStoreForTest(null);
        }
    }

    // ---- 0x61: an offer of a contact ----

    @Test
    public void a_declined_offer_that_comes_again_asks_nothing_after_a_restart_too() throws Exception
    {
        offerComes(NONCE);
        final AirRequestStore.Pending waiting = AirRequestStore.find(OFFERER);
        assertNotNull(waiting);
        assertNotNull(waiting.group);

        // Decline on its card, once its toast goes without Undo (AirFragment.onDecline).
        AirRequestStore.decline(OFFERER);
        assertTrue(AirRequestStore.snapshot().isEmpty());

        // toxcore hands it over again a minute later, and again after a restart: nothing waits.
        aMinuteLater();
        offerComes(NONCE);
        assertTrue(AirRequestStore.snapshot().isEmpty());
        restart();
        offerComes(NONCE);
        assertTrue(AirRequestStore.snapshot().isEmpty());

        // A new offer of hers asks again.
        aMinuteLater();
        offerComes(NEXT_NONCE);
        final AirRequestStore.Pending next = AirRequestStore.find(OFFERER);
        assertNotNull(next);
        assertEquals(GroupContactPackets.toHex(NEXT_NONCE, 0, NEXT_NONCE.length).toLowerCase(Locale.ROOT),
                     next.group.nonce);
    }

    @Test
    public void an_accepted_offer_that_comes_again_asks_nothing_once_the_contact_is_removed() throws Exception
    {
        offerComes(NONCE);
        final AirRequestStore.Pending waiting = AirRequestStore.find(OFFERER);
        assertNotNull(waiting);

        // Accept on its card, as GroupContactExchange.accept and AirFragment.acceptGroupContact keep it.
        AirRequestStore.markAnswered(waiting.group);
        AirRequestStore.remove(OFFERER);

        // The contact is removed since: no row of theirs in the contacts. A copy of the offer asks nothing.
        restart();
        offerComes(NONCE);
        assertTrue(AirRequestStore.snapshot().isEmpty());
    }

    @Test
    public void a_copy_of_the_offer_that_waits_leaves_its_card_as_it_is() throws Exception
    {
        offerComes(NONCE);
        final AirRequestStore.Pending waiting = AirRequestStore.find(OFFERER);
        assertNotNull(waiting);

        Thread.sleep(5L);
        aMinuteLater();
        offerComes(NONCE);
        assertEquals(waiting, AirRequestStore.find(OFFERER));
        assertEquals(1, AirRequestStore.snapshot().size());

        Thread.sleep(5L);
        restart();
        offerComes(NONCE);
        assertEquals(waiting, AirRequestStore.find(OFFERER));
    }

    @Test
    public void decline_and_accept_on_a_card_keep_the_offer_answered()
    {
        // KHANDAQ (accessibility A-61): a card's decline ends in endDecline, as its toast goes without Undo.
        final String decline = method(read("AirFragment.java"),
                                      "private void endDecline(final Declined card, final boolean undo)");
        assertTrue(decline.contains("AirRequestStore.declineByThePerson(card.publicKey)"));
        assertFalse(decline.contains("AirRequestStore.remove("));

        final String accept = method(read("GroupContactExchange.java"), "static boolean accept(final Context context, "
                                                                         + "final AirRequestStore.Pending pending,");
        final int sent = accept.indexOf("sendAccept(offer.groupId, offer.memberKey, offer.nonce);");
        assertTrue(sent > 0);
        assertTrue(accept.indexOf("AirRequestStore.markAnswered(offer);", sent) > sent);
    }

    // ---- what the members send ----

    /** A reaction of the member to PersonD's text, as HelperMessageReaction.toggleOwnGroupReaction sends it. */
    private static void react(final long fromPeer, final String emoji, final boolean add, final long tsSeconds)
    {
        reactTo(PERSON_D_KEY, fromPeer, emoji, add, tsSeconds);
    }

    /** KHANDAQ (MSG-46): a reaction of the member given to our text (textOfOurs). */
    private static void reactToOurs(final long fromPeer, final String emoji, final long tsSeconds)
    {
        reactTo(ourKey(), fromPeer, emoji, true, tsSeconds);
    }

    /** A reaction of the member to the text with PersonD's id written by {@code author}. */
    private static void reactTo(final String author, final long fromPeer, final String emoji, final boolean add,
                                final long tsSeconds)
    {
        // A removal carries a placeholder for the emoji, as the app sends it.
        final byte[] packet = HelperMessageReaction.buildGroupReactionPacket(
                HelperMessageReaction.ANCHOR_MSGV3_HASH, hexId(TEXT_ID), author, tsSeconds, add ? emoji : "*", add);
        assertNotNull(packet);
        HelperMessageReaction.handleIncomingGroupReaction(GroupRelayedHistoryTest.Tox.group, fromPeer, packet,
                                                          packet.length);
    }

    /** KHANDAQ (MSG-46): our key in the group, as the stand-in for toxcore gives it. */
    private static String ourKey()
    {
        return MainActivity.tox_group_self_get_public_key(GroupRelayedHistoryTest.Tox.group);
    }

    /** PersonE's offer of their ID (0x61) with this nonce, as GroupContactExchange.offer sends it. */
    private static void offerComes(final byte[] nonce) throws Exception
    {
        final byte[] packet = GroupContactPackets.build(
                GroupContactPackets.PKT_OFFER,
                GroupContactPackets.fromHex(OFFERER_ID, GroupContactPackets.ADDRESS_BYTES), nonce);
        assertNotNull(packet);
        GroupContactExchange.onPacket(GroupRelayedHistoryTest.Tox.group, PERSON_E, packet, packet.length);
        settle();
    }

    // ---- a minute, a restart ----

    /** The offers handled and the requests written: the work of the exchange and the writes of the store. */
    private static void settle() throws Exception
    {
        drain(GroupContactExchange.class, "WORK");
        drain(AirRequestStore.class, "writer");
    }

    private static void drain(final Class<?> owner, final String name) throws Exception
    {
        final Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        final ExecutorService executor = (ExecutorService) f.get(null);
        if (executor != null)
        {
            executor.submit(() -> {
            }).get(5L, TimeUnit.SECONDS);
        }
    }

    /** The repeats of a member within a minute (REPEAT_OFFER_MS) are behind. */
    private static void aMinuteLater() throws Exception
    {
        final Field f = GroupContactExchange.class.getDeclaredField("LAST_OFFER_FROM");
        f.setAccessible(true);
        ((Map<?, ?>) f.get(null)).clear();
    }

    /** A restart keeps the database: the store reads it again, and the repeats of a minute are forgotten. */
    private static void restart() throws Exception
    {
        settle();
        for (final Field f : AirRequestStore.class.getDeclaredFields())
        {
            if (Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers())
                && f.getName().endsWith("Source"))
            {
                f.setAccessible(true);
                f.set(null, null);
            }
        }
        aMinuteLater();
    }

    // ---- what is stored ----

    private GroupMessage textOfPersonD(final String reactions)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = PERSON_D_KEY;
        m.tox_group_peername = "Yucca";
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = hexId(TEXT_ID);
        m.text = "Salam";
        m.sent_timestamp = T * 1000L - 60_000L;
        m.rcvd_timestamp = m.sent_timestamp;
        m.reactions = reactions;
        return m;
    }

    /** KHANDAQ (MSG-46): a text of ours with the id of PersonD's, under our key in the group. */
    private GroupMessage textOfOurs(final String reactions)
    {
        final GroupMessage m = textOfPersonD(reactions);
        m.tox_group_peer_pubkey = ourKey();
        m.direction = 1;
        return m;
    }

    private GroupMessage row()
    {
        final List<GroupMessage> rows = db.groupMessages.all();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private String reactionOf(final String memberKey)
    {
        return HelperMessageReaction.actorEmoji(row().reactions, memberKey);
    }

    /** KHANDAQ (MSG-46): when the member's reaction was given, as the list Who reacted shows it. */
    private long givenOf(final String memberKey)
    {
        return WhoReactedApi.groupReactionShownTime(row().reactions, memberKey);
    }

    /** KHANDAQ (MSG-46): the member's row of the list Who reacted as it shows now. */
    private AirReactionWho.Person personOf(final String memberKey)
    {
        for (final AirReactionWho.Person person : WhoReactedApi.people(row().reactions, T + 700, null))
        {
            if (memberKey.equals(person.key))
            {
                return person;
            }
        }
        throw new AssertionError(memberKey + " is not on the list");
    }

    /** KHANDAQ (MSG-46): the emoji of the chips under the text, in their order. */
    private List<String> chipOrder() throws Exception
    {
        final List<String> order = new ArrayList<>();
        final JSONArray entries = new JSONArray(row().reactions);
        for (int i = 0; i < entries.length(); i++)
        {
            if (entries.getJSONObject(i).getJSONArray("p").length() > 0)
            {
                order.add(entries.getJSONObject(i).getString("e"));
            }
        }
        return order;
    }

    /** KHANDAQ (MSG-46): the members of the list Who reacted, in its order. */
    private List<String> whoOrder()
    {
        final List<String> order = new ArrayList<>();
        for (final AirReactionWho.Person person : WhoReactedApi.people(row().reactions, T + 700, null))
        {
            order.add(person.key);
        }
        return order;
    }

    /** KHANDAQ (MSG-46): the reactions the row of the group in the chat list marks. */
    private int marks()
    {
        return ChatBadgeBook.summaryOf(ChatBadgeBook.groupChat(group)).reactions;
    }

    /** The chips under the text: ChatReactionsUiHelper.bind_reactions_row shows an entry with members only. */
    private int chips() throws Exception
    {
        final String json = row().reactions;
        if (json == null)
        {
            return 0;
        }
        final JSONArray entries = new JSONArray(json);
        int shown = 0;
        for (int i = 0; i < entries.length(); i++)
        {
            shown += entries.getJSONObject(i).getJSONArray("p").length() > 0 ? 1 : 0;
        }
        return shown;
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

    private static String read(final String name)
    {
        final String path = "src/main/java/com/zoffcc/applications/trifa/" + name;
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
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

    private static String hexId(final int msgId)
    {
        return String.format(Locale.ROOT, "%08x", msgId);
    }

    /** toxcore for the offers: our ID; nobody is online for an accept to go to. */
    private static final class Groups implements GroupContactExchange.Groups
    {
        @Override
        public String ownAddress()
        {
            return OWN;
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return -1L;
        }

        @Override
        public long onlinePeer(final long groupNum, final String groupId, final String memberKey)
        {
            return -1L;
        }

        @Override
        public boolean send(final long groupNum, final long peerId, final byte[] packet)
        {
            return false;
        }
    }
}
