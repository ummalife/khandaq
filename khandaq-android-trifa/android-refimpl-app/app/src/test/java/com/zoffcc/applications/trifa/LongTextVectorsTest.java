package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44): one text up to 4096 characters (docs/LONG-TEXTS.md) against every case of
 * tools/long-texts/long_text_vectors.json, read from the repository: where a text is cut into messages
 * (MessageSplitter.textRanges), what the counter under the field says (AirConversationModel.textCounter), how a
 * message to a person goes (DirectTextRoute.goes), what a keepalive 185 says of a friend (ConnectionHealthMonitor), the
 * chunks 182 a sender writes (MessageChunker.chunkPackets) and what a receiver takes of them
 * (MessageChunker.handleIncoming), and the packets 186 of an edit a sender writes (HelperMessageEdit.buildFriendEditPackets)
 * and what a receiver takes of them (HelperMessageEdit.readFriendEdit, EditSlices). Version 2: the messages and parts a
 * text to a group goes as (MessageSplitter.groupMessages), and the map of a whole (02 6E) a sender writes and what a
 * receiver reads of it (GroupWholeMap), as the history serves it too (GroupWholeRelayed).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LongTextVectorsTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    /** A friend number no other test uses. */
    private static final long FRIEND = 50_501L;
    /** RFC 8410: the PKCS #8 of an Ed25519 private key, its 32 bytes of seed after these. */
    private static final byte[] PKCS8_PREFIX = {0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70,
                                                0x04, 0x22, 0x04, 0x20};

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @Before
    @After
    public void noAssemblies()
    {
        MessageChunker.forgetAssemblies();
        ConnectionHealthMonitor.noteFriendOffline(FRIEND);
        GroupWholeMap.useForTest(null, null);
    }

    @Test
    public void theNumbersAreThoseOfTheClient()
    {
        final JsonObject person = vectors.getAsJsonObject("person");
        assertEquals(vectors.get("limit").getAsInt(), MessageSplitter.TEXT_LIMIT_CHARS);
        assertEquals(person.get("messageBytes").getAsInt(), ToxVars.TOX_MSGV3_MAX_MESSAGE_LENGTH);
        assertEquals(person.get("messageBytes").getAsInt(), AirConversationModel.COMPOSE_LIMIT_BYTES);
        assertEquals(person.get("chunkPayloadMax").getAsInt(), MessageChunker.CHUNK_PAYLOAD_MAX);
        assertEquals(person.get("chunkCountMax").getAsInt(), MessageChunker.MAX_LEGIT_CHUNKS);
        assertEquals(person.get("graceMs").getAsLong(), ConnectionHealthMonitor.FIRST_KEEPALIVE_GRACE_MS);
        assertEquals(person.get("keepaliveMs").getAsLong(), ConnectionHealthMonitor.FRIEND_KEEPALIVE_INTERVAL_MS);
        final JsonObject edit = vectors.getAsJsonObject("edit");
        assertEquals(edit.get("v1Bytes").getAsInt(), HelperMessageEdit.MAX_EDIT_TEXT_BYTES);
        assertEquals(edit.get("v2Slice").getAsInt(), EditSlices.SLICE_BYTES);
        assertEquals(edit.get("v2CountMax").getAsInt(), EditSlices.COUNT_MAX);
        assertEquals(edit.get("assembliesPerFriend").getAsInt(), EditSlices.ASSEMBLIES_PER_FRIEND);
        assertEquals(edit.get("assembliesAll").getAsInt(), EditSlices.ASSEMBLIES_ALL);
        assertEquals(edit.get("assemblyIdleMs").getAsLong(), EditSlices.ASSEMBLY_IDLE_MS);
        assertEquals(vectors.get("limit").getAsInt(), HelperMessageEdit.MAX_EDIT_TEXT_CHARS);
        final JsonObject group = vectors.getAsJsonObject("group");
        assertEquals(group.get("partBytes").getAsInt(), AirGroupModel.COMPOSE_LIMIT_BYTES);
        assertEquals(group.get("partFloor").getAsInt(), MessageSplitter.GROUP_PART_FLOOR);
        assertEquals(group.get("partBytes").getAsInt(), GroupWholeMap.PART_BYTES_MAX);
        assertEquals(group.get("mapCountMin").getAsInt(), GroupWholeMap.COUNT_MIN);
        assertEquals(group.get("mapCountMax").getAsInt(), GroupWholeMap.COUNT_MAX);
        assertEquals(group.get("wholeBytesMax").getAsInt(), GroupWholeMap.WHOLE_BYTES_MAX);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.3): the map a sender writes for the parts of a whole, byte for byte the
     * reference's: what it signs (GroupWholeMap.signed), the pre-image of the signature (preimage), the packet
     * (packet) and the packet that goes to the group (send) with the author's keys of the reference. Ed25519 signs
     * the same bytes with the same seed the same way, so a packet signed here is the reference's. Every case is
     * written before the test says anything: a failure names every case that differs, not the first alone.
     */
    @Test
    public void aSenderWritesTheMapsOfTheReference()
    {
        final JsonObject group = vectors.getAsJsonObject("group");
        final String groupId = group.get("groupId").getAsString();
        final JsonArray cases = cases("mapWrites");
        assertEquals(3, cases.size());
        final List<String> differ = new ArrayList<>();
        final StringBuilder how = new StringBuilder();
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final JsonObject member = group.getAsJsonObject("members").getAsJsonObject(c.get("author").getAsString());
            final String author = member.get("key").getAsString();
            final byte[] seed = bytes(member.get("seed").getAsString());
            final List<String> parts = new ArrayList<>();
            final List<byte[]> utf8 = new ArrayList<>();
            for (final JsonElement piece : c.getAsJsonArray("parts"))
            {
                final JsonArray p = piece.getAsJsonArray();
                final StringBuilder part = new StringBuilder();
                for (int i = 0; i < p.get(1).getAsInt(); i++)
                {
                    part.append(p.get(0).getAsString());
                }
                parts.add(part.toString());
                utf8.add(part.toString().getBytes(StandardCharsets.UTF_8));
            }
            final byte[] signed = GroupWholeMap.signed(utf8);
            final byte[] preimage = GroupWholeMap.preimage(bytes(groupId), bytes(author), signed);
            final byte[] packet = GroupWholeMap.packet(signed, (preimage == null) ? null : seedSign(seed, preimage));
            final List<String> sent = new ArrayList<>();
            GroupWholeMap.useForTest(new SeedKeys(author, seed), (id, data) -> sent.add(id + " " + hex(data)));
            final boolean went = GroupWholeMap.send(groupId, parts);
            final List<String> wrong = new ArrayList<>();
            if (!c.get("preimage").getAsString().equals(hexOrNone(preimage)))
            {
                wrong.add("pre-image " + hexOrNone(preimage));
            }
            if (!c.get("packet").getAsString().equals(hexOrNone(packet)))
            {
                wrong.add("packet " + hexOrNone(packet));
            }
            if (!went || !sent.equals(Collections.singletonList(groupId + " " + c.get("packet").getAsString())))
            {
                wrong.add("sent " + went + " " + sent);
            }
            if (GroupWholeMap.length(parts.size()) != c.get("packet").getAsString().length() / 2)
            {
                wrong.add("length " + GroupWholeMap.length(parts.size()));
            }
            if (!wrong.isEmpty())
            {
                differ.add(c.get("name").getAsString());
                how.append('\n').append(name(c)).append("\n  ").append(String.join("\n  ", wrong));
            }
        }
        assertTrue(differ.size() + " of " + cases.size() + " cases differ: " + String.join(" ", differ) + how,
                   differ.isEmpty());
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.3 rules 1 and 2): what a receiver reads of a packet 02 6E, as the
     * reference reads it: one of a bad form reads as none (GroupWholeMap.read), one of a good form gives the lengths of
     * the parts and the sha256 of the whole, and its signature verifies, or not, with the key member A announced in the
     * group (verifies, with A's key in the group). Version 1 is no map at all (isWholeMap). Every case is read before
     * the test says anything.
     */
    @Test
    public void aReceiverReadsTheMapsAsTheReferenceDoes()
    {
        final JsonObject group = vectors.getAsJsonObject("group");
        final byte[] groupId = bytes(group.get("groupId").getAsString());
        final JsonObject a = group.getAsJsonObject("members").getAsJsonObject("A");
        final byte[] author = bytes(a.get("key").getAsString());
        final byte[] hsk = bytes(a.get("hsk").getAsString());
        GroupWholeMap.useForTest(new SeedKeys(null, null), null);
        final JsonArray cases = cases("mapReads");
        assertEquals(15, cases.size());
        final List<String> differ = new ArrayList<>();
        final StringBuilder how = new StringBuilder();
        int maps = 0;
        int read = 0;
        int verified = 0;
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] data = bytes(c.get("packet").getAsString());
            final boolean map = GroupWholeMap.isWholeMap(data, data.length);
            final GroupWholeMap.Read got = GroupWholeMap.read(data, data.length);
            final boolean verifies = GroupWholeMap.verifies(groupId, author, got, hsk);
            maps += map ? 1 : 0;
            read += (got != null) ? 1 : 0;
            verified += verifies ? 1 : 0;
            final String said = (got == null) ? "none"
                                              : Arrays.toString(got.lengths) + " " + hex(got.sha) + " " + verifies;
            final JsonElement reads = c.get("reads");
            String want = "none";
            if (!reads.isJsonNull())
            {
                final List<Integer> lengths = new ArrayList<>();
                for (final JsonElement n : reads.getAsJsonObject().getAsJsonArray("lengths"))
                {
                    lengths.add(n.getAsInt());
                }
                want = lengths + " " + reads.getAsJsonObject().get("sha").getAsString() + " "
                       + c.get("verifies").getAsBoolean();
            }
            if (!want.equals(said) || (map == c.get("why").getAsString().equals("version 1")))
            {
                differ.add(c.get("name").getAsString());
                how.append('\n').append(name(c)).append("\n  expected ").append(want).append("\n  but was  ")
                   .append(said).append(map ? "" : " (no map)");
            }
        }
        assertTrue(differ.size() + " of " + cases.size() + " cases differ: " + String.join(" ", differ) + how,
                   differ.isEmpty());
        assertEquals("all but version 1", 14, maps);
        assertEquals("a map, a signature that does not verify, another member's, the most bytes", 4, read);
        assertEquals("the map alone", 1, verified);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.5): the map of a whole as a member serves it with the history, the
     * private 02 6E, byte for byte the reference's (relayedWrites): the author's map as it came, the author's key and
     * the message id of each part (GroupWholeRelayed.packet). With an id short, an id or a key of another form, or a
     * map that is none, there is none.
     */
    @Test
    public void aServerWritesTheMapsOfTheHistoryOfTheReference()
    {
        final JsonObject members = vectors.getAsJsonObject("group").getAsJsonObject("members");
        final JsonArray cases = cases("relayedWrites");
        assertEquals(1, cases.size());
        final List<String> differ = new ArrayList<>();
        final StringBuilder how = new StringBuilder();
        final JsonObject c = cases.get(0).getAsJsonObject();
        final byte[] map = bytes(c.get("map").getAsString());
        final String author = members.getAsJsonObject(c.get("author").getAsString()).get("key").getAsString();
        final List<String> ids = strings(c.getAsJsonArray("ids"));
        final String got = hexOrNone(WholeRelayedProbe.packet(map, author, ids));
        if (!c.get("packet").getAsString().equals(got))
        {
            differ.add(c.get("name").getAsString());
            how.append('\n').append(name(c)).append("\n  expected ").append(c.get("packet").getAsString())
               .append("\n  but was  ").append(got);
        }
        assertTrue(differ.size() + " of " + cases.size() + " cases differ: " + String.join(" ", differ) + how,
                   differ.isEmpty());
        assertNull("an id short", WholeRelayedProbe.packet(map, author, ids.subList(0, 2)));
        assertNull("an id of 7 digits", WholeRelayedProbe.packet(map, author, Arrays.asList(ids.get(0), ids.get(1),
                                                                                            "0000003")));
        assertNull("an id that is no hex", WholeRelayedProbe.packet(map, author, Arrays.asList(ids.get(0),
                                                                                               ids.get(1),
                                                                                               "0000000g")));
        assertNull("an id of 3 bytes", WholeRelayedProbe.packet(map, author, Arrays.asList(ids.get(0), ids.get(1),
                                                                                           "000003")));
        assertNull("a key short", WholeRelayedProbe.packet(map, author.substring(2), ids));
        assertNull("a map that is none", WholeRelayedProbe.packet(Arrays.copyOf(map, map.length - 1), author, ids));
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.5): what a member reads of a map of the history (relayedReads), as the
     * reference reads it (GroupWholeRelayed.read): the author's map read as on the group (7.3, rule 1), then the
     * author's key and one id for each part, no fewer and no more. Every case is read before the test says anything.
     */
    @Test
    public void aMemberReadsTheMapsOfTheHistoryAsTheReferenceDoes()
    {
        final JsonArray cases = cases("relayedReads");
        assertEquals(5, cases.size());
        final List<String> differ = new ArrayList<>();
        final StringBuilder how = new StringBuilder();
        int read = 0;
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] data = bytes(c.get("packet").getAsString());
            final WholeRelayedProbe.Read got = WholeRelayedProbe.read(data, data.length);
            read += (got != null) ? 1 : 0;
            String said = "none";
            if (got != null)
            {
                final int mapBytes = GroupWholeMap.length(got.lengths.length);
                said = Arrays.toString(got.lengths) + " " + got.author + " " + got.ids
                       + (hex(Arrays.copyOf(data, mapBytes)).equals(hex(got.map)) ? "" : " (another map)");
            }
            final JsonElement reads = c.get("reads");
            String want = "none";
            if (!reads.isJsonNull())
            {
                final List<Integer> lengths = new ArrayList<>();
                for (final JsonElement n : reads.getAsJsonObject().getAsJsonArray("lengths"))
                {
                    lengths.add(n.getAsInt());
                }
                want = lengths + " " + reads.getAsJsonObject().get("author").getAsString() + " "
                       + strings(reads.getAsJsonObject().getAsJsonArray("ids"));
            }
            if (!want.equals(said))
            {
                differ.add(c.get("name").getAsString());
                how.append('\n').append(name(c)).append("\n  expected ").append(want).append("\n  but was  ")
                   .append(said);
            }
        }
        assertTrue(differ.size() + " of " + cases.size() + " cases differ: " + String.join(" ", differ) + how,
                   differ.isEmpty());
        assertEquals("the map, its author's key and an id for each part", 1, read);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): what a member shows of a run of maps (02 6E) and texts of a group,
     * and what it notifies, as the reference's receiver does (wholeRuns). GroupWholeReceiver takes each map and each
     * text of a run in its order and at its time, with the keys of the members the case knows in the group
     * (GroupWholeMap's keys), and the test keeps the rows as the receive path keeps them: a copy of a text here, its
     * id and its words, is dropped before the receiver as the dedup of the live path drops it (j13); every other text
     * is a row in the order it came; the rows of a whole are one message where its first stands. A map of the history
     * (7.5) goes to GroupWholeRelayed, which looks for its texts among the rows of the run, and a row of the history is
     * a row as the receive path keeps it, a copy of one here the one here, and then goes to GroupWholeRelayed, which
     * notifies nothing; the receiver ends its maps past their 60 s first, as the reference does at each event. The
     * signed copy of a row of the history (02 02) goes to NgcSignedHistory, which neither the receiver nor
     * GroupWholeRelayed reads: it is nothing here, and GroupWholeRelayedInTest plays it through the receive path. The
     * runs of a delete (j15, j25, j26) play through the path of a delete (GroupWholeDeleteInTest), that of an edit
     * (j16) through the path of an edit (GroupWholeEditInTest). Every run is played before the test says anything.
     */
    @Test
    public void aReceiverShowsAndNotifiesTheRunsOfTheReference()
    {
        final JsonObject group = vectors.getAsJsonObject("group");
        final String groupId = group.get("groupId").getAsString();
        final JsonObject members = group.getAsJsonObject("members");
        final JsonArray cases = cases("wholeRuns");
        assertEquals(35, cases.size());
        final List<String> later = Arrays.asList("j15", "j16", "j25", "j26");
        final List<String> notPlayed = new ArrayList<>();
        final List<String> differ = new ArrayList<>();
        final StringBuilder how = new StringBuilder();
        final boolean[] relayed = {false};
        try
        {
            play(cases, groupId, members, later, notPlayed, differ, how, relayed);
        }
        finally
        {
            if (relayed[0])
            {
                WholeRelayedProbe.reset();
            }
        }
        assertTrue(differ.size() + " of " + (cases.size() - notPlayed.size()) + " runs differ: "
                   + String.join(" ", differ) + how, differ.isEmpty());
        assertEquals("the runs of a delete play in GroupWholeDeleteInTest, that of an edit in GroupWholeEditInTest",
                     later, notPlayed);
    }

    /** Each run of cases but those of later, as aReceiverShowsAndNotifiesTheRunsOfTheReference says. */
    private static void play(final JsonArray cases, final String groupId, final JsonObject members,
                             final List<String> later, final List<String> notPlayed, final List<String> differ,
                             final StringBuilder how, final boolean[] relayed)
    {
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            if (later.contains(c.get("name").getAsString()))
            {
                notPlayed.add(c.get("name").getAsString());
                continue;
            }
            final Map<String, byte[]> known = new HashMap<>();
            for (final JsonElement label : c.getAsJsonArray("known"))
            {
                final JsonObject member = members.getAsJsonObject(label.getAsString());
                known.put(member.get("key").getAsString().toUpperCase(Locale.ROOT),
                          bytes(member.get("hsk").getAsString()));
            }
            GroupWholeMap.useForTest(new KnownKeys(known), null);
            final Run run = new Run(groupId, members, relayed);
            for (final JsonElement event : c.getAsJsonArray("events"))
            {
                run.play(event.getAsJsonObject());
            }
            final List<String> wantShown = new ArrayList<>();
            for (final JsonElement shown : c.getAsJsonArray("shown"))
            {
                final JsonObject s = shown.getAsJsonObject();
                wantShown.add(s.get("from").getAsString() + " " + strings(s.getAsJsonArray("ids")) + " "
                              + s.get("words").getAsString());
            }
            final List<String> wantNotified = new ArrayList<>();
            for (final JsonElement notified : c.getAsJsonArray("notified"))
            {
                final JsonObject n = notified.getAsJsonObject();
                wantNotified.add(n.get("at").getAsLong() + " " + strings(n.getAsJsonArray("ids")));
            }
            final List<String> shown = run.shown();
            if (!wantShown.equals(shown) || !wantNotified.equals(run.notified))
            {
                differ.add(c.get("name").getAsString());
                how.append('\n').append(name(c)).append("\n  shown expected ").append(wantShown)
                   .append("\n  but was        ").append(shown).append("\n  notified expected ").append(wantNotified)
                   .append("\n  but was           ").append(run.notified);
            }
        }
    }

    /**
     * A run of wholeRuns as the receive path plays it: its rows, and what was notified, each its time and ids. Its rows
     * are those GroupWholeRelayed looks in (Rows): the first text of an author under an id, free when it is of no whole
     * and no map of the receiver holds it.
     */
    private static final class Run implements WholeRelayedProbe.Rows
    {
        private final String groupId;
        private final JsonObject members;
        private final boolean[] relayed;
        private final WholeReceiverProbe receiver;
        /** Each row: its author's label, its id and its words; the rows of a whole after the first, its first. */
        private final List<String[]> rows = new ArrayList<>();
        /** The rows of each whole and its words, by the row of its first part. */
        private final Map<Integer, long[]> wholes = new HashMap<>();
        private final Map<Integer, String> words = new HashMap<>();
        private final Map<Integer, Integer> firstOf = new HashMap<>();
        /** The rows a map of the receiver took, their notifications held until a notice names them. */
        private final Set<Integer> held = new HashSet<>();
        /** Whether GroupWholeRelayed looks in the rows of this run. */
        private boolean ours;
        final List<String> notified = new ArrayList<>();

        Run(final String groupId, final JsonObject members, final boolean[] relayed)
        {
            this.groupId = groupId;
            this.members = members;
            this.relayed = relayed;
            receiver = new WholeReceiverProbe(groupId);
        }

        void play(final JsonObject event)
        {
            final long at = event.get("at").getAsLong();
            final String from = event.get("from").getAsString();
            final String key = key(from);
            final String kind = event.get("kind").getAsString();
            if (kind.equals("map"))
            {
                final byte[] packet = bytes(event.get("packet").getAsString());
                took(receiver.map(key, packet, packet.length, at));
                return;
            }
            if (kind.equals("relayed"))
            {
                ours();
                took(receiver.tick(at));
                final byte[] packet = bytes(event.get("packet").getAsString());
                WholeRelayedProbe.relayed(groupId, packet, packet.length, at);
                return;
            }
            if (kind.equals("signed"))
            {
                return;
            }
            if (!kind.equals("text") && !kind.equals("history"))
            {
                throw new AssertionError("a run with a " + kind + " is for a later level");
            }
            final String id = event.get("id").getAsString();
            final String words = event.get("words").getAsString();
            boolean copy = false;
            for (final String[] row : rows)
            {
                copy |= row[0].equals(from) && row[1].equals(id) && row[2].equals(words);
            }
            if (kind.equals("history"))
            {
                ours();
                took(receiver.tick(at));
                if (!copy)
                {
                    rows.add(new String[]{from, id, words});
                }
                WholeRelayedProbe.history(groupId, key, id, at);
                return;
            }
            if (copy)
            {
                return;
            }
            rows.add(new String[]{from, id, words});
            held.add(rows.size());
            took(receiver.text(rows.size(), key, words.getBytes(StandardCharsets.UTF_8), at));
        }

        @Override
        public WholeRelayedProbe.Row under(final String groupId, final String author, final String id)
        {
            assertTrue(groupId + " is the group of the run", groupId.equalsIgnoreCase(this.groupId));
            for (int number = 1; number <= rows.size(); number++)
            {
                final String[] row = rows.get(number - 1);
                if (key(row[0]).equalsIgnoreCase(author) && row[1].equals(id))
                {
                    return new WholeRelayedProbe.Row(number, row[2], !firstOf.containsKey(number)
                                                                     && !held.contains(number));
                }
            }
            return null;
        }

        @Override
        public boolean bind(final String groupId, final String author, final long[] numbers, final String words,
                            final byte[] map)
        {
            assertTrue(groupId + " is the group of the run", groupId.equalsIgnoreCase(this.groupId));
            whole(numbers, words);
            return true;
        }

        /** GroupWholeRelayed looks in the rows of this run from now on, and keeps no map of another. */
        private void ours()
        {
            if (!ours)
            {
                WholeRelayedProbe.use(this);
                ours = true;
                relayed[0] = true;
            }
        }

        private String key(final String label)
        {
            return members.getAsJsonObject(label).get("key").getAsString().toUpperCase(Locale.ROOT);
        }

        private void took(final List<WholeReceiverProbe.Notice> notices)
        {
            for (final WholeReceiverProbe.Notice notice : notices)
            {
                notified.add(notice.at + " " + ids(notice.rows));
                for (final long row : notice.rows)
                {
                    held.remove((int) row);
                }
                if (notice.words != null)
                {
                    whole(notice.rows, notice.words);
                }
            }
        }

        private void whole(final long[] numbers, final String words)
        {
            wholes.put((int) numbers[0], numbers);
            this.words.put((int) numbers[0], words);
            for (final long row : numbers)
            {
                firstOf.put((int) row, (int) numbers[0]);
            }
        }

        private List<String> ids(final long[] numbers)
        {
            final List<String> ids = new ArrayList<>();
            for (final long number : numbers)
            {
                ids.add(rows.get((int) number - 1)[1]);
            }
            return ids;
        }

        /** The messages the log shows, in the order their first texts came: each its author, its ids, its words. */
        List<String> shown()
        {
            final List<String> out = new ArrayList<>();
            for (int number = 1; number <= rows.size(); number++)
            {
                final Integer first = firstOf.get(number);
                if (first != null && first != number)
                {
                    continue;
                }
                final String[] row = rows.get(number - 1);
                final long[] whole = wholes.get(number);
                out.add(row[0] + " " + (whole == null ? Collections.singletonList(row[1]) : ids(whole)) + " "
                        + (whole == null ? row[2] : words.get(number)));
            }
            return out;
        }
    }

    /** The members a case knows in the group, each key to its history-signing key; no other key is known. */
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

    /** The keys of a member of the reference: their key in the group and the seed of their history-signing key. */
    private static final class SeedKeys implements GroupLiveSignature.Keys
    {
        private final String ours;
        private final byte[] seed;

        SeedKeys(final String ours, final byte[] seed)
        {
            this.ours = ours;
            this.seed = seed;
        }

        @Override
        public String ours(final String groupId)
        {
            return ours;
        }

        @Override
        public byte[] sign(final String groupId, final byte[] preimage)
        {
            return seedSign(seed, preimage);
        }

        @Override
        public byte[] theirs(final String groupId, final String memberKey)
        {
            return null;
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return GroupFileSignatureTest.jdkVerify(hskPub, preimage, sig);
        }
    }

    /** The Ed25519 signature of message with the private key of seed (RFC 8032), the JDK's. */
    private static byte[] seedSign(final byte[] seed, final byte[] message)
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

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1 and 7.2): a text to a group goes as the messages of section 2, each in
     * the parts of the reference, their bytes counted in the message's own UTF-8; in a topic a part holds 1348 bytes,
     * the 24 of its block (docs/DESIGN-group-topics.md 12.2) not in them. Every case is cut before the test says
     * anything: a failure names every case that differs, not the first alone.
     */
    @Test
    public void everyGroupTextIsCutWhereTheReferenceCutsIt()
    {
        final int partBytes = vectors.getAsJsonObject("group").get("partBytes").getAsInt();
        final JsonArray cases = cases("groupTexts");
        assertEquals(23, cases.size());
        int topics = 0;
        final List<String> differ = new ArrayList<>();
        final StringBuilder how = new StringBuilder();
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String head = c.has("head") ? c.get("head").getAsString() : "";
            final String text = head + textOf(c);
            int room = partBytes;
            if (c.has("topic"))
            {
                room -= ("[KQ|t|" + c.get("topic").getAsString() + "]\n").getBytes(StandardCharsets.UTF_8).length;
                topics++;
            }
            final List<MessageSplitter.GroupCut> got = MessageSplitter.groupMessages(text, head.length(), room);
            final StringBuilder said = new StringBuilder();
            for (final MessageSplitter.GroupCut message : got)
            {
                final List<int[]> parts = new ArrayList<>();
                for (final int[] part : message.parts)
                {
                    parts.add(new int[]{utf8(text, message.start, part[0]), utf8(text, message.start, part[1])});
                }
                said.append(describe(Arrays.asList(new int[]{message.start, message.end}))).append(describe(parts));
            }
            final StringBuilder want = new StringBuilder();
            for (final JsonElement m : c.getAsJsonArray("messages"))
            {
                final JsonObject message = m.getAsJsonObject();
                final JsonArray range = message.getAsJsonArray("range");
                want.append(describe(Arrays.asList(new int[]{range.get(0).getAsInt(), range.get(1).getAsInt()})))
                    .append(rangesOf(message.getAsJsonArray("parts")));
            }
            if (!want.toString().equals(said.toString()))
            {
                differ.add(c.get("name").getAsString());
                how.append('\n').append(name(c))
                    .append("\n  expected ").append(want)
                    .append("\n  but was  ").append(said);
            }
        }
        assertTrue(differ.size() + " of " + cases.size() + " cases differ: " + String.join(" ", differ) + how,
                   differ.isEmpty());
        assertEquals("the cases of a topic", 3, topics);
    }

    @Test
    public void everyMessageGoesAsTheReferenceSays()
    {
        final JsonArray cases = cases("goes");
        assertEquals(12, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final DirectTextRoute.Goes goes = DirectTextRoute.goes(c.get("bytes").getAsInt(),
                                                                   c.get("online").getAsBoolean(),
                                                                   c.get("onlineMs").getAsLong(), said(c, "live"),
                                                                   said(c, "remembered"));
            assertEquals(name(c), c.get("goes").getAsString(), goes.name().toLowerCase(Locale.ROOT));
        }
    }

    @Test
    public void everyTextIsCutWhereTheReferenceCutsIt()
    {
        final JsonArray cases = cases("cuts");
        assertEquals(40, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String head = c.has("head") ? c.get("head").getAsString() : "";
            final String text = head + textOf(c);
            final List<int[]> got = MessageSplitter.textRanges(text, head.length(), c.get("limit").getAsInt());
            assertEquals(name(c), rangesOf(c.getAsJsonArray("ranges")), describe(got));
        }
    }

    @Test
    public void everyCounterSaysWhatTheReferenceSays()
    {
        final JsonArray cases = cases("counter");
        assertEquals(14, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String head = c.has("head") ? c.get("head").getAsString() : "";
            final AirConversationModel.TextCounter said = AirConversationModel.textCounter(
                    head + textOf(c), head.length(), c.get("edit").getAsBoolean());
            if (c.get("shows").isJsonNull())
            {
                assertNull(name(c), said);
                continue;
            }
            assertTrue(name(c), said != null);
            assertEquals(name(c), c.get("shows").getAsString(), said.shows.name().toLowerCase(Locale.ROOT));
            assertEquals(name(c), c.get("n").getAsInt(), said.n);
        }
    }

    @Test
    public void everyKeepaliveSaysWhatTheReferenceReads()
    {
        final JsonArray cases = cases("keepalive");
        assertEquals(6, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] packet = bytes(c.get("hex").getAsString());
            ConnectionHealthMonitor.onKeepaliveReceived(FRIEND, packet, packet.length);
            assertEquals(name(c), c.get("reassembles").getAsBoolean(), MessageChunker.canReassemble(FRIEND));
        }
    }

    @Test
    public void aSenderWritesTheChunksOfTheReference()
    {
        final JsonArray cases = cases("chunkWrites");
        assertEquals(2, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final byte[] hash = bytes(c.get("hash").getAsString());
            final byte[] payload = MessageChunker.encodeTextPayload(hash, c.get("sent").getAsLong(),
                                                                    c.get("text").getAsString());
            final List<String> got = new ArrayList<>();
            for (final byte[] packet : MessageChunker.chunkPackets(hash, payload, c.get("chunk").getAsInt()))
            {
                got.add(hex(packet));
            }
            assertEquals(name(c), strings(c.getAsJsonArray("packets")), got);
        }
    }

    @Test
    public void aReceiverTakesTheTextsOfTheReference()
    {
        final JsonArray cases = cases("chunkReads");
        assertEquals(6, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final List<String> expected = new ArrayList<>();
            for (final JsonElement text : c.getAsJsonArray("texts"))
            {
                final JsonObject t = text.getAsJsonObject();
                expected.add(t.get("hash").getAsString() + " " + t.get("sent").getAsLong() + " " + t.get("text").getAsString());
            }
            assertEquals(name(c), expected, take(c.getAsJsonArray("packets")));
        }
    }

    @Test
    public void aReceiverTakesNothingOfWhatTheReferenceDrops()
    {
        final JsonArray cases = cases("chunkDrops");
        assertEquals(9, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(name(c), new ArrayList<String>(), take(c.getAsJsonArray("packets")));
        }
    }

    @Test
    public void aSenderWritesTheEditsOfTheReference()
    {
        final JsonArray cases = cases("editWrites");
        assertEquals(7, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String text = textOf(c);
            final List<byte[]> packets = HelperMessageEdit.buildFriendEditPackets(c.get("hash").getAsString(),
                                                                                  c.get("editTime").getAsLong(), text);
            if (c.get("version").isJsonNull())
            {
                assertNull(name(c), packets);
                assertEquals(name(c), 0, c.get("packets").getAsInt());
                continue;
            }
            assertTrue(name(c), packets != null);
            final byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            final List<String> expected = new ArrayList<>();
            for (final JsonElement slice : c.getAsJsonArray("slices"))
            {
                final JsonObject s = slice.getAsJsonObject();
                final int from = s.get("from").getAsInt();
                expected.add(s.get("head").getAsString()
                             + hex(Arrays.copyOfRange(utf8, from, from + s.get("bytes").getAsInt())));
            }
            final List<String> got = new ArrayList<>();
            for (final byte[] packet : packets)
            {
                assertEquals(name(c), c.get("version").getAsInt(), packet[3]);
                got.add(hex(packet));
            }
            assertEquals(name(c), c.get("packets").getAsInt(), packets.size());
            assertEquals(name(c), expected, got);
        }
    }

    @Test
    public void aReceiverTakesTheEditsOfTheReference()
    {
        final JsonArray cases = cases("editReads");
        assertEquals(12, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final EditSlices.Assembler slices = new EditSlices.Assembler();
            final List<String> taken = new ArrayList<>();
            for (final JsonElement packet : c.getAsJsonArray("packets"))
            {
                final byte[] data = bytes(packet.getAsString());
                final EditSlices.Edit edit = HelperMessageEdit.readFriendEdit(FRIEND, data, data.length, slices, 0L);
                if (edit != null)
                {
                    taken.add(edit.version + " " + edit.hashHex + " " + edit.editTs + " " + edit.text);
                }
            }
            final List<String> expected = new ArrayList<>();
            for (final JsonElement edit : c.getAsJsonArray("edits"))
            {
                final JsonObject e = edit.getAsJsonObject();
                expected.add(e.get("version").getAsInt() + " " + e.get("hash").getAsString() + " "
                             + e.get("editTime").getAsLong() + " " + e.get("text").getAsString());
            }
            assertEquals(name(c), expected, taken);
        }
    }

    /** What a receiver takes of packets, fed in their order from one friend: "HASH sent text" each. */
    private static List<String> take(final JsonArray packets)
    {
        MessageChunker.forgetAssemblies();
        final List<String> taken = new ArrayList<>();
        final MessageChunker.Receiver receiver = new MessageChunker.Receiver()
        {
            @Override
            public void ack(final long friendNumber, final byte[] packet)
            {
                assertEquals(MessageChunker.PKT_CHUNK_ACK, packet[0] & 0xff);
            }

            @Override
            public void take(final long friendNumber, final MessageChunker.ChunkedText text)
            {
                assertEquals(FRIEND, friendNumber);
                taken.add(hex(text.msgV3hash) + " " + text.timestampSeconds + " " + text.text);
            }
        };
        for (final JsonElement packet : packets)
        {
            final byte[] data = bytes(packet.getAsString());
            MessageChunker.handleIncoming(FRIEND, data, data.length, receiver);
        }
        return taken;
    }

    private static JsonArray cases(final String kind)
    {
        return vectors.getAsJsonObject("cases").getAsJsonArray(kind);
    }

    /** A keepalive's answer in a case: true, false, or null for none. */
    private static Boolean said(final JsonObject c, final String key)
    {
        return c.get(key).isJsonNull() ? null : c.get(key).getAsBoolean();
    }

    private static String name(final JsonObject c)
    {
        return c.get("name").getAsString() + (c.has("why") ? ": " + c.get("why").getAsString() : "");
    }

    /** The text of a case: its text, or its pieces, each repeated its count of times. */
    private static String textOf(final JsonObject c)
    {
        if (c.has("text"))
        {
            return c.get("text").getAsString();
        }
        final StringBuilder text = new StringBuilder();
        for (final JsonElement piece : c.getAsJsonArray("pieces"))
        {
            final JsonArray p = piece.getAsJsonArray();
            for (int i = 0; i < p.get(1).getAsInt(); i++)
            {
                text.append(p.get(0).getAsString());
            }
        }
        return text.toString();
    }

    private static String rangesOf(final JsonArray ranges)
    {
        final List<int[]> list = new ArrayList<>();
        for (final JsonElement range : ranges)
        {
            list.add(new int[]{range.getAsJsonArray().get(0).getAsInt(), range.getAsJsonArray().get(1).getAsInt()});
        }
        return describe(list);
    }

    /** The bytes of the UTF-8 of text from the char from to the char to. */
    private static int utf8(final String text, final int from, final int to)
    {
        return text.substring(from, to).getBytes(StandardCharsets.UTF_8).length;
    }

    private static String describe(final List<int[]> ranges)
    {
        final StringBuilder out = new StringBuilder("[");
        for (final int[] range : ranges)
        {
            out.append('[').append(range[0]).append(", ").append(range[1]).append(']');
        }
        return out.append(']').toString();
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> list = new ArrayList<>();
        for (final JsonElement element : array)
        {
            list.add(element.getAsString());
        }
        return list;
    }

    private static byte[] bytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static String hexOrNone(final byte[] bytes)
    {
        return (bytes == null) ? "none" : hex(bytes);
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder();
        for (final byte b : bytes)
        {
            out.append(String.format(Locale.ROOT, "%02X", b & 0xff));
        }
        return out.toString();
    }
}
