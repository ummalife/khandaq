package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5 to 12.7, 12.9 and 12.10): ForumTopicListRules and the push preview
 * against tools/topics/topic_vectors.json, the vectors its reference writes: "packets" read and written, "reads" that
 * drop a packet, what is taken ("take"), the parts merged in either order ("merge"), the at of a writer ("writeAt"),
 * the "digest", the limit of 100 ("limits"), what goes to a peer that joins ("join"), the asks of a joiner ("ask"),
 * the answers of a manager ("answer") and their pace ("rate"), the rows of the list ("rows"), what an event sets (the
 * "sets" of "events") and a push preview of a topic, sent and received ("push"). Every group of the vectors is read by
 * a test, this one's or ForumTopicRulesVectorsTest's and ForumTopicOldViewTest's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicListVectorsTest
{
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";
    private static final String[] GROUPS = {"blocks", "events", "fileIds", "packets", "reads", "take", "merge",
                                            "writeAt", "digest", "limits", "join", "ask", "answer", "rate", "where",
                                            "rows", "oldView", "push", "placed"};

    private static JsonObject vectors;
    private static JsonObject constants;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject();
        constants = vectors.getAsJsonObject("constants");
    }

    // ---- the vectors' own words ----

    private static JsonArray family(final String name)
    {
        final JsonArray a = vectors.getAsJsonArray(name);
        assertTrue(name + " has cases", a.size() > 0);
        return a;
    }

    @Nullable
    private static String stringOrNull(final JsonObject o, final String key)
    {
        final JsonElement e = o.get(key);
        return ((e == null) || e.isJsonNull()) ? null : e.getAsString();
    }

    private static byte[] unhex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static String hex(final byte[] raw)
    {
        return ForumTopicListRules.hex(raw).toUpperCase(Locale.ROOT);
    }

    /** A role as the vectors name it, as toxcore gives it; one not known (not online, or left) is none. */
    private static int role(final String name)
    {
        switch (name)
        {
            case "founder":
                return GroupPhotoRules.ROLE_FOUNDER;
            case "moderator":
                return GroupPhotoRules.ROLE_MODERATOR;
            case "user":
                return GroupPhotoRules.ROLE_USER;
            case "observer":
                return GroupPhotoRules.ROLE_OBSERVER;
            default:
                return -1;
        }
    }

    /** A u64 of the vectors, as the long whose bits it is. */
    private static long u64(final JsonElement e)
    {
        return e.getAsBigInteger().longValue();
    }

    /**
     * The parts of a topic as the vectors write them: opened [at, key], named [at, icon, title hex], state [at, open].
     */
    private static void sameParts(final String id, final JsonObject expect, final ForumTopicListRules.Topic t)
    {
        final JsonElement opened = expect.get("opened");
        if (opened.isJsonNull())
        {
            assertEquals(id, 0L, t.openedAt);
        }
        else
        {
            assertEquals(id, u64(opened.getAsJsonArray().get(0)), t.openedAt);
            assertEquals(id, opened.getAsJsonArray().get(1).getAsString().toUpperCase(Locale.ROOT), hex(t.opener));
        }
        final JsonElement named = expect.get("named");
        if (named.isJsonNull())
        {
            assertEquals(id, 0L, t.namedAt);
            assertNull(id, t.titleText());
        }
        else
        {
            assertEquals(id, u64(named.getAsJsonArray().get(0)), t.namedAt);
            assertEquals(id, named.getAsJsonArray().get(1).getAsString(), t.iconText());
            assertEquals(id, named.getAsJsonArray().get(2).getAsString(), hex(t.title));
        }
        final JsonElement state = expect.get("state");
        if (state.isJsonNull())
        {
            assertEquals(id, 0L, t.stateAt);
            assertTrue(id, !t.closed);
        }
        else
        {
            assertEquals(id, u64(state.getAsJsonArray().get(0)), t.stateAt);
            assertEquals(id, "closed".equals(state.getAsJsonArray().get(1).getAsString()), t.closed);
        }
    }

    private static ForumTopicListRules.RecordRead record(final String hex)
    {
        return ForumTopicListRules.readRecord(unhex(hex), 0);
    }

    /** What a list of records holds, each read as a record is. */
    private static Map<String, ForumTopicListRules.Topic> held(final JsonArray records)
    {
        final Map<String, ForumTopicListRules.Topic> held = new HashMap<>();
        for (final JsonElement r : records)
        {
            final ForumTopicListRules.RecordRead read = record(r.getAsString());
            assertNull(r.getAsString(), read.reason);
            held.put(read.id, read.topic);
        }
        return held;
    }

    /** The topics of a fill, as the reference's filled() makes them: T1 to Tn, opened, named and open one by one. */
    private static Map<String, ForumTopicListRules.Topic> fill(@Nullable final JsonObject spec)
    {
        final Map<String, ForumTopicListRules.Topic> out = new HashMap<>();
        if (spec == null)
        {
            return out;
        }
        final byte[] opener = unhex(constants.get("fillOpener").getAsString());
        final int count = spec.get("count").getAsInt();
        final long from = spec.get("openedFrom").getAsLong();
        for (int index = 1; index <= count; index++)
        {
            final long at = from + index;
            out.put(fillId(index), new ForumTopicListRules.Topic(at, opener, at, new byte[0],
                                                                  ("T" + index).getBytes(StandardCharsets.US_ASCII),
                                                                  at, false));
        }
        return out;
    }

    private static String fillId(final int index)
    {
        final String two = String.format(Locale.ROOT, "%04x", index);
        return two + two + two + two;
    }

    // ---- the tests ----

    @Test
    public void every_group_of_the_vectors_is_read_and_the_constants_are_theirs()
    {
        final Set<String> groups = new TreeSet<>(vectors.keySet());
        groups.remove("rule");
        groups.remove("constants");
        assertEquals(new TreeSet<>(Arrays.asList(GROUPS)), groups);

        assertEquals(constants.get("version").getAsInt(), ForumTopicListRules.VERSION);
        assertEquals(constants.get("packet").getAsInt(), ForumTopicListRules.PKT_TOPICS);
        assertEquals(constants.get("magic").getAsString(), hex(GroupPhotoRules.MAGIC));
        final JsonObject kinds = constants.getAsJsonObject("kinds");
        assertEquals(kinds.get("state").getAsInt(), ForumTopicListRules.KIND_STATE);
        assertEquals(kinds.get("ask").getAsInt(), ForumTopicListRules.KIND_ASK);
        assertEquals(kinds.get("topic").getAsInt(), ForumTopicListRules.KIND_TOPIC);
        assertEquals(constants.get("stateSize").getAsInt(), ForumTopicListRules.STATE_SIZE);
        assertEquals(constants.get("topicFixedSize").getAsInt(), ForumTopicListRules.TOPIC_FIXED_SIZE);
        assertEquals(constants.get("offsetIconLength").getAsInt(), ForumTopicListRules.OFFSET_ICON_LENGTH);
        assertEquals(constants.get("flagLast").getAsInt(), ForumTopicListRules.FLAG_LAST);
        assertEquals(constants.get("digestLabel").getAsString(), ForumTopicListRules.DIGEST_LABEL);
        assertEquals(constants.get("emptyDigest").getAsString(),
                     hex(ForumTopicListRules.digest(new HashMap<String, ForumTopicListRules.Topic>())));
        assertEquals(constants.get("limitTopics").getAsInt(), ForumTopicListRules.LIMIT_TOPICS);
        assertEquals(constants.get("clockSlackSeconds").getAsLong(), ForumTopicListRules.CLOCK_SLACK_SECONDS);
        assertEquals(constants.get("joinDelaySeconds").getAsLong(), ForumTopicListRules.JOIN_DELAY_SECONDS);
        assertEquals(constants.get("joinJitterSeconds").getAsLong(), ForumTopicListRules.JOIN_JITTER_SECONDS);
        assertEquals(constants.get("askWaitSeconds").getAsLong(), ForumTopicListRules.ASK_WAIT_SECONDS);
        assertEquals(constants.get("asksPerJoin").getAsInt(), ForumTopicListRules.ASKS_PER_JOIN);
        assertEquals(constants.get("answerPeerSeconds").getAsLong(), ForumTopicListRules.ANSWER_PEER_SECONDS);
        assertEquals(constants.get("answersPerMinute").getAsInt(), ForumTopicListRules.ANSWERS_PER_MINUTE);
        assertEquals(constants.get("previewMaxBytes").getAsInt(), PushPreviewPayload.MAX_PLAINTEXT_BYTES);
        assertEquals(constants.get("previewTitleChars").getAsInt(), PushPreviewPayload.NAME_CHARACTERS);
        assertEquals("[\"tt\",\"fc\",\"ac\"]", constants.get("previewDroppedWhole").toString());
        assertEquals("[\"b\",\"g\"]", constants.get("previewCut").toString());
    }

    @Test
    public void the_packets_read_and_write_as_the_reference_does()
    {
        for (final JsonElement e : family("packets"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final byte[] data = unhex(c.get("hex").getAsString());
            assertEquals(id, c.get("length").getAsInt(), data.length);
            assertTrue(id, ForumTopicListRules.isOurs(data, data.length));
            final ForumTopicListRules.PacketRead read = ForumTopicListRules.readPacket(data);
            assertNull(id, read.reason);
            final JsonObject expect = c.getAsJsonObject("expect");
            final String kind = expect.get("kind").getAsString();
            if (!"topic".equals(kind))
            {
                assertEquals(id, "state".equals(kind) ? ForumTopicListRules.KIND_STATE : ForumTopicListRules.KIND_ASK,
                             read.kind);
                assertEquals(id, expect.get("count").getAsInt(), read.count);
                assertEquals(id, expect.get("digest").getAsString(), hex(read.digest));
                assertArrayEquals(id, data, ForumTopicListRules.statePacket(read.kind, read.count, read.digest));
                continue;
            }
            assertEquals(id, ForumTopicListRules.KIND_TOPIC, read.kind);
            assertEquals(id, expect.get("last").getAsBoolean(), read.last);
            assertEquals(id, expect.get("id").getAsString(), read.id);
            sameParts(id, expect.getAsJsonObject("topic"), read.topic);
            // Written again: bits 1 to 7 of its flags go as 0 (rule 23).
            final byte[] again = data.clone();
            again[9] = (byte) (read.last ? ForumTopicListRules.FLAG_LAST : 0);
            assertArrayEquals(id, again, ForumTopicListRules.topicPacket(read.last, read.id, read.topic));
        }
    }

    @Test
    public void a_packet_that_does_not_read_is_dropped_for_the_reason_of_the_reference()
    {
        for (final JsonElement e : family("reads"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            assertTrue(id, expect.get("read").isJsonNull());
            final ForumTopicListRules.PacketRead read =
                    ForumTopicListRules.readPacket(unhex(c.get("hex").getAsString()));
            assertEquals(id, expect.get("reason").getAsString(), read.reason);
            assertEquals(id, 0, read.kind);
        }
    }

    @Test
    public void an_event_or_a_packet_is_taken_as_the_reference_takes_it()
    {
        for (final JsonElement e : family("take"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final long now = c.get("now").getAsLong();
            final ForumTopicListRules.Taking taking;
            if ("event".equals(c.get("what").getAsString()))
            {
                taking = ForumTopicListRules.takeEvent(ForumTopicRules.readEvent(c.get("text").getAsString()),
                                                       c.get("private").getAsBoolean(), c.get("edit").getAsBoolean(),
                                                       "history".equals(c.get("way").getAsString()),
                                                       c.get("confirmed").getAsBoolean(),
                                                       role(c.get("role").getAsString()), now);
            }
            else
            {
                taking = ForumTopicListRules.takePacket(
                        ForumTopicListRules.readPacket(unhex(c.get("hex").getAsString())),
                        role(c.get("role").getAsString()), now);
            }
            final JsonObject expect = c.getAsJsonObject("expect");
            assertEquals(id, expect.get("outcome").getAsString(), taking.outcome);
            assertEquals(id, stringOrNull(expect, "reason"), taking.reason);
        }
    }

    /**
     * Rule 17: what an event sets, with its at and the key of its author (eventAuthor), is the record the reference
     * writes, a part it does not set written as zeros: new all three parts, edit the name, close and open the state. A
     * case that sets nothing reads as no event.
     */
    @Test
    public void what_an_event_sets_is_the_reference_s_record()
    {
        final byte[] author = unhex(constants.get("eventAuthor").getAsString());
        int sets = 0;
        int none = 0;
        for (final JsonElement e : family("events"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String expected = stringOrNull(c.getAsJsonObject("expect"), "sets");
            final ForumTopicRules.EventRead read = ForumTopicRules.readEvent(c.get("text").getAsString());
            if (expected == null)
            {
                assertNull(id + ": no event, so nothing set", read.event);
                none++;
                continue;
            }
            assertNotNull(id + ": an event, not " + read.reason, read.event);
            final ForumTopicListRules.Topic set = ForumTopicListRules.ofEvent(read.event, author);
            assertEquals(id, expected.toUpperCase(Locale.ROOT), hex(ForumTopicListRules.record(read.event.topic, set)));
            sets++;
        }
        assertTrue("a case sets something", sets > 0);
        assertEquals(family("events").size(), sets + none);
    }

    @Test
    public void the_parts_merge_as_the_reference_merges_them_in_either_order()
    {
        for (final JsonElement e : family("merge"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final JsonArray orders = c.getAsJsonArray("orders");
            for (int o = 0; o < orders.size(); o++)
            {
                final Map<String, ForumTopicListRules.Topic> held = new HashMap<>();
                final List<String> outcomes = new ArrayList<>();
                String topic = null;
                for (final JsonElement r : orders.get(o).getAsJsonArray())
                {
                    final ForumTopicListRules.RecordRead read = record(r.getAsString());
                    assertNull(id, read.reason);
                    topic = read.id;
                    outcomes.add(ForumTopicListRules.offer(held, read.id, read.topic).outcome);
                }
                final List<String> expected = new ArrayList<>();
                for (final JsonElement x : expect.getAsJsonArray("outcomes").get(o).getAsJsonArray())
                {
                    expected.add(x.getAsString());
                }
                assertEquals(id + " order " + o, expected, outcomes);
                assertEquals(id + " order " + o, 1, held.size());
                assertEquals(id + " order " + o, expect.get("held").getAsString(),
                             hex(ForumTopicListRules.record(topic, held.get(topic))));
                sameParts(id + " order " + o, expect.getAsJsonObject("topic"), held.get(topic));
            }
        }
    }

    @Test
    public void the_writer_sets_at_as_the_reference_does()
    {
        for (final JsonElement e : family("writeAt"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final long namedAt = c.has("namedAt") ? c.get("namedAt").getAsLong() : 0L;
            final long stateAt = c.has("stateAt") ? c.get("stateAt").getAsLong() : 0L;
            final ForumTopicListRules.Topic held = (namedAt == 0L && stateAt == 0L) ? null
                    : new ForumTopicListRules.Topic(0L, null, namedAt, new byte[0],
                                                    "T".getBytes(StandardCharsets.UTF_8), stateAt, false);
            assertEquals(id, c.get("expect").getAsLong(),
                         ForumTopicListRules.writeAt(c.get("op").getAsString(), held, c.get("now").getAsLong()));
        }
    }

    @Test
    public void the_digest_is_the_reference_s_in_any_order_of_the_records()
    {
        for (final JsonElement e : family("digest"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final Map<String, ForumTopicListRules.Topic> held = held(c.getAsJsonArray("records"));
            final JsonObject expect = c.getAsJsonObject("expect");
            assertEquals(id, expect.get("count").getAsInt(), held.size());
            assertEquals(id, expect.get("preimage").getAsString(), hex(ForumTopicListRules.preimage(held)));
            assertEquals(id, expect.get("digest").getAsString(), hex(ForumTopicListRules.digest(held)));
        }
    }

    @Test
    public void a_hundred_topics_are_held_at_most_and_the_one_that_goes_is_the_reference_s()
    {
        for (final JsonElement e : family("limits"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final Map<String, ForumTopicListRules.Topic> held = fill(c.getAsJsonObject("fill"));
            held.putAll(held(c.getAsJsonArray("held")));
            final JsonObject expect = c.getAsJsonObject("expect");
            final JsonArray steps = expect.getAsJsonArray("steps");
            final JsonArray offers = c.getAsJsonArray("offers");
            assertEquals(id, steps.size(), offers.size());
            for (int i = 0; i < offers.size(); i++)
            {
                final ForumTopicListRules.RecordRead read = record(offers.get(i).getAsString());
                final ForumTopicListRules.Offer offer = ForumTopicListRules.offer(held, read.id, read.topic);
                final JsonObject step = steps.get(i).getAsJsonObject();
                assertEquals(id + " #" + i, step.get("outcome").getAsString(), offer.outcome);
                final String gone = stringOrNull(step, "gone");
                assertEquals(id + " #" + i, gone == null ? null : gone.toLowerCase(Locale.ROOT), offer.gone);
            }
            assertEquals(id, expect.get("count").getAsInt(), held.size());
            assertEquals(id, expect.get("digest").getAsString(), hex(ForumTopicListRules.digest(held)));
        }
    }

    @Test
    public void a_manager_sends_to_a_peer_that_joins_what_the_reference_sends()
    {
        for (final JsonElement e : family("join"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            assertEquals(id, c.get("expect").getAsString(),
                         ForumTopicListRules.atJoin(role(c.get("ourRole").getAsString()), c.get("held").getAsInt(),
                                                    role(c.get("peerRole").getAsString()), false));
        }
        // Rule 41: the founder of Khandaq Community sends none; its moderators do.
        assertEquals(ForumTopicListRules.NOTHING, ForumTopicListRules.atJoin(GroupPhotoRules.ROLE_FOUNDER, 3,
                                                                             GroupPhotoRules.ROLE_USER, true));
        assertEquals(ForumTopicListRules.STATE, ForumTopicListRules.atJoin(GroupPhotoRules.ROLE_MODERATOR, 3,
                                                                           GroupPhotoRules.ROLE_USER, true));
        // Rule 29: 5 s, and 0 to 6 s more.
        assertEquals(5000L, ForumTopicListRules.joinDelayMs(0));
        assertEquals(11000L, ForumTopicListRules.joinDelayMs(6000));
    }

    @Test
    public void a_joiner_asks_whom_the_reference_asks_one_at_a_time()
    {
        for (final JsonElement e : family("ask"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject after = c.getAsJsonObject("after");
            final ForumTopicListRules.Asking asking = new ForumTopicListRules.Asking();
            final List<String> asked = new ArrayList<>();
            String ours = c.get("ours").getAsString();
            // The states come one after the other, while the first ask waits.
            for (final JsonElement s : c.getAsJsonArray("states"))
            {
                final JsonArray state = s.getAsJsonArray();
                final String who = asking.state(state.get(0).getAsString(), role(state.get(1).getAsString()),
                                                state.get(2).getAsString(), ours);
                if (who != null)
                {
                    asked.add(who);
                }
            }
            // Each ask ends with its answer, or with no answer when its manager gives none.
            while (asking.asked() != null)
            {
                final String manager = asking.asked();
                if (after.has(manager))
                {
                    ours = after.get(manager).getAsString();
                }
                final String who = asking.settled(ours);
                if (who != null)
                {
                    asked.add(who);
                }
            }
            final List<String> expected = new ArrayList<>();
            for (final JsonElement x : c.getAsJsonArray("expect"))
            {
                expected.add(x.getAsString());
            }
            assertEquals(id, expected, asked);
        }
    }

    @Test
    public void a_manager_answers_with_every_topic_it_holds_as_the_reference_does()
    {
        for (final JsonElement e : family("answer"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            if (c.has("fill"))
            {
                // Many topics: how many packets, and the flags of the last two (bit 0 on the last alone).
                final List<byte[]> answer = ForumTopicListRules.answer(fill(c.getAsJsonObject("fill")));
                final JsonObject expect = c.getAsJsonObject("expect");
                assertEquals(id, expect.get("packets").getAsInt(), answer.size());
                final JsonArray flags = expect.getAsJsonArray("lastFlags");
                for (int i = 0; i < flags.size(); i++)
                {
                    final byte[] p = answer.get(answer.size() - flags.size() + i);
                    assertEquals(id + " flags " + i, flags.get(i).getAsInt(), p[ForumTopicListRules.HEAD + 1] & 0xFF);
                }
                continue;
            }
            final List<String> packets = new ArrayList<>();
            for (final byte[] p : ForumTopicListRules.answer(held(c.getAsJsonArray("held"))))
            {
                packets.add(hex(p));
            }
            final List<String> expected = new ArrayList<>();
            for (final JsonElement x : c.getAsJsonArray("expect"))
            {
                expected.add(x.getAsString());
            }
            assertEquals(id, expected, packets);
        }
    }

    @Test
    public void the_asks_are_answered_at_the_pace_of_the_reference()
    {
        for (final JsonElement e : family("rate"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final int ourRole = role(c.get("ourRole").getAsString());
            final ForumTopicListRules.AnswerPace pace = new ForumTopicListRules.AnswerPace();
            final JsonArray asks = c.getAsJsonArray("asks");
            final JsonArray expect = c.getAsJsonArray("expect");
            for (int i = 0; i < asks.size(); i++)
            {
                final JsonArray ask = asks.get(i).getAsJsonArray();
                assertEquals(id + " #" + i, expect.get(i).getAsBoolean(),
                             ForumTopicListRules.answersAsk(ourRole, 1, false, ask.get(2).getAsBoolean(), pace,
                                                            ask.get(0).getAsString(), ask.get(1).getAsLong()));
            }
        }
        // Rule 31: a manager that holds none answers no ask.
        assertTrue(!ForumTopicListRules.answersAsk(GroupPhotoRules.ROLE_MODERATOR, 0, false, false,
                                                   new ForumTopicListRules.AnswerPace(), "a", 0L));
    }

    @Test
    public void the_rows_of_the_list_are_the_reference_s()
    {
        for (final JsonElement e : family("rows"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final Map<String, Long> openedAt = new HashMap<>();
            for (final String filled : fill(c.has("fill") ? c.getAsJsonObject("fill") : null).keySet())
            {
                openedAt.put(filled, Long.parseLong(filled.substring(0, 4), 16)
                                     + c.getAsJsonObject("fill").get("openedFrom").getAsLong());
            }
            for (final JsonElement h : c.getAsJsonArray("held"))
            {
                final JsonObject held = h.getAsJsonObject();
                openedAt.put(held.get("id").getAsString(),
                             held.get("openedAt").isJsonNull() ? 0L : held.get("openedAt").getAsLong());
            }
            final Map<String, Long> latest = new HashMap<>();
            for (final JsonElement m : c.getAsJsonArray("messages"))
            {
                final String topic = m.getAsJsonArray().get(0).getAsString();
                final long timeMs = m.getAsJsonArray().get(1).getAsLong();
                if (!ForumTopicRules.GENERAL.equals(topic))
                {
                    latest.put(topic, Math.max(latest.containsKey(topic) ? latest.get(topic) : 0L, timeMs));
                }
            }
            final List<String> rows = ForumTopicListRules.rows(openedAt, latest);
            final JsonElement expect = c.get("expect");
            if (expect.isJsonArray())
            {
                final List<String> expected = new ArrayList<>();
                for (final JsonElement x : expect.getAsJsonArray())
                {
                    expected.add(x.getAsString());
                }
                assertEquals(id, expected, rows);
                continue;
            }
            assertEquals(id, expect.getAsJsonObject().get("count").getAsInt(), rows.size());
            final JsonArray last = expect.getAsJsonObject().getAsJsonArray("last");
            for (int i = 0; i < last.size(); i++)
            {
                assertEquals(id, last.get(i).getAsString(), rows.get(rows.size() - last.size() + i));
            }
        }
    }

    @Test
    public void a_push_preview_names_its_topic_as_the_reference_does_sent_and_received()
    {
        final String gid = constants.get("gid").getAsString();
        final long ts = 1_763_571_600L;
        int sent = 0;
        for (final JsonElement e : family("push"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            if (!c.has("message"))
            {
                final JsonObject fields = c.getAsJsonObject("fields");
                assertEquals(id, stringOrNull(expect, "topicTitle"),
                             ForumTopicListRules.receiverTopic(stringOrNull(fields, "tid"), stringOrNull(fields, "tt"),
                                                               stringOrNull(c, "heldHere"),
                                                               vectors.getAsJsonObject("constants")
                                                                      .getAsJsonObject("unnamed").get("en")
                                                                      .getAsString()));
                continue;
            }
            sent++;
            final JsonObject m = c.getAsJsonObject("message");
            final String kind = m.get("k").getAsString();
            final PushPreviewPayload p = PushPreviewPayload.KIND_TEXT.equals(kind)
                                         ? PushPreviewPayload.text(m.get("words").getAsString(), null,
                                                                   m.get("n").getAsString(), ts)
                                         : PushPreviewPayload.file(kind, null, null, m.get("n").getAsString(), ts);
            p.eventKey = m.get("h").getAsString();
            if (m.has("fn"))
            {
                p.forwardName = PushPreviewPayload.firstCharacters(m.get("fn").getAsString(),
                                                                   PushPreviewPayload.NAME_CHARACTERS);
                p.forwardCaption = m.has("fc") ? PushPreviewPayload.firstCharacters(
                        m.get("fc").getAsString(), PushPreviewPayload.TEXT_CHARACTERS) : null;
            }
            p.inGroup(m.get("g").getAsString(), gid);
            final String standsIn = m.get("standsIn").getAsString();
            p.inForumTopic(ForumTopicRules.GENERAL.equals(standsIn) ? null : standsIn, stringOrNull(m, "titleHeld"));
            final byte[] json = p.toJson();
            assertNotNull(id, json);
            assertEquals(id, expect.getAsJsonObject("left"),
                         JsonParser.parseString(new String(json, StandardCharsets.UTF_8)));
            assertEquals(id, expect.get("leftBytes").getAsInt(), json.length);
            // What the receiver reads of it.
            final PushPreviewPayload read = PushPreviewPayload.parse(json);
            assertNotNull(id, read);
            final JsonObject left = expect.getAsJsonObject("left");
            assertEquals(id, stringOrNull(left, "tid"), read.forumTopicId);
            assertEquals(id, stringOrNull(left, "tt"), read.forumTopicTitle);
        }
        assertEquals(7, sent);
        // An id that is no topic's goes nowhere, and a title comes only with an id.
        final PushPreviewPayload odd = PushPreviewPayload.text("Hi", null, "Isa", ts).inGroup("Line walk", gid)
                                                          .inForumTopic("0000000000000000", "Lessons");
        assertNull(odd.forumTopicId);
        assertNull(odd.forumTopicTitle);
        final Set<String> kept = new HashSet<>(JsonParser.parseString(new String(odd.toJson(), StandardCharsets.UTF_8))
                                                         .getAsJsonObject().keySet());
        assertTrue(kept.toString(), !kept.contains("tid") && !kept.contains("tt"));
        // A person's chat has no topics: a tid and a tt there are read as nothing.
        final PushPreviewPayload chat = PushPreviewPayload.text("Hi", null, "Isa", ts);
        chat.forumTopicId = "91afa260d5159acd";
        chat.forumTopicTitle = "Lessons";
        final PushPreviewPayload chatRead = PushPreviewPayload.parse(chat.toJson());
        assertNotNull(chatRead);
        assertNull(chatRead.forumTopicId);
        assertNull(chatRead.forumTopicTitle);
    }
}
