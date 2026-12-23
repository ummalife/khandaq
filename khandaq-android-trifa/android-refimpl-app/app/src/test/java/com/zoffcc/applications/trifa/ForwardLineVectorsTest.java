package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line of a forwarded file against every case
 * of tools/forwards/forward_vectors.json: the tags it travels with, the line a forward of a file writes, and which text
 * is the line of which file, on both sides.
 */
public class ForwardLineVectorsTest
{
    private static final String VECTORS = "../../../tools/forwards/forward_vectors.json";
    private static final String NOBODY = "Forwarded";
    /** An id that is no tag. */
    private static final String ORDINARY = "000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F";

    @Test
    public void every_case_of_the_tags()
    {
        int cases = 0;
        for (final JsonElement one : vectors().getAsJsonArray("tags"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String what = c.get("what").getAsString();
            final JsonObject reads = c.getAsJsonObject("reads");
            final ForwardLine.Tag tag = ForwardLine.read(c.get("hex").getAsString());
            assertEquals(what, reads.get("kind").getAsString(), tag.kind);
            assertEquals(what, reads.get("forwardId").isJsonNull() ? null : reads.get("forwardId").getAsString(),
                         tag.forwardId);
            assertEquals(what, reads.get("index").isJsonNull() ? -1 : reads.get("index").getAsInt(), tag.index);
            assertEquals(what, reads.get("forwarded").getAsBoolean(), tag.forwarded);
            cases++;
        }
        assertTrue(cases >= 11);
        // A tag this port makes reads back as one.
        final byte[] id = ForwardLine.newForwardId();
        final ForwardLine.Tag file = ForwardLine.read(ForwardLine.tag(id, ForwardLine.FILE));
        final ForwardLine.Tag line = ForwardLine.read(ForwardLine.tag(id, ForwardLine.LINE));
        assertEquals("forward", file.kind);
        assertEquals(ForwardLine.FILE, file.index);
        assertEquals(ForwardLine.LINE, line.index);
        assertEquals(file.forwardId, line.forwardId);
    }

    @Test
    public void every_case_of_the_lines()
    {
        final JsonObject all = vectors();
        final JsonObject keys = all.getAsJsonObject("keys");
        int cases = 0;
        for (final JsonElement one : all.getAsJsonArray("lines"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String what = c.get("what").getAsString();
            final AirForward.Where from = where(c.get("from").getAsString());
            final String author = c.get("author").getAsString();
            final String label = NameRules.fallbackLabel(keys.get(author).getAsString(),
                                                         from == AirForward.Where.GROUP ? "Member #%1$s"
                                                                                        : "Contact #%1$s");
            final String kind = c.get("kind").getAsString();
            final boolean picture = "photo".equals(kind) || "video".equals(kind) || "album".equals(kind);
            final JsonElement group = c.get("group");
            final String written = AirForward.writeLine(from, "me".equals(author), c.get("name").getAsString(),
                                                        c.get("confirmed").getAsBoolean(), label,
                                                        c.get("line").isJsonNull() ? null : c.get("line").getAsString(),
                                                        picture ? c.get("caption").getAsString() : "",
                                                        "saved".equals(c.get("to").getAsString()),
                                                        group.isJsonNull() ? null : group.getAsString(), NOBODY);
            final JsonObject goes = c.getAsJsonObject("goes");
            final String words = goes.get("words").getAsString();
            if (goes.get("header").isJsonNull())
            {
                assertEquals(what, words.isEmpty() ? null : words, written);
            }
            else
            {
                assertNotNull(what, written);
                final AirForward line = AirForward.ofLine(written);
                assertNotNull(what + ": " + written, line);
                final JsonObject header = goes.getAsJsonObject("header");
                final String name = header.has("label") ? label
                                                        : header.get("name").getAsString();
                assertEquals(what, NameRules.sanitizeDisplayText(name), NameRules.sanitizeDisplayText(
                        line.said.get(0).name));
                assertEquals(what, header.has("group") ? header.get("group").getAsString() : null,
                             line.said.get(0).group);
                assertEquals(what, words, line.words);
            }
            cases++;
        }
        assertTrue(cases >= 12);
    }

    @Test
    public void every_case_of_the_files()
    {
        int cases = 0;
        for (final JsonElement one : vectors().getAsJsonArray("files"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String what = c.get("what").getAsString();
            final boolean group = "group".equals(c.get("where").getAsString());
            final List<ForwardLine.Row> rows = new ArrayList<>();
            final List<Integer> numbers = new ArrayList<>();
            final List<String> kinds = new ArrayList<>();
            for (final JsonElement r : c.getAsJsonArray("rows"))
            {
                final JsonObject row = r.getAsJsonObject();
                final boolean text = "text".equals(row.get("kind").getAsString());
                rows.add(new ForwardLine.Row(!text, row.get("author").getAsString(), row.get("ms").getAsLong(),
                                             row.get("id").isJsonNull() ? null : row.get("id").getAsString(),
                                             text ? row.get("text").getAsString() : null,
                                             aside(row)));
                numbers.add(row.get("row").getAsInt());
                kinds.add(row.get("kind").getAsString());
            }
            final JsonObject lineOf = c.getAsJsonObject("lineOf");
            final JsonObject shows = c.getAsJsonObject("shows");
            for (final Map.Entry<String, JsonElement> expected : lineOf.entrySet())
            {
                final int at = numbers.indexOf(Integer.parseInt(expected.getKey()));
                final int found = ForwardLine.lineOf(rows, at, group);
                assertEquals(what, expected.getValue().isJsonNull() ? null : expected.getValue().getAsInt(),
                             found < 0 ? null : numbers.get(found));
                // What the file shows: its side, the line over it and the caption under a picture or an album.
                final JsonObject show = shows.getAsJsonObject(expected.getKey());
                final ForwardLine.Row file = rows.get(at);
                assertEquals(what, show.get("side").getAsString(), "me".equals(file.author) ? "end" : "start");
                final AirForward line = (found < 0) ? null : AirForward.ofLine(rows.get(found).text);
                if (show.get("line").isJsonNull())
                {
                    assertNull(what, line);
                    continue;
                }
                assertNotNull(what, line);
                final JsonObject said = show.getAsJsonObject("line");
                assertEquals(what, said.get("name").getAsString(), line.said.get(0).name);
                final String kind = kinds.get(at);
                final boolean picture = "photo".equals(kind) || "video".equals(kind) || "album".equals(kind);
                final String caption = (picture && !line.words.trim().isEmpty()) ? line.words : null;
                assertEquals(what, show.get("caption").isJsonNull() ? null : show.get("caption").getAsString(),
                             caption);
            }
            cases++;
        }
        assertTrue(cases >= 13);
    }

    /**
     * The search of a whole chat at once (ForwardLine.linesOf, what the chat on screen runs) finds for each file what
     * the rule says of it (lineOf): in every case of the files, and in chats made at random.
     */
    @Test
    public void the_search_of_a_chat_finds_what_the_rule_says_of_each_file()
    {
        for (final JsonElement one : vectors().getAsJsonArray("files"))
        {
            final JsonObject c = one.getAsJsonObject();
            final boolean group = "group".equals(c.get("where").getAsString());
            final List<ForwardLine.Row> rows = new ArrayList<>();
            for (final JsonElement r : c.getAsJsonArray("rows"))
            {
                final JsonObject row = r.getAsJsonObject();
                final boolean text = "text".equals(row.get("kind").getAsString());
                rows.add(new ForwardLine.Row(!text, row.get("author").getAsString(), row.get("ms").getAsLong(),
                                             row.get("id").isJsonNull() ? null : row.get("id").getAsString(),
                                             text ? row.get("text").getAsString() : null,
                                             aside(row)));
            }
            same(c.get("what").getAsString(), rows, group);
        }
        final java.util.Random random = new java.util.Random(171);
        final String[] authors = {"me", "A", "B"};
        final String[] texts = {"\u21AA Forwarded from Amina\nThe sea", "\u21AA Amina", "Salam", "\u21AA \nx"};
        final byte[][] forwards = {{1, 2, 3, 4, 5, 6, 7, 8}, {8, 7, 6, 5, 4, 3, 2, 1}, {9, 9, 9, 9, 9, 9, 9, 9}};
        for (int round = 0; round < 2000; round++)
        {
            final List<ForwardLine.Row> rows = new ArrayList<>();
            long ms = 0L;
            for (int i = random.nextInt(24); i >= 0; i--)
            {
                ms += random.nextInt(3_000);
                final boolean file = random.nextBoolean();
                final byte[] forward = forwards[random.nextInt(forwards.length)];
                final int kind = random.nextInt(4);
                final String id = (kind == 0) ? null
                                  : (kind == 1) ? ORDINARY
                                  : ForwardLine.tag(forward, file ? ForwardLine.FILE : ForwardLine.LINE);
                final String text = file ? null : texts[random.nextInt(texts.length)];
                final String author = authors[random.nextInt(authors.length)];
                rows.add(random.nextInt(20) == 0 ? null
                                                 : new ForwardLine.Row(file, author, ms, id, text,
                                                                       random.nextInt(6) == 0));
            }
            same("round " + round, rows, false);
            same("round " + round, rows, true);
        }
    }

    /** A private message of a group, or a place: never a line. */
    private static boolean aside(final JsonObject row)
    {
        return (row.has("private") && row.get("private").getAsBoolean())
               || (row.has("place") && row.get("place").getAsBoolean());
    }

    private static void same(final String what, final List<ForwardLine.Row> rows, final boolean group)
    {
        final int[] all = ForwardLine.linesOf(rows, group);
        for (int i = 0; i < rows.size(); i++)
        {
            assertEquals(what + " row " + i, ForwardLine.lineOf(rows, i, group), all[i]);
        }
    }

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

    /** tools/forwards/forward_vectors.json, as the tests of the line of a file read it (ForwardLineUiTest too). */
    static JsonObject vectors()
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
