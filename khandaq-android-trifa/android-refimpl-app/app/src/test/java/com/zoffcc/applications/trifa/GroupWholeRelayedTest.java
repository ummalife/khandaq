package com.zoffcc.applications.trifa;

import android.app.Application;
import android.database.sqlite.SQLiteDatabase;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the maps of the wholes a member serves with the history
 * (GroupWholeRelayed), on a real SQLite file with the tables of a profile (AppSchemaForTest), as the receive path
 * hands them over: a map of the history (the private 02 6E) and each row of the history (01 02) once the receive path
 * handled it. A map is kept, 64 for a group and each for 60 s, until a text of its author is here under each of its
 * ids, whatever the order they come in and whatever comes between. It looks for them when it comes and when a row of
 * the history of its author under one of its ids comes, a copy of a row here too, never when a live text comes. Then
 * it is done: the texts are a whole, bound as a live one (GroupWholeBook.theirs), when they open with one block or
 * with none and their lengths and the SHA-256 of them put together are the map's; texts of a whole already, texts of
 * ours, or a text a map of the group that waits took, never are. Only a text of the group counts under an id: no
 * file, no private message, nothing of another group. The keys are those of the reference's members
 * (tools/long-texts/long_text_vectors.json), all known here: A and B are members, C is us.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class GroupWholeRelayedTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    private static final String OTHER_GROUP = "7a".repeat(32);
    private static final String NAME = "Halaqa";
    /** The blocks of two topics (docs/DESIGN-group-topics.md 12.2), each with its line feed. */
    private static final String BLOCK = "[KQ|t|91afa260d5159acd]\n";
    private static final String OTHER_BLOCK = "[KQ|t|5d9a2b7c41e08f36]\n";
    private static final long WAIT = 60_000L;
    /** RFC 8410: the PKCS #8 of an Ed25519 private key, its 32 bytes of seed after these. */
    private static final byte[] PKCS8_PREFIX = {0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70,
                                                0x04, 0x22, 0x04, 0x20};

    /** The group of the reference, in lower case as its rows say it. */
    private static String group;
    /** The keys of A, B and C in capitals, as toxcore gives them, the seeds of their history-signing keys, those. */
    private static String a;
    private static String b;
    private static String c;
    private static byte[] seedA;
    private static byte[] seedC;
    private static final Map<String, byte[]> KNOWN = new HashMap<>();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    /** Whether the setup reached GroupWholeRelayed, which the teardown sets back then. */
    private boolean relayedSet;
    /** The time of the maps of the history, as the app's clock gives it. */
    private long now = 5_000_000L;
    private long sent = 1_795_870_000_000L;

    @BeforeClass
    public static void readKeys() throws Exception
    {
        final JsonObject g = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                               StandardCharsets.UTF_8)).getAsJsonObject()
                                       .getAsJsonObject("group");
        group = g.get("groupId").getAsString().toLowerCase(Locale.ROOT);
        final JsonObject members = g.getAsJsonObject("members");
        for (final String label : members.keySet())
        {
            final JsonObject member = members.getAsJsonObject(label);
            KNOWN.put(member.get("key").getAsString().toUpperCase(Locale.ROOT), hexBytes(member.get("hsk")
                                                                                                .getAsString()));
        }
        a = members.getAsJsonObject("A").get("key").getAsString().toUpperCase(Locale.ROOT);
        b = members.getAsJsonObject("B").get("key").getAsString().toUpperCase(Locale.ROOT);
        c = members.getAsJsonObject("C").get("key").getAsString().toUpperCase(Locale.ROOT);
        seedA = hexBytes(members.getAsJsonObject("A").get("seed").getAsString());
        seedC = hexBytes(members.getAsJsonObject("C").get("seed").getAsString());
    }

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
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        GroupWholeMap.useForTest(new KnownKeys(KNOWN), null);
        WholeRelayedProbe.reset();
        relayedSet = true;
    }

    @After
    public void tearDown()
    {
        if (relayedSet)
        {
            WholeRelayedProbe.reset();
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
     * A map of the history makes one whole of the texts of its author under its ids, in the order of its ids, whatever
     * the order they come in, with a text of another member under one of its ids between, whatever the case of the
     * group's id. The book keeps the whole's words and its author's map as it came, without the key and the ids; the
     * whole's later parts count as unread no more.
     */
    @Test
    public void aMapOfTheHistoryMakesOneWholeOfItsTextsInTheOrderOfItsIdsWhateverTheOrderTheyCome()
    {
        final byte[] map = map(seedA, a, "Peace be ", "upon you ", "all");
        relayIn(group.toUpperCase(Locale.ROOT), map, a, 0x11, 0x12, 0x13);
        final long third = history(a, "all", 0x13);
        final long another = history(b, "upon you ", 0x12);
        final long first = history(a, "Peace be ", 0x11);
        assertNoWhole(third, another, first);
        final long second = history(a, "upon you ", 0x12);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        assertWhole(third, first, 3, false);
        assertNoWhole(another);
        final GroupWholeBook.Entry entry = GroupWholeBook.of(first);
        assertNotNull(entry);
        assertEquals("Peace be upon you all", entry.words);
        assertArrayEquals(map, entry.map);
    }

    /**
     * Texts that came live with no map are one whole once a map of the history of them comes: it looks for its texts
     * as it comes. Parts that open with the block of one topic are a whole in that topic, its words the block and the
     * parts put together without theirs; parts that open with the blocks of two topics, or with a block and with none,
     * are none.
     */
    @Test
    public void textsThatCameLiveAreOneWholeWhenAMapOfTheHistoryComesInTheTopicTheyOpenWith()
    {
        final long first = text(a, BLOCK + "Peace be ", 1);
        final long second = text(a, BLOCK + "upon you ", 2);
        final long third = text(a, BLOCK + "all", 3);
        relay(map(seedA, a, "Peace be ", "upon you ", "all"), a, 1, 2, 3);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        assertWhole(third, first, 3, false);
        assertEquals(BLOCK + "Peace be upon you all", GroupWholeBook.of(first).words);

        final byte[] abcd = map(seedA, a, "ab", "cd");
        final long fourth = text(a, BLOCK + "ab", 4);
        final long fifth = text(a, OTHER_BLOCK + "cd", 5);
        relay(abcd, a, 4, 5);
        final long sixth = text(a, BLOCK + "ab", 6);
        final long seventh = text(a, "cd", 7);
        relay(abcd, a, 6, 7);
        assertNoWhole(fourth, fifth, sixth, seventh);
    }

    /**
     * A map of the history looks for its texts when it comes and when a row of the history of its author under one of
     * its ids comes, a copy of a text here too, which the receive path does not store again, whatever the case of the
     * key and the id it says. A live text that comes after the map does not make it look (docs/LONG-TEXTS.md 7.5, as
     * the reference), nor does a row of the history of another member under one of its ids, or of its author under
     * another id.
     */
    @Test
    public void aRowOfTheHistoryMakesAMapLookForItsTextsALiveTextDoesNot()
    {
        relay(map(seedA, a, "Peace be ", "upon you ", "all"), a, 0x1A, 0x1B, 0x1C);
        final long first = text(a, "Peace be ", 0x1A);
        final long second = text(a, "upon you ", 0x1B);
        final long third = text(a, "all", 0x1C);
        assertNoWhole(first, second, third);
        history(b, "x", 0x1A);
        history(a, "y", 0x1D);
        assertNoWhole(first, second, third);
        WholeRelayedProbe.history(group, a.toLowerCase(Locale.ROOT), "0000001A", now);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        assertWhole(third, first, 3, false);
    }

    /**
     * Of two texts of its author under one id, a map of the history takes the one that came first, as the reference
     * does: when that is not its part, there is no whole, though the later one would make it.
     */
    @Test
    public void ofTwoTextsUnderAnIdTheMapTakesTheOneThatCameFirst()
    {
        final long early = text(a, "zz", 1);
        final long late = text(a, "ab", 1);
        final long second = text(a, "cd", 2);
        relay(map(seedA, a, "ab", "cd"), a, 1, 2);
        assertNoWhole(early, late, second);
    }

    /**
     * A group keeps 64 maps of the history, a new one pushing out the one that came first; a map of another group is
     * that group's, and kept on.
     */
    @Test
    public void aGroupKeeps64MapsOfTheHistoryANewOnePushingOutTheOneThatCameFirst()
    {
        relayIn(OTHER_GROUP, mapIn(OTHER_GROUP, seedA, a, "ab", "cd"), a, 0x7001, 0x7002);
        final byte[] map = map(seedA, a, "ab", "cd");
        for (int k = 0; k <= 64; k++)
        {
            relay(map, a, 0x100 + 2L * k, 0x101 + 2L * k);
        }
        final long gone = history(a, "ab", 0x100);
        final long goneToo = history(a, "cd", 0x101);
        assertNoWhole(gone, goneToo);
        final long second = history(a, "ab", 0x102);
        final long secondToo = history(a, "cd", 0x103);
        assertWhole(second, second, 1, true);
        assertWhole(secondToo, second, 2, false);
        final long last = history(a, "ab", 0x180);
        final long lastToo = history(a, "cd", 0x181);
        assertWhole(last, last, 1, true);
        assertWhole(lastToo, last, 2, false);
        final long other = historyIn(OTHER_GROUP, a, "ab", 0x7001);
        final long otherToo = historyIn(OTHER_GROUP, a, "cd", 0x7002);
        assertWhole(other, other, 1, true);
        assertWhole(otherToo, other, 2, false);
    }

    /** A map of the history waits 60 s from when it came: a text under its last id after 59 999 ms makes the whole. */
    @Test
    public void aMapOfTheHistoryWaits60SecondsForItsTexts()
    {
        final long start = now;
        relay(map(seedA, a, "ab", "cd"), a, 1, 2);
        relay(map(seedA, a, "ef", "gh"), a, 3, 4);
        now = start + 1;
        final long first = history(a, "ab", 1);
        final long third = history(a, "ef", 3);
        now = start + WAIT - 1;
        final long second = history(a, "cd", 2);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        now = start + WAIT;
        final long fourth = history(a, "gh", 4);
        assertNoWhole(third, fourth);
    }

    /**
     * A text a map of the group that waits took (docs/LONG-TEXTS.md 7.4) is no part of a whole of the history: the map
     * of the history that finds it is done, and makes no whole when that text is free again.
     */
    @Test
    public void aTextAMapOfTheGroupThatWaitsTookIsNoPartAndTheMapOfTheHistoryIsDone()
    {
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.prefs.edit().clear().commit();
        GroupModeration.use(new GroupModeration(world));
        final WholeReceiveProbe live = new WholeReceiveProbe();
        try
        {
            live.now = 1_000L;
            final byte[] liveMap = map(seedA, a, "Peace be ", "zzz");
            live.map(group, a, c, liveMap, liveMap.length);
            final long first = text(a, "Peace be ", 1);
            assertFalse("the map of the group takes it",
                        live.text(group, first, a, "Peace be ", true, NAME, sent, 1L));
            assertTrue(WholeRelayedProbe.holds(first));
            relay(map(seedA, a, "Peace be ", "upon you ", "all"), a, 1, 2, 3);
            final long second = history(a, "upon you ", 2);
            final long third = history(a, "all", 3);
            assertNoWhole(first, second, third);

            live.now += WAIT;
            live.fire(0);
            assertFalse(WholeRelayedProbe.holds(first));
            assertEquals("the text it took notifies then, as a message of its own", 1, live.alerted.size());
            WholeRelayedProbe.history(group, a, "00000001", now);
            assertNoWhole(first, second, third);
        }
        finally
        {
            live.close();
        }
    }

    /**
     * Texts whose lengths are not the map's make no whole though put together they are its words, nor texts of its
     * lengths whose SHA-256 put together is not its.
     */
    @Test
    public void textsCutElsewhereOrOfOtherWordsMakeNoWhole()
    {
        relay(map(seedA, a, "Peace be ", "upon you ", "all"), a, 1, 2, 3);
        final long first = history(a, "Peace be u", 1);
        final long second = history(a, "pon you ", 2);
        final long third = history(a, "all", 3);
        relay(map(seedA, a, "Peace be ", "upon you ", "all"), a, 4, 5, 6);
        final long fourth = history(a, "Peace be ", 4);
        final long fifth = history(a, "upon You ", 5);
        final long sixth = history(a, "all", 6);
        assertNoWhole(first, second, third, fourth, fifth, sixth);
    }

    /**
     * Texts of a whole already make no other, and the book keeps the whole they are of; texts of ours make none,
     * whatever map of the history names them.
     */
    @Test
    public void textsOfAWholeAlreadyOrOfOursMakeNoWhole()
    {
        final long first = text(a, "ab", 1);
        final long second = text(a, "cd", 2);
        final byte[] liveMap = {0x02, 0x6E, 0x01, 0x00};
        assertTrue(GroupWholeBook.theirs(group, a, new long[]{first, second}, "abcd", liveMap));
        final long third = text(a, "ef", 3);
        relay(map(seedA, a, "cd", "ef"), a, 2, 3);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        assertNoWhole(third);
        assertEquals("abcd", GroupWholeBook.of(first).words);
        assertArrayEquals(liveMap, GroupWholeBook.of(first).map);

        final long ours = row(group, c, "gh", 4, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 0, 1);
        final long oursToo = row(group, c, "ij", 5, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 0, 1);
        relay(map(seedC, c, "gh", "ij"), c, 4, 5);
        assertNoWhole(ours, oursToo);
    }

    /**
     * Only a text of the group is a text under an id: one of another group, a file or a private message under one of
     * its ids is none, and the map waits on for the texts.
     */
    @Test
    public void onlyATextOfTheGroupIsATextUnderAnId()
    {
        final long elsewhere = row(OTHER_GROUP, a, "ab", 1, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 0,
                                   0);
        final long file = row(group, a, "cd", 2, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value, 0, 0);
        final long privately = row(group, a, "ef", 3, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 1, 0);
        relay(map(seedA, a, "ab", "cd", "ef"), a, 1, 2, 3);
        final long first = history(a, "ab", 1);
        final long second = history(a, "cd", 2);
        assertNoWhole(elsewhere, file, privately, first, second);
        final long third = history(a, "ef", 3);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
        assertWhole(third, first, 3, false);
        assertNoWhole(elsewhere, file, privately);
    }

    /**
     * A row of the history, as its packet (01 02) says it: its author's key at 12 and its message id at 8, which a map
     * names in lower case. A packet too short for both says nothing.
     */
    @Test
    public void aRowOfTheHistoryIsReadAtTheOffsetsOfItsPacket()
    {
        relay(map(seedA, a, "ab", "cd"), a, 0x0A0B0C0DL, 0x0E0F1011L);
        final long first = text(a, "ab", 0x0A0B0C0DL);
        final long second = text(a, "cd", 0x0E0F1011L);
        final byte[] packet = syncPacket(0x0E0F1011L, a, "cd");
        WholeRelayedProbe.historyRow(group, packet, 8 + 4 + 32 - 1, now);
        assertNoWhole(first, second);
        WholeRelayedProbe.historyRow(group, packet, packet.length, now);
        assertWhole(first, first, 1, true);
        assertWhole(second, first, 2, false);
    }

    // ---- helpers ----

    /** A map of the history in the group, of the author's map, the author's key and these ids, that came now. */
    private void relay(final byte[] map, final String author, final long... ids)
    {
        relayIn(group, map, author, ids);
    }

    private void relayIn(final String groupId, final byte[] map, final String author, final long... ids)
    {
        final ByteBuffer packet = ByteBuffer.allocate(map.length + 32 + 4 * ids.length).put(map)
                                            .put(NgcHskStore.fromHex(author));
        for (final long id : ids)
        {
            packet.putInt((int) id);
        }
        WholeRelayedProbe.relayed(groupId, packet.array(), packet.capacity(), now);
    }

    /** The map of these parts in the group, as the author whose seed it is signs it. */
    private static byte[] map(final byte[] seed, final String author, final String... parts)
    {
        return mapIn(group, seed, author, parts);
    }

    private static byte[] mapIn(final String groupId, final byte[] seed, final String author, final String... parts)
    {
        final List<byte[]> bytes = new ArrayList<>();
        for (final String part : parts)
        {
            bytes.add(part.getBytes(StandardCharsets.UTF_8));
        }
        final byte[] signed = GroupWholeMap.signed(bytes);
        return GroupWholeMap.packet(signed, sign(seed, GroupWholeMap.preimage(NgcHskStore.fromHex(groupId),
                                                                              NgcHskStore.fromHex(author), signed)));
    }

    /** A row of the history in the group, stored as the receive path stores it, then handed over; its row. */
    private long history(final String key, final String words, final long id)
    {
        return historyIn(group, key, words, id);
    }

    private long historyIn(final String groupId, final String key, final String words, final long id)
    {
        final long row = row(groupId, key, words, id, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 0, 0);
        WholeRelayedProbe.history(groupId, key, String.format(Locale.ROOT, "%08x", id), now);
        return row;
    }

    /** A text of the group that came live, stored as the live path stores it: the maps of the history are not told. */
    private long text(final String key, final String words, final long id)
    {
        return row(group, key, words, id, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 0, 0);
    }

    private long row(final String groupId, final String key, final String words, final long id, final int type,
                     final int privately, final int direction)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.tox_group_peer_pubkey = key;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = type;
        m.private_message = privately;
        m.text = words;
        sent += 1_000L;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = sent;
        m.message_id_tox = String.format(Locale.ROOT, "%08x", id);
        m.is_new = (direction == 0);
        m.read = (direction == 1);
        final long row = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(row > 0);
        return row;
    }

    /** A row of the history as a member serves it (HelperGroup.send_ngch_syncmsg): 01 02, its id, key and words. */
    private static byte[] syncPacket(final long id, final String author, final String words)
    {
        final byte[] text = words.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(6 + 1 + 1 + 4 + 32 + 4 + 25 + text.length).put(NgcHistSigParser.MAGIC)
                         .put((byte) 0x01).put((byte) 0x02).putInt((int) id).put(NgcHskStore.fromHex(author))
                         .putInt(1_795_870_000).put(new byte[25]).put(text).array();
    }

    private void assertWhole(final long id, final long wholeFirst, final int wholeIndex, final boolean isNew)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        assertEquals(1, rows.size());
        assertEquals("whole_first of " + id, wholeFirst, rows.get(0).whole_first);
        assertEquals("whole_index of " + id, wholeIndex, rows.get(0).whole_index);
        assertEquals("is_new of " + id, isNew, rows.get(0).is_new);
    }

    private void assertNoWhole(final long... ids)
    {
        for (final long id : ids)
        {
            final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
            assertEquals(1, rows.size());
            assertEquals("whole_first of " + id, 0L, rows.get(0).whole_first);
            assertEquals("whole_index of " + id, 0, rows.get(0).whole_index);
        }
    }

    /** The Ed25519 signature of message with the private key of seed (RFC 8032), the JDK's. */
    private static byte[] sign(final byte[] seed, final byte[] message)
    {
        try
        {
            final byte[] encoded = Arrays.copyOf(PKCS8_PREFIX, PKCS8_PREFIX.length + seed.length);
            System.arraycopy(seed, 0, encoded, PKCS8_PREFIX.length, seed.length);
            final Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(encoded)));
            signer.update(message);
            return signer.sign();
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    private static byte[] hexBytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** The members of the reference, each key to its history-signing key; no other key is known. */
    private static final class KnownKeys implements GroupLiveSignature.Keys
    {
        private final Map<String, byte[]> hsk;

        KnownKeys(final Map<String, byte[]> hsk)
        {
            this.hsk = hsk;
        }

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
            return hsk.get(memberKey.toUpperCase(Locale.ROOT));
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return GroupFileSignatureTest.jdkVerify(hskPub, preimage, sig);
        }
    }
}
