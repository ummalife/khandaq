package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-08, GRP-21): every case of tools/group-contacts/member_proof_vectors.json, the shared vectors of
 * docs/DESIGN-group-member-proof.md, through GroupMemberProof: the subject, the packets, the answer about ourselves,
 * every event of the exchange, every answer of a contact, the asking, the quiet day, the silent offers and the limit of
 * answers; and its grp23 part (section 13): the offer to a contact, what it does at its member and what starts it. The
 * "forgets" of grp23 run against the rows in GroupMemberProofExchangeTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupMemberProofVectorsTest
{
    private static final String VECTORS = "../../../tools/group-contacts/member_proof_vectors.json";

    @Test
    public void the_constants_are_the_contracts() throws IOException
    {
        final JsonObject v = vectors();
        assertEquals(v.get("packetSize").getAsInt(), GroupMemberProof.LENGTH);
        assertEquals(v.get("quietMs").getAsLong(), GroupMemberProof.QUIET_MS);
        assertEquals(v.get("answerWindowMs").getAsLong(), GroupMemberProof.ANSWER_WINDOW_MS);
        assertEquals(v.get("answerLimit").getAsInt(), GroupMemberProof.ANSWER_LIMIT);
        assertEquals("KQ member proof 1", new String(hex(v.get("prefixHex").getAsString()), StandardCharsets.US_ASCII));
    }

    @Test
    public void every_subject_is_the_same() throws IOException
    {
        final JsonArray all = vectors().getAsJsonArray("hashes");
        assertEquals(4, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            assertArrayEquals(one.get("name").getAsString(), hex(one.get("subject").getAsString()),
                              GroupMemberProof.subject(one.get("chatId").getAsString(), one.get("memberKey").getAsString()));
        }
        assertNull(GroupMemberProof.subject(new byte[31], new byte[32]));
        assertNull(GroupMemberProof.subject((String) null, "00"));
    }

    @Test
    public void every_packet_is_built_and_read_back_and_every_other_dropped() throws IOException
    {
        final JsonObject packets = vectors().getAsJsonObject("packets");
        final JsonArray valid = packets.getAsJsonArray("valid");
        assertEquals(3, valid.size());
        for (final JsonElement e : valid)
        {
            final JsonObject one = e.getAsJsonObject();
            final byte why = (byte) one.get("why").getAsInt();
            final byte[] subject = hex(one.get("subject").getAsString());
            final byte[] bytes = hex(one.get("hex").getAsString());
            assertArrayEquals(bytes, GroupMemberProof.build(why, subject));
            final GroupMemberProof.Packet read = GroupMemberProof.read(bytes, bytes.length);
            assertNotNull(one.get("name").getAsString(), read);
            assertEquals(why, read.why);
            assertArrayEquals(subject, read.subject);
        }
        final List<JsonElement> dropped = new ArrayList<>();
        packets.getAsJsonArray("invalid").forEach(dropped::add);
        packets.getAsJsonArray("kept").forEach(dropped::add);
        assertEquals(12, dropped.size());
        for (final JsonElement e : dropped)
        {
            final JsonObject one = e.getAsJsonObject();
            final byte[] bytes = hex(one.get("hex").getAsString());
            assertNull(one.get("name").getAsString(), GroupMemberProof.read(bytes, bytes.length));
        }
        // A length the callback states that is not the array's own is dropped too.
        final byte[] question = hex(valid.get(0).getAsJsonObject().get("hex").getAsString());
        assertNull(GroupMemberProof.read(Arrays.copyOf(question, 36), 37));
        assertNull(GroupMemberProof.build((byte) 0x01, new byte[32]));
        assertNull(GroupMemberProof.build(GroupMemberProof.WHY_YES, new byte[31]));
    }

    @Test
    public void every_question_is_answered_about_ourselves_only() throws IOException
    {
        final JsonArray all = vectors().getAsJsonArray("answers");
        assertEquals(8, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final Map<String, List<String>> groups = new LinkedHashMap<>();
            for (final JsonElement g : one.getAsJsonArray("groups"))
            {
                final JsonObject group = g.getAsJsonObject();
                final List<String> keys = new ArrayList<>();
                keys.add(group.get("selfKey").getAsString());
                group.getAsJsonArray("formerKeys").forEach(k -> keys.add(k.getAsString()));
                // The rows keep our keys and the ids lower case.
                groups.put(group.get("chatId").getAsString().toLowerCase(java.util.Locale.ROOT), keys);
            }
            assertEquals(one.get("name").getAsString(), "yes".equals(one.get("expect").getAsString()),
                         GroupMemberProof.answersYes(hex(one.get("subject").getAsString()), groups));
        }
    }

    @Test
    public void every_event_of_the_exchange_does_what_the_table_says() throws IOException
    {
        final JsonArray all = vectors().getAsJsonArray("claims");
        assertEquals(13, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final GroupMemberProof.Event event;
            switch (one.get("event").getAsString())
            {
                case "offer":
                    event = GroupMemberProof.Event.OFFER;
                    break;
                case "cardAccept":
                    event = GroupMemberProof.Event.CARD_ACCEPT;
                    break;
                case "accept":
                    event = GroupMemberProof.Event.ACCEPT;
                    break;
                default:
                    assertEquals("request", one.get("event").getAsString());
                    event = GroupMemberProof.Event.REQUEST;
                    break;
            }
            final GroupMemberProof.ClaimActions got = GroupMemberProof.onClaim(
                    event, one.get("contact").getAsBoolean(), one.get("linked").getAsBoolean(),
                    one.get("offerMatches").getAsBoolean(), one.get("claimWithoutId").getAsBoolean());
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(12, expect.size());
            assertEquals(name, expect.get("card").getAsBoolean(), got.card);
            assertEquals(name, expect.get("plainRequest").getAsBoolean(), got.plainRequest);
            assertEquals(name, expect.get("acceptNow").getAsBoolean(), got.acceptNow);
            assertEquals(name, expect.get("request").getAsBoolean(), got.request);
            assertEquals(name, expect.get("addContact").getAsBoolean(), got.addContact);
            assertEquals(name, expect.get("takeOffer").getAsBoolean(), got.takeOffer);
            assertEquals(name, expect.get("claim").getAsBoolean(), got.claim);
            assertEquals(name, expect.get("acceptWaits").getAsBoolean(), got.acceptWaits);
            assertEquals(name, expect.get("madeByExchange").getAsBoolean(), got.madeByExchange);
            assertEquals(name, expect.get("ask").getAsBoolean(), got.ask);
            assertEquals(name, expect.get("keepId").getAsBoolean(), got.keepId);
            assertEquals(name, expect.get("fillId").getAsBoolean(), got.fillId);
        }
    }

    @Test
    public void every_answer_of_a_contact_does_what_the_contract_says() throws IOException
    {
        final JsonArray all = vectors().getAsJsonArray("answered");
        assertEquals(48, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final GroupMemberProof.AnswerActions got = GroupMemberProof.onAnswer(
                    "yes".equals(one.get("answer").getAsString()), one.get("acceptWaits").getAsBoolean(),
                    one.get("memberOnline").getAsBoolean(), one.get("madeByExchange").getAsBoolean(),
                    one.get("otherLinks").getAsBoolean(), one.get("idKnown").getAsBoolean());
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(7, expect.size());
            assertEquals(name, expect.get("link").getAsBoolean(), got.link);
            assertEquals(name, expect.get("keepId").getAsBoolean(), got.keepId);
            assertEquals(name, expect.get("acceptNow").getAsBoolean(), got.acceptNow);
            assertEquals(name, expect.get("acceptStillWaits").getAsBoolean(), got.acceptStillWaits);
            assertEquals(name, expect.get("drop").getAsBoolean(), got.drop);
            assertEquals(name, expect.get("removeContact").getAsBoolean(), got.removeContact);
            assertEquals(name, expect.get("quiet").getAsBoolean(), got.quiet);
        }
    }

    @Test
    public void a_question_goes_once_a_connection_and_a_denied_claim_waits_a_day() throws IOException
    {
        final JsonObject v = vectors();
        assertEquals(8, v.getAsJsonArray("asking").size());
        for (final JsonElement e : v.getAsJsonArray("asking"))
        {
            final JsonObject one = e.getAsJsonObject();
            assertEquals(one.get("name").getAsString(), one.get("expect").getAsBoolean(),
                         GroupMemberProof.mayAsk(one.get("online").getAsBoolean(),
                                                 one.get("askedThisConnection").getAsBoolean(),
                                                 one.get("linked").getAsBoolean()));
        }
        assertEquals(6, v.getAsJsonArray("arrival").size());
        for (final JsonElement e : v.getAsJsonArray("arrival"))
        {
            final JsonObject one = e.getAsJsonObject();
            final JsonElement ago = one.get("deniedMsAgo");
            assertEquals(one.get("name").getAsString(), one.get("expect").getAsBoolean(),
                         GroupMemberProof.keptOnArrival(ago.isJsonNull() ? -1L : ago.getAsLong()));
        }
    }

    /**
     * KHANDAQ (inbox #161, sections 6 and 8): a claim kept before the proof has the line on the member's own page; a
     * link, a claim made since and no record have none.
     */
    @Test
    public void only_a_link_kept_before_the_proof_has_its_line() throws IOException
    {
        final JsonArray all = vectors().getAsJsonArray("shown");
        assertEquals(5, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final boolean exists = one.get("exists").getAsBoolean();
            final boolean confirmed = one.get("confirmed").getAsBoolean();
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(name, expect.get("keptLine").getAsBoolean(),
                         GroupMemberProof.keptLine(exists, confirmed, one.get("sinceMs").getAsLong()));
            assertEquals(name, expect.get("contact").getAsBoolean(), exists && confirmed);
        }
    }

    @Test
    public void a_link_offers_silently_once_our_key_changed() throws IOException
    {
        final JsonArray all = vectors().getAsJsonArray("reoffers");
        assertEquals(5, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final GroupMemberProof.Reoffer got = GroupMemberProof.reoffer(
                    one.get("linked").getAsBoolean(), one.get("contact").getAsBoolean(),
                    one.get("keptSelfKey").getAsString(), one.get("selfKeyNow").getAsString());
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(name, expect.get("reoffer").getAsBoolean(), got.goes);
            assertEquals(name, expect.get("keptSelfKeyAfter").getAsString(), got.keptSelfKeyAfter);
        }
    }

    @Test
    public void at_most_thirty_answers_a_minute_to_one_contact() throws IOException
    {
        final JsonArray all = vectors().getAsJsonArray("answering");
        assertEquals(3, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final GroupMemberProof.AnswerGate gate = new GroupMemberProof.AnswerGate();
            final JsonArray times = one.getAsJsonArray("times");
            final JsonArray expect = one.getAsJsonArray("expect");
            assertEquals(times.size(), expect.size());
            long last = 0L;
            for (int i = 0; i < times.size(); i++)
            {
                last = times.get(i).getAsLong();
                assertEquals(one.get("name").getAsString() + " #" + i, expect.get(i).getAsBoolean(),
                             gate.admit("A", last));
            }
            // Another contact has a window of their own.
            assertTrue(gate.admit("B", last));
        }
    }

    /** KHANDAQ (GRP-23, section 13): the offer to a contact (63), built, read back, and every other one dropped. */
    @Test
    public void grp23_the_offer_to_a_contact_is_built_and_read_and_every_other_dropped() throws IOException
    {
        final JsonObject g = vectors().getAsJsonObject("grp23");
        assertEquals(g.get("packetId").getAsInt(), GroupContactPackets.PKT_OFFER_TO_CONTACT);
        assertEquals(g.get("packetSize").getAsInt(), GroupContactPackets.LENGTH);
        assertEquals(g.get("invitedKeepMs").getAsLong(), GroupMemberProof.INVITED_KEEP_MS);
        final JsonArray valid = g.getAsJsonObject("packets").getAsJsonArray("valid");
        assertEquals(1, valid.size());
        final JsonObject one = valid.get(0).getAsJsonObject();
        final byte[] address = hex(one.get("address").getAsString());
        final byte[] nonce = hex(one.get("nonce").getAsString());
        final byte[] bytes = hex(one.get("hex").getAsString());
        assertArrayEquals(bytes, GroupContactPackets.build(GroupContactPackets.PKT_OFFER_TO_CONTACT, address, nonce));
        final GroupContactPackets.Packet read = GroupContactPackets.parse(bytes, bytes.length);
        assertNotNull(read);
        assertTrue(read.isOffer());
        assertTrue(read.isToContact());
        assertEquals(one.get("address").getAsString(), read.addressHex());
        assertEquals(one.get("nonce").getAsString(), read.nonceHex());
        final JsonArray invalid = g.getAsJsonObject("packets").getAsJsonArray("invalid");
        assertEquals(8, invalid.size());
        for (final JsonElement e : invalid)
        {
            final JsonObject bad = e.getAsJsonObject();
            final byte[] data = hex(bad.get("hex").getAsString());
            final GroupContactPackets.Packet got = GroupContactPackets.parse(data, data.length);
            assertNull(bad.get("name").getAsString(), got);
        }
    }

    /** KHANDAQ (GRP-23): a 63 at its member is an offer of a contact, or nothing at all. */
    @Test
    public void grp23_an_offer_to_a_contact_does_what_the_table_says() throws IOException
    {
        final JsonArray all = vectors().getAsJsonObject("grp23").getAsJsonArray("receives");
        assertEquals(4, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final GroupMemberProof.ClaimActions got = GroupMemberProof.onClaim(
                    GroupMemberProof.Event.OFFER_TO_CONTACT, one.get("contact").getAsBoolean(),
                    one.get("linked").getAsBoolean(), false, false);
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(12, expect.size());
            assertEquals(name, expect.get("card").getAsBoolean(), got.card);
            assertEquals(name, expect.get("plainRequest").getAsBoolean(), got.plainRequest);
            assertEquals(name, expect.get("acceptNow").getAsBoolean(), got.acceptNow);
            assertEquals(name, expect.get("request").getAsBoolean(), got.request);
            assertEquals(name, expect.get("addContact").getAsBoolean(), got.addContact);
            assertEquals(name, expect.get("takeOffer").getAsBoolean(), got.takeOffer);
            assertEquals(name, expect.get("claim").getAsBoolean(), got.claim);
            assertEquals(name, expect.get("acceptWaits").getAsBoolean(), got.acceptWaits);
            assertEquals(name, expect.get("madeByExchange").getAsBoolean(), got.madeByExchange);
            assertEquals(name, expect.get("ask").getAsBoolean(), got.ask);
            assertEquals(name, expect.get("keepId").getAsBoolean(), got.keepId);
            assertEquals(name, expect.get("fillId").getAsBoolean(), got.fillId);
        }
    }

    /** KHANDAQ (GRP-23): whether a packet 162 of the contact starts our offer and takes our record. */
    @Test
    public void grp23_a_why_01_after_our_invitation_starts_the_offer_as_the_table_says() throws IOException
    {
        final JsonArray all = vectors().getAsJsonObject("grp23").getAsJsonArray("starts");
        assertEquals(10, all.size());
        for (final JsonElement e : all)
        {
            final JsonObject one = e.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final JsonElement ago = one.get("invitedMsAgo");
            final GroupMemberProof.ContactOffer got = GroupMemberProof.offersToContact(
                    (byte) one.get("why").getAsInt(), ago.isJsonNull() ? -1L : ago.getAsLong(),
                    one.get("linked").getAsBoolean(), one.get("offerWaits").getAsBoolean(),
                    one.get("blocked").getAsBoolean(), one.get("hidden").getAsBoolean());
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(2, expect.size());
            assertEquals(name, expect.get("offer").getAsBoolean(), got.offer);
            assertEquals(name, expect.get("takesRecord").getAsBoolean(), got.takesRecord);
        }
    }

    private static JsonObject vectors() throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static byte[] hex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
