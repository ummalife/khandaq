package com.zoffcc.applications.trifa;

import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the live path of the wholes of a group, between toxcore's
 * callbacks and the receiver of the group (GroupWholeReceiver), on a real SQLite file with the tables of a profile
 * (AppSchemaForTest). A map is taken from its author alone, the member toxcore names as its sender: not from us, nor
 * from a member whose messages the moderation of the group keeps out. A text a map takes holds what it would notify
 * with; a whole binds its rows (GroupWholeBook.theirs), its later parts unread no more and its one mark of a mention on
 * its first, and notifies once, with its words and as the event of its first part, when any of its parts would have; a
 * text given back notifies then as it would have. A row gone by then notifies nothing, and a whole with a row gone is
 * none. One timer at a time ends the maps at their 60 s, and the end of the session ends them all. No key is known
 * here, so every map of a good form is taken unchecked (7.3); its signature is none.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class GroupWholeReceiveTest
{
    private static final String GROUP = "6e".repeat(32);
    private static final String OTHER_GROUP = "7a".repeat(32);
    private static final String NAME = "Halaqa";
    /** Two members, their keys in capitals as toxcore gives them, and our own key in the group. */
    private static final String B = "BB".repeat(32);
    private static final String C = "CC".repeat(32);
    private static final String SELF = "5E".repeat(32);
    /** The block of a topic (docs/DESIGN-group-topics.md 12.2) and its line feed, and the topic it names. */
    private static final String BLOCK = "[KQ|t|91afa260d5159acd]\n";
    private static final String TOPIC = "91afa260d5159acd";
    private static final long WAIT = 60_000L;
    private static final GroupLiveSignature.Keys NO_KEY = new GroupLiveSignature.Keys()
    {
        @Override
        public String ours(final String groupId)
        {
            return null;
        }

        @Override
        public byte[] sign(final String groupId, final byte[] preimage)
        {
            return null;
        }

        @Override
        public byte[] theirs(final String groupId, final String memberKey)
        {
            return null;
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return false;
        }
    };

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private GroupModerationTest.World world;
    private WholeReceiveProbe probe;
    /** Whether the text came() handed over last notifies now, as the receive path then does. */
    private boolean now;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        GroupWholeMap.useForTest(NO_KEY, null);
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        world = new GroupModerationTest.World();
        world.prefs.edit().clear().commit();
        GroupModeration.use(new GroupModeration(world));
        probe = new WholeReceiveProbe();
    }

    @After
    public void tearDown()
    {
        if (probe != null)
        {
            probe.close();
        }
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        GroupWholeMap.useForTest(null, null);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        if (db != null)
        {
            db.close();
        }
    }

    /**
     * A text of a member while no map of theirs in its group waits is a message of its own and notifies now, as
     * before: one of another member, one in another group, one the receive path did not store. A map waits on for its
     * author's text, whatever the case of the group's id.
     */
    @Test
    public void aTextNoMapOfItsAuthorWaitsForNotifiesNowAndAMapWaitsOnForItsOwn()
    {
        probe.now = 1_000L;
        came(B, "Salam", true);
        assertTrue("no map waits", now);
        assertEquals(0, probe.timers.size());

        final byte[] packet = packet("ab", "cd");
        probe.map(GROUP.toUpperCase(Locale.ROOT), B, SELF, packet, packet.length);
        assertEquals(1, probe.timers.size());
        came(C, "ab", true);
        assertTrue("another member's", now);
        final long elsewhere = row(OTHER_GROUP, B, "ab", 1_000L, 0x30L);
        assertTrue("in another group", probe.text(OTHER_GROUP, elsewhere, B, "ab", true, NAME, 1_000L, 0x30L));
        assertTrue("not stored", probe.text(GROUP, -1L, B, "ab", true, NAME, 1_000L, 0x31L));
        assertEquals("[]", said());

        final long first = came(B, "ab", true);
        assertFalse("the map of its author takes it", now);
        assertEquals("[]", said());
        assertWhole(first, 0L, 0, true);
    }

    /**
     * The map's parts make a whole: its rows say the whole they are of, the book keeps its words, the block of its
     * first part and the parts put together without theirs, and its map as it came, and its later part counts as
     * unread no more. It notifies once, under the group's name, with its words and as the event of its first part:
     * that part's id, key, words and time, which the push of its author woke for.
     */
    @Test
    public void aWholeBindsItsRowsAndNotifiesOnceWithItsWordsAsTheEventOfItsFirstPart()
    {
        probe.now = 1_000L;
        final byte[] packet = map(B, "Peace be ", "upon you");
        assertEquals(1, probe.timers.size());
        assertEquals(WAIT, probe.timers.get(0).delayMs);
        probe.now = 1_100L;
        final long first = came(B, BLOCK + "Peace be ", true);
        assertFalse(now);
        assertEquals("[]", said());
        probe.now = 1_200L;
        final long second = came(B, BLOCK + "upon you", true);
        assertFalse("the whole notified", now);

        assertEquals(1, probe.alerted.size());
        final WholeReceiveProbe.Alerted alerted = probe.alerted.get(0);
        assertEquals(GROUP, alerted.groupId);
        assertEquals(BLOCK + "Peace be upon you", alerted.words);
        assertEquals(NAME, alerted.title);
        assertEquals(B, alerted.peerKey);
        assertEquals(BLOCK + "Peace be ", alerted.text);
        assertEquals(1_100L, alerted.sentAt);
        assertEquals(id(first), alerted.messageId);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        final GroupWholeBook.Entry entry = GroupWholeBook.of(first);
        assertNotNull(entry);
        assertEquals(BLOCK + "Peace be upon you", entry.words);
        assertArrayEquals(packet, entry.map);
        assertEquals(1, bookCount());

        // Nothing waits: the timer ends nothing when it comes, and is not set again.
        probe.now = 1_000L + WAIT;
        probe.fire(0);
        assertEquals(1, probe.alerted.size());
        assertEquals(1, probe.timers.size());
    }

    /**
     * A whole notifies when any of its parts would have notified as a message of its own: a mention of us in a later
     * part breaks a mute as in the first. When none would have, it notifies nothing, and is a whole all the same.
     */
    @Test
    public void aWholeNotifiesWhenAnyOfItsPartsWouldAndNotAtAllWhenNoneWould()
    {
        probe.now = 1_000L;
        map(B, "ab", "cd");
        final long first = came(B, "ab", false);
        final long second = came(B, "cd", true);
        assertFalse(now);
        assertEquals("[abcd as ab]", said());
        assertFalse("its first part's own word was no", probe.alerted.get(0).notifies);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);

        map(B, "ef", "gh");
        final long third = came(B, "ef", false);
        final long fourth = came(B, "gh", false);
        assertFalse(now);
        assertEquals("[abcd as ab]", said());
        assertWhole(third, third, 1, true);
        assertWhole(fourth, third, 2, false);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 61): a text holds the topic its row stands in, the place
     * of its notification. A whole notifies in the place of its first part, every part of it opening with the block of
     * that topic; a text a map gives back notifies in its own place; a whole in General, in General's.
     */
    @Test
    public void aWholeNotifiesInThePlaceOfItsFirstPartAndATextGivenBackInItsOwn()
    {
        probe.now = 1_000L;
        map(B, "Peace be ", "upon you");
        cameIn(TOPIC, B, BLOCK + "Peace be ", true);
        cameIn(TOPIC, B, BLOCK + "upon you", true);
        assertFalse("the whole notified", now);
        assertEquals("[" + BLOCK + "Peace be upon you as " + BLOCK + "Peace be ]", said());
        assertEquals(TOPIC, probe.alerted.get(0).topic);

        map(B, "aaaa", "bb");
        cameIn(TOPIC, B, BLOCK + "aaaa", true);
        came(B, "zzzzz", true);
        assertTrue("a message of its own", now);
        assertEquals(2, probe.alerted.size());
        assertEquals(BLOCK + "aaaa", probe.alerted.get(1).text);
        assertEquals(TOPIC, probe.alerted.get(1).topic);

        map(B, "ab", "cd");
        came(B, "ab", true);
        came(B, "cd", true);
        assertEquals(3, probe.alerted.size());
        assertEquals("abcd", probe.alerted.get(2).words);
        assertNull("General's", probe.alerted.get(2).topic);
    }

    /**
     * A text of its author that is not the next part ends the map: the text it took is given back and notifies then,
     * as it would have when it came, and the text that ended it notifies now, as before. One that would not have
     * notified notifies nothing then.
     */
    @Test
    public void aTextAMapGivesBackNotifiesThenAsItWouldHaveAndTheTextThatEndedItNotifiesNow()
    {
        probe.now = 1_000L;
        map(B, "aaaa", "bb", "cc");
        final long first = came(B, "aaaa", true);
        assertFalse(now);
        assertEquals("[]", said());
        probe.now = 2_000L;
        came(B, "zzzzz", true);
        assertTrue("a message of its own", now);
        assertEquals("[aaaa as aaaa]", said());
        final WholeReceiveProbe.Alerted alerted = probe.alerted.get(0);
        assertEquals(id(first), alerted.messageId);
        assertEquals(1_000L, alerted.sentAt);
        assertEquals(B, alerted.peerKey);
        assertWhole(first, 0L, 0, true);

        map(B, "aaaa", "bb");
        came(B, "aaaa", false);
        came(B, "yyy", true);
        assertTrue(now);
        assertEquals("[aaaa as aaaa]", said());
    }

    /**
     * One timer at a time, set for the first map to end: a pass that comes before a map's 60 s ends nothing and sets
     * it again for what is left; the pass at a map's 60th second ends it, its text notifying then, and sets the timer
     * for the next map; with no map left, none is set.
     */
    @Test
    public void theTimerEndsEachMapAtItsSixtiethSecondOneTimerSetAtATime()
    {
        probe.now = 1_000L;
        map(B, "ab", "cd");
        assertEquals(1, probe.timers.size());
        assertEquals(WAIT, probe.timers.get(0).delayMs);
        probe.now = 2_000L;
        came(B, "ab", true);
        probe.now = 30_000L;
        map(C, "ef", "gh");
        assertEquals("one timer at a time", 1, probe.timers.size());
        probe.now = 31_000L;
        came(C, "ef", true);

        probe.now = 1_000L + WAIT - 1L;
        probe.fire(0);
        assertEquals("[]", said());
        assertEquals(2, probe.timers.size());
        assertEquals(1L, probe.timers.get(1).delayMs);

        probe.now = 1_000L + WAIT;
        probe.fire(1);
        assertEquals("[ab as ab]", said());
        assertEquals(3, probe.timers.size());
        assertEquals("the map of C", 30_000L + WAIT - probe.now, probe.timers.get(2).delayMs);

        probe.now = 30_000L + WAIT;
        probe.fire(2);
        assertEquals("[ab as ab, ef as ef]", said());
        assertEquals("none waits", 3, probe.timers.size());
        came(B, "cd", true);
        assertTrue(now);
    }

    /** A pass of the timer dropped, its session gone, sets nothing: the next map sets the timer again. */
    @Test
    public void aTimerTheQueueDroppedIsSetAgainByTheNextMap()
    {
        probe.now = 1_000L;
        map(B, "ab", "cd");
        assertEquals(1, probe.timers.size());
        probe.timers.get(0).dropped.run();
        probe.now = 2_000L;
        map(C, "ef", "gh");
        assertEquals(2, probe.timers.size());
        assertEquals("for the first map", 1_000L + WAIT - probe.now, probe.timers.get(1).delayMs);
    }

    /**
     * The session ends: every map ends now, as at its 60 s, its text notifying now as it would have, and none waits
     * after. The timer of the session that ended ends nothing when it comes; a map after it sets one of its own.
     */
    @Test
    public void whenTheSessionEndsEveryMapEndsItsTextsNotifyAndNoneWaitsAfter()
    {
        probe.now = 1_000L;
        map(B, "ab", "cd");
        final long first = came(B, "ab", true);
        map(C, "ef", "gh");
        came(C, "ef", false);
        probe.now = 5_000L;
        probe.sessionEnds();
        assertEquals("[ab as ab]", said());

        probe.now = 6_000L;
        final long second = came(B, "cd", true);
        assertTrue("no map waits", now);
        assertWhole(first, 0L, 0, true);
        assertWhole(second, 0L, 0, true);
        probe.now = 1_000L + WAIT;
        probe.fire(0);
        assertEquals(1, probe.alerted.size());
        assertEquals(1, probe.timers.size());
        probe.now = 70_000L;
        map(B, "ij", "kl");
        assertEquals(2, probe.timers.size());
        assertEquals(WAIT, probe.timers.get(1).delayMs);
    }

    /**
     * A text whose row is gone when it would notify notifies nothing: deleted while its map waited. A whole with a row
     * gone is none: the texts that are there are messages of their own, the one in hand notifying now as before.
     */
    @Test
    public void aRowGoneByThenNotifiesNothingAndAWholeWithARowGoneIsNone()
    {
        probe.now = 1_000L;
        map(B, "aaaa", "bb", "cc");
        final long gone = came(B, "aaaa", true);
        delete(gone);
        probe.now = 1_000L + WAIT;
        probe.fire(0);
        assertEquals("[]", said());

        map(B, "ab", "cd");
        final long first = came(B, "ab", true);
        delete(first);
        final long second = came(B, "cd", true);
        assertTrue("a message of its own", now);
        assertEquals("[]", said());
        assertWhole(second, 0L, 0, true);
        assertNull(GroupWholeBook.of(first));

        map(B, "ef", "gh", "ij");
        final long third = came(B, "ef", true);
        final long fourth = came(B, "gh", true);
        delete(fourth);
        final long fifth = came(B, "ij", true);
        assertTrue(now);
        assertEquals("[ef as ef]", said());
        assertWhole(third, 0L, 0, true);
        assertWhole(fifth, 0L, 0, true);
        assertEquals(0, bookCount());
    }

    /**
     * A map is taken from its author alone, the member toxcore names as its sender: not ours, whatever the case of
     * our key, nor one of a member banned here, whose maps would push out those of others; nor one of fewer bytes than
     * it says. The same map from its author is taken.
     */
    @Test
    public void aMapIsTakenFromItsAuthorAloneNotFromUsNorFromAMemberWhoseMessagesAreKeptOut()
    {
        probe.now = 1_000L;
        final byte[] packet = packet("ab", "cd");
        probe.map(GROUP, B.toLowerCase(Locale.ROOT), B, packet, packet.length);
        GroupModerationAdmitsTest.hold(world, GROUP,
                                       Entry.ban(GroupContactPackets.fromHex(C, GroupModerationRules.KEY_SIZE),
                                                 world.now / 1000L - 600L));
        probe.map(GROUP, C, SELF, packet, packet.length);
        probe.map(GROUP, B, SELF, packet, packet.length + 1L);
        assertEquals("no map waits", 0, probe.timers.size());
        came(B, "ab", true);
        assertTrue(now);
        came(C, "ab", true);
        assertTrue(now);

        probe.map(GROUP, B, SELF, packet, packet.length);
        assertEquals(1, probe.timers.size());
        came(B, "ab", true);
        assertFalse(now);
    }

    /**
     * The later parts of a whole count as unread no more, and its first stays as it was, read or not. The whole is a
     * mention of us when any of its parts was: the mark of a later part moves to its first, one mark when both held
     * one, and none is made when none did (ChatBadgeBook).
     */
    @Test
    public void theLaterPartsOfAWholeCountAsUnreadNoMoreAndItsOneMarkOfAMentionStandsOnItsFirst()
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        final String chat = ChatBadgeBook.groupChat(GROUP);
        probe.now = 1_000L;
        map(B, "ab", "cd");
        final long first = came(B, "ab", true);
        final long second = row(GROUP, B, "cd", 1_000L, 0x22L);
        book.addMention(chat, second, 1_000L, B);
        assertFalse(probe.text(GROUP, second, B, "cd", true, NAME, 1_000L, 0x22L));
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        assertTrue(book.holdsMention(chat, ChatBadgeBook.entryOf(first)));
        assertFalse(book.holdsMention(chat, ChatBadgeBook.entryOf(second)));
        ChatBadges.Summary summary = ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + GROUP);
        assertEquals(1, summary.mentions);
        assertEquals(ChatBadgeBook.entryOf(first), summary.mentionTarget);

        probe.now = 2_000L;
        map(B, "ef", "gh");
        final long third = row(GROUP, B, "ef", 2_000L, 0x23L);
        TrifaToxService.orma.updateGroupMessage().idEq(third).is_new(false).execute();
        book.addMention(chat, third, 2_000L, B);
        assertFalse(probe.text(GROUP, third, B, "ef", true, NAME, 2_000L, 0x23L));
        final long fourth = row(GROUP, B, "gh", 2_000L, 0x24L);
        book.addMention(chat, fourth, 2_000L, B);
        assertFalse(probe.text(GROUP, fourth, B, "gh", true, NAME, 2_000L, 0x24L));
        assertWhole(third, third, 1, false);
        assertWhole(fourth, third, 2, false);
        assertTrue(book.holdsMention(chat, ChatBadgeBook.entryOf(third)));
        assertFalse(book.holdsMention(chat, ChatBadgeBook.entryOf(fourth)));

        probe.now = 3_000L;
        map(B, "ij", "kl");
        final long fifth = came(B, "ij", true);
        came(B, "kl", true);
        assertFalse(book.holdsMention(chat, ChatBadgeBook.entryOf(fifth)));
        summary = ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + GROUP);
        assertEquals(2, summary.mentions);
    }

    /**
     * GroupWholeBook.theirs binds the rows of a whole as it came only over texts of its author in its group, none of a
     * whole yet: a row of another member, of another group, one gone, a single row, no words or no map, and a row of
     * a whole already leave every row as it was.
     */
    @Test
    public void aWholeIsBoundOverTextsOfItsAuthorInItsGroupNoneOfAWholeYetOrNotAtAll()
    {
        final long first = row(GROUP, B, "ab", 1_000L, 0x21L);
        final long second = row(GROUP, B, "cd", 1_000L, 0x22L);
        final long another = row(GROUP, C, "cd", 1_000L, 0x23L);
        final long elsewhere = row(OTHER_GROUP, B, "cd", 1_000L, 0x24L);
        final byte[] map = packet("ab", "cd");
        assertFalse(WholeReceiveProbe.theirs(GROUP, B, new long[]{first, another}, "abcd", map));
        assertFalse(WholeReceiveProbe.theirs(GROUP, B, new long[]{first, elsewhere}, "abcd", map));
        assertFalse(WholeReceiveProbe.theirs(GROUP, B, new long[]{first, 9_999L}, "abcd", map));
        assertFalse(WholeReceiveProbe.theirs(GROUP, B, new long[]{first}, "ab", map));
        assertFalse(WholeReceiveProbe.theirs(GROUP, B, new long[]{first, second}, null, map));
        assertFalse(WholeReceiveProbe.theirs(GROUP, B, new long[]{first, second}, "abcd", null));
        assertFalse(WholeReceiveProbe.theirs(null, B, new long[]{first, second}, "abcd", map));
        assertFalse(WholeReceiveProbe.theirs(GROUP, null, new long[]{first, second}, "abcd", map));
        for (final long row : new long[]{first, second, another, elsewhere})
        {
            assertWhole(row, 0L, 0, true);
        }
        assertEquals(0, bookCount());

        assertTrue(WholeReceiveProbe.theirs(GROUP.toUpperCase(Locale.ROOT), B.toLowerCase(Locale.ROOT),
                                            new long[]{first, second}, "abcd", map));
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        final long third = row(GROUP, B, "ef", 1_000L, 0x25L);
        assertFalse(WholeReceiveProbe.theirs(GROUP, B, new long[]{third, second}, "efcd", map));
        assertWhole(third, 0L, 0, true);
        assertWhole(second, first, 2, false);
        assertEquals(1, bookCount());
    }

    // ---- helpers ----

    /** The id toxcore gave the text stored at row, in the tests: one for each row. */
    private static long id(final long row)
    {
        return 0x100L + row;
    }

    /**
     * A text of member to GROUP that comes at the wire's time: stored as the receive path stores it, then handed over
     * as it would notify as a message of its own (notifies); now says whether it notifies now.
     */
    private long came(final String member, final String words, final boolean notifies)
    {
        final long row = row(GROUP, member, words, probe.now, 0L);
        TrifaToxService.orma.updateGroupMessage().idEq(row).message_id_tox(String.format(Locale.ROOT, "%08x", id(row)))
                            .execute();
        now = probe.text(GROUP, row, member, words, notifies, NAME, probe.now, id(row));
        return row;
    }

    /** As {@link #came}, for a text whose row stands in topic (null for General), as the receive path placed it. */
    private long cameIn(final String topic, final String member, final String words, final boolean notifies)
    {
        final long row = row(GROUP, member, words, probe.now, 0L);
        TrifaToxService.orma.updateGroupMessage().idEq(row).message_id_tox(String.format(Locale.ROOT, "%08x", id(row)))
                            .execute();
        now = probe.textIn(GROUP, row, member, words, notifies, NAME, topic, probe.now, id(row));
        return row;
    }

    /** A text of member stored in group as the receive path stores it: theirs, new, its time sentAt. */
    private static long row(final String group, final String member, final String text, final long sentAt,
                            final long messageId)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = member;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.sent_timestamp = sentAt;
        m.rcvd_timestamp = sentAt;
        m.message_id_tox = String.format(Locale.ROOT, "%08x", messageId);
        m.is_new = true;
        final long id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(id > 0);
        return id;
    }

    /** The map of these parts from member at the wire's time, as toxcore hands it over. */
    private byte[] map(final String member, final String... parts)
    {
        final byte[] packet = packet(parts);
        probe.map(GROUP, member, SELF, packet, packet.length);
        return packet;
    }

    /** The map of these parts, its signature none: taken unchecked, since no key is known. */
    private static byte[] packet(final String... parts)
    {
        final List<byte[]> bytes = new ArrayList<>();
        for (final String part : parts)
        {
            bytes.add(part.getBytes(StandardCharsets.UTF_8));
        }
        return GroupWholeMap.packet(GroupWholeMap.signed(bytes), new byte[NgcHistSigParser.SIGNATURE_SIZE]);
    }

    private void delete(final long row)
    {
        db.execSQL("DELETE FROM GroupMessage WHERE id = ?", new Object[]{row});
    }

    /** The notifications given, each its words and the words of the text it names first. */
    private String said()
    {
        final List<String> out = new ArrayList<>();
        for (final WholeReceiveProbe.Alerted alerted : probe.alerted)
        {
            out.add(alerted.words + " as " + alerted.text);
        }
        return out.toString();
    }

    private void assertWhole(final long id, final long wholeFirst, final int wholeIndex, final boolean isNew)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        assertEquals(1, rows.size());
        assertEquals("whole_first of " + id, wholeFirst, rows.get(0).whole_first);
        assertEquals("whole_index of " + id, wholeIndex, rows.get(0).whole_index);
        assertEquals("is_new of " + id, isNew, rows.get(0).is_new);
    }

    private int bookCount()
    {
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + GroupWholeBook.TABLE, null))
        {
            assertTrue(c.moveToFirst());
            return c.getInt(0);
        }
    }
}
