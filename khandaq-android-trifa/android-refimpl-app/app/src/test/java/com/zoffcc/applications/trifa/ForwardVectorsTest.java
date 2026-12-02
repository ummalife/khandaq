package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (02.12.2026, inbox #113): the cases of forwards the clients share, read from the repository
 * (tools/forwards/forward_vectors.json, design/DESIGN.md "A forwarded message"): how a chat shows a text with a header
 * (AirForward.show), and what a forward of a row writes (AirForward.write). FavoritesChatHelper and AirTranscript give
 * them what this device knows of the row (ForwardOriginTest).
 */
public class ForwardVectorsTest
{
    private static final String VECTORS = "../../../tools/forwards/forward_vectors.json";
    /** The word this test writes for a header that names nobody: any client's word reads as nobody. */
    private static final String NOBODY = "Forwarded";

    @Test
    public void every_case_of_the_reads()
    {
        final JsonObject all = vectors();
        int cases = 0;
        for (final JsonElement one : all.getAsJsonArray("reads"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String text = c.get("text").getAsString();
            final String what = c.get("what").getAsString() + " " + text;
            final AirForward.Where where = where(c.get("in").getAsString());
            final String name = c.get("name").getAsString();
            final AirForward.Shown shown = AirForward.show(where, "me".equals(c.get("author").getAsString()),
                                                           c.get("confirmed").getAsBoolean(), text, () -> name);
            assertEquals(what, "end".equals(c.get("side").getAsString()), shown.ours);
            assertEquals(what, c.get("words").getAsString(), shown.words);
            assertEquals(what, expectedLine(c.get("line")), line(shown.line, where));
            cases++;
        }
        assertTrue(cases > 20);
    }

    @Test
    public void every_case_of_the_writes()
    {
        final JsonObject all = vectors();
        final JsonObject keys = all.getAsJsonObject("keys");
        int cases = 0;
        for (final JsonElement one : all.getAsJsonArray("writes"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String text = c.get("text").getAsString();
            final AirForward.Where from = where(c.get("from").getAsString());
            final String to = c.get("to").getAsString();
            final String what = c.get("what").getAsString() + " " + text + " to " + to;
            final String author = c.get("author").getAsString();
            final String label = NameRules.fallbackLabel(keys.get(author).getAsString(),
                                                         from == AirForward.Where.GROUP ? "Member #%1$s"
                                                                                        : "Contact #%1$s");
            final JsonElement group = c.get("group");
            final String written = AirForward.write(from, "me".equals(author), c.get("name").getAsString(),
                                                    c.get("confirmed").getAsBoolean(), label, text,
                                                    "saved".equals(to), group.isJsonNull() ? null : group.getAsString(),
                                                    NOBODY);
            assertEquals(what, expectedText(c.get("goes"), from, label), written);
            cases++;
        }
        assertTrue(cases > 20);
    }

    @Test
    public void the_words_of_the_contract_are_the_ones_of_this_port()
    {
        final JsonObject all = vectors();
        assertEquals(AirForward.MARK, all.get("mark").getAsString());
        assertEquals(AirForward.DOT, all.get("dot").getAsString());
        assertEquals(AirForward.HEADER_MAX_CHARS, all.get("headerMaxChars").getAsInt());
        assertEquals(AirForward.MAX_HEADERS, all.get("maxHeaders").getAsInt());
        // Every word for "Forwarded from" and for nobody reads as the contract says.
        for (final JsonElement from : all.getAsJsonArray("from"))
        {
            assertEquals(from.getAsString(), "Amina", AirForward.saidIn(from.getAsString() + "Amina").name);
        }
        for (final JsonElement nobody : all.getAsJsonArray("nobody"))
        {
            final AirForward.Said said = AirForward.saidIn(nobody.getAsString() + AirForward.DOT + "Lessons");
            assertEquals(nobody.getAsString(), "", said.name);
            assertEquals(nobody.getAsString(), "Lessons", said.group);
            assertEquals(nobody.getAsString(), "", AirForward.saidIn(nobody.getAsString()).name);
        }
        for (final JsonElement self : all.getAsJsonArray("selfWords"))
        {
            assertTrue(self.getAsString(), AirForward.isSelf(AirForward.saidIn(self.getAsString()).name));
        }
    }

    // ---- helpers ----

    private static AirForward.Where where(final String in)
    {
        switch (in)
        {
            case "saved":
                return AirForward.Where.SAVED;
            case "group":
                return AirForward.Where.GROUP;
            default:
                assertEquals("person", in);
                return AirForward.Where.PERSON;
        }
    }

    /** The line as the contract writes it, in one string: "none", "said|name|group", "author|name", "label|kind". */
    private static String expectedLine(final JsonElement line)
    {
        if (line.isJsonNull())
        {
            return "none";
        }
        final JsonObject one = line.getAsJsonObject();
        final String shows = one.get("shows").getAsString();
        if ("said".equals(shows))
        {
            return "said|" + one.get("name").getAsString() + "|" + (one.has("group") ? one.get("group").getAsString()
                                                                                     : "");
        }
        if ("author".equals(shows))
        {
            return one.has("label") ? "label|" + one.get("label").getAsString()
                                    : "author|" + one.get("name").getAsString();
        }
        assertEquals("you", shows);
        return "you";
    }

    /** The line of this port in the same string; the label of an author is a member's in a group, else a contact's. */
    private static String line(final AirForward.Line line, final AirForward.Where where)
    {
        if (line == null)
        {
            return "none";
        }
        switch (line.kind)
        {
            case SAID:
                return "said|" + line.name + "|" + (line.group == null ? "" : line.group);
            case AUTHOR:
                return "author|" + line.name;
            case AUTHOR_LABEL:
                return "label|" + (where == AirForward.Where.GROUP ? "member" : "contact");
            default:
                return "you";
        }
    }

    /** What the contract says goes, as Android writes it: the mark, the name isolated, the dot and the group. */
    private static String expectedText(final JsonElement goes, final AirForward.Where from, final String label)
    {
        if (goes.isJsonNull())
        {
            return null;
        }
        final JsonObject one = goes.getAsJsonObject();
        final String words = one.get("words").getAsString();
        if (one.get("header").isJsonNull())
        {
            return words;
        }
        final JsonObject header = one.getAsJsonObject("header");
        final String who;
        if (header.has("label"))
        {
            assertEquals(from == AirForward.Where.GROUP ? "member" : "contact", header.get("label").getAsString());
            who = NameRules.isolate(label);
        }
        else
        {
            final String name = header.get("name").getAsString();
            who = name.isEmpty() ? NOBODY : NameRules.isolate(name);
        }
        final String group = header.has("group") ? AirForward.DOT + NameRules.isolate(header.get("group").getAsString())
                                                 : "";
        return AirForward.MARK + who + group + "\n" + words;
    }

    private static JsonObject vectors()
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        try
        {
            return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                             .getAsJsonObject();
        }
        catch (final java.io.IOException e)
        {
            throw new AssertionError(e);
        }
    }
}
