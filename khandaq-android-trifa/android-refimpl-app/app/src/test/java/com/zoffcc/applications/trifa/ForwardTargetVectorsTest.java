package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #122): a forward to several chats at once against the cases every client shares
 * (tools/forward-targets/forward_target_vectors.json, docs/DESIGN-forward-multi.md sections 4 to 6): the rows of the
 * picker, the taps, what goes to each chat, and what the person is told. Every case goes through AirForwardTargets.
 */
public class ForwardTargetVectorsTest
{
    private static final String VECTORS = "../../../tools/forward-targets/forward_target_vectors.json";

    private static JsonObject vectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors at " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    @Test
    public void the_cap_is_the_one_of_the_rule() throws Exception
    {
        assertEquals(vectors().get("maxChats").getAsInt(), AirForwardTargets.MAX_CHATS);
    }

    @Test
    public void every_row_case() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("rows");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final String letter = one.get("letter").getAsString();
            final List<AirForwardTargets.Chat> chats = chats(one.getAsJsonArray("chats"));
            final String privateOf = text(one, "privateOf");
            final List<String> rows = new ArrayList<>();
            for (final AirForwardTargets.Chat chat : AirForwardTargets.rows(chats, privateOf, text(one, "query")))
            {
                rows.add(chat.id + (chat.dimmed() ? " dimmed" : ""));
            }
            final JsonObject expect = one.getAsJsonObject("expect");
            final List<String> expected = new ArrayList<>();
            for (final JsonElement row : expect.getAsJsonArray("rows"))
            {
                expected.add(row.getAsJsonObject().get("id").getAsString()
                             + (row.getAsJsonObject().get("dimmed").getAsBoolean() ? " dimmed" : ""));
            }
            assertEquals(letter, expected, rows);
            assertEquals(letter, strings(expect.getAsJsonArray("chosen")),
                         AirForwardTargets.marked(strings(one.getAsJsonArray("chosen")), chats, privateOf));
        }
    }

    @Test
    public void every_choose_case() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("choose");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final String letter = one.get("letter").getAsString();
            final Map<String, AirForwardTargets.Chat> byId = new HashMap<>();
            for (final AirForwardTargets.Chat chat : chats(one.getAsJsonArray("chats")))
            {
                byId.put(chat.id, chat);
            }
            final List<String> chosen = new ArrayList<>();
            for (final JsonElement step : one.getAsJsonArray("expect"))
            {
                final JsonObject expect = step.getAsJsonObject();
                final String tap = expect.get("tap").getAsString();
                final AirForwardTargets.Tap said = AirForwardTargets.tap(chosen, byId.get(tap));
                assertEquals(letter + " " + tap, expect.get("said").getAsString(), said.name().toLowerCase(Locale.ROOT));
                assertEquals(letter + " " + tap, strings(expect.getAsJsonArray("chosen")), chosen);
            }
        }
    }

    @Test
    public void every_plan_case() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("plan");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final String letter = one.get("letter").getAsString();
            final List<AirForwardTargets.Chat> chosen = new ArrayList<>();
            for (final JsonElement chat : one.getAsJsonArray("chosen"))
            {
                final JsonObject c = chat.getAsJsonObject();
                chosen.add(new AirForwardTargets.Chat(c.get("id").getAsString(), kind(c.get("kind").getAsString()),
                                                      c.get("id").getAsString(), false, -1, 0L, "",
                                                      AirForwardTargets.Gone.NONE, null));
            }
            final List<String> messageIds = new ArrayList<>();
            final List<AirForwardTargets.Fact> messages = new ArrayList<>();
            for (final JsonElement message : one.getAsJsonArray("messages"))
            {
                final JsonObject m = message.getAsJsonObject();
                messageIds.add(m.get("id").getAsString());
                messages.add(new AirForwardTargets.Fact(
                        AirForwardTargets.Fact.Kind.valueOf(m.get("kind").getAsString().toUpperCase(Locale.ROOT)),
                        m.get("gone").getAsBoolean()));
            }
            final AirForwardTargets.Plan plan = AirForwardTargets.plan(chosen, messages, text(one, "comment"));

            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(letter, expect.get("deleted").getAsInt(), plan.deleted);
            final List<String> expected = new ArrayList<>();
            for (final JsonElement chat : expect.getAsJsonArray("chats"))
            {
                final JsonObject c = chat.getAsJsonObject();
                for (final JsonElement send : c.getAsJsonArray("sends"))
                {
                    expected.add(c.get("id").getAsString() + " " + expectedSend(send.getAsJsonObject()));
                }
            }
            final List<String> said = new ArrayList<>();
            for (final AirForwardTargets.ChatPlan chat : plan.chats)
            {
                for (final AirForwardTargets.Send send : chat.sends)
                {
                    said.add(chat.id + " " + saidSend(send, messageIds));
                }
            }
            assertEquals(letter, expected, said);
        }
    }

    @Test
    public void every_result_case() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("result");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final String letter = one.get("letter").getAsString();
            final List<AirForwardTargets.Outcome> outcomes = new ArrayList<>();
            for (final JsonElement outcome : one.getAsJsonArray("outcomes"))
            {
                final JsonObject o = outcome.getAsJsonObject();
                outcomes.add(new AirForwardTargets.Outcome(o.get("id").getAsString(), o.get("title").getAsString(),
                                                           o.get("went").getAsBoolean(),
                                                           o.get("refusal").getAsString()));
            }
            final AirForwardTargets.Result result = AirForwardTargets.result(outcomes, one.get("deleted").getAsInt());
            final JsonObject expect = one.getAsJsonObject("expect");
            assertEquals(letter, text(expect, "open"), result.open);
            assertEquals(letter, expect.get("held").getAsBoolean(), result.held);
            assertEquals(letter, expect.get("sound").getAsBoolean(), result.sound);
            final List<AirForwardTargets.ToastLine> expected = new ArrayList<>();
            for (final JsonElement line : expect.getAsJsonArray("lines"))
            {
                final JsonArray l = line.getAsJsonArray();
                switch (l.get(0).getAsString())
                {
                    case "forwarded":
                        expected.add(new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.FORWARDED,
                                                                     l.get(1).getAsInt(), "", ""));
                        break;
                    case "notSent":
                        expected.add(new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.NOT_SENT, 0,
                                                                     l.get(1).getAsString(), l.get(2).getAsString()));
                        break;
                    case "deleted":
                        expected.add(new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.DELETED, 0, "",
                                                                     ""));
                        break;
                    default:
                        throw new AssertionError(letter + ": a line of no kind " + l);
                }
            }
            assertEquals(letter, expected, result.lines);
        }
    }

    // ---- reading the cases ----

    private static List<AirForwardTargets.Chat> chats(final JsonArray array)
    {
        final List<AirForwardTargets.Chat> chats = new ArrayList<>();
        for (final JsonElement element : array)
        {
            final JsonObject c = element.getAsJsonObject();
            final String gone = text(c, "gone");
            chats.add(new AirForwardTargets.Chat(c.get("id").getAsString(), kind(c.get("kind").getAsString()),
                                                 c.get("title").getAsString(), c.get("pinned").getAsBoolean(),
                                                 c.get("pinIndex").getAsInt(), c.get("latestMs").getAsLong(),
                                                 c.get("refusal").getAsString(),
                                                 (gone == null) ? AirForwardTargets.Gone.NONE
                                                                : AirForwardTargets.Gone.valueOf(
                                                                        gone.toUpperCase(Locale.ROOT)),
                                                 null));
        }
        return chats;
    }

    private static AirForwardTargets.Kind kind(final String kind)
    {
        return AirForwardTargets.Kind.valueOf(kind.toUpperCase(Locale.ROOT));
    }

    private static String expectedSend(final JsonObject send)
    {
        switch (send.get("send").getAsString())
        {
            case "comment":
                return "comment " + send.get("words").getAsString();
            case "text":
                return "text " + send.get("message").getAsString() + " " + send.get("header").getAsString();
            default:
                return send.get("send").getAsString() + " " + send.get("message").getAsString();
        }
    }

    private static String saidSend(final AirForwardTargets.Send send, final List<String> messageIds)
    {
        switch (send.kind)
        {
            case COMMENT:
                return "comment " + send.words;
            case TEXT:
                return "text " + messageIds.get(send.message) + " " + (send.toSaved ? "saved" : "people");
            case FILE:
                return "file " + messageIds.get(send.message);
            case ALBUM:
            default:
                return "album " + messageIds.get(send.message);
        }
    }

    private static String text(final JsonObject object, final String key)
    {
        final JsonElement value = object.get(key);
        return ((value == null) || value.isJsonNull()) ? null : value.getAsString();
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
}
