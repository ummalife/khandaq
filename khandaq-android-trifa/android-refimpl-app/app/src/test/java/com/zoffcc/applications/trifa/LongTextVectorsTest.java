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
import java.util.List;
import java.util.Locale;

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
 * receiver reads of it (GroupWholeMap).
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
