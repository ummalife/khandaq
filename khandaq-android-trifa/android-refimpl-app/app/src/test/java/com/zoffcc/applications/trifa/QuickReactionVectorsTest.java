package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 8): every case of tools/quick-reaction/quick_reaction_vectors.json
 * through the app's own code: what a double tap puts (value), what the setting offers (choices), what a double tap
 * does through the rule the bar's pick goes through (toggle), which lines take it (takes, none left pending on
 * Android) and what a tap and a double tap do on each part of a message on a phone (targets). The cases are read from
 * the file the reference writes, never copied here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class QuickReactionVectorsTest
{
    private static final String VECTORS = "../../../tools/quick-reaction/quick_reaction_vectors.json";
    private static final String PERSON_KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String MEMBER_KEY = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0";
    private static final String GROUP_ID = "5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A";
    private static final String HASH = "77665544332211007766554433221100776655443322110077665544332211AA";

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors at " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    private static JsonArray cases(final String kind)
    {
        return vectors.getAsJsonObject("cases").getAsJsonArray(kind);
    }

    private static String text(final JsonObject object, final String name)
    {
        final JsonElement value = object.get(name);
        return ((value == null) || value.isJsonNull()) ? null : value.getAsString();
    }

    private static boolean flag(final JsonObject object, final String name)
    {
        final JsonElement value = object.get(name);
        return (value != null) && !value.isJsonNull() && value.getAsBoolean();
    }

    @Test
    public void the_file_is_the_contracts_and_its_numbers_are_the_apps()
    {
        assertEquals("docs/QUICK-REACTION.md", vectors.get("contract").getAsString());
        assertEquals(1, vectors.get("version").getAsInt());
        assertEquals(QuickReactionApi.constantOf("DEFAULT"), vectors.get("default").getAsString());
        assertEquals(QuickReactionApi.constantOf("OFF"), vectors.get("off").getAsString());
        assertEquals(HelperMessageReaction.MAX_EMOJI_BYTES, vectors.get("maxEmojiBytes").getAsInt());
        final List<String> quick = new ArrayList<>();
        for (final JsonElement one : vectors.getAsJsonArray("quickReactions"))
        {
            quick.add(one.getAsString());
        }
        assertEquals(KhandaqEmojiRules.quickReactions(false), quick);
        assertEquals(89, cases("value").size() + cases("choices").size() + cases("toggle").size()
                         + cases("takes").size() + cases("targets").size());
    }

    @Test
    public void every_value_case_puts_what_the_reference_puts()
    {
        for (final JsonElement one : cases("value"))
        {
            final JsonObject c = one.getAsJsonObject();
            assertEquals(text(c, "name"), text(c, "puts"),
                         QuickReactionApi.value(text(c, "kept"), flag(c, "hideLiving")));
        }
    }

    @Test
    public void every_choices_case_is_the_bar_then_the_full_list_then_off()
    {
        for (final JsonElement one : cases("choices"))
        {
            final JsonObject c = one.getAsJsonObject();
            final List<String> expected = new ArrayList<>();
            for (final JsonElement choice : c.getAsJsonArray("choices"))
            {
                expected.add(choice.getAsString());
            }
            assertEquals(text(c, "name"), expected, QuickReactionApi.choices(flag(c, "hideLiving")));
        }
    }

    /** The reactions of a message as the app keeps them: each emoji with as many actors as it counts, ours among them. */
    private static String reactionsOf(final JsonObject counts, final String own) throws Exception
    {
        final JSONArray out = new JSONArray();
        int other = 0;
        for (final Map.Entry<String, JsonElement> entry : counts.entrySet())
        {
            final JSONArray actors = new JSONArray();
            int count = entry.getValue().getAsInt();
            if (entry.getKey().equals(own))
            {
                actors.put(HelperMessageReaction.OWN_MARKER);
                count--;
            }
            for (int i = 0; i < count; i++)
            {
                actors.put(String.format("%064X", ++other));
            }
            out.put(new JSONObject().put("e", entry.getKey()).put("p", actors));
        }
        return (out.length() == 0) ? null : out.toString();
    }

    private static Map<String, Integer> countsOf(final String reactions) throws Exception
    {
        final Map<String, Integer> counts = new HashMap<>();
        if (reactions == null)
        {
            return counts;
        }
        final JSONArray all = new JSONArray(reactions);
        for (int i = 0; i < all.length(); i++)
        {
            final JSONObject entry = all.getJSONObject(i);
            if (entry.has("e"))
            {
                counts.put(entry.getString("e"), entry.getJSONArray("p").length());
            }
        }
        return counts;
    }

    @Test
    public void every_toggle_case_goes_through_the_rule_of_the_bar() throws Exception
    {
        for (final JsonElement one : cases("toggle"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String name = text(c, "name");
            final String own = text(c, "own");
            final String before = reactionsOf(c.getAsJsonObject("reactions"), own);
            assertEquals(name + ": ours before", own,
                         HelperMessageReaction.actorEmoji(before, HelperMessageReaction.OWN_MARKER));
            final String after = QuickReactionApi.toggledOwn(before, text(c, "picked"));
            assertEquals(name + ": ours after", text(c, "ownAfter"),
                         HelperMessageReaction.actorEmoji(after, HelperMessageReaction.OWN_MARKER));
            final Map<String, Integer> expected = new HashMap<>();
            for (final Map.Entry<String, JsonElement> entry : c.getAsJsonObject("reactionsAfter").entrySet())
            {
                expected.put(entry.getKey(), entry.getValue().getAsInt());
            }
            assertEquals(name + ": the reactions after", expected, countsOf(after));
            assertEquals(name + ": felt", flag(c, "changed"), QuickReactionApi.changes(before, text(c, "picked")));
        }
    }

    private static Message direct(final JsonObject facts)
    {
        final Message m = new Message();
        m.id = 41;
        m.message_id = 7;
        m.resend_count = 0;
        m.direction = flag(facts, "ours") ? 1 : 0;
        m.tox_friendpubkey = "saved".equals(text(facts, "chat")) ? FavoritesChatHelper.CHAT_ID : PERSON_KEY;
        final boolean file = "file".equals(text(facts, "kind"));
        m.TRIFA_MESSAGE_TYPE = file ? TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
                                    : TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        if ("call".equals(text(facts, "line")))
        {
            // A call line of this phone, which has an id of its own here to show that the line decides.
            m.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
            m.message_id = -1;
            m.msg_idv3_hash = HASH;
        }
        else if (flag(facts, "hasId"))
        {
            if (file)
            {
                m.ft_id_anchor_hex = HASH;
            }
            else
            {
                m.msg_idv3_hash = HASH;
            }
        }
        return m;
    }

    private static GroupMessage group(final JsonObject facts)
    {
        final GroupMessage gm = new GroupMessage();
        gm.id = 42;
        gm.group_identifier = GROUP_ID;
        gm.direction = flag(facts, "ours") ? 1 : 0;
        gm.private_message = flag(facts, "groupPrivate") ? 1 : 0;
        gm.TRIFA_MESSAGE_TYPE = "file".equals(text(facts, "kind")) ? TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
                                                                   : TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        final boolean service = "service".equals(text(facts, "line"));
        // A service line is nobody's: its author is the group itself. It has an id here to show that the line decides.
        gm.tox_group_peer_pubkey = service ? TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY : MEMBER_KEY;
        gm.message_id_tox = (service || flag(facts, "hasId")) ? "0A1B2C3D" : HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        return gm;
    }

    @Test
    public void every_takes_case_goes_through_the_one_rule_of_the_lines()
    {
        final Set<String> pending = new HashSet<>();
        for (final JsonElement name : vectors.getAsJsonObject("pending").getAsJsonArray("android"))
        {
            pending.add(name.getAsString());
        }
        assertTrue("Android follows every case of takes (D10)", pending.isEmpty());
        int run = 0;
        for (final JsonElement one : cases("takes"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String name = text(c, "name");
            if (c.has("only") && !c.getAsJsonArray("only").toString().contains("\"android\""))
            {
                continue;
            }
            final JsonObject facts = c.getAsJsonObject("facts");
            final String chat = text(facts, "chat");
            final boolean choosing = flag(facts, "choosing");
            final boolean takes;
            if ("group".equals(chat))
            {
                final String role = text(facts, "role");
                takes = QuickReactionApi.takes(group(facts), (role == null) || "member".equals(role), choosing);
            }
            else
            {
                assertTrue(name, "person".equals(chat) || "saved".equals(chat));
                final Message m = direct(facts);
                takes = QuickReactionApi.takes(m, FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey), choosing);
            }
            assertEquals(name, c.get("reacts").getAsBoolean(), takes);
            run++;
        }
        assertEquals("every case but the private chat with a member, which Android has not", 19, run);
    }

    @Test
    public void every_target_case_of_a_phone_is_what_its_part_does()
    {
        final Set<String> parts = new HashSet<>();
        for (final JsonElement part : vectors.getAsJsonArray("parts"))
        {
            parts.add(part.getAsString());
            assertNotNull(part.getAsString(), QuickReactionApi.part(part.getAsString()));
        }
        int phone = 0;
        for (final JsonElement one : cases("targets"))
        {
            final JsonObject c = one.getAsJsonObject();
            if (!"phone".equals(text(c, "device")))
            {
                continue;
            }
            final String name = text(c, "name");
            final String part = text(c, "part");
            assertTrue(name, parts.contains(part));
            assertEquals(name + ": reacts", flag(c, "reacts"), QuickReactionApi.reacts(part, flag(c, "active")));
            assertEquals(name + ": waits", flag(c, "waits"), QuickReactionApi.waits(part, flag(c, "active")));
            phone++;
        }
        assertEquals(17, phone);
        // Nothing waits where nothing reacts.
        for (final String part : parts)
        {
            assertFalse(part, QuickReactionApi.waits(part, false));
            assertFalse(part, QuickReactionApi.reacts(part, false));
        }
    }
}
