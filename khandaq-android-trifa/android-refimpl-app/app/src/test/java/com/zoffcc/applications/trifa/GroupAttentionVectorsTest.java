package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;

import org.json.JSONArray;
import org.json.JSONObject;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity GRP-08 and GRP-09): every case of tools/groups/attention_vectors.json (docs/DESIGN-group-mentions-
 * hidden.md), read from the repository, never from a copy: "arrival" through GroupAttention.arrival, "log" through the
 * filters of GroupHiddenMembers with the list kept in a test store, "preview" and "sender" through the push preview's
 * parts, "wakes" through GroupMessageWakes with the hidden members joined to the muted ones as PushPreviewPeers joins
 * them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupAttentionVectorsTest
{
    private static final String VECTORS = "../../../tools/groups/attention_vectors.json";
    private static final String GROUP = repeat("4d", 32);
    private static JsonObject cases;

    /** The list of the test, kept in memory as the globals table would keep it. */
    private final String[] stored = new String[1];

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                                                                 StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("docs/DESIGN-group-mentions-hidden.md", doc.get("rule").getAsString());
        cases = doc.getAsJsonObject("cases");
    }

    @Before
    public void store()
    {
        stored[0] = null;
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return stored[0];
            }

            @Override
            public void write(final String value)
            {
                stored[0] = value;
            }
        });
    }

    @After
    public void back()
    {
        GroupHiddenMembers.useStoreForTest(null);
    }

    // ---- arrival ----

    @Test
    public void every_arrival_comes_to_what_the_reference_says()
    {
        int n = 0;
        for (final JsonElement element : cases.getAsJsonArray("arrival"))
        {
            final JsonObject c = element.getAsJsonObject();
            final JsonObject e = c.getAsJsonObject("event");
            final GroupAttention.Arrival got = GroupAttention.arrival(
                    kind(e.get("kind").getAsString()), flag(e, "mentionsUs", false), flag(e, "mentionsOnly", false),
                    flag(e, "notifications", true), mute(e.has("muted") ? e.get("muted").getAsString() : "no"),
                    flag(e, "community", false), flag(e, "hidden", false), flag(e, "onScreen", false));
            final JsonObject x = c.getAsJsonObject("expect");
            final String name = c.get("name").getAsString();
            assertEquals(name, x.get("stored").getAsBoolean(), got.stored);
            assertEquals(name, x.get("shown").getAsBoolean(), got.shown);
            assertEquals(name, x.get("unread").getAsBoolean(), got.unread);
            assertEquals(name, x.get("mentionMark").getAsBoolean(), got.mentionMark);
            assertEquals(name, alert(x.get("alert").getAsString()), got.alert);
            assertEquals(name, x.get("badge").getAsBoolean(), got.badge);
            assertEquals(name, x.has("byItself") ? x.get("byItself").getAsBoolean() : null, got.byItself);
            n++;
        }
        assertEquals(23, n);
    }

    // ---- log ----

    @Test
    public void every_log_shows_what_the_reference_says_after_each_step() throws Exception
    {
        int steps = 0;
        for (final JsonElement element : cases.getAsJsonArray("log"))
        {
            store();
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final List<GroupMessage> messages = new ArrayList<>();
            final Map<GroupMessage, Boolean> mentions = new HashMap<>();
            for (final JsonElement m : c.getAsJsonArray("messages"))
            {
                messages.add(message(m.getAsJsonObject(), false, mentions));
            }
            if (c.has("reactions"))
            {
                for (final JsonElement r : c.getAsJsonArray("reactions"))
                {
                    react(messages, r.getAsJsonArray().get(0).getAsString(), r.getAsJsonArray().get(1).getAsString(),
                          r.getAsJsonArray().get(2).getAsString());
                }
            }
            if (c.has("hidden"))
            {
                for (final JsonElement key : c.getAsJsonArray("hidden"))
                {
                    assertTrue(GroupHiddenMembers.setHidden(GROUP, key(key.getAsString()), true));
                }
            }
            for (final JsonElement s : c.getAsJsonArray("steps"))
            {
                final JsonObject step = s.getAsJsonObject();
                final String what = step.get("do").getAsString();
                switch (what)
                {
                    case "hide":
                        assertTrue(name, GroupHiddenMembers.setHidden(GROUP, key(step.get("key").getAsString()), true));
                        // As GroupHiddenMembers.afterChange marks them in the database.
                        for (final GroupMessage m : GroupHiddenMembers.readOnHide(unread(messages),
                                                                                  key(step.get("key").getAsString())))
                        {
                            m.is_new = false;
                        }
                        break;
                    case "show":
                        assertTrue(name,
                                   GroupHiddenMembers.setHidden(GROUP, key(step.get("key").getAsString()), false));
                        break;
                    case "arrive":
                        messages.add(message(step.getAsJsonObject("message"), true, mentions));
                        break;
                    case "react":
                        react(messages, step.get("on").getAsString(), step.get("by").getAsString(),
                              step.get("emoji").getAsString());
                        break;
                    case "delete":
                        messages.removeIf(m -> idOf(m).equals(step.get("id").getAsString()));
                        break;
                    default:
                        throw new AssertionError("unknown step " + what);
                }
                assertEquals(name + ", " + what, view(step.getAsJsonObject("then")), view(messages, mentions));
                steps++;
            }
        }
        assertEquals(13, steps);
    }

    // ---- preview, sender, wakes ----

    @Test
    public void every_preview_alerts_as_the_reference_says()
    {
        int n = 0;
        for (final JsonElement element : cases.getAsJsonArray("preview"))
        {
            final JsonObject c = element.getAsJsonObject();
            final JsonObject p = c.getAsJsonObject("preview");
            // A muted chat is held back before (PushPreviewReceiver.present, Outcome.MUTED).
            final boolean alerts = !flag(p, "muted", false)
                                   && GroupAttention.previewAlerts(p.get("kind").getAsString(),
                                                                   p.has("m") ? p.get("m").getAsInt() : null,
                                                                   flag(p, "mentionsOnly", false));
            assertEquals(c.get("name").getAsString(), c.get("alerts").getAsBoolean(), alerts);
            n++;
        }
        assertEquals(15, n);
    }

    @Test
    public void every_sender_sets_m_as_the_reference_says()
    {
        int n = 0;
        for (final JsonElement element : cases.getAsJsonArray("sender"))
        {
            final JsonObject c = element.getAsJsonObject();
            final List<String> block = new ArrayList<>();
            for (final JsonElement key : c.getAsJsonArray("block"))
            {
                block.add(key.getAsString());
            }
            final boolean m = GroupAttention.senderMentions("text".equals(c.get("kind").getAsString()), block,
                                                            c.get("member").getAsString());
            assertEquals(c.get("name").getAsString(), !c.get("m").isJsonNull(), m);
            n++;
        }
        assertEquals(5, n);
    }

    @Test
    public void every_wake_set_lists_what_the_reference_says()
    {
        for (final JsonElement element : cases.getAsJsonArray("wakes"))
        {
            final JsonObject c = element.getAsJsonObject();
            final List<String> names = new ArrayList<>();
            final Map<String, String> chatOf = new HashMap<>();
            final Set<String> presence = new HashSet<>();
            final Map<String, Set<String>> muted = new HashMap<>();
            final List<GroupHiddenMembers.Entry> hidden = new ArrayList<>();
            final Set<String> mutedGroups = new HashSet<>();
            int i = 0;
            for (final JsonElement g : c.getAsJsonArray("groups"))
            {
                final JsonObject group = g.getAsJsonObject();
                final String name = group.get("chat").getAsString();
                final String chat = repeat(String.format(Locale.ROOT, "%02x", 0x10 + i), 32);
                final String friendsMember = repeat(String.format(Locale.ROOT, "%02X", 0x80 + i), 32);
                i++;
                names.add(name);
                chatOf.put(name, chat);
                presence.add(PushPreviewCrypto.hex(PushPreviewCrypto.presenceHash(
                        PushPreviewCryptoTest.bytes(chat, 32), PushPreviewCryptoTest.bytes(friendsMember, 32))));
                if (flag(group, "friendMemberMuted", false))
                {
                    muted.computeIfAbsent(chat, k -> new HashSet<>()).add(friendsMember);
                }
                if (flag(group, "friendMemberHidden", false))
                {
                    hidden.add(new GroupHiddenMembers.Entry(chat, friendsMember));
                }
                if (flag(group, "muted", false))
                {
                    mutedGroups.add(chat);
                }
            }
            GroupMessageWakes.addHiddenMembers(muted, hidden);
            final String own = repeat("0A", 32);
            final List<GroupMessageWakes.OwnGroup> groups = new ArrayList<>();
            final Map<String, String> nameOfHash = new HashMap<>();
            for (final String name : names)
            {
                final String chat = chatOf.get(name);
                groups.add(new GroupMessageWakes.OwnGroup(chat, own, mutedGroups.contains(chat), muted.get(chat)));
                nameOfHash.put(PushPreviewCrypto.hex(PushPreviewCrypto.presenceHash(
                        PushPreviewCryptoTest.bytes(chat, 32), PushPreviewCryptoTest.bytes(own, 32))), name);
            }
            final List<String> listed = new ArrayList<>();
            for (final byte[] hash : GroupMessageWakes.wakeSet(groups, presence))
            {
                listed.add(nameOfHash.get(PushPreviewCrypto.hex(hash)));
            }
            final List<String> expected = new ArrayList<>();
            for (final JsonElement name : c.getAsJsonArray("listed"))
            {
                expected.add(name.getAsString());
            }
            assertEquals(c.get("name").getAsString(), expected, listed);
        }
    }

    // ---- helpers ----

    private static GroupMessage message(final JsonObject m, final boolean arriving,
                                        final Map<GroupMessage, Boolean> mentions)
    {
        final GroupMessage row = new GroupMessage();
        final String author = m.get("author").getAsString();
        row.id = Long.parseLong(m.get("id").getAsString().substring(1));
        row.group_identifier = GROUP;
        row.direction = "K_ME".equals(author) ? 1 : 0;
        row.tox_group_peer_pubkey = key(author);
        row.is_new = m.has("unread") ? m.get("unread").getAsBoolean() : arriving;
        if (arriving && GroupHiddenMembers.hides(row))
        {
            // As HelperGroup.insert_into_group_message_db keeps it.
            row.is_new = false;
        }
        mentions.put(row, flag(m, "mentionsUs", false));
        return row;
    }

    private static void react(final List<GroupMessage> messages, final String on, final String by, final String emoji)
    {
        for (final GroupMessage m : messages)
        {
            if (idOf(m).equals(on))
            {
                m.reactions = HelperMessageReaction.applyActor(m.reactions, key(by), emoji, true);
            }
        }
    }

    private static List<GroupMessage> unread(final List<GroupMessage> messages)
    {
        final List<GroupMessage> unread = new ArrayList<>();
        for (final GroupMessage m : messages)
        {
            if (m.is_new && (m.direction == 0))
            {
                unread.add(m);
            }
        }
        return unread;
    }

    /** What the log and the row show, in the reference's words. */
    private static String view(final List<GroupMessage> messages, final Map<GroupMessage, Boolean> mentions)
            throws Exception
    {
        final List<GroupMessage> shown = GroupHiddenMembers.shown(messages, GroupHiddenMembers.keysIn(GROUP));
        final List<String> ids = new ArrayList<>();
        final Set<String> reactions = new TreeSet<>();
        int unread = 0;
        final List<String> marks = new ArrayList<>();
        for (final GroupMessage m : shown)
        {
            ids.add(idOf(m));
            if (m.is_new)
            {
                unread++;
                if (Boolean.TRUE.equals(mentions.get(m)))
                {
                    marks.add(idOf(m));
                }
            }
            final String json = GroupHiddenMembers.shownReactions(m);
            if (json != null)
            {
                final JSONArray entries = new JSONArray(json);
                for (int i = 0; i < entries.length(); i++)
                {
                    final JSONObject entry = entries.optJSONObject(i);
                    if ((entry == null) || !entry.has("e"))
                    {
                        continue;
                    }
                    final JSONArray actors = entry.getJSONArray("p");
                    for (int j = 0; j < actors.length(); j++)
                    {
                        reactions.add(idOf(m) + "|" + actors.getString(j) + "|" + entry.getString("e"));
                    }
                }
            }
        }
        return "shown=" + ids + " reactions=" + reactions + " unread=" + unread + " mentions=" + marks + " last="
               + (ids.isEmpty() ? null : ids.get(ids.size() - 1));
    }

    private static String view(final JsonObject then)
    {
        final List<String> ids = strings(then.getAsJsonArray("shown"));
        final Set<String> reactions = new TreeSet<>();
        for (final JsonElement r : then.getAsJsonArray("reactions"))
        {
            final JsonArray a = r.getAsJsonArray();
            reactions.add(a.get(0).getAsString() + "|" + key(a.get(1).getAsString()) + "|" + a.get(2).getAsString());
        }
        return "shown=" + ids + " reactions=" + reactions + " unread=" + then.get("unread").getAsInt() + " mentions="
               + strings(then.getAsJsonArray("mentions")) + " last="
               + (then.get("lastLine").isJsonNull() ? null : then.get("lastLine").getAsString());
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : array)
        {
            out.add(e.getAsString());
        }
        return out;
    }

    private static String idOf(final GroupMessage m)
    {
        return "m" + m.id;
    }

    /** A symbolic key of the vectors as a member key: K_B, K_C and our own K_ME. */
    private static String key(final String symbol)
    {
        switch (symbol)
        {
            case "K_B":
                return repeat("B2", 32);
            case "K_C":
                return repeat("C3", 32);
            case "K_ME":
                return repeat("E1", 32);
            default:
                throw new AssertionError("unknown key " + symbol);
        }
    }

    private static boolean flag(final JsonObject o, final String name, final boolean fallback)
    {
        return o.has(name) ? o.get(name).getAsBoolean() : fallback;
    }

    private static GroupAttention.Kind kind(final String name)
    {
        switch (name)
        {
            case "text":
                return GroupAttention.Kind.TEXT;
            case "file":
                return GroupAttention.Kind.FILE;
            case "private":
                return GroupAttention.Kind.PRIVATE;
            case "reactionToOurs":
                return GroupAttention.Kind.REACTION_TO_OURS;
            default:
                throw new AssertionError("unknown kind " + name);
        }
    }

    private static GroupAttention.Mute mute(final String name)
    {
        return GroupAttention.Mute.valueOf(name.toUpperCase(Locale.ROOT));
    }

    private static GroupAttention.Alert alert(final String name)
    {
        switch (name)
        {
            case "notification":
                return GroupAttention.Alert.NOTIFICATION;
            case "messageIn":
                return GroupAttention.Alert.MESSAGE_IN;
            default:
                return GroupAttention.Alert.NONE;
        }
    }

    private static String repeat(final String part, final int times)
    {
        return String.join("", Collections.nCopies(times, part));
    }
}
