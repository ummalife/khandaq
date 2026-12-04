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
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #123): where a chat opens again against the cases every client shares
 * (tools/resume-position/resume_vectors.json, docs/DESIGN-resume-position.md): the reading place, where a chat opens,
 * and the button down. Every case goes through AirResume.
 */
public class ResumePlaceVectorsTest
{
    private static final String VECTORS = "../../../tools/resume-position/resume_vectors.json";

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
        assertEquals(vectors().get("countCap").getAsInt(), AirResume.COUNT_CAP);
    }

    @Test
    public void every_place_case() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("place");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final List<AirResume.Row> rows = new ArrayList<>();
            for (final JsonElement rowElement : one.getAsJsonArray("rows"))
            {
                final JsonObject row = rowElement.getAsJsonObject();
                rows.add(new AirResume.Row(kindOf(row.get("kind").getAsString()), text(row, "id"),
                                           row.get("top").getAsDouble(), row.get("bottom").getAsDouble()));
            }
            final JsonObject view = one.getAsJsonObject("view");
            final AirResume.Place said = AirResume.place(rows, view.get("top").getAsDouble(),
                                                         view.get("bottom").getAsDouble());
            assertEquals(one.get("letter").getAsString(), expectedPlace(one.getAsJsonObject("expect")),
                         said.toString());
        }
    }

    @Test
    public void every_open_case() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("open");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final JsonObject rowObject = one.getAsJsonObject("row");
            final AirResume.RowFacts row = new AirResume.RowFacts(
                    rowObject.has("unread") ? rowObject.get("unread").getAsInt() : 0, text(rowObject, "mentionTarget"),
                    text(rowObject, "reactionTarget"));
            AirResume.Place kept = null;
            final JsonElement keptElement = one.get("kept");
            if (keptElement != null && keptElement.isJsonObject())
            {
                final JsonObject object = keptElement.getAsJsonObject();
                kept = "end".equals(object.get("at").getAsString()) ? AirResume.Place.END
                                                                     : AirResume.Place.anchor(
                        object.get("anchor").getAsString(), object.get("offset").getAsDouble(),
                        object.get("time").getAsLong());
            }
            final List<AirResume.Held> messages = new ArrayList<>();
            for (final JsonElement heldElement : one.getAsJsonArray("messages"))
            {
                final JsonObject held = heldElement.getAsJsonObject();
                messages.add(new AirResume.Held(held.get("id").getAsString(), held.get("time").getAsLong()));
            }
            final boolean cleared = one.has("cleared") && one.get("cleared").getAsBoolean();
            final AirResume.OpenAt said = AirResume.openAt(row, kept, messages, cleared);
            assertEquals(one.get("letter").getAsString(), expectedOpen(one.getAsJsonObject("expect")), openText(said));
        }
    }

    @Test
    public void every_count_case() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("count");
        assertTrue(cases.size() > 0);
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final List<AirResume.Shown> messages = new ArrayList<>();
            for (final JsonElement shownElement : one.getAsJsonArray("messages"))
            {
                final JsonObject shown = shownElement.getAsJsonObject();
                messages.add(new AirResume.Shown(shown.get("id").getAsString(), shown.get("ours").getAsBoolean(),
                                                 shown.get("seen").getAsBoolean(), shown.get("top").getAsDouble(),
                                                 shown.get("bottom").getAsDouble()));
            }
            final JsonObject view = one.getAsJsonObject("view");
            final boolean hidden = one.has("hidden") && one.get("hidden").getAsBoolean();
            final AirResume.Button said = AirResume.button(messages, view.get("top").getAsDouble(),
                                                           view.get("bottom").getAsDouble(), hidden);
            final JsonObject expect = one.getAsJsonObject("expect");
            final String letter = one.get("letter").getAsString();
            assertEquals(letter, expect.get("shown").getAsBoolean(), said.shown);
            assertEquals(letter, expect.get("count").getAsInt(), said.count);
            assertEquals(letter, expect.get("text").getAsString(), said.text);
        }
    }

    private static AirResume.Kind kindOf(final String kind)
    {
        switch (kind)
        {
            case "day":
                return AirResume.Kind.DAY;
            case "service":
                return AirResume.Kind.SERVICE;
            case "unread":
                return AirResume.Kind.UNREAD;
            default:
                return AirResume.Kind.MESSAGE;
        }
    }

    private static String text(final JsonObject object, final String name)
    {
        final JsonElement value = object.get(name);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    private static String expectedPlace(final JsonObject expect)
    {
        if ("end".equals(expect.get("at").getAsString()))
        {
            return "end";
        }
        return AirResume.Place.anchor(expect.get("anchor").getAsString(), expect.get("offset").getAsDouble(), 0L)
                              .toString();
    }

    private static String openText(final AirResume.OpenAt open)
    {
        final String at;
        switch (open.at)
        {
            case UNREAD:
                at = "unread";
                break;
            case MENTION:
                at = "mention " + open.message;
                break;
            case REACTION:
                at = "reaction " + open.message;
                break;
            case PLACE:
                at = "place " + open.message + " " + open.offset;
                break;
            default:
                at = "end";
                break;
        }
        return at + (open.forget ? " forget" : "");
    }

    private static String expectedOpen(final JsonObject expect)
    {
        final String at = expect.get("at").getAsString();
        String text = at;
        if ("mention".equals(at) || "reaction".equals(at))
        {
            text += " " + expect.get("msg").getAsString();
        }
        else if ("place".equals(at))
        {
            text = "place " + expect.get("msg").getAsString() + " " + expect.get("offset").getAsDouble();
        }
        return text + (expect.has("forget") && expect.get("forget").getAsBoolean() ? " forget" : "");
    }
}
