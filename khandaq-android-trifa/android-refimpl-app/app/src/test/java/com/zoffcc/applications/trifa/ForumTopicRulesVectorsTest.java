package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import androidx.annotation.Nullable;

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
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 to 12.4 and 12.8): ForumTopicRules against
 * tools/topics/topic_vectors.json, the vectors its reference writes: "blocks" read and written, "events" read and
 * written in the writer's language, "fileIds" read in a group and outside one, and "where" a message stands. The
 * constants are the vectors' own, and a text is read by its code points as the reference reads it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicRulesVectorsTest
{
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";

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

    private Context before;

    /** The words come as the name of their resource: the unit tests run without the app's resources. */
    @Before
    public void setUp()
    {
        before = MainActivity.context_s;
        final Context app = RuntimeEnvironment.getApplication();
        final Resources named = new Resources(app.getAssets(), app.getResources().getDisplayMetrics(),
                                              app.getResources().getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return "#" + id;
            }
        };
        MainActivity.context_s = new ContextWrapper(app)
        {
            @Override
            public Resources getResources()
            {
                return named;
            }
        };
    }

    @After
    public void tearDown()
    {
        MainActivity.context_s = before;
    }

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
        final StringBuilder out = new StringBuilder(raw.length * 2);
        for (final byte b : raw)
        {
            out.append(String.format(Locale.ROOT, "%02X", b & 0xFF));
        }
        return out.toString();
    }

    @Test
    public void the_constants_are_those_of_the_vectors()
    {
        assertEquals(constants.get("blockPrefix").getAsString(), ForumTopicRules.BLOCK_PREFIX);
        assertEquals(constants.get("eventPrefix").getAsString(), ForumTopicRules.EVENT_PREFIX);
        assertEquals(constants.get("titleMaxBytes").getAsInt(), ForumTopicRules.TITLE_MAX_BYTES);
        assertEquals(constants.get("iconMaxBytes").getAsInt(), ForumTopicRules.ICON_MAX_BYTES);
        assertEquals(constants.get("atMaxDigits").getAsInt(), ForumTopicRules.AT_MAX_DIGITS);
        final JsonArray ops = constants.getAsJsonArray("ops");
        assertEquals(4, ops.size());
        assertEquals(ForumTopicRules.OP_NEW, ops.get(0).getAsString());
        assertEquals(ForumTopicRules.OP_EDIT, ops.get(1).getAsString());
        assertEquals(ForumTopicRules.OP_CLOSE, ops.get(2).getAsString());
        assertEquals(ForumTopicRules.OP_OPEN, ops.get(3).getAsString());
        // The block of rule 1: 24 bytes of ASCII with its line feed.
        assertEquals(constants.get("blockBytes").getAsInt(),
                     ForumTopicRules.writeBlock("91afa260d5159acd", "").getBytes(StandardCharsets.UTF_8).length);
        assertEquals(constants.getAsJsonObject("tags").get("topic").getAsString(),
                     hex(new byte[]{0x4B, 0x51, 0x54, 0x01}));
    }

    @Test
    public void the_blocks_read_and_write_as_the_reference_does()
    {
        int seen = 0;
        for (final JsonElement one : family("blocks"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String text = c.get("text").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final ForumTopicRules.Block block = ForumTopicRules.readBlock(text);
            final String topic = stringOrNull(expect, "topic");
            assertEquals(id + ": the topic", topic, block.topic);
            if (topic != null)
            {
                assertNull(id, block.reason);
                assertEquals(id + ": the rest", expect.get("rest").getAsString(), block.rest);
                assertEquals(id, expect.get("rest").getAsString(), ForumTopicRules.withoutBlock(text));
            }
            else
            {
                assertEquals(id + ": why", expect.get("reason").getAsString(), block.reason);
                assertEquals(id + ": read whole", text, block.rest);
                assertEquals(id, text, ForumTopicRules.withoutBlock(text));
            }
            if (c.has("write"))
            {
                final JsonObject write = c.getAsJsonObject("write");
                assertEquals(id + ": written", text,
                             ForumTopicRules.writeBlock(write.get("topic").getAsString(),
                                                        write.get("words").getAsString()));
            }
            seen++;
        }
        assertEquals(family("blocks").size(), seen);
    }

    /** Rule 4: a text whose block does not read is read whole, by the rules of today. */
    @Test
    public void a_text_whose_block_does_not_read_is_read_as_today()
    {
        int seen = 0;
        for (final JsonElement one : family("blocks"))
        {
            final JsonObject c = one.getAsJsonObject();
            if (stringOrNull(c.getAsJsonObject("expect"), "topic") != null)
            {
                continue;
            }
            final String id = c.get("id").getAsString();
            final String text = c.get("text").getAsString();
            final MessageReplyHelper.ParsedMessage now = MessageReplyHelper.parse(text);
            final MessageReplyHelper.ParsedMessage today = MessageReplyHelper.parseAfterBlock(text);
            assertEquals(id, today.bodyText, now.bodyText);
            assertEquals(id, today.reply == null, now.reply == null);
            if (today.reply != null)
            {
                assertEquals(id, today.reply.sortTimestampMs, now.reply.sortTimestampMs);
                assertEquals(id, today.reply.previewText, now.reply.previewText);
            }
            seen++;
        }
        assertTrue(seen > 0);
    }

    /** What the reference counts in code points, a text counts so here: a digit of two UTF-16 units is one. */
    @Test
    public void a_block_is_read_by_its_code_points()
    {
        final String smile = "\uD83D\uDE42";
        final StringBuilder sixteen = new StringBuilder();
        for (int i = 0; i < 16; i++)
        {
            sixteen.append(smile);
        }
        assertEquals("hex", ForumTopicRules.readBlock("[KQ|t|" + sixteen + "]\nHi").reason);
        assertEquals("hex", ForumTopicRules.readBlock("[KQ|t|91afa260d5159ac" + smile + "]\nHi").reason);
        assertEquals("length", ForumTopicRules.readBlock("[KQ|t|91afa260d5159ac" + smile + "d]\nHi").reason);
        assertEquals("length", ForumTopicRules.readBlock("[KQ|t|").reason);
        assertEquals("prefix", ForumTopicRules.readBlock(null).reason);
        assertEquals("", ForumTopicRules.readBlock(null).rest);
        assertNull(ForumTopicRules.withoutBlock(null));
        assertFalse(ForumTopicRules.isTopicId("91AFA260D5159ACD"));
        assertFalse(ForumTopicRules.isTopicId("0000000000000000"));
        assertFalse(ForumTopicRules.isTopicId(ForumTopicRules.GENERAL));
        assertTrue(ForumTopicRules.isTopicId("91afa260d5159acd"));
    }

    private static String wireLanguage(final String language)
    {
        for (final JsonElement one : constants.getAsJsonArray("wireLanguages"))
        {
            if (one.getAsString().equals(language))
            {
                return language;
            }
        }
        return "en";
    }

    @Test
    public void the_events_read_and_write_as_the_reference_does()
    {
        int seen = 0;
        int written = 0;
        for (final JsonElement one : family("events"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String text = c.get("text").getAsString();
            final JsonObject expect = c.getAsJsonObject("expect");
            final ForumTopicRules.EventRead read = ForumTopicRules.readEvent(text);
            final JsonElement event = expect.get("event");
            if ((event == null) || event.isJsonNull())
            {
                assertNull(id + ": no event", read.event);
                assertEquals(id + ": why", expect.get("reason").getAsString(), read.reason);
                seen++;
                continue;
            }
            final JsonObject e = event.getAsJsonObject();
            assertNotNull(id + ": an event, not " + read.reason, read.event);
            assertNull(id, read.reason);
            assertEquals(id, e.get("topic").getAsString(), read.event.topic);
            assertEquals(id, e.get("op").getAsString(), read.event.op);
            // Up to 2^64 - 1: the number as the vectors write it.
            assertEquals(id, e.get("at").getAsString(), Long.toUnsignedString(read.event.at));
            assertEquals(id, e.get("icon").getAsString(), read.event.icon);
            final String titleHex = stringOrNull(e, "titleHex");
            if (titleHex == null)
            {
                assertNull(id, read.event.title);
            }
            else
            {
                assertEquals(id, titleHex, hex(read.event.title.getBytes(StandardCharsets.UTF_8)));
                assertEquals(id, e.get("title").getAsString(), read.event.title);
            }
            if (c.has("write"))
            {
                final JsonObject write = c.getAsJsonObject("write");
                final String op = write.get("op").getAsString();
                final String language = wireLanguage(write.get("language").getAsString());
                final String writeTitle = stringOrNull(write, "titleHex");
                final String held = stringOrNull(write, "heldTitleHex");
                assertEquals(id + ": written", text, ForumTopicRules.writeEvent(
                        write.get("topic").getAsString(), op, Long.parseUnsignedLong(write.get("at").getAsString()),
                        write.get("icon").getAsString(),
                        (writeTitle == null) ? null : new String(unhex(writeTitle), StandardCharsets.UTF_8),
                        constants.getAsJsonObject("sentences").getAsJsonObject(language).get(op).getAsString(),
                        constants.getAsJsonObject("unnamed").get(language).getAsString(),
                        (held == null) ? null : new String(unhex(held), StandardCharsets.UTF_8)));
                written++;
            }
            seen++;
        }
        assertEquals(family("events").size(), seen);
        assertTrue(written > 0);
    }

    /** An event is a text of its own: a block before it makes it a text of that topic, never an event. */
    @Test
    public void an_event_never_reads_behind_a_block_and_a_text_without_its_prefix_is_none()
    {
        assertEquals("prefix", ForumTopicRules.readEvent(null).reason);
        assertEquals("prefix", ForumTopicRules.readEvent("Hello").reason);
        assertEquals("prefix", ForumTopicRules.readEvent(
                ForumTopicRules.writeBlock("5e36ec6f20716a9c", "[KQ|tc|91afa260d5159acd|close|1798106400||]\nx"))
                .reason);
        // A title of 128 bytes is one; the strict reading of UTF-8 takes 4 bytes but nothing past U+10FFFF.
        assertTrue(ForumTopicRules.validUtf8(new byte[]{(byte) 0xF4, (byte) 0x8F, (byte) 0xBF, (byte) 0xBF}));
        assertFalse(ForumTopicRules.validUtf8(new byte[]{(byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80}));
        assertFalse(ForumTopicRules.validUtf8(new byte[]{(byte) 0xE2, (byte) 0x82}));
        assertFalse(ForumTopicRules.validUtf8(new byte[]{(byte) 0xC0, (byte) 0x80}));
        assertFalse(ForumTopicRules.validUtf8(new byte[]{(byte) 0xED, (byte) 0xA0, (byte) 0x80}));
        assertTrue(ForumTopicRules.validUtf8(new byte[]{(byte) 0xED, (byte) 0x9F, (byte) 0xBF}));
        // An icon with half of a pair of UTF-16 units goes out as no UTF-8.
        assertFalse(ForumTopicRules.iconOk("\uD83D"));
        assertTrue(ForumTopicRules.iconOk("\uD83D\uDCDA"));
    }

    @Test
    public void a_file_id_names_its_topic_in_a_group_and_nowhere_else()
    {
        for (final JsonElement one : family("fileIds"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final String hex = c.get("hex").getAsString();
            final boolean group = "group".equals(c.get("chat").getAsString());
            final String topic = stringOrNull(c.getAsJsonObject("expect"), "topic");
            assertEquals(id, topic, ForumTopicRules.fileTopic(hex, group));
            assertEquals(id + ": in small letters too", topic,
                         ForumTopicRules.fileTopic(hex.toLowerCase(Locale.ROOT), group));
            assertNull(id + ": outside a group", ForumTopicRules.fileTopic(hex, false));
        }
        assertNull(ForumTopicRules.fileTopic(null, true));
        assertNull(ForumTopicRules.fileTopic("4B51540191AFA260D5159ACD", true));
        assertNull(ForumTopicRules.fileTopic("not hex", true));
    }

    private static ForumTopicRules.Kind kindOf(final String kind)
    {
        switch (kind)
        {
            case "text":
                return ForumTopicRules.Kind.TEXT;
            case "file":
                return ForumTopicRules.Kind.FILE;
            case "caption":
                return ForumTopicRules.Kind.CAPTION;
            case "forwardLine":
                return ForumTopicRules.Kind.FORWARD_LINE;
            case "edit":
                return ForumTopicRules.Kind.EDIT;
            case "reaction":
                return ForumTopicRules.Kind.REACTION;
            case "deletion":
                return ForumTopicRules.Kind.DELETION;
            default:
                throw new AssertionError("a kind this test does not know: " + kind);
        }
    }

    @Test
    public void a_message_stands_where_the_reference_puts_it()
    {
        int seen = 0;
        for (final JsonElement one : family("where"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final Set<String> held = new HashSet<>();
            for (final JsonElement topic : c.getAsJsonArray("held"))
            {
                held.add(topic.getAsString());
            }
            final JsonObject m = c.getAsJsonObject("message");
            final ForumTopicRules.Message message = new ForumTopicRules.Message();
            message.kind = kindOf(m.get("kind").getAsString());
            message.text = stringOrNull(m, "text");
            message.fileId = stringOrNull(m, "fileId");
            message.isPrivate = m.has("private") && m.get("private").getAsBoolean();
            message.targetStandsIn = stringOrNull(m, "targetStandsIn");
            if (m.has("quoted"))
            {
                final JsonObject quoted = m.getAsJsonObject("quoted");
                message.quotedStandsIn = quoted.get("here").getAsBoolean() ? quoted.get("standsIn").getAsString()
                                                                           : null;
            }
            final JsonObject expect = c.getAsJsonObject("expect");
            final String standsIn = ForumTopicRules.standsIn(message);
            assertEquals(id, expect.get("standsIn").getAsString(), standsIn);
            final JsonElement isHeld = expect.get("held");
            if ((isHeld == null) || isHeld.isJsonNull())
            {
                assertFalse(id + ": General or none", ForumTopicRules.isTopicId(standsIn));
            }
            else
            {
                assertTrue(id, ForumTopicRules.isTopicId(standsIn));
                assertEquals(id + ": held", isHeld.getAsBoolean(), held.contains(standsIn));
            }
            seen++;
        }
        assertEquals(family("where").size(), seen);
    }
}
