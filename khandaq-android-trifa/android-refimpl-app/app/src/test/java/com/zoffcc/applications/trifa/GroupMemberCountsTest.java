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
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #105): the member counts of a group against the shared vectors of docs/MEMBERS.md, read from the
 * repository (tools/members/member_vectors.json), never from a copy. Every case: the header, the hint, the heading, the
 * note and both parts of the list in order.
 */
public class GroupMemberCountsTest
{
    private static final String VECTORS = "../../../tools/members/member_vectors.json";
    private static final String V2 = "../../../tools/groups/group_settings_v2_vectors.json";
    private static final long NOW = 1_764_604_800_000L;

    private static JsonObject doc;

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
        assertEquals("docs/MEMBERS.md", doc.get("rule").getAsString());
    }

    @Test
    public void a_member_is_recent_for_as_long_as_the_rule_says()
    {
        assertEquals(doc.get("recentMs").getAsLong(), GroupMemberCounts.RECENT_MS);
    }

    @Test
    public void every_case_of_the_rule()
    {
        final JsonArray cases = doc.getAsJsonArray("cases");
        assertTrue("cases: " + cases.size(), cases.size() >= 35);
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            check(c.get("name").getAsString(), counts(c), c.getAsJsonObject("expect"));
        }
    }

    /**
     * KHANDAQ (GRP-11, docs/MEMBERS.md v2): the 11 `members` cases of tools/groups/group_settings_v2_vectors.json: the
     * test clients among the members (isTestClient, by the contact the group exchange links), left out as a gone key
     * is, and what the header, the hint, the heading, the note and the list say then.
     */
    @Test
    public void the_test_clients_are_in_no_list_and_no_number() throws Exception
    {
        final File file = new File(V2);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonArray cases = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                                          .getAsJsonObject().getAsJsonObject("cases").getAsJsonArray("members");
        assertEquals(11, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final List<String> testClients = GroupMemberCounts.testClients(you(c), live(c), known(c),
                                                                           strings(c.getAsJsonArray("contacts")));
            assertEquals(name, strings(c.getAsJsonObject("expect").getAsJsonArray("testClients")), testClients);
            final List<String> gone = new ArrayList<>(strings(c.getAsJsonArray("gone")));
            gone.addAll(testClients);
            check(name, counts(c, gone), c.getAsJsonObject("expect"));
        }
    }

    private static void check(final String name, final GroupMemberCounts counts, final JsonObject expect)
    {
        final JsonObject header = expect.getAsJsonObject("header");
        assertEquals(name, header.get("kind").getAsString(), kind(counts.reach.header()));
        number(name, header, "members", counts.reach.total);
        number(name, header, "online", counts.reach.online);

        final JsonObject hint = expect.getAsJsonObject("hint");
        assertEquals(name, hint.get("kind").getAsString(), kind(counts.reach.hint()));
        number(name, hint, "online", counts.reach.online);
        number(name, hint, "of", counts.reach.recipients());

        final JsonObject heading = expect.getAsJsonObject("heading");
        assertEquals(name, heading.get("kind").getAsString(), kind(counts.reach.heading()));
        number(name, heading, "count", counts.members().size());

        final JsonObject note = expect.getAsJsonObject("note");
        assertEquals(name, note.get("kind").getAsString(), kind(counts.reach.note()));
        number(name, note, "online", counts.reach.online);
        number(name, note, "of", counts.reach.recipients());

        assertEquals(name, strings(expect.getAsJsonArray("current")), keys(counts.current));
        assertEquals(name, strings(expect.getAsJsonArray("old")), keys(counts.old));
        assertEquals(name, !counts.old.isEmpty(), counts.reach.hasOld);
    }

    @Test
    public void your_row_is_yours_and_says_you_are_online_only_while_the_group_is_connected()
    {
        for (final boolean connected : new boolean[]{true, false})
        {
            final GroupMemberCounts counts = GroupMemberCounts.of(
                    AirGroupModel.PRIVACY_PRIVATE, connected, NOW, member("01", "Me", true, NOW),
                    Collections.singletonList(member("02", "Ann", true, 0L)), none(), keysOf(), keysOf(), 2L);
            assertEquals(Arrays.asList(key("02"), key("01")), keys(counts.current));
            final AirGroupModel.Member you = counts.current.get(1);
            assertTrue(you.self);
            assertEquals(connected, you.online);
            assertEquals(0L, you.lastSeenMs);
            final AirGroupModel.Member ann = counts.current.get(0);
            assertFalse(ann.self);
            assertEquals(connected, ann.online);
        }
    }

    @Test
    public void the_list_takes_you_from_toxcores_list_once()
    {
        final GroupMemberCounts counts = GroupMemberCounts.of(
                AirGroupModel.PRIVACY_PRIVATE, true, NOW, member("01", "Me", true, 0L),
                Arrays.asList(member("01", "Me", true, 0L), member("02", "Ann", true, 0L)), none(), keysOf(), keysOf(),
                2L);
        assertEquals(2, counts.reach.total);
        assertEquals(1, counts.reach.online);
        assertEquals(Arrays.asList(key("02"), key("01")), keys(counts.current));
    }

    @Test
    public void a_live_member_keeps_the_later_of_its_two_dates()
    {
        final GroupMemberCounts counts = GroupMemberCounts.of(
                AirGroupModel.PRIVACY_PRIVATE, true, NOW, member("01", "Me", true, 0L),
                Arrays.asList(member("02", "Ann", false, NOW - 5L), member("03", "Bob", false, NOW - 900L)),
                Arrays.asList(member("02", "Ann", false, NOW - 700L), member("03", "Bob", false, NOW - 3L)), keysOf(),
                keysOf(), 3L);
        // Offline: the most recently seen first.
        assertEquals(Arrays.asList(key("01"), key("03"), key("02")), keys(counts.current));
        assertEquals(NOW - 3L, counts.current.get(1).lastSeenMs);
        assertEquals(NOW - 5L, counts.current.get(2).lastSeenMs);
    }

    @Test
    public void a_group_toxcore_does_not_have_counts_you_without_a_row_of_yours()
    {
        final List<AirGroupModel.Member> known = Arrays.asList(member("02", "Ann", false, NOW - 1_000L),
                                                               member("03", "Bob", false, 0L));
        final GroupMemberCounts counts = GroupMemberCounts.of(AirGroupModel.PRIVACY_PRIVATE, false, NOW, null, none(),
                                                              known, keysOf(), keysOf(key("01")), 0L);
        assertEquals(2, counts.reach.total);
        assertEquals(AirGroupModel.Reach.Header.MEMBERS_OFFLINE, counts.reach.header());
        assertEquals(Collections.singletonList(key("02")), keys(counts.current));
        assertEquals(Collections.singletonList(key("03")), keys(counts.old));
    }

    // ---- reading the vectors ----

    private static GroupMemberCounts counts(final JsonObject c)
    {
        return counts(c, strings(c.getAsJsonArray("gone")));
    }

    private static GroupMemberCounts counts(final JsonObject c, final List<String> gone)
    {
        final List<AirGroupModel.Member> live = live(c);
        return GroupMemberCounts.of(privacy(c.get("privacy").getAsString()), c.get("connected").getAsBoolean(),
                                    c.get("now").getAsLong(), you(c), live, known(c), gone,
                                    strings(c.getAsJsonArray("ownPrevious")),
                                    c.has("peerCount") ? c.get("peerCount").getAsLong() : 1L + live.size());
    }

    private static List<AirGroupModel.Member> live(final JsonObject c)
    {
        final List<AirGroupModel.Member> live = new ArrayList<>();
        for (final JsonElement element : c.getAsJsonArray("live"))
        {
            final JsonObject one = element.getAsJsonObject();
            live.add(new AirGroupModel.Member(one.get("key").getAsString(), one.get("name").getAsString(),
                                              role(one.get("role").getAsString()), one.get("online").getAsBoolean(), 0L,
                                              false));
        }
        return live;
    }

    private static List<AirGroupModel.Member> known(final JsonObject c)
    {
        final List<AirGroupModel.Member> known = new ArrayList<>();
        for (final JsonElement element : c.getAsJsonArray("known"))
        {
            final JsonObject one = element.getAsJsonObject();
            known.add(new AirGroupModel.Member(one.get("key").getAsString(), one.get("name").getAsString(),
                                               role(one.get("role").getAsString()), false,
                                               one.get("lastSeen").getAsLong(), false));
        }
        return known;
    }

    private static AirGroupModel.Member you(final JsonObject c)
    {
        final JsonObject self = c.getAsJsonObject("self");
        return new AirGroupModel.Member(self.get("key").getAsString(), self.get("name").getAsString(),
                                        role(self.get("role").getAsString()), true, 0L, true);
    }

    private static int privacy(final String word)
    {
        switch (word)
        {
            case "public":
                return AirGroupModel.PRIVACY_PUBLIC;
            case "private":
                return AirGroupModel.PRIVACY_PRIVATE;
            case "unknown":
                return AirGroupModel.PRIVACY_UNKNOWN;
            default:
                throw new AssertionError(word);
        }
    }

    private static int role(final String word)
    {
        switch (word)
        {
            case "founder":
                return AirGroupModel.ROLE_FOUNDER;
            case "moderator":
                return AirGroupModel.ROLE_MODERATOR;
            case "member":
                return AirGroupModel.ROLE_USER;
            case "observer":
                return AirGroupModel.ROLE_OBSERVER;
            case "unknown":
                return AirGroupModel.ROLE_UNKNOWN;
            default:
                throw new AssertionError(word);
        }
    }

    /** The kinds bear the names of the rule. */
    private static String kind(final Enum<?> kind)
    {
        return kind.name().toLowerCase(Locale.ROOT);
    }

    /** A number the rule gives for this kind; a kind without it says no number. */
    private static void number(final String name, final JsonObject expect, final String field, final int actual)
    {
        if (expect.has(field))
        {
            assertEquals(name + ": " + field, expect.get(field).getAsInt(), actual);
        }
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> strings = new ArrayList<>();
        for (final JsonElement element : array)
        {
            strings.add(element.getAsString());
        }
        return strings;
    }

    private static List<String> keys(final List<AirGroupModel.Member> members)
    {
        final List<String> keys = new ArrayList<>();
        for (final AirGroupModel.Member member : members)
        {
            keys.add(member.publicKey);
        }
        return keys;
    }

    private static List<String> keysOf(final String... keys)
    {
        return Arrays.asList(keys);
    }

    private static List<AirGroupModel.Member> none()
    {
        return Collections.emptyList();
    }

    private static AirGroupModel.Member member(final String twoHex, final String name, final boolean online,
                                               final long lastSeenMs)
    {
        return new AirGroupModel.Member(key(twoHex), name, AirGroupModel.ROLE_USER, online, lastSeenMs, false);
    }

    private static String key(final String twoHex)
    {
        final StringBuilder key = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            key.append(twoHex);
        }
        return key.toString();
    }
}
