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
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md section 11): the rules of a group's hidden member list
 * (GroupHiddenListRules) against every case of tools/groups/hidden_list_vectors.json, read from the repository: the
 * constants, the packet byte by byte and what is read from it, the packets dropped by their bytes, the state a member
 * holds after a state packet and the line it adds, the time a setter writes, what goes to a peer that joins, when a
 * setter's changes go to the group, and what a member's screens show.
 */
public class GroupHiddenListVectorsTest
{
    private static final String VECTORS = "../../../tools/groups/hidden_list_vectors.json";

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

    private static boolean flag(final JsonObject o, final String key)
    {
        return o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }

    /** A u64 of the vectors as Java keeps it: the same 64 bits in a long. */
    private static long u64(final JsonElement e)
    {
        return e.getAsJsonPrimitive().getAsBigInteger().longValue();
    }

    private static GroupHiddenListRules.State state(final JsonElement e)
    {
        if (e == null || e.isJsonNull())
        {
            return null;
        }
        final JsonObject o = e.getAsJsonObject();
        return new GroupHiddenListRules.State(u64(o.get("setAt")), o.get("hidden").getAsInt() == 1);
    }

    /** A role of the vectors; "unknown" (toxcore does not know it yet) and "left" (no group) are none of the four. */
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

    private static List<String> strings(final JsonElement e)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement one : e.getAsJsonArray())
        {
            out.add(one.getAsString());
        }
        return out;
    }

    @Test
    public void the_constants_are_the_contracts()
    {
        final JsonObject c = vectors.getAsJsonObject("constants");
        assertEquals("667788113435", GroupPhotoRules.hex(GroupPhotoRules.MAGIC));
        assertEquals(c.get("magic").getAsString(), GroupPhotoRules.hex(GroupPhotoRules.MAGIC));
        assertEquals(c.get("version").getAsInt(), GroupHiddenListRules.VERSION);
        assertEquals(c.getAsJsonObject("packets").get("state").getAsInt(), GroupHiddenListRules.PKT_STATE);
        assertEquals(c.get("stateSize").getAsInt(), GroupHiddenListRules.STATE_SIZE);
        assertEquals(c.get("flagChange").getAsInt(), GroupHiddenListRules.FLAG_CHANGE);
        assertEquals(c.get("clockSlackSeconds").getAsLong(), GroupHiddenListRules.CLOCK_SLACK_SECONDS);
        assertEquals(c.get("joinDelaySeconds").getAsLong(), GroupHiddenListRules.JOIN_DELAY_SECONDS);
        assertEquals(c.get("joinJitterSeconds").getAsLong(), GroupHiddenListRules.JOIN_JITTER_SECONDS);
        assertEquals(c.get("changeSeconds").getAsLong(), GroupHiddenListRules.CHANGE_SECONDS);
        assertEquals(c.get("communityChatId").getAsString(), KhandaqCommunity.CHAT_ID);
        // The second send of rule 14: 5 s at the least, 11 at the most, whatever the draw.
        assertEquals(5_000L, GroupHiddenListRules.secondSendMs(-3L));
        assertEquals(8_250L, GroupHiddenListRules.secondSendMs(3_250L));
        assertEquals(11_000L, GroupHiddenListRules.secondSendMs(40_000L));
    }

    @Test
    public void each_packet_is_built_byte_by_byte_and_read_back()
    {
        for (final JsonElement e : family("packets"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject f = c.getAsJsonObject("fields");
            final byte[] built = GroupHiddenListRules.statePacket(f.get("flags").getAsInt(), u64(f.get("setAt")),
                                                                  f.get("hidden").getAsInt());
            assertEquals(id, c.get("hex").getAsString(), GroupPhotoRules.hex(built));
            final GroupHiddenListRules.StateRead read = GroupHiddenListRules.readState(built);
            final JsonObject expect = c.getAsJsonObject("read");
            assertNotNull(id, read.state);
            assertEquals(id, expect.get("change").getAsBoolean(), read.change);
            assertEquals(id, u64(expect.get("setAt")), read.state.setAt);
            assertEquals(id, expect.get("hidden").getAsInt() == 1, read.state.hidden);
            assertTrue(id, GroupHiddenListRules.isOurs(built, built.length));
            // The packet a setter sends is the same bytes.
            assertArrayEquals(id, built, GroupHiddenListRules.statePacket(read.change, read.state));
        }
    }

    @Test
    public void a_packet_is_read_or_dropped_by_its_bytes()
    {
        for (final JsonElement e : family("reads"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final GroupHiddenListRules.StateRead read = GroupHiddenListRules.readState(
                    GroupPhotoVectorsTest.unhex(c.get("hex").getAsString()));
            if (c.get("read").isJsonNull())
            {
                assertNull(id, read.state);
                assertEquals(id, c.get("reason").getAsString(), read.reason);
            }
            else
            {
                final JsonObject expect = c.getAsJsonObject("read");
                assertNotNull(id, read.state);
                assertNull(id, read.reason);
                assertEquals(id, expect.get("change").getAsBoolean(), read.change);
                assertEquals(id, u64(expect.get("setAt")), read.state.setAt);
                assertEquals(id, expect.get("hidden").getAsInt() == 1, read.state.hidden);
            }
        }
    }

    @Test
    public void a_state_is_taken_from_a_founder_or_a_moderator_when_it_is_newer()
    {
        for (final JsonElement e : family("state"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupHiddenListRules.StateOutcome out = GroupHiddenListRules.takeState(
                    state(c.get("held")), GroupPhotoVectorsTest.unhex(c.get("hex").getAsString()),
                    role(c.get("role").getAsString()), flag(c, "community"), c.get("now").getAsLong());
            assertEquals(id, expect.get("outcome").getAsString(), out.outcome);
            assertEquals(id, expect.has("reason") ? expect.get("reason").getAsString() : null, out.reason);
            assertEquals(id, state(expect.get("held")), out.held);
            final JsonElement line = expect.get("line");
            assertEquals(id, line == null || line.isJsonNull() ? null : line.getAsString(), out.line);
            assertEquals(id, GroupHiddenListRules.NEWER.equals(out.outcome), out.taken());
        }
    }

    @Test
    public void a_setter_writes_a_time_after_the_one_it_holds()
    {
        for (final JsonElement e : family("setAt"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonElement heldAt = c.get("heldSetAt");
            final GroupHiddenListRules.State held = heldAt == null || heldAt.isJsonNull()
                                                    ? null : new GroupHiddenListRules.State(u64(heldAt), true);
            assertEquals(id, c.get("expect").getAsLong(),
                         GroupHiddenListRules.setAtFor(held, c.get("now").getAsLong()));
        }
    }

    @Test
    public void a_founder_or_a_moderator_that_holds_a_state_sends_it_to_a_peer_that_joins()
    {
        for (final JsonElement e : family("join"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final boolean sends = GroupHiddenListRules.sendsAtJoin(flag(c, "community"),
                                                                    role(c.get("ourRole").getAsString()),
                                                                    state(c.get("held")));
            assertEquals(id, c.get("expect").getAsString(), sends ? "nowAndLater" : "nothing");
        }
    }

    @Test
    public void a_setters_changes_go_at_most_once_in_30_seconds_the_last_one_alone()
    {
        final long now = vectors.getAsJsonObject("constants").get("now").getAsLong();
        for (final JsonElement e : family("changes"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonElement heldAt = c.get("heldSetAt");
            GroupHiddenListRules.State held = heldAt == null || heldAt.isJsonNull()
                                              ? null : new GroupHiddenListRules.State(u64(heldAt), false);
            final GroupHiddenListRules.ChangePace pace = new GroupHiddenListRules.ChangePace();
            final List<String> sends = new ArrayList<>();
            for (final JsonElement one : c.getAsJsonArray("changes"))
            {
                final long offset = one.getAsJsonArray().get(0).getAsLong();
                final boolean hidden = one.getAsJsonArray().get(1).getAsInt() == 1;
                // What waited goes first, at the end of its 30 s, before a change made after that end.
                final long due = pace.dueAtMs();
                final GroupHiddenListRules.State waited = pace.takeDue(offset * 1000L);
                if (waited != null)
                {
                    sends.add(due / 1000L + " " + waited.setAt + " " + waited.hidden);
                }
                held = new GroupHiddenListRules.State(GroupHiddenListRules.setAtFor(held, now + offset), hidden);
                if (pace.change(offset * 1000L, held))
                {
                    sends.add(offset + " " + held.setAt + " " + held.hidden);
                }
            }
            final long due = pace.dueAtMs();
            final GroupHiddenListRules.State last = pace.takeDue(Long.MAX_VALUE);
            if (last != null)
            {
                sends.add(due / 1000L + " " + last.setAt + " " + last.hidden);
            }
            assertEquals(id, -1L, pace.dueAtMs());
            final List<String> expect = new ArrayList<>();
            for (final JsonElement one : c.getAsJsonArray("expect"))
            {
                final JsonObject s = one.getAsJsonObject();
                expect.add(s.get("at").getAsLong() + " " + u64(s.get("setAt")) + " "
                           + (s.get("hidden").getAsInt() == 1));
            }
            assertEquals(id, expect, sends);
        }
    }

    @Test
    public void an_ordinary_member_sees_the_founder_the_moderators_and_themselves()
    {
        for (final JsonElement e : family("view"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final List<GroupHiddenListRules.Row> rows = new ArrayList<>();
            for (final JsonElement one : c.getAsJsonArray("rows"))
            {
                final JsonObject r = one.getAsJsonObject();
                rows.add(new GroupHiddenListRules.Row(r.get("key").getAsString(), role(r.get("role").getAsString()),
                                                      "old".equals(r.get("part").getAsString())));
            }
            final GroupHiddenListRules.View view = GroupHiddenListRules.view(
                    flag(c, "community"), role(c.get("ourRole").getAsString()), state(c.get("held")),
                    flag(c, "connected"), c.get("you").getAsString(), rows, strings(c.get("authors")));
            final JsonObject expect = c.getAsJsonObject("expect");
            assertEquals(id, expect.get("hidden").getAsBoolean(), view.hidden);
            assertEquals(id, strings(expect.get("list")), view.list);
            assertEquals(id, expect.get("oldHeading").getAsBoolean(), view.oldHeading);
            assertEquals(id, expect.get("othersLine").getAsBoolean(), view.othersLine);
            assertEquals(id, strings(expect.get("mentions")), view.mentions);
            assertEquals(id, strings(expect.get("contactsOffer")), view.contactsOffer);
            assertEquals(id, expect.get("peerLines").getAsBoolean(), view.peerLines);
            assertEquals(id, strings(expect.get("roleLines")), view.roleLines);
            assertEquals(id, expect.get("ownLines").getAsBoolean(), view.ownLines);
            assertEquals(id, strings(expect.get("namedAuthors")), view.namedAuthors);
            final JsonElement control = expect.get("control");
            if (control == null || control.isJsonNull())
            {
                assertNull(id, view.control);
            }
            else
            {
                assertNotNull(id, view.control);
                assertEquals(id, control.getAsJsonObject().get("on").getAsBoolean(), view.control[0]);
                assertEquals(id, control.getAsJsonObject().get("enabled").getAsBoolean(), view.control[1]);
            }
            assertFalse(id, view.list.isEmpty());
        }
    }
}
