package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in groups on Android (AutoDeleteGroup) over a book, rows, a
 * sender and lines of the test's own: our own timer and its line on this device alone, never Khandaq Community or an
 * observer; the end of our text goes to the group right after it, a waiting text's once it went, nothing under no
 * timer; a member's end first hand is final, a relayed one only privately and until the author's comes, one for our
 * message or for Khandaq Community is dropped, one before its message waits (bounded); a text that came after its
 * end is refused; the ends sent again to a member who joins; the serve leaves out what ends within 60 s and sends the
 * end before the row; what is past its end is shown nowhere and counted nowhere; the default of a group that begins.
 * Private messages (section 6, rules 2 and 3a): ours takes an id under a timer and its end, kind 3, goes to its member
 * alone and never again at a join; a member's end of kind 3 names the private text it came after.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AutoDeleteGroupTest
{
    private static final String GROUP = "7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a7a";
    private static final String COMMUNITY = KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT);
    private static final String US = "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String AUTHOR = "5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A";
    private static final String SERVER = "6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B6B";
    private static final String JOINER = "7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C7C";

    /** The book, in memory, with the sent time and period of each end. */
    static final class Book extends AutoDeleteFriendTest.Book
    {
        final Map<String, long[]> facts = new HashMap<>();

        @Override
        public void putEnd(final String chat, final long messageId, final long expiresMs, final boolean firstHand,
                           final long sentSeconds, final long period)
        {
            putEnd(chat, messageId, expiresMs, firstHand);
            facts.put(chat + "#" + messageId, new long[]{sentSeconds, period});
        }

        @Override
        public long[] facts(final String chat, final long messageId)
        {
            return facts.get(chat + "#" + messageId);
        }
    }

    /** The rows of the groups, in memory. */
    static final class Rows implements AutoDeleteGroup.Rows
    {
        final Map<Long, GroupMessage> byId = new HashMap<>();
        long next = 1;

        GroupMessage add(final GroupMessage m)
        {
            m.id = next++;
            byId.put(m.id, m);
            return m;
        }

        @Override
        public GroupMessage byId(final long id)
        {
            return byId.get(id);
        }

        @Override
        public GroupMessage theirs(final String groupId, final String author, final int kind, final String anchorHex)
        {
            for (final GroupMessage m : byId.values())
            {
                // As the database's: a text of the group and a private text never name each other.
                if (m.direction == 0 && groupId.equalsIgnoreCase(m.group_identifier)
                    && author.equalsIgnoreCase(m.tox_group_peer_pubkey)
                    && (kind == AutoDelete.KIND_FILE ? anchorHex.equalsIgnoreCase(m.msg_id_hash)
                                                     : AutoDeleteGroup.textId(anchorHex).equals(m.message_id_tox)
                                                       && (m.private_message == 1)
                                                          == (kind == AutoDelete.KIND_PRIVATE)))
                {
                    return m;
                }
            }
            return null;
        }

        @Override
        public List<GroupMessage> ours(final String groupId, final long sinceMs)
        {
            final List<GroupMessage> out = new ArrayList<>();
            for (final GroupMessage m : byId.values())
            {
                if (m.direction == 1 && groupId.equalsIgnoreCase(m.group_identifier) && m.sent_timestamp >= sinceMs)
                {
                    out.add(m);
                }
            }
            return out;
        }

        @Override
        public GroupMessage ourFile(final String groupId, final String msgIdHash)
        {
            for (final GroupMessage m : byId.values())
            {
                if (m.direction == 1 && msgIdHash.equalsIgnoreCase(m.msg_id_hash))
                {
                    return m;
                }
            }
            return null;
        }

        @Override
        public List<GroupMessage> privateFrom(final String groupId, final String author, final long sinceMs)
        {
            final List<GroupMessage> out = new ArrayList<>();
            for (long id = 1; id < next; id++)
            {
                final GroupMessage m = byId.get(id);
                if (m != null && m.direction == 0 && m.private_message == 1
                    && groupId.equalsIgnoreCase(m.group_identifier) && author.equalsIgnoreCase(m.tox_group_peer_pubkey)
                    && m.rcvd_timestamp >= sinceMs)
                {
                    out.add(m);
                }
            }
            return out;
        }

        @Override
        public void name(final long id, final String messageIdTox)
        {
            byId.get(id).message_id_tox = messageIdTox;
        }
    }

    private Book book;
    private Rows rows;
    private final List<String> toGroup = new ArrayList<>();
    private final List<String> toMember = new ArrayList<>();
    private final List<String> lines = new ArrayList<>();
    private final List<Long> deleted = new ArrayList<>();
    private long now;

    @Before
    public void setUp()
    {
        now = System.currentTimeMillis();
        book = new Book();
        rows = new Rows();
        AutoDeleteFriend.useStoreForTest(book);
        AutoDeleteGroup.useForTest(rows, new AutoDeleteGroup.Sender()
        {
            @Override
            public boolean toGroup(final String groupId, final byte[] packet)
            {
                toGroup.add(groupId + " " + AutoDelete.hex(packet));
                return true;
            }

            @Override
            public boolean toMember(final String groupId, final String peerKey, final byte[] packet)
            {
                toMember.add(peerKey + " " + AutoDelete.hex(packet));
                return true;
            }
        }, (groupId, key, period) -> lines.add(groupId + " " + key + " " + period), m -> deleted.add(m.id));
    }

    @After
    public void tearDown()
    {
        AutoDeleteGroup.useForTest(null, null, null, null);
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
    }

    private static GroupMessage text(final int direction, final String author, final String messageId,
                                     final long sentMs)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.direction = direction;
        m.tox_group_peer_pubkey = author;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = messageId;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = sentMs;
        m.text = "words";
        m.is_new = direction == 0;
        return m;
    }

    /**
     * A row as the history sync stores it: brought by the serve of {@code server}, stored at the test's {@code now}.
     * The window of a relayed end runs from that time to the end's arrival, which each test gives on the same clock;
     * the system's clock read here was later by the time the test took to come here, so under load an end 1 ms past
     * the window fell inside it.
     */
    private GroupMessage served(final GroupMessage m, final String server)
    {
        m.was_synced = true;
        m.tox_group_peer_pubkey_syncer_01 = server;
        m.rcvd_timestamp = now;
        return m;
    }

    private static String chat()
    {
        return AutoDeleteBook.groupChat(GROUP);
    }

    private static String packet(final String author, final String messageId, final long sentSeconds,
                                 final long period)
    {
        return AutoDelete.hex(AutoDelete.groupEndPacket(AutoDelete.KIND_TEXT, AutoDelete.textAnchor(
                Long.parseLong(messageId, 16)), AutoDelete.unhex(author), sentSeconds, period));
    }

    private static AutoDelete.EndPacket end(final String author, final String messageId, final long sentSeconds,
                                            final long period)
    {
        final byte[] p = AutoDelete.unhex(packet(author, messageId, sentSeconds, period));
        return AutoDelete.readGroupEnd(p, p.length);
    }

    private long insert(final GroupMessage m)
    {
        rows.add(m);
        AutoDeleteGroup.inserted(m, m.id);
        return m.id;
    }

    @Test
    public void a_line_of_our_own_timer_is_known_by_its_mark()
    {
        final GroupMessage line = text(0, TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, AutoDeleteGroup.LINE_MARK, now);
        assertTrue(AutoDeleteGroup.isLine(line));
        assertFalse("another line of the app", AutoDeleteGroup.isLine(
                text(0, TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, "", now)));
        assertFalse("a member's text", AutoDeleteGroup.isLine(text(0, AUTHOR, AutoDeleteGroup.LINE_MARK, now)));
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.HOUR, false);
        rows.add(line);
        AutoDeleteGroup.inserted(line, line.id);
        assertNull("a line takes no end", book.end(chat(), line.id));
    }

    // ---- our own timer ----

    @Test
    public void our_own_timer_is_kept_its_line_stands_here_and_nothing_goes()
    {
        assertEquals(0L, AutoDeleteGroup.ownPeriod(GROUP));
        assertEquals(AutoDelete.OWN_SET, AutoDeleteGroup.setOwn(GROUP, AutoDelete.HOUR, false));
        assertEquals(AutoDelete.HOUR, AutoDeleteGroup.ownPeriod(GROUP));
        assertNull("the same again changes nothing", AutoDeleteGroup.setOwn(GROUP, AutoDelete.HOUR, false));
        assertEquals(AutoDelete.OWN_OFF, AutoDeleteGroup.setOwn(GROUP, 0L, false));
        assertNull("off while off", AutoDeleteGroup.setOwn(GROUP, 0L, false));
        assertNull("no valid period", AutoDeleteGroup.setOwn(GROUP, 61L, false));
        assertEquals(Arrays.asList(GROUP + " ownSet 3600", GROUP + " ownOff 0"), lines);
        assertTrue("nothing goes to the group for it", toGroup.isEmpty() && toMember.isEmpty());
    }

    @Test
    public void khandaq_community_an_observer_and_a_group_we_left_have_no_timer()
    {
        assertNull(AutoDeleteGroup.setOwn(COMMUNITY, AutoDelete.HOUR, false));
        assertFalse(AutoDeleteGroup.offers(COMMUNITY, AirGroupModel.ROLE_FOUNDER, false));
        assertFalse(AutoDeleteGroup.offers(GROUP, AirGroupModel.ROLE_OBSERVER, false));
        assertFalse(AutoDeleteGroup.offers(GROUP, AirGroupModel.ROLE_FOUNDER, true));
        assertTrue("the founder", AutoDeleteGroup.offers(GROUP, AirGroupModel.ROLE_FOUNDER, false));
        assertTrue("a moderator", AutoDeleteGroup.offers(GROUP, AirGroupModel.ROLE_MODERATOR, false));
        assertTrue("a member", AutoDeleteGroup.offers(GROUP, AirGroupModel.ROLE_USER, false));
        assertTrue("a role toxcore does not say yet", AutoDeleteGroup.offers(GROUP, -1, false));
    }

    @Test
    public void a_group_that_begins_takes_the_default_once()
    {
        assertNull("no default", AutoDeleteGroup.beginsWith(GROUP, 0L));
        assertEquals(AutoDelete.OWN_DEFAULT, AutoDeleteGroup.beginsWith(GROUP, AutoDelete.DAY));
        assertEquals(AutoDelete.DAY, AutoDeleteGroup.ownPeriod(GROUP));
        AutoDeleteGroup.setOwn(GROUP, 0L, false);
        assertNull("a group that holds a timer of its own keeps it", AutoDeleteGroup.beginsWith(GROUP, AutoDelete.WEEK));
        assertEquals(0L, AutoDeleteGroup.ownPeriod(GROUP));
        assertNull(AutoDeleteGroup.beginsWith(COMMUNITY, AutoDelete.WEEK));
        assertEquals(Arrays.asList(GROUP + " ownDefault 86400", GROUP + " ownOff 0"), lines);
    }

    // ---- the ends of ours ----

    @Test
    public void the_end_of_our_text_goes_to_the_group_right_after_it()
    {
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.HOUR, false);
        final GroupMessage m = text(1, US, "0a0b0c0d", now);
        final long id = insert(m);
        final long sent = now / 1000L;
        assertArrayEquals(new long[]{sent * 1000L + AutoDelete.HOUR * 1000L, 1}, book.end(chat(), id));
        assertEquals(Arrays.asList(GROUP + " " + packet(US, "0a0b0c0d", sent, AutoDelete.HOUR)), toGroup);
    }

    @Test
    public void under_no_timer_nothing_is_kept_and_nothing_goes()
    {
        final long id = insert(text(1, US, "0a0b0c0d", now));
        assertNull(book.end(chat(), id));
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.HOUR, false);
        final GroupMessage synced = text(1, US, "0a0b0c0e", now);
        synced.was_synced = true;
        assertNull("a row of ours the history brought back keeps no end", book.end(chat(), insert(synced)));
        assertTrue(toGroup.isEmpty());
    }

    @Test
    public void a_text_that_waits_keeps_its_end_and_sends_it_once_it_went()
    {
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.HOUR, false);
        final GroupMessage m = text(1, US, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, now - 30_000L);
        final long id = insert(m);
        assertEquals("its end counts from its writing", ((now - 30_000L) / 1000L) * 1000L + AutoDelete.HOUR * 1000L,
                     book.end(chat(), id)[0]);
        assertTrue("no id yet: nothing goes", toGroup.isEmpty());
        AutoDeleteGroup.setOwn(GROUP, 0L, false);
        m.message_id_tox = "01020304";
        AutoDeleteGroup.afterText(GROUP, id);
        assertEquals("the period it was written under",
                     Arrays.asList(GROUP + " " + packet(US, "01020304", (now - 30_000L) / 1000L, AutoDelete.HOUR)),
                     toGroup);
    }

    // ---- private messages (section 6, rules 2 and 3a) ----

    private static String privatePacket(final String author, final String messageId, final long sentSeconds,
                                        final long period)
    {
        return AutoDelete.hex(AutoDelete.groupEndPacket(AutoDelete.KIND_PRIVATE, AutoDelete.textAnchor(
                Long.parseLong(messageId, 16)), AutoDelete.unhex(author), sentSeconds, period));
    }

    private static AutoDelete.EndPacket privateEnd(final String author, final String messageId, final long sentSeconds,
                                                   final long period)
    {
        final byte[] p = AutoDelete.unhex(privatePacket(author, messageId, sentSeconds, period));
        return AutoDelete.readGroupEnd(p, p.length);
    }

    private GroupMessage theirPrivate(final long arrivedMs)
    {
        final GroupMessage m = text(0, AUTHOR, "", arrivedMs);
        m.private_message = 1;
        return m;
    }

    @Test
    public void a_private_message_of_ours_takes_an_id_under_a_timer_and_its_end_goes_to_its_member_alone()
    {
        assertNull("no timer: no id, the row keeps the empty one", AutoDeleteGroup.privateIdFor(GROUP));
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.HOUR, false);
        final String id = AutoDeleteGroup.privateIdFor(GROUP);
        assertTrue(id, id != null && id.matches("[0-9a-f]{8}") && !"00000000".equals(id));
        assertNull("Khandaq Community has no timer", AutoDeleteGroup.privateIdFor(COMMUNITY));
        final GroupMessage m = text(1, US, id, now);
        m.private_message = 1;
        m.sent_privately_to_tox_group_peer_pubkey = JOINER;
        final long row = insert(m);
        assertTrue("it goes here at its end", book.end(chat(), row) != null);
        assertEquals(Arrays.asList(JOINER + " " + privatePacket(US, id, now / 1000L, AutoDelete.HOUR)), toMember);
        assertTrue("nothing to the group", toGroup.isEmpty());
        final GroupMessage before = text(1, US, null, now);
        before.private_message = 1;
        before.sent_privately_to_tox_group_peer_pubkey = JOINER;
        assertTrue(book.end(chat(), insert(before)) != null);
        assertEquals("one without an id (sent before this version) sends nothing", 1, toMember.size());
    }

    @Test
    public void the_end_of_their_private_message_names_the_text_it_came_after()
    {
        final GroupMessage older = theirPrivate(now - 30_000L);
        final GroupMessage newer = theirPrivate(now - 2_000L);
        insert(older);
        insert(newer);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, privateEnd(AUTHOR, "5ec2e7a1", now / 1000L - 2, AutoDelete.DAY), true,
                             now);
        assertEquals("5ec2e7a1", newer.message_id_tox);
        assertEquals("", older.message_id_tox);
        assertArrayEquals(new long[]{(now / 1000L - 2) * 1000L + AutoDelete.DAY * 1000L, 1},
                          book.end(chat(), newer.id));
        assertNull(book.end(chat(), older.id));
        // A second end for it is the author's again: the first is final.
        AutoDeleteGroup.take(GROUP, AUTHOR, US, privateEnd(AUTHOR, "5ec2e7a1", now / 1000L - 2, AutoDelete.HOUR), true,
                             now + 1_000L);
        assertArrayEquals(new long[]{(now / 1000L - 2) * 1000L + AutoDelete.DAY * 1000L, 1},
                          book.end(chat(), newer.id));
        // The next end names the older text, now the newest without an anchor.
        AutoDeleteGroup.take(GROUP, AUTHOR, US, privateEnd(AUTHOR, "00c0ffee", now / 1000L - 30, AutoDelete.WEEK),
                             true, now + 1_000L);
        assertEquals("00c0ffee", older.message_id_tox);
        assertTrue(book.end(chat(), older.id) != null);
    }

    @Test
    public void an_end_of_kind_3_to_the_group_relayed_late_or_alone_is_dropped_and_never_waits()
    {
        final GroupMessage m = theirPrivate(now - 61_000L);
        insert(m);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, privateEnd(AUTHOR, "5ec2e7a1", now / 1000L, AutoDelete.DAY), true, now);
        assertNull("its text came more than 60 s before", book.end(chat(), m.id));
        final GroupMessage fresh = theirPrivate(now - 1_000L);
        insert(fresh);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, privateEnd(AUTHOR, "5ec2e7a1", now / 1000L, AutoDelete.DAY), false,
                             now);
        assertNull("to the group, not privately", book.end(chat(), fresh.id));
        AutoDeleteGroup.take(GROUP, SERVER, US, privateEnd(AUTHOR, "5ec2e7a1", now / 1000L, AutoDelete.DAY), true, now);
        assertNull("relayed by another member", book.end(chat(), fresh.id));
        assertEquals("", fresh.message_id_tox);
        AutoDeleteGroup.take(GROUP, JOINER, US, privateEnd(JOINER, "5ec2e7a1", now / 1000L, AutoDelete.DAY), true, now);
        assertEquals("a member who sent us no private text", 0, AutoDeleteGroup.waiting(GROUP));
        assertNull(book.end(chat(), fresh.id));
    }

    @Test
    public void a_private_text_and_a_text_of_the_group_never_name_each_other()
    {
        final GroupMessage text = text(0, AUTHOR, "5ec2e7a1", now - 1_000L);
        insert(text);
        final GroupMessage priv = theirPrivate(now - 1_000L);
        insert(priv);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, privateEnd(AUTHOR, "5ec2e7a1", now / 1000L, AutoDelete.DAY), true, now);
        assertNull("kind 3 never names a text of the group", book.end(chat(), text.id));
        assertEquals("5ec2e7a1", priv.message_id_tox);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.DAY), true, now);
        assertNull(book.end(chat(), text.id));
        final GroupMessage another = theirPrivate(now - 500L);
        insert(another);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.DAY), true, now);
        assertEquals("kind 1 never names a private text, and waits for its text", "", another.message_id_tox);
        assertEquals(1, AutoDeleteGroup.waiting(GROUP));
    }

    @Test
    public void the_end_of_a_private_message_of_ours_does_not_go_again_at_a_join()
    {
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.DAY, false);
        final GroupMessage priv = text(1, US, "5ec2e7a1", now - 60_000L);
        priv.private_message = 1;
        priv.sent_privately_to_tox_group_peer_pubkey = SERVER;
        insert(priv);
        insert(text(1, US, "0a0b0c0d", now - 30_000L));
        toMember.clear();
        assertEquals(1, AutoDeleteGroup.resendTo(GROUP, JOINER, now));
        assertEquals(Arrays.asList(JOINER + " " + packet(US, "0a0b0c0d", (now - 30_000L) / 1000L, AutoDelete.DAY)),
                     toMember);
    }

    @Test
    public void the_database_keeps_a_private_text_and_a_text_of_the_group_apart() throws Exception
    {
        final String group = SettingsParitySource.java("AutoDeleteGroup.java");
        assertTrue(group.contains(".message_id_toxEq(textId(anchorHex)).directionWithIdEq(0) "
                                  + ".private_messageWithIdEq(kind == AutoDelete.KIND_PRIVATE ? 1 : 0)"));
        assertTrue(group.contains(".directionEq(0).private_messageEq(1) "
                                  + ".TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value) "
                                  + ".rcvd_timestampGe(sinceMs).orderByIdAsc().toList();"));
        final String send = SettingsParitySource.body(SettingsParitySource.java("GroupMemberActions.java"),
                                                      "static boolean sendPrivateGroupMessage(");
        final int sent = send.indexOf("tox_group_send_private_message_by_peerpubkey(");
        final int id = send.indexOf("final String own_id = AutoDeleteGroup.privateIdFor(group_id);");
        final int named = send.indexOf("if (own_id != null) { m.message_id_tox = own_id; }");
        final int stored = send.indexOf("insert_into_group_message_db(m, true);");
        assertTrue("sent, then the id given to the row, then stored (its end goes as it is stored)",
                   sent >= 0 && sent < id && id < named && named < stored);
    }

    @Test
    public void a_file_of_ours_sends_its_end_after_its_offer()
    {
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.DAY, false);
        final GroupMessage f = text(1, US, "", now);
        f.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        f.msg_id_hash = "ABCDEF0000000000000000000000000000000000000000000000000000000001";
        insert(f);
        assertTrue("a file sends nothing when it is stored", toGroup.isEmpty());
        final GroupMessage copy = text(1, US, "", now);
        copy.TRIFA_MESSAGE_TYPE = f.TRIFA_MESSAGE_TYPE;
        copy.msg_id_hash = f.msg_id_hash;
        AutoDeleteGroup.afterFile(copy, JOINER);
        final String expected = AutoDelete.hex(AutoDelete.groupEndPacket(
                AutoDelete.KIND_FILE, AutoDelete.unhex(f.msg_id_hash), AutoDelete.unhex(US), now / 1000L,
                AutoDelete.DAY));
        assertEquals(Arrays.asList(JOINER + " " + expected), toMember);
        AutoDeleteGroup.afterFile(f);
        assertEquals(Arrays.asList(GROUP + " " + expected), toGroup);
    }

    // ---- the ends of theirs ----

    @Test
    public void the_authors_end_is_taken_from_the_sending_and_is_final()
    {
        final GroupMessage m = text(0, AUTHOR, "0a0b0c0d", now);
        insert(m);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L - 100, AutoDelete.HOUR), false,
                             now);
        assertArrayEquals(new long[]{(now / 1000L - 100) * 1000L + AutoDelete.HOUR * 1000L, 1},
                          book.end(chat(), m.id));
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.DAY), false, now);
        assertEquals("a later one of the author is dropped",
                     (now / 1000L - 100) * 1000L + AutoDelete.HOUR * 1000L, book.end(chat(), m.id)[0]);
        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.MINUTE), true, now);
        assertEquals("and a relayed one", (now / 1000L - 100) * 1000L + AutoDelete.HOUR * 1000L,
                     book.end(chat(), m.id)[0]);
    }

    @Test
    public void never_longer_here_than_the_period_from_its_arrival()
    {
        final GroupMessage m = text(0, AUTHOR, "0a0b0c0d", now);
        insert(m);
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L + 3600, AutoDelete.HOUR), false,
                             now);
        assertEquals("a clock ahead of ours", now + AutoDelete.HOUR * 1000L, book.end(chat(), m.id)[0]);
    }

    @Test
    public void a_relayed_end_stands_until_the_authors_comes()
    {
        final GroupMessage m = served(text(0, AUTHOR, "0a0b0c0d", now), SERVER);
        insert(m);
        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.HOUR), false, now);
        assertNull("relayed over the group: dropped", book.end(chat(), m.id));
        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.HOUR), true, now);
        assertArrayEquals(new long[]{(now / 1000L) * 1000L + AutoDelete.HOUR * 1000L, 0}, book.end(chat(), m.id));
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.DAY), false, now);
        assertArrayEquals(new long[]{(now / 1000L) * 1000L + AutoDelete.DAY * 1000L, 1}, book.end(chat(), m.id));
        AutoDeleteGroup.beforeServe(GROUP, JOINER, m);
        assertEquals("served on with the sent time and the period it carried",
                     Arrays.asList(JOINER + " " + packet(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.DAY)), toMember);
    }

    // ---- a relayed end (section 8, rule 1; version 2.1) ----

    @Test
    public void a_relayed_end_of_a_member_who_did_not_serve_the_row_is_ignored()
    {
        final GroupMessage servedRow = served(text(0, AUTHOR, "0b0b0b0b", now), SERVER);
        insert(servedRow);
        AutoDeleteGroup.take(GROUP, JOINER, US, end(AUTHOR, "0b0b0b0b", now / 1000L, AutoDelete.HOUR), true, now);
        assertNull("the joiner did not serve it", book.end(chat(), servedRow.id));

        final GroupMessage live = text(0, AUTHOR, "0c0c0c0c", now);
        insert(live);
        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0c0c0c0c", now / 1000L, AutoDelete.HOUR), true, now);
        assertNull("it came live: no relayed end names it", book.end(chat(), live.id));

        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0b0b0b0b", now / 1000L, AutoDelete.HOUR), true, now);
        assertArrayEquals("the member whose serve stored it",
                          new long[]{(now / 1000L) * 1000L + AutoDelete.HOUR * 1000L, 0},
                          book.end(chat(), servedRow.id));
    }

    @Test
    public void a_relayed_end_out_of_the_window_is_ignored()
    {
        final GroupMessage m = served(text(0, AUTHOR, "0d0d0d0d", now), SERVER);
        insert(m);
        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0d0d0d0d", now / 1000L, AutoDelete.HOUR), true,
                             now + AutoDelete.RELAY_WINDOW_MS + 1);
        assertNull("61 s after its serve stored it", book.end(chat(), m.id));
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0d0d0d0d", now / 1000L, AutoDelete.DAY), false,
                             now + AutoDelete.HOUR * 1000L);
        assertArrayEquals("the author's own, whenever", new long[]{(now / 1000L) * 1000L + AutoDelete.DAY * 1000L, 1},
                          book.end(chat(), m.id));
    }

    @Test
    public void a_relayed_end_that_waits_goes_only_to_the_row_its_sender_serves()
    {
        final long sent = now / 1000L - 5;
        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0e0e0e01", sent, AutoDelete.DAY), true, now);
        final GroupMessage fromServer = served(text(0, AUTHOR, "0e0e0e01", now), SERVER);
        insert(fromServer);
        assertArrayEquals(new long[]{sent * 1000L + AutoDelete.DAY * 1000L, 0}, book.end(chat(), fromServer.id));

        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0e0e0e02", sent, AutoDelete.DAY), true, now);
        final GroupMessage fromJoiner = served(text(0, AUTHOR, "0e0e0e02", now), JOINER);
        insert(fromJoiner);
        assertNull("another member's serve brought it", book.end(chat(), fromJoiner.id));

        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0e0e0e03", sent, AutoDelete.DAY), true, now);
        final GroupMessage live = text(0, AUTHOR, "0e0e0e03", now);
        insert(live);
        assertNull("it came live from its author", book.end(chat(), live.id));

        AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, "0e0e0e04", sent, AutoDelete.DAY), true,
                             now - AutoDelete.RELAY_WINDOW_MS - 1);
        final GroupMessage late = served(text(0, AUTHOR, "0e0e0e04", now), SERVER);
        insert(late);
        assertNull("a relayed end waits a minute, not ten", book.end(chat(), late.id));
    }

    @Test
    public void relayed_ends_that_wait_are_forgotten_after_a_minute()
    {
        for (int i = 0; i < 5; i++)
        {
            AutoDeleteGroup.take(GROUP, SERVER, US, end(AUTHOR, String.format(Locale.ROOT, "%08x", 0x60 + i),
                                                        now / 1000L, AutoDelete.DAY), true, now);
        }
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "00000070", now / 1000L, AutoDelete.DAY), false, now);
        assertEquals(6, AutoDeleteGroup.waiting(GROUP));
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "00000071", now / 1000L, AutoDelete.DAY), false,
                             now + AutoDelete.RELAY_WINDOW_MS + 1);
        assertEquals("the relayed ones held no place after a minute; the author's wait 10", 2,
                     AutoDeleteGroup.waiting(GROUP));
    }

    @Test
    public void a_relayed_end_refuses_only_the_row_its_sender_serves()
    {
        AutoDeleteGroup.take(GROUP, JOINER, US, end(AUTHOR, "0f0f0f0f", now / 1000L - 7200, AutoDelete.HOUR), true,
                             now);
        assertFalse("the joiner's end refuses no row of the server's serve",
                    AutoDeleteGroup.refuses(served(text(0, AUTHOR, "0f0f0f0f", now), SERVER)));
        assertFalse("nor one that came live", AutoDeleteGroup.refuses(text(0, AUTHOR, "0f0f0f0f", now)));
        assertTrue("the row the joiner's own serve brings",
                   AutoDeleteGroup.refuses(served(text(0, AUTHOR, "0f0f0f0f", now), JOINER)));
    }

    @Test
    public void an_end_for_our_message_or_for_khandaq_community_is_dropped()
    {
        final GroupMessage ours = text(1, US, "0a0b0c0d", now);
        insert(ours);
        AutoDeleteGroup.take(GROUP, US, US, end(US, "0a0b0c0d", now / 1000L, AutoDelete.MINUTE), false, now);
        assertNull(book.end(chat(), ours.id));
        assertEquals(0, AutoDeleteGroup.waiting(GROUP));
        AutoDeleteGroup.take(COMMUNITY, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.HOUR), false, now);
        assertEquals(0, AutoDeleteGroup.waiting(COMMUNITY));
        final byte[] p = AutoDelete.unhex(packet(AUTHOR, "0a0b0c0d", now / 1000L, AutoDelete.HOUR));
        assertTrue(AutoDeleteGroup.isEnd(p, p.length));
        assertFalse("version 1", AutoDeleteGroup.isEnd(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 1, 0x68},
                                                       8));
    }

    @Test
    public void an_end_before_its_message_waits_for_it_and_a_text_after_its_end_is_refused()
    {
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "0a0b0c0d", now / 1000L - 10, AutoDelete.HOUR), false,
                             now);
        assertEquals(1, AutoDeleteGroup.waiting(GROUP));
        final GroupMessage m = text(0, AUTHOR, "0a0b0c0d", now);
        assertFalse(AutoDeleteGroup.refuses(m));
        insert(m);
        assertArrayEquals(new long[]{(now / 1000L - 10) * 1000L + AutoDelete.HOUR * 1000L, 1}, book.end(chat(), m.id));
        assertEquals("taken", 0, AutoDeleteGroup.waiting(GROUP));

        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "01010101", now / 1000L - 7200, AutoDelete.HOUR), false,
                             now);
        final GroupMessage late = text(0, AUTHOR, "01010101", now);
        assertTrue("it ended before it came", AutoDeleteGroup.refuses(late));
        assertEquals(0, AutoDeleteGroup.waiting(GROUP));
        final GroupMessage other = text(0, SERVER, "01010101", now);
        assertFalse("another author's text of the same id", AutoDeleteGroup.refuses(other));
    }

    @Test
    public void ends_that_wait_are_bounded()
    {
        for (int i = 0; i < AutoDeleteGroup.PENDING_MOST + 10; i++)
        {
            AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, String.format(Locale.ROOT, "%08x", i + 1),
                                                        now / 1000L, AutoDelete.HOUR), false, now);
        }
        assertEquals(AutoDeleteGroup.PENDING_MOST, AutoDeleteGroup.waiting(GROUP));
        AutoDeleteGroup.take(GROUP, AUTHOR, US, end(AUTHOR, "7fffffff", now / 1000L, AutoDelete.HOUR), false,
                             now + AutoDeleteGroup.PENDING_MS + 1);
        assertEquals("those older than 10 minutes are forgotten", 1, AutoDeleteGroup.waiting(GROUP));
    }

    // ---- a member who joins, and the history ----

    @Test
    public void our_ends_go_again_to_a_member_who_joins_newest_32_oldest_first()
    {
        AutoDeleteGroup.setOwn(GROUP, AutoDelete.DAY, false);
        final List<String> expected = new ArrayList<>();
        for (int i = 0; i < 40; i++)
        {
            final long sent = now - (40 - i) * 60_000L;
            final String id = String.format(Locale.ROOT, "%08x", 0x100 + i);
            insert(text(1, US, id, sent));
            if (i >= 40 - AutoDelete.RESEND_MOST)
            {
                expected.add(JOINER + " " + packet(US, id, sent / 1000L, AutoDelete.DAY));
            }
        }
        final GroupMessage old = text(1, US, "00000fff", now - 8L * 86_400_000L);
        insert(old);
        AutoDeleteGroup.setOwn(GROUP, 0L, false);
        insert(text(1, US, "00000ffe", now));
        toGroup.clear();
        assertEquals(AutoDelete.RESEND_MOST, AutoDeleteGroup.resendTo(GROUP, JOINER, now));
        assertEquals(expected, toMember);
    }

    @Test
    public void the_history_leaves_out_what_ends_within_a_minute_and_sends_the_end_before_the_row()
    {
        final GroupMessage soon = text(0, AUTHOR, "0a0b0c0d", now);
        final GroupMessage later = text(0, AUTHOR, "0a0b0c0e", now);
        final GroupMessage plain = text(0, AUTHOR, "0a0b0c0f", now);
        insert(soon);
        insert(later);
        insert(plain);
        book.putEnd(chat(), soon.id, now + 60_000L, true, now / 1000L - 3540, AutoDelete.HOUR);
        book.putEnd(chat(), later.id, now + 600_000L, true, now / 1000L - 3000, AutoDelete.HOUR);
        assertFalse(AutoDeleteGroup.serves(soon));
        assertTrue(AutoDeleteGroup.serves(later));
        assertTrue(AutoDeleteGroup.serves(plain));
        AutoDeleteGroup.beforeServe(GROUP, JOINER, later);
        AutoDeleteGroup.beforeServe(GROUP, JOINER, plain);
        assertEquals(Arrays.asList(JOINER + " " + packet(AUTHOR, "0a0b0c0e", now / 1000L - 3000, AutoDelete.HOUR)),
                     toMember);
    }

    // ---- what is shown, and the deletion ----

    @Test
    public void a_message_past_its_end_is_shown_and_counted_nowhere_and_goes()
    {
        final GroupMessage ended = text(0, AUTHOR, "0a0b0c0d", now);
        final GroupMessage going = text(0, AUTHOR, "0a0b0c0e", now);
        insert(ended);
        insert(going);
        book.putEnd(chat(), ended.id, now - 1, true);
        book.putEnd(chat(), going.id, now + 60_000L, true);
        assertTrue(AutoDeleteGroup.hidden(ended));
        assertFalse(AutoDeleteGroup.hidden(going));
        assertEquals(Arrays.asList(going), AutoDeleteGroup.shown(Arrays.asList(ended, going)));
        assertEquals(now + 60_000L, AutoDeleteGroup.expiresOf(going));
        assertEquals(1, AutoDeleteGroup.unread(GROUP, 2));
        AutoDeleteGroup.goes(ended.id);
        assertEquals(Arrays.asList(ended.id), deleted);
    }

    /**
     * KHANDAQ (the audit of MSG-34, 3c; section 15): a member's file is told of once stored, unless it came after
     * its end (whose end came first): taken as a transfer, it goes at the sweep and is never notified; a row not
     * stored tells of nothing, and Khandaq Community keeps no timer.
     */
    @Test
    public void a_file_that_came_after_its_end_is_never_told_of()
    {
        book.putEnd(chat(), 41, now - 1, true);
        book.putEnd(chat(), 42, now + 60_000L, true);
        assertFalse("came after its end", AutoDeleteGroup.fileTold(GROUP, 41));
        assertTrue("its end is ahead", AutoDeleteGroup.fileTold(GROUP, 42));
        assertTrue("no end", AutoDeleteGroup.fileTold(GROUP, 43));
        assertFalse("not stored", AutoDeleteGroup.fileTold(GROUP, -1L));
        assertTrue("Khandaq Community keeps no timer", AutoDeleteGroup.fileTold(COMMUNITY, 7));
    }
}
