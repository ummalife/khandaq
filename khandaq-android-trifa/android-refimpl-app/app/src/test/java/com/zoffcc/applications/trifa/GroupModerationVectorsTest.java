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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 16): the rules of a group's moderation (GroupModerationRules)
 * against every case of tools/groups/group_moderation_vectors.json that is an app's, read from the repository: the
 * constants, the packets byte by byte and what is read from them, the entries taken and held, the time a writer sets,
 * the digest, the limits, what a purge, a ban and a deletion keep out, the joins, the asks, the answers and their
 * rates, a banned peer that joins, our own device removed or banned, the sheet, the member menu, the ban list, its
 * order and the founder's items. The founder's questions to its admins and its answers to why 07 are the founder's
 * alone (rules 47 and 53): the app checks only the bytes of the why 07 that it sends and of the why 08 that it reads.
 */
public class GroupModerationVectorsTest
{
    private static final String VECTORS = "../../../tools/groups/group_moderation_vectors.json";
    /** The families the app runs, and the founder's. A family of neither fails the test, so that none is skipped. */
    private static final Set<String> RUN = new HashSet<>(Arrays.asList(
            "constants", "packets", "reads", "take", "merge", "writeAt", "digest", "limits", "purge", "history", "join",
            "ask", "answer", "rate", "banJoin", "self", "sheet", "menu", "banList", "bans", "word"));
    private static final Set<String> FOUNDERS = new HashSet<>(Arrays.asList("questions", "roleAsk"));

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
        assertNotNull(name, a);
        assertTrue(name + " has cases", a.size() > 0);
        return a;
    }

    private static boolean flag(final JsonObject o, final String key)
    {
        return o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }

    private static String text(final JsonObject o, final String key)
    {
        final JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    /** A u64 of the vectors as Java keeps it: the same 64 bits in a long. */
    private static long u64(final JsonElement e)
    {
        return e.getAsJsonPrimitive().getAsBigInteger().longValue();
    }

    private static byte[] bytes(final String hex)
    {
        return GroupPhotoVectorsTest.unhex(hex);
    }

    private static String hex(final byte[] b)
    {
        return GroupContactPackets.toHex(b, 0, b.length);
    }

    /** A role of the vectors; "unknown" (toxcore does not know it yet) and "left" (no group) are none. */
    private static int role(final String name)
    {
        if (name == null)
        {
            return GroupModerationRules.ROLE_NONE;
        }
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
                return GroupModerationRules.ROLE_NONE;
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

    private static GroupModerationRules.Store store(final JsonElement held)
    {
        final GroupModerationRules.Store s = new GroupModerationRules.Store();
        if (held != null && !held.isJsonNull())
        {
            for (final String raw : strings(held))
            {
                final GroupModerationRules.EntryRead read = GroupModerationRules.readEntry(bytes(raw), 0);
                assertNotNull(raw, read.entry);
                assertTrue(raw, s.offer(read.entry).taken());
            }
        }
        return s;
    }

    private static List<String> hexes(final List<GroupModerationRules.Entry> entries)
    {
        final List<String> out = new ArrayList<>();
        for (final GroupModerationRules.Entry e : entries)
        {
            out.add(e.hex());
        }
        return out;
    }

    /** The key of entry {@code index} of a fill: the two bytes of the index, big-endian, sixteen times. */
    private static byte[] fillKey(final int index)
    {
        final byte[] k = new byte[GroupModerationRules.KEY_SIZE];
        for (int i = 0; i < k.length; i += 2)
        {
            k[i] = (byte) (index >> 8);
            k[i + 1] = (byte) index;
        }
        return k;
    }

    private static void assertEntryRead(final String id, final JsonObject expect,
                                        final GroupModerationRules.EntryRead read)
    {
        if (expect.has("passedOver"))
        {
            assertNull(id, read.entry);
            assertEquals(id, expect.get("passedOver").getAsString(), read.reason);
            return;
        }
        assertNotNull(id, read.entry);
        assertNull(id, read.reason);
        final GroupModerationRules.Entry e = read.entry;
        final int kind = Arrays.asList("ban", "unban", "purge", "deletion").indexOf(expect.get("kind").getAsString())
                         + 1;
        assertEquals(id, kind, e.kind());
        assertEquals(id, expect.get("key").getAsString(), e.keyHex());
        assertEquals(id, u64(expect.get("at")), e.at());
        assertEquals(id, expect.get("anchorKind").getAsInt(), e.anchorKind());
        assertEquals(id, expect.get("anchor").getAsString(), e.anchorHex());
    }

    private static void assertEntries(final String id, final JsonObject expect,
                                      final GroupModerationRules.EntriesRead read)
    {
        assertFalse(id, read.dropped());
        assertEquals(id, expect.get("change").getAsBoolean(), read.change);
        assertEquals(id, expect.get("last").getAsBoolean(), read.last);
        final JsonArray entries = expect.getAsJsonArray("entries");
        assertEquals(id, entries.size(), read.entries.size());
        for (int i = 0; i < entries.size(); i++)
        {
            assertEntryRead(id + " #" + i, entries.get(i).getAsJsonObject(), read.entries.get(i));
        }
    }

    private static void assertState(final String id, final JsonObject expect, final GroupModerationRules.StateRead read)
    {
        assertFalse(id, read.dropped());
        assertEquals(id, "state".equals(expect.get("kind").getAsString()) ? GroupModerationRules.STATE_KIND_STATE
                                                                           : GroupModerationRules.STATE_KIND_ASK,
                     read.kind);
        assertEquals(id, expect.get("count").getAsInt(), read.count);
        assertEquals(id, expect.get("digest").getAsString(), hex(read.digest));
    }

    private static void assertProof(final String id, final JsonObject expect, final GroupModerationRules.ProofRead read)
    {
        assertFalse(id, read.dropped());
        switch (expect.get("why").getAsString())
        {
            case "word":
                assertEquals(id, GroupModerationRules.WHY_WORD, read.why);
                assertEquals(id, expect.get("chatId").getAsString(), hex(read.chatId));
                assertEquals(id, expect.get("admin").getAsInt(), read.admin);
                break;
            case "roleAsk":
                assertEquals(id, GroupModerationRules.WHY_ROLE_ASK, read.why);
                assertEquals(id, expect.get("chatId").getAsString(), hex(read.chatId));
                assertEquals(id, expect.get("member").getAsString(), hex(read.member));
                assertEquals(id, expect.get("role").getAsInt(), read.role);
                assertEquals(id, expect.get("nonce").getAsLong(), read.nonce);
                break;
            case "result":
                assertEquals(id, GroupModerationRules.WHY_RESULT, read.why);
                assertEquals(id, expect.get("nonce").getAsLong(), read.nonce);
                assertEquals(id, expect.get("value").getAsInt(), read.value);
                assertEquals(id, expect.get("result").getAsString(), read.result());
                break;
            default:
                throw new AssertionError(id + ": no such why");
        }
    }

    @Test
    public void every_family_of_the_file_is_run_or_is_the_founders()
    {
        for (final String name : vectors.keySet())
        {
            if ("rule".equals(name))
            {
                continue;
            }
            assertTrue(name + " is run here or is the founder's", RUN.contains(name) || FOUNDERS.contains(name));
        }
        for (final String name : RUN)
        {
            assertTrue(name, vectors.has(name));
        }
        assertEquals("docs/GROUP-MODERATION.md", vectors.get("rule").getAsString());
    }

    @Test
    public void the_constants_are_the_contracts()
    {
        final JsonObject c = vectors.getAsJsonObject("constants");
        assertEquals(c.get("magic").getAsString(), GroupPhotoRules.hex(GroupPhotoRules.MAGIC));
        assertEquals(c.get("version").getAsInt(), GroupModerationRules.VERSION);
        assertEquals(c.getAsJsonObject("packets").get("entries").getAsInt(), GroupModerationRules.PKT_ENTRIES);
        assertEquals(c.getAsJsonObject("packets").get("state").getAsInt(), GroupModerationRules.PKT_STATE);
        assertEquals(c.get("headSize").getAsInt(), GroupModerationRules.ENTRIES_HEAD);
        assertEquals(c.get("entrySize").getAsInt(), GroupModerationRules.ENTRY_SIZE);
        assertEquals(c.get("entriesPerPacket").getAsInt(), GroupModerationRules.ENTRIES_PER_PACKET);
        assertEquals(c.get("stateSize").getAsInt(), GroupModerationRules.STATE_SIZE);
        assertEquals(c.get("flagChange").getAsInt(), GroupModerationRules.FLAG_CHANGE);
        assertEquals(c.get("flagLast").getAsInt(), GroupModerationRules.FLAG_LAST);
        final JsonObject kinds = c.getAsJsonObject("kinds");
        assertEquals(kinds.get("ban").getAsInt(), GroupModerationRules.KIND_BAN);
        assertEquals(kinds.get("unban").getAsInt(), GroupModerationRules.KIND_UNBAN);
        assertEquals(kinds.get("purge").getAsInt(), GroupModerationRules.KIND_PURGE);
        assertEquals(kinds.get("deletion").getAsInt(), GroupModerationRules.KIND_DELETION);
        final JsonObject anchors = c.getAsJsonObject("anchorKinds");
        assertEquals(anchors.get("none").getAsInt(), GroupModerationRules.ANCHOR_NONE);
        assertEquals(anchors.get("text").getAsInt(), GroupModerationRules.ANCHOR_TEXT);
        assertEquals(anchors.get("file").getAsInt(), GroupModerationRules.ANCHOR_FILE);
        final JsonObject states = c.getAsJsonObject("stateKinds");
        assertEquals(states.get("state").getAsInt(), GroupModerationRules.STATE_KIND_STATE);
        assertEquals(states.get("ask").getAsInt(), GroupModerationRules.STATE_KIND_ASK);
        assertEquals(c.get("digestLabel").getAsString(), GroupModerationRules.DIGEST_LABEL);
        assertEquals(c.get("emptyDigest").getAsString(),
                     hex(GroupModerationRules.digest(Collections.<GroupModerationRules.Entry>emptyList())));
        assertEquals(c.get("clockSlackSeconds").getAsLong(), GroupModerationRules.CLOCK_SLACK_SECONDS);
        assertEquals(c.get("limitRegisters").getAsInt(), GroupModerationRules.LIMIT_REGISTERS);
        assertEquals(c.get("limitDeletions").getAsInt(), GroupModerationRules.LIMIT_DELETIONS);
        assertEquals(c.get("joinDelaySeconds").getAsLong(), GroupModerationRules.JOIN_DELAY_SECONDS);
        assertEquals(c.get("joinJitterSeconds").getAsLong(), GroupModerationRules.JOIN_JITTER_SECONDS);
        assertEquals(c.get("askWaitSeconds").getAsLong(), GroupModerationRules.ASK_WAIT_SECONDS);
        assertEquals(c.get("asksPerJoin").getAsInt(), GroupModerationRules.ASKS_PER_JOIN);
        assertEquals(c.get("answerPeerSeconds").getAsLong(), GroupModerationRules.ANSWER_PEER_SECONDS);
        assertEquals(c.get("answersPerMinute").getAsInt(), GroupModerationRules.ANSWERS_PER_MINUTE);
        assertEquals(c.get("founderAnswersPerMinute").getAsInt(), GroupModerationRules.FOUNDER_ANSWERS_PER_MINUTE);
        assertEquals(c.get("founderRemoveSeconds").getAsLong(), GroupModerationRules.FOUNDER_REMOVE_SECONDS);
        assertEquals(c.get("removeDelaySeconds").getAsLong(), GroupModerationRules.REMOVE_DELAY_SECONDS);
        assertEquals(c.get("removeJitterSeconds").getAsLong(), GroupModerationRules.REMOVE_JITTER_SECONDS);
        assertEquals(c.get("proofPrefix").getAsString(), hex(GroupModerationRules.PROOF_PREFIX));
        assertEquals((byte) GroupInviteMembers.PKT_INVITE_MEMBER, GroupModerationRules.PROOF_PREFIX[0]);
        final JsonObject whys = c.getAsJsonObject("whys");
        assertEquals(whys.get("word").getAsInt(), GroupModerationRules.WHY_WORD);
        assertEquals(whys.get("roleAsk").getAsInt(), GroupModerationRules.WHY_ROLE_ASK);
        assertEquals(whys.get("result").getAsInt(), GroupModerationRules.WHY_RESULT);
        final JsonObject sizes = c.getAsJsonObject("whySizes");
        assertEquals(sizes.get("word").getAsInt(), GroupModerationRules.WORD_SIZE);
        assertEquals(sizes.get("roleAsk").getAsInt(), GroupModerationRules.ROLE_ASK_SIZE);
        assertEquals(sizes.get("result").getAsInt(), GroupModerationRules.RESULT_SIZE);
        assertEquals(c.get("wordCheckSeconds").getAsLong(), GroupModerationRules.WORD_CHECK_SECONDS);
        assertEquals(c.get("roleAnswerSeconds").getAsLong(), GroupModerationRules.ROLE_ANSWER_SECONDS);
        final JsonObject roles = c.getAsJsonObject("toxRoles");
        assertEquals(roles.get("founder").getAsInt(), GroupPhotoRules.ROLE_FOUNDER);
        assertEquals(roles.get("moderator").getAsInt(), GroupPhotoRules.ROLE_MODERATOR);
        assertEquals(roles.get("user").getAsInt(), GroupPhotoRules.ROLE_USER);
        assertEquals(roles.get("observer").getAsInt(), GroupPhotoRules.ROLE_OBSERVER);
        final JsonObject results = c.getAsJsonObject("results");
        assertEquals(results.size(), GroupModerationRules.RESULT_NAMES.size());
        for (int value = 0; value < GroupModerationRules.RESULT_NAMES.size(); value++)
        {
            assertEquals(results.get(String.format(Locale.ROOT, "%02d", value)).getAsString(),
                         GroupModerationRules.RESULT_NAMES.get(value));
        }
        assertEquals("notInGroup", GroupModerationRules.RESULT_NAMES.get(GroupModerationRules.RESULT_NOT_IN_GROUP));
        assertEquals("tooMany", GroupModerationRules.RESULT_NAMES.get(GroupModerationRules.RESULT_TOO_MANY));
        // The state of rule 24 goes 5 s at the least after a join, 11 at the most, whatever the draw.
        assertEquals(5_000L, GroupModerationRules.stateDelayMs(-3L));
        assertEquals(8_250L, GroupModerationRules.stateDelayMs(3_250L));
        assertEquals(11_000L, GroupModerationRules.stateDelayMs(40_000L));
    }

    @Test
    public void each_packet_is_built_byte_by_byte_and_read_back()
    {
        for (final JsonElement e : family("packets"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject f = c.getAsJsonObject("fields");
            final JsonObject expect = c.getAsJsonObject("read");
            final byte[] built;
            if (id.startsWith("entries-"))
            {
                final List<GroupModerationRules.Entry> entries = new ArrayList<>();
                for (final String raw : strings(f.get("entries")))
                {
                    entries.add(GroupModerationRules.readEntry(bytes(raw), 0).entry);
                }
                built = GroupModerationRules.entriesPacket(f.get("flags").getAsInt(), entries);
                assertTrue(id, GroupModerationRules.isOurs(built, built.length));
                assertEntries(id, expect, GroupModerationRules.readEntries(built));
            }
            else if (id.startsWith("state-") || id.startsWith("ask-"))
            {
                built = GroupModerationRules.statePacket(f.get("kind").getAsInt(), f.get("count").getAsInt(),
                                                         bytes(f.get("digest").getAsString()));
                assertTrue(id, GroupModerationRules.isOurs(built, built.length));
                assertState(id, expect, GroupModerationRules.readState(built));
            }
            else if (id.startsWith("word-"))
            {
                built = GroupModerationRules.wordPacket(bytes(f.get("chatId").getAsString()),
                                                        f.get("admin").getAsInt());
                assertProof(id, expect, GroupModerationRules.readProof(built));
            }
            else if (id.startsWith("role-ask-"))
            {
                built = GroupModerationRules.roleAskPacket(bytes(f.get("chatId").getAsString()),
                                                           bytes(f.get("member").getAsString()),
                                                           f.get("role").getAsInt(), f.get("nonce").getAsLong());
                assertProof(id, expect, GroupModerationRules.readProof(built));
            }
            else if (id.startsWith("result-"))
            {
                built = GroupModerationRules.resultPacket(f.get("nonce").getAsLong(), f.get("result").getAsInt());
                assertProof(id, expect, GroupModerationRules.readProof(built));
            }
            else
            {
                throw new AssertionError(id + ": no such packet");
            }
            assertEquals(id, c.get("size").getAsInt(), built.length);
            assertEquals(id, c.get("hex").getAsString(), hex(built));
        }
    }

    @Test
    public void a_packet_is_read_dropped_or_its_entries_passed_over_by_their_bytes()
    {
        for (final JsonElement e : family("reads"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final byte[] data = bytes(c.get("hex").getAsString());
            final boolean dropped = c.get("read").isJsonNull();
            final String reason = text(c, "reason");
            if (id.startsWith("entries-") || id.startsWith("entry-"))
            {
                final GroupModerationRules.EntriesRead read = GroupModerationRules.readEntries(data);
                if (dropped)
                {
                    assertTrue(id, read.dropped());
                    assertEquals(id, reason, read.reason);
                    assertTrue(id, read.entries.isEmpty());
                }
                else
                {
                    assertEntries(id, c.getAsJsonObject("read"), read);
                }
            }
            else if (id.startsWith("state-"))
            {
                final GroupModerationRules.StateRead read = GroupModerationRules.readState(data);
                if (dropped)
                {
                    assertTrue(id, read.dropped());
                    assertEquals(id, reason, read.reason);
                }
                else
                {
                    assertState(id, c.getAsJsonObject("read"), read);
                }
            }
            else
            {
                final GroupModerationRules.ProofRead read = GroupModerationRules.readProof(data);
                if (dropped)
                {
                    assertTrue(id, read.dropped());
                    assertEquals(id, reason, read.reason);
                }
                else
                {
                    assertProof(id, c.getAsJsonObject("read"), read);
                }
            }
            if (!dropped)
            {
                assertNull(id, reason);
            }
        }
    }

    @Test
    public void an_entry_is_taken_as_rule_14_says_in_its_order()
    {
        for (final JsonElement e : family("take"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupModerationRules.Store store = store(c.get("held"));
            final int before = store.count();
            final byte[] raw = bytes(c.get("hex").getAsString());
            final GroupModerationRules.Taken out = GroupModerationRules.take(
                    role(text(c, "senderRole")), text(c, "senderKey"), role(text(c, "targetRole")), raw, 0,
                    c.get("now").getAsLong(), store);
            assertEquals(id, expect.get("outcome").getAsString(), out.outcome);
            assertEquals(id, text(expect, "reason"), out.reason);
            assertEquals(id, text(expect, "gone"), out.gone == null ? null : out.gone.hex());
            if (out.taken())
            {
                assertNotNull(id, out.entry);
                assertEquals(id, hex(raw), out.entry.hex());
                assertTrue(id, store.entries().contains(out.entry));
            }
            else
            {
                assertEquals(id, before, store.count());
            }
        }
    }

    @Test
    public void entries_in_any_order_come_to_the_same_held()
    {
        for (final JsonElement e : family("merge"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final JsonArray orders = c.getAsJsonArray("orders");
            final JsonArray outcomes = expect.getAsJsonArray("outcomes");
            for (int o = 0; o < orders.size(); o++)
            {
                final GroupModerationRules.Store store = new GroupModerationRules.Store();
                final List<String> got = new ArrayList<>();
                for (final String raw : strings(orders.get(o)))
                {
                    got.add(store.offer(GroupModerationRules.readEntry(bytes(raw), 0).entry).outcome);
                }
                assertEquals(id + " order " + o, strings(outcomes.get(o)), got);
                assertEquals(id + " order " + o, strings(expect.get("held")), hexes(store.entries()));
                assertEquals(id + " order " + o, expect.get("count").getAsInt(), store.count());
                assertEquals(id + " order " + o, expect.get("digest").getAsString(), hex(store.digest()));
            }
        }
    }

    @Test
    public void a_writer_sets_at_after_what_it_holds_for_the_key()
    {
        final Map<String, Integer> kinds = new HashMap<>();
        kinds.put("ban", GroupModerationRules.KIND_BAN);
        kinds.put("unban", GroupModerationRules.KIND_UNBAN);
        kinds.put("purge", GroupModerationRules.KIND_PURGE);
        kinds.put("deletion", GroupModerationRules.KIND_DELETION);
        for (final JsonElement e : family("writeAt"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonElement held = c.get("heldAt");
            assertEquals(id, c.get("expect").getAsLong(),
                         GroupModerationRules.writeAt(kinds.get(c.get("kind").getAsString()),
                                                      held == null || held.isJsonNull() ? 0L : u64(held),
                                                      c.get("now").getAsLong()));
        }
    }

    @Test
    public void the_digest_and_the_count_of_what_is_held()
    {
        for (final JsonElement e : family("digest"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupModerationRules.Store store = store(c.get("entries"));
            assertEquals(id, expect.get("count").getAsInt(), store.count());
            assertEquals(id, expect.get("digest").getAsString(), hex(store.digest()));
            final StringBuilder preimage = new StringBuilder(hex(GroupModerationRules.DIGEST_LABEL.getBytes(
                    StandardCharsets.US_ASCII)));
            for (final GroupModerationRules.Entry one : store.entries())
            {
                preimage.append(one.hex());
            }
            assertEquals(id, expect.get("preimage").getAsString(), preimage.toString());
        }
    }

    @Test
    public void past_the_limits_the_oldest_goes_and_of_one_second_the_greater_bytes()
    {
        for (final JsonElement e : family("limits"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupModerationRules.Store store = new GroupModerationRules.Store();
            for (final JsonElement spec : c.getAsJsonArray("fill"))
            {
                final JsonObject s = spec.getAsJsonObject();
                final int kind = s.get("kind").getAsInt();
                for (int index = 1; index <= s.get("count").getAsInt(); index++)
                {
                    final long at = s.get("atFrom").getAsLong() + s.get("atStep").getAsLong() * index;
                    final GroupModerationRules.Entry one = kind == GroupModerationRules.KIND_DELETION
                                                           ? GroupModerationRules.Entry.deletionOfText(
                            fillKey(index), at, index)
                                                           : GroupModerationRules.Entry.of(
                                                                   kind, fillKey(index), at,
                                                                   GroupModerationRules.ANCHOR_NONE,
                                                                   new byte[GroupModerationRules.KEY_SIZE]);
                    assertTrue(id + " fill " + index, store.offer(one).taken());
                }
            }
            final List<String> comes = strings(c.get("comes"));
            final JsonArray steps = expect.getAsJsonArray("steps");
            assertEquals(id, steps.size(), comes.size());
            for (int i = 0; i < comes.size(); i++)
            {
                final GroupModerationRules.Offer offer = store.offer(
                        GroupModerationRules.readEntry(bytes(comes.get(i)), 0).entry);
                final JsonObject step = steps.get(i).getAsJsonObject();
                assertEquals(id + " step " + i, step.get("outcome").getAsString(), offer.outcome);
                assertEquals(id + " step " + i, text(step, "gone"), offer.gone == null ? null : offer.gone.hex());
            }
            assertEquals(id, expect.get("count").getAsInt(), store.count());
            assertEquals(id, expect.get("digest").getAsString(), hex(store.digest()));
        }
    }

    @Test
    public void a_purge_takes_every_message_held_at_the_moment_and_up_to_its_time_late()
    {
        for (final JsonElement e : family("purge"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final List<Integer> taken = new ArrayList<>();
            for (final JsonElement m : c.getAsJsonArray("messages"))
            {
                final JsonObject message = m.getAsJsonObject();
                if (GroupModerationRules.purgeTakes(c.get("key").getAsString(), c.get("at").getAsLong(),
                                                    flag(c, "moment"), message.get("author").getAsString(),
                                                    message.get("time").getAsLong()))
                {
                    taken.add(message.get("id").getAsInt());
                }
            }
            final List<Integer> expect = new ArrayList<>();
            for (final JsonElement one : c.getAsJsonArray("expect"))
            {
                expect.add(one.getAsInt());
            }
            assertEquals(id, expect, taken);
        }
    }

    @Test
    public void what_a_deletion_a_purge_or_a_ban_keeps_out_live_by_history_and_from_a_serve()
    {
        for (final JsonElement e : family("history"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject m = c.getAsJsonObject("message");
            final JsonObject expect = c.getAsJsonObject("expect");
            final String anchor = text(m, "anchor");
            final GroupModerationRules.Admit admit = GroupModerationRules.admits(
                    store(c.get("held")), m.get("author").getAsString(),
                    m.has("anchorKind") ? m.get("anchorKind").getAsInt() : GroupModerationRules.ANCHOR_NONE,
                    anchor == null ? null : bytes(anchor), m.get("way").getAsString(),
                    m.has("what") ? m.get("what").getAsString() : GroupModerationRules.WHAT_MESSAGE,
                    m.has("time") ? m.get("time").getAsLong() : 0L, c.get("now").getAsLong());
            assertEquals(id, expect.get("admitted").getAsBoolean(), admit.admitted);
            assertEquals(id, text(expect, "reason"), admit.reason);
        }
    }

    @Test
    public void a_manager_that_holds_an_entry_sends_the_state_to_a_peer_that_joins()
    {
        for (final JsonElement e : family("join"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            assertEquals(id, "state".equals(c.get("expect").getAsString()),
                         GroupModerationRules.sendsState(role(text(c, "ourRole")), c.get("held").getAsInt(),
                                                         role(text(c, "peerRole"))));
        }
    }

    @Test
    public void a_joiner_asks_one_manager_at_a_time_and_three_at_most()
    {
        for (final JsonElement e : family("ask"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final GroupModerationRules.Asks asks = new GroupModerationRules.Asks();
            asks.joined();
            for (final JsonElement s : c.getAsJsonArray("states"))
            {
                final JsonArray state = s.getAsJsonArray();
                asks.stateCame(state.get(0).getAsString(), role(state.get(1).getAsString()),
                               state.get(2).getAsString());
            }
            final JsonObject after = c.getAsJsonObject("after");
            String current = c.get("ours").getAsString();
            final List<String> asked = new ArrayList<>();
            String peer;
            while ((peer = asks.next(current)) != null)
            {
                asked.add(peer);
                assertEquals(id, peer, asks.waiting());
                // One at a time: nothing else while the answer waits.
                assertNull(id, asks.next("anything else"));
                if (after.has(peer))
                {
                    current = after.get(peer).getAsString();
                }
                asks.ended(peer);
            }
            assertEquals(id, strings(c.get("expect")), asked);
        }
    }

    @Test
    public void an_answer_is_every_entry_held_in_order_18_to_a_packet_the_last_with_bit_1()
    {
        for (final JsonElement e : family("answer"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final List<GroupModerationRules.Entry> held = new ArrayList<>();
            if (c.has("entries"))
            {
                for (final String raw : strings(c.get("entries")))
                {
                    held.add(GroupModerationRules.readEntry(bytes(raw), 0).entry);
                }
            }
            else
            {
                for (int index = 1; index <= c.get("held").getAsInt(); index++)
                {
                    held.add(GroupModerationRules.Entry.ban(fillKey(index), 1_766_361_600L - index));
                }
            }
            assertEquals(id, c.get("held").getAsInt(), held.size());
            final List<byte[]> packets = GroupModerationRules.answerPackets(held);
            final JsonArray expect = c.getAsJsonArray("expect");
            assertEquals(id, expect.size(), packets.size());
            final List<GroupModerationRules.Entry> sent = new ArrayList<>();
            for (int i = 0; i < packets.size(); i++)
            {
                final byte[] p = packets.get(i);
                final JsonObject shape = expect.get(i).getAsJsonObject();
                final GroupModerationRules.EntriesRead read = GroupModerationRules.readEntries(p);
                assertFalse(id, read.dropped());
                assertEquals(id + " #" + i, shape.get("n").getAsInt(), read.entries.size());
                assertEquals(id + " #" + i, shape.get("flags").getAsInt(), p[8] & 0xFF);
                for (final GroupModerationRules.EntryRead one : read.entries)
                {
                    sent.add(one.entry);
                }
                if (c.has("hex"))
                {
                    assertEquals(id + " #" + i, c.getAsJsonArray("hex").get(i).getAsString(), hex(p));
                }
            }
            final List<GroupModerationRules.Entry> sorted = new ArrayList<>(held);
            Collections.sort(sorted);
            assertEquals(id, sorted, sent);
        }
    }

    @Test
    public void asks_are_answered_within_their_rates_and_only_an_answered_ask_counts()
    {
        for (final JsonElement e : family("rate"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final GroupModerationRules.AnswerPace pace = new GroupModerationRules.AnswerPace(
                    flag(c, "communityFounder"));
            final List<Boolean> got = new ArrayList<>();
            for (final JsonElement a : c.getAsJsonArray("asks"))
            {
                final JsonArray ask = a.getAsJsonArray();
                got.add(pace.answer(role(text(c, "ourRole")), ask.get(0).getAsString(),
                                    ask.get(1).getAsLong() * 1000L, ask.get(2).getAsBoolean()));
            }
            final List<Boolean> expect = new ArrayList<>();
            for (final JsonElement one : c.getAsJsonArray("expect"))
            {
                expect.add(one.getAsBoolean());
            }
            assertEquals(id, expect, got);
        }
    }

    @Test
    public void a_manager_sends_a_banned_peer_its_ban_and_removes_it()
    {
        for (final JsonElement e : family("banJoin"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final GroupModerationRules.BanJoin out = GroupModerationRules.banJoin(role(text(c, "ourRole")),
                                                                                  flag(c, "banned"),
                                                                                  role(text(c, "peerRole")));
            final JsonElement expect = c.get("expect");
            if (expect.isJsonNull())
            {
                assertNull(id, out);
                continue;
            }
            assertNotNull(id, out);
            final JsonObject x = expect.getAsJsonObject();
            assertEquals(id, strings(x.get("send")), out.sends);
            final JsonObject remove = x.getAsJsonObject("remove");
            assertEquals(id, remove.get("after").getAsLong(), out.afterSeconds);
            assertEquals(id, remove.get("jitter").getAsLong(), out.jitterSeconds);
            assertEquals(id, out.afterSeconds * 1000L, out.removeDelayMs(-1L));
            assertEquals(id, (out.afterSeconds + out.jitterSeconds) * 1000L, out.removeDelayMs(99_000L));
        }
    }

    @Test
    public void our_device_removed_or_banned_leaves_and_stays_out()
    {
        for (final JsonElement e : family("self"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final GroupModerationRules.SelfOutcome out = GroupModerationRules.self(
                    flag(c, "ourKey"), "kick".equals(c.get("event").getAsString()), role(text(c, "senderRole")),
                    role(text(c, "ourRole")), flag(c, "deleted"));
            final JsonObject expect = c.getAsJsonObject("expect");
            assertEquals(id, expect.get("leave").getAsBoolean(), out.leave);
            assertEquals(id, text(expect, "line"), out.line);
            assertEquals(id, text(expect, "joinAgain"), out.joinAgain);
            final JsonElement byItself = expect.get("byItself");
            assertEquals(id, byItself.isJsonNull() ? null : byItself.getAsBoolean(), out.byItself);
        }
    }

    @Test
    public void the_sheet_its_boxes_and_what_continue_makes()
    {
        for (final JsonElement e : family("sheet"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final List<GroupModerationRules.SheetMessage> messages = new ArrayList<>();
            for (final JsonElement m : c.getAsJsonArray("messages"))
            {
                final JsonObject message = m.getAsJsonObject();
                if ("us".equals(message.get("author").getAsString()))
                {
                    messages.add(GroupModerationRules.SheetMessage.ours(flag(message, "named")));
                }
                else
                {
                    messages.add(new GroupModerationRules.SheetMessage(
                            message.get("author").getAsString(), role(text(message, "role")), flag(message, "listed"),
                            flag(message, "named"), flag(message, "private")));
                }
            }
            final GroupModerationRules.Sheet sheet = GroupModerationRules.sheet(flag(c, "connected"),
                                                                                role(text(c, "ourRole")), messages);
            final JsonElement expect = c.get("expect");
            if (expect.isJsonPrimitive())
            {
                assertEquals(id, "question", expect.getAsString());
                assertNull(id, sheet);
                continue;
            }
            final JsonObject x = expect.getAsJsonObject();
            assertNotNull(id, sheet);
            assertEquals(id, "several".equals(x.get("title").getAsString()), sheet.several);
            assertEquals(id, strings(x.get("boxes")), sheet.boxes);
            assertEquals(id, x.get("deletions").getAsInt(), sheet.deletions);
            assertEquals(id, x.get("own").getAsInt(), sheet.own);
            assertEquals(id, strings(x.get("authors")), sheet.authors);
        }
    }

    @Test
    public void the_member_menu_offers_ban_or_unban()
    {
        for (final JsonElement e : family("menu"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            assertEquals(id, text(c, "expect"),
                         GroupModerationRules.menu(flag(c, "self"), flag(c, "banned"), flag(c, "connected"),
                                                   flag(c, "keyKnown"), role(text(c, "ourRole")),
                                                   role(text(c, "targetRole"))));
        }
    }

    @Test
    public void the_row_banned_for_a_manager_while_one_is_banned()
    {
        for (final JsonElement e : family("banList"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonElement expect = c.get("expect");
            assertEquals(id, expect.isJsonNull() ? 0 : expect.getAsInt(),
                         GroupModerationRules.banListRow(role(text(c, "ourRole")), c.get("banned").getAsInt()));
        }
    }

    @Test
    public void the_ban_list_shows_the_newest_ban_first_and_of_one_second_the_smaller_key_first()
    {
        for (final JsonElement e : family("bans"))
        {
            final JsonObject c = e.getAsJsonObject();
            final List<String> keys = new ArrayList<>();
            for (final GroupModerationRules.Entry ban : store(c.get("held")).bans())
            {
                keys.add(ban.keyHex());
            }
            assertEquals(c.get("id").getAsString(), strings(c.get("expect")), keys);
        }
    }

    @Test
    public void the_founders_items_while_its_word_stands_and_was_checked()
    {
        for (final JsonElement e : family("word"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            assertEquals(id, text(c, "expect"),
                         GroupModerationRules.founderItem(c.get("admin").getAsInt() == 1,
                                                          "yes".equals(c.get("proof").getAsString()),
                                                          role(text(c, "ourRole")), flag(c, "self"),
                                                          flag(c, "listed"), role(text(c, "targetRole"))));
        }
    }

    /**
     * Rule 43 on the member's sheet and page (AirGroupMemberChoices.sheet): Ban, or Unban in its place, for each case
     * of the member menu, and neither where the case has none.
     */
    @Test
    public void the_members_sheet_offers_ban_or_unban_as_the_menu_cases_say()
    {
        for (final JsonElement e : family("menu"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final AirGroupMemberChoices.Member m = new AirGroupMemberChoices.Member();
            m.self = flag(c, "self");
            m.banned = flag(c, "banned");
            m.connected = flag(c, "connected");
            m.key = flag(c, "keyKnown");
            m.listed = flag(c, "listed");
            m.role = role(text(c, "targetRole"));
            m.selfRole = role(text(c, "ourRole"));
            final List<AirGroupMemberChoices.Choice> choices = AirGroupMemberChoices.sheet(m);
            final String expect = text(c, "expect");
            assertEquals(id, GroupModerationRules.ITEM_BAN.equals(expect),
                         choices.contains(AirGroupMemberChoices.Choice.BAN));
            assertEquals(id, GroupModerationRules.ITEM_UNBAN.equals(expect),
                         choices.contains(AirGroupMemberChoices.Choice.UNBAN));
        }
    }

    /**
     * Rule 52 on the member's sheet and page: Make moderator or Make member of the founder for each case of the word,
     * and neither where the case has none. The word stands once it is "you are my admin" and its contact said yes.
     */
    @Test
    public void the_members_sheet_offers_the_founders_items_as_the_word_cases_say()
    {
        for (final JsonElement e : family("word"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final AirGroupMemberChoices.Member m = new AirGroupMemberChoices.Member();
            m.founderWord = c.get("admin").getAsInt() == 1 && "yes".equals(c.get("proof").getAsString());
            m.connected = true;
            m.self = flag(c, "self");
            m.listed = flag(c, "listed");
            m.role = role(text(c, "targetRole"));
            m.selfRole = role(text(c, "ourRole"));
            final List<AirGroupMemberChoices.Choice> choices = AirGroupMemberChoices.sheet(m);
            final String expect = text(c, "expect");
            assertEquals(id, GroupModerationRules.ITEM_MAKE_MODERATOR.equals(expect),
                         choices.contains(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MODERATOR));
            assertEquals(id, GroupModerationRules.ITEM_MAKE_MEMBER.equals(expect),
                         choices.contains(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MEMBER));
        }
    }
}
