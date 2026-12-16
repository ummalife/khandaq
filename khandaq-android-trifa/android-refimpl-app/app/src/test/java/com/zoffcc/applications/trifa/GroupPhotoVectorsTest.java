package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/GROUP-PHOTO.md section 12): the rules of a group's photo (GroupPhotoRules) against every case of
 * tools/groups/group_photo_vectors.json, read from the repository: the constants, the packets byte by byte and what is
 * read from them, the packets dropped by their bytes, the state a member holds after a state packet, the time a setter
 * writes, whether a JPEG is taken, what a member asked answers, what goes to a peer that joins, whom a member asks
 * next and the step of the ladder.
 */
public class GroupPhotoVectorsTest
{
    private static final String VECTORS = "../../../tools/groups/group_photo_vectors.json";

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    private static JsonArray family(final String name)
    {
        final JsonArray a = vectors.getAsJsonArray(name);
        assertTrue(name + " has cases", a.size() > 0);
        return a;
    }

    static byte[] unhex(final String s)
    {
        final byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++)
        {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    private static boolean flag(final JsonObject o, final String key)
    {
        return o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }

    /** A u64 of the vectors as Java keeps it: the same 64 bits in a long. */
    private static long u64(final JsonElement e)
    {
        return e.getAsJsonPrimitive().getAsBigInteger().longValue();
    }

    private static GroupPhotoRules.State state(final JsonElement e)
    {
        if (e == null || e.isJsonNull())
        {
            return null;
        }
        final JsonObject o = e.getAsJsonObject();
        return new GroupPhotoRules.State(u64(o.get("setAt")), o.get("size").getAsInt(),
                                         unhex(o.get("hash").getAsString()));
    }

    private static int role(final JsonObject c, final String key)
    {
        final String r = c.has(key) ? c.get(key).getAsString() : "user";
        switch (r)
        {
            case "founder":
                return GroupPhotoRules.ROLE_FOUNDER;
            case "moderator":
                return GroupPhotoRules.ROLE_MODERATOR;
            case "observer":
                return GroupPhotoRules.ROLE_OBSERVER;
            default:
                assertEquals("user", r);
                return GroupPhotoRules.ROLE_USER;
        }
    }

    private static List<Long> times(final JsonObject c, final String key)
    {
        final List<Long> out = new ArrayList<>();
        if (c.has(key))
        {
            for (final JsonElement e : c.getAsJsonArray(key))
            {
                out.add(e.getAsLong());
            }
        }
        return out;
    }

    private static List<String> keys(final JsonObject c, final String key)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : c.getAsJsonArray(key))
        {
            out.add(e.getAsString());
        }
        return out;
    }

    @Test
    public void the_constants_are_the_contracts()
    {
        final JsonObject k = vectors.getAsJsonObject("constants");
        assertArrayEquals(unhex(k.get("magic").getAsString()), GroupPhotoRules.MAGIC);
        assertEquals(k.get("version").getAsInt(), GroupPhotoRules.VERSION);
        final JsonObject ids = k.getAsJsonObject("packets");
        assertEquals(ids.get("state").getAsInt(), GroupPhotoRules.PKT_STATE);
        assertEquals(ids.get("ask").getAsInt(), GroupPhotoRules.PKT_ASK);
        assertEquals(ids.get("photo").getAsInt(), GroupPhotoRules.PKT_PHOTO);
        assertEquals(k.get("stateSize").getAsInt(), GroupPhotoRules.STATE_SIZE);
        assertEquals(k.get("askSize").getAsInt(), GroupPhotoRules.ASK_SIZE);
        assertEquals(k.get("photoHead").getAsInt(), GroupPhotoRules.PHOTO_HEAD);
        assertEquals(k.get("photoMax").getAsInt(), GroupPhotoRules.PHOTO_MAX);
        assertEquals(k.get("side").getAsInt(), GroupPhotoRules.SIDE);
        assertEquals(k.get("sideMax").getAsInt(), GroupPhotoRules.SIDE_MAX);
        assertEquals(k.get("sourceSideMin").getAsInt(), GroupPhotoRules.SOURCE_SIDE_MIN);
        assertEquals(k.get("clockSlackSeconds").getAsLong(), GroupPhotoRules.CLOCK_SLACK_SECONDS);
        assertEquals(k.get("joinDelaySeconds").getAsLong(), GroupPhotoRules.JOIN_DELAY_SECONDS);
        assertEquals(k.get("joinJitterSeconds").getAsLong(), GroupPhotoRules.JOIN_JITTER_SECONDS);
        assertEquals(k.get("askWaitSeconds").getAsLong(), GroupPhotoRules.ASK_WAIT_SECONDS);
        assertEquals(k.get("asksPerState").getAsInt(), GroupPhotoRules.ASKS_PER_STATE);
        assertEquals(k.get("takesPerDay").getAsInt(), GroupPhotoRules.TAKES_PER_DAY);
        assertEquals(k.get("answerPeerSeconds").getAsLong(), GroupPhotoRules.ANSWER_PEER_SECONDS);
        assertEquals(k.get("answersPerMinute").getAsInt(), GroupPhotoRules.ANSWERS_PER_MINUTE);
        assertEquals(k.get("changeSeconds").getAsLong(), GroupPhotoRules.CHANGE_SECONDS);
        final JsonArray ladder = k.getAsJsonArray("ladder");
        assertEquals(ladder.size(), GroupPhotoRules.LADDER.length);
        for (int i = 0; i < ladder.size(); i++)
        {
            assertEquals(ladder.get(i).getAsJsonArray().get(0).getAsInt(), GroupPhotoRules.LADDER[i][0]);
            assertEquals(ladder.get(i).getAsJsonArray().get(1).getAsInt(), GroupPhotoRules.LADDER[i][1]);
        }
        assertEquals(k.get("communityChatId").getAsString(), KhandaqCommunity.CHAT_ID);
    }

    @Test
    public void the_packets_are_built_and_read_byte_by_byte()
    {
        for (final JsonElement e : family("packets"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject f = c.getAsJsonObject("fields");
            final byte[] bytes = unhex(c.get("hex").getAsString());
            final JsonObject read = c.getAsJsonObject("read");
            switch (c.get("kind").getAsString())
            {
                case "state":
                {
                    assertArrayEquals(id, bytes, GroupPhotoRules.statePacket(
                            f.get("flags").getAsInt(), u64(f.get("setAt")), f.get("size").getAsInt(),
                            unhex(f.get("hash").getAsString())));
                    assertEquals(id, GroupPhotoRules.PKT_STATE, GroupPhotoRules.idOf(bytes, bytes.length));
                    assertState(id, read, GroupPhotoRules.readState(bytes));
                    break;
                }
                case "ask":
                {
                    assertArrayEquals(id, bytes, GroupPhotoRules.askPacket(unhex(f.get("hash").getAsString())));
                    assertEquals(id, GroupPhotoRules.PKT_ASK, GroupPhotoRules.idOf(bytes, bytes.length));
                    assertArrayEquals(id, unhex(read.get("hash").getAsString()), GroupPhotoRules.readAsk(bytes));
                    break;
                }
                default:
                {
                    assertEquals("photo", c.get("kind").getAsString());
                    assertArrayEquals(id, bytes, GroupPhotoRules.photoPacket(unhex(f.get("hash").getAsString()),
                                                                             unhex(f.get("jpeg").getAsString())));
                    assertEquals(id, GroupPhotoRules.PKT_PHOTO, GroupPhotoRules.idOf(bytes, bytes.length));
                    assertPhoto(id, read, GroupPhotoRules.readPhoto(bytes));
                    break;
                }
            }
        }
    }

    @Test
    public void the_packets_a_receiver_drops_are_dropped_for_their_reason()
    {
        for (final JsonElement e : family("reads"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final byte[] bytes = unhex(c.get("hex").getAsString());
            final JsonElement read = c.get("read");
            final String reason = c.has("reason") ? c.get("reason").getAsString() : null;
            switch (c.get("kind").getAsString())
            {
                case "state":
                {
                    final GroupPhotoRules.StateRead r = GroupPhotoRules.readState(bytes);
                    if (read.isJsonNull())
                    {
                        assertNull(id, r.state);
                        assertEquals(id, reason, r.reason);
                    }
                    else
                    {
                        assertState(id, read.getAsJsonObject(), r);
                    }
                    break;
                }
                case "ask":
                {
                    assertTrue(id, read.isJsonNull());
                    assertNull(id, GroupPhotoRules.readAsk(bytes));
                    assertEquals(id, reason, GroupPhotoRules.askReason(bytes));
                    break;
                }
                default:
                {
                    assertTrue(id, read.isJsonNull());
                    final GroupPhotoRules.PhotoRead r = GroupPhotoRules.readPhoto(bytes);
                    assertNull(id, r.hash);
                    assertEquals(id, reason, r.reason);
                    break;
                }
            }
        }
    }

    private static void assertState(final String id, final JsonObject read, final GroupPhotoRules.StateRead r)
    {
        assertNull(id, r.reason);
        assertNotNull(id, r.state);
        assertEquals(id, read.get("change").getAsBoolean(), r.change);
        assertEquals(id, state(read), r.state);
    }

    private static void assertPhoto(final String id, final JsonObject read, final GroupPhotoRules.PhotoRead r)
    {
        assertNull(id, r.reason);
        assertArrayEquals(id, unhex(read.get("hash").getAsString()), r.hash);
        assertEquals(id, read.get("held").getAsBoolean(), r.held());
        if (r.held())
        {
            assertEquals(id, read.get("width").getAsInt(), r.width);
            assertEquals(id, read.get("height").getAsInt(), r.height);
            assertEquals(id, read.get("size").getAsInt(), r.jpeg.length);
        }
    }

    @Test
    public void a_state_packet_leaves_the_state_the_vectors_say()
    {
        for (final JsonElement e : family("state"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupPhotoRules.StateOutcome out = GroupPhotoRules.takeState(
                    state(c.get("held")), flag(c, "havePhoto"), unhex(c.get("hex").getAsString()), role(c, "role"),
                    flag(c, "community"), c.get("now").getAsLong());
            assertEquals(id, expect.get("outcome").getAsString(), out.outcome);
            assertEquals(id, state(expect.get("held")), out.held);
            if (expect.has("reason"))
            {
                assertEquals(id, expect.get("reason").getAsString(), out.reason);
            }
            if (expect.has("change"))
            {
                assertEquals(id, expect.get("change").getAsBoolean(), out.change);
                assertEquals(id, expect.get("wantPhoto").getAsBoolean(), out.wantPhoto);
                assertEquals(id, expect.get("photoGone").getAsBoolean(), out.photoGone);
            }
            else
            {
                assertFalse(id, out.change || out.wantPhoto || out.photoGone);
            }
        }
    }

    @Test
    public void a_setter_writes_a_time_newer_than_what_it_holds()
    {
        for (final JsonElement e : family("setAt"))
        {
            final JsonObject c = e.getAsJsonObject();
            final GroupPhotoRules.State held = c.get("heldSetAt").isJsonNull() ? null
                    : GroupPhotoRules.State.removed(c.get("heldSetAt").getAsLong());
            assertEquals(c.get("id").getAsString(), c.get("expect").getAsLong(),
                         GroupPhotoRules.setAtFor(held, c.get("now").getAsLong()));
        }
    }

    @Test
    public void a_photo_packet_is_taken_or_dropped_as_the_vectors_say()
    {
        for (final JsonElement e : family("photo"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupPhotoRules.PhotoOutcome out = GroupPhotoRules.takePhoto(
                    state(c.get("held")), flag(c, "havePhoto"), unhex(c.get("hex").getAsString()), times(c, "takenAt"),
                    c.get("now").getAsLong());
            assertEquals(id, expect.get("outcome").getAsString(), out.outcome);
            if (expect.has("reason"))
            {
                assertEquals(id, expect.get("reason").getAsString(), out.reason);
            }
            if (GroupPhotoRules.TAKEN.equals(out.outcome))
            {
                assertEquals(id, expect.get("width").getAsInt(), out.read.width);
                assertEquals(id, expect.get("height").getAsInt(), out.read.height);
            }
        }
    }

    @Test
    public void a_member_asked_answers_as_the_vectors_say()
    {
        for (final JsonElement e : family("answer"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final Long last = c.has("lastAnswerToPeer") ? c.get("lastAnswerToPeer").getAsLong() : null;
            final GroupPhotoRules.Answer out = GroupPhotoRules.answer(
                    unhex(c.get("hex").getAsString()), state(c.get("held")), flag(c, "havePhoto"),
                    flag(c, "community"), role(c, "ourRole"), last, times(c, "answeredAt"),
                    c.get("now").getAsLong());
            assertEquals(id, expect.get("outcome").getAsString(), out.outcome);
            if (expect.has("reason"))
            {
                assertEquals(id, expect.get("reason").getAsString(), out.reason);
            }
        }
    }

    @Test
    public void a_peer_that_joins_gets_what_the_vectors_say()
    {
        for (final JsonElement e : family("join"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final boolean[] out = GroupPhotoRules.join(flag(c, "community"), role(c, "ourRole"), role(c, "peerRole"),
                                                       state(c.get("held")), flag(c, "havePhoto"),
                                                       c.get("ourKey").getAsString(), keys(c, "managersOnline"));
            assertEquals(id, expect.get("state").getAsBoolean(), out[0]);
            assertEquals(id, expect.get("photo").getAsBoolean(), out[1]);
        }
    }

    @Test
    public void a_member_asks_the_peer_the_vectors_say()
    {
        for (final JsonElement e : family("asks"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String next = GroupPhotoRules.nextAsk(keys(c, "senders"), keys(c, "asked"), keys(c, "online"));
            if (c.get("expect").isJsonNull())
            {
                assertNull(id, next);
            }
            else
            {
                assertEquals(id, c.get("expect").getAsString(), next);
            }
        }
    }

    @Test
    public void a_sender_keeps_the_step_the_vectors_say()
    {
        for (final JsonElement e : family("ladder"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonArray sizes = c.getAsJsonArray("sizes");
            final int[] s = new int[sizes.size()];
            for (int i = 0; i < s.length; i++)
            {
                s[i] = sizes.get(i).getAsInt();
            }
            final int expect = c.get("expect").isJsonNull() ? -1 : c.get("expect").getAsInt();
            assertEquals(c.get("id").getAsString(), expect, GroupPhotoRules.ladder(s));
        }
    }

    @Test
    public void the_pictures_are_read_with_their_sides()
    {
        final JsonObject pictures = vectors.getAsJsonObject("pictures");
        assertArrayEquals(new int[]{16, 16}, GroupPhotoRules.jpegSides(unhex(pictures.get("square").getAsString())));
        assertArrayEquals(new int[]{24, 12}, GroupPhotoRules.jpegSides(unhex(pictures.get("wide").getAsString())));
        assertArrayEquals(new int[]{16, 16},
                          GroupPhotoRules.jpegSides(unhex(pictures.get("progressive").getAsString())));
        assertNull(GroupPhotoRules.jpegSides(unhex(pictures.get("png").getAsString())));
    }
}
