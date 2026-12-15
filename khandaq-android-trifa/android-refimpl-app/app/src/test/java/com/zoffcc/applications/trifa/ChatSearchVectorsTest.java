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
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-13, inbox #114): the search in a conversation (docs/CHAT-SEARCH.md) against every case of
 * tools/chat-search/chat_search_vectors.json, read from the repository: the white space a query loses at its ends, the
 * folding of letters in any case (ChatSearchFolding), the places of a query in the words of a message, and the steps
 * through the messages a conversation finds, the newest first, with the counter at each, Nothing found, and nothing
 * for a query that looks for nothing; the English of the counter and of Nothing found (values/strings.xml) as the
 * vectors say them.
 */
public class ChatSearchVectorsTest
{
    private static final String VECTORS = "../../../tools/chat-search/chat_search_vectors.json";

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
        assertEquals("docs/CHAT-SEARCH.md", vectors.get("contract").getAsString());
        assertEquals(1, vectors.get("version").getAsInt());
    }

    private static JsonArray cases(final String name)
    {
        final JsonArray a = vectors.getAsJsonArray(name);
        assertTrue(name + " has cases", a.size() > 0);
        return a;
    }

    @Test
    public void the_white_space_a_query_loses_at_its_ends_is_unicodes()
    {
        final JsonArray points = cases("whiteSpace");
        for (final JsonElement one : points)
        {
            final int point = one.getAsInt();
            final String space = new String(Character.toChars(point));
            assertTrue(Integer.toHexString(point), ChatSearch.isWhiteSpace(point));
            assertEquals(Integer.toHexString(point), "the route",
                         ChatSearch.query(space + space + "the route" + space));
            assertNull(Integer.toHexString(point), ChatSearch.query(space));
        }
        // White space inside stays, and what is not White_Space is not lost: a zero width space, a byte order mark.
        assertEquals("the   route", ChatSearch.query("　the   route "));
        assertEquals("​the", ChatSearch.query("​the"));
        assertEquals("the﻿", ChatSearch.query("the﻿"));
        assertFalse(ChatSearch.isWhiteSpace(0x200B));
        assertFalse(ChatSearch.isWhiteSpace(0xFEFF));
    }

    @Test
    public void letters_in_any_case_are_the_same_folded_and_nothing_else_is()
    {
        for (final JsonElement one : cases("fold"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String a = c.get("a").getAsString();
            final String b = c.get("b").getAsString();
            assertEquals(a + " / " + b, c.get("same").getAsBoolean(),
                         ChatSearchFolding.fold(a).equals(ChatSearchFolding.fold(b)));
            assertEquals("folding keeps the length in UTF-16", a.length(), ChatSearchFolding.fold(a).length());
        }
    }

    @Test
    public void the_places_of_a_query_in_the_words_of_a_message()
    {
        for (final JsonElement one : cases("match"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final List<int[]> places = ChatSearch.places(c.get("query").getAsString(), c.get("words").getAsString());
            if (c.get("places").isJsonNull())
            {
                assertNull(name, places);
                continue;
            }
            assertNotNull(name, places);
            final JsonArray expected = c.getAsJsonArray("places");
            assertEquals(name, expected.size(), places.size());
            for (int i = 0; i < expected.size(); i++)
            {
                final JsonArray place = expected.get(i).getAsJsonArray();
                assertArrayEquals(name + " #" + i, new int[]{place.get(0).getAsInt(), place.get(1).getAsInt()},
                                  places.get(i));
            }
        }
    }

    @Test
    public void the_english_of_the_counter_and_of_nothing_found_is_the_vectors()
    {
        final JsonObject words = vectors.getAsJsonObject("words");
        assertEquals(words.get("nothing").getAsString(), resourceString("global_search_no_results"));
        assertEquals(words.get("counter").getAsString().replace("%1", "%1$d").replace("%2", "%2$d"),
                     resourceString("chat_search_counter_format"));
    }

    @Test
    public void the_steps_through_what_a_conversation_finds_the_newest_first()
    {
        final JsonObject words = vectors.getAsJsonObject("words");
        final String template = words.get("counter").getAsString();
        final String counterFormat = resourceString("chat_search_counter_format");
        final String nothingFound = resourceString("global_search_no_results");
        for (final JsonElement one : cases("steps"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String name = c.get("name").getAsString();
            // The messages, the newest first: a text and a file by their words, a line of the service by none.
            final List<String> folded = new ArrayList<>();
            for (final JsonElement m : c.getAsJsonArray("messages"))
            {
                final JsonObject message = m.getAsJsonObject();
                final boolean service = "service".equals(message.get("kind").getAsString());
                folded.add(service ? null : ChatSearchFolding.fold(message.get("words").getAsString()));
            }
            final int[] found = ChatSearch.found(folded, c.get("query").getAsString(), () -> false);
            final JsonElement expect = c.get("expect");
            if (expect.isJsonNull())
            {
                assertNull(name + ": a query that looks for nothing finds nothing and says nothing", found);
                assertEquals("", ChatSearchSession.counterText(counterFormat, nothingFound, ChatSearch.Steps.NONE));
                continue;
            }
            assertNotNull(name, found);
            if (expect.isJsonPrimitive())
            {
                assertEquals(name, "nothing", expect.getAsString());
                assertEquals(name, 0, found.length);
                final ChatSearch.Steps none = ChatSearch.Steps.found(0);
                assertTrue(name, none.nothing());
                assertFalse(name, none.canGoOlder() || none.canGoNewer());
                assertEquals(name, words.get("nothing").getAsString(),
                             ChatSearchSession.counterText(counterFormat, nothingFound, none));
                continue;
            }
            final JsonArray expectedFound = expect.getAsJsonObject().getAsJsonArray("found");
            final JsonArray expectedCounter = expect.getAsJsonObject().getAsJsonArray("counter");
            assertEquals(name, expectedFound.size(), found.length);
            for (int i = 0; i < found.length; i++)
            {
                assertEquals(name + " #" + i, expectedFound.get(i).getAsInt(), found[i]);
            }
            // The first step is the newest; up goes to an older one and stands still at the oldest.
            ChatSearch.Steps steps = ChatSearch.Steps.found(found.length);
            assertFalse(name + ": down stands still at the newest", steps.canGoNewer());
            assertSame(steps, steps.newer());
            for (int i = 0; i < found.length; i++)
            {
                assertEquals(name + " step " + i, i, steps.current);
                final String said = ChatSearchSession.counterText(counterFormat, nothingFound, steps);
                assertEquals(name + " step " + i, expectedCounter.get(i).getAsString(), said);
                assertEquals(name + " step " + i,
                             template.replace("%1", String.valueOf(i + 1)).replace("%2", String.valueOf(found.length)),
                             said);
                steps = (i + 1 < found.length) ? steps.older() : steps;
            }
            assertFalse(name + ": up stands still at the oldest", steps.canGoOlder());
            assertSame(steps, steps.older());
            // Down goes back to the newest, one by one.
            for (int i = found.length - 1; i > 0; i--)
            {
                steps = steps.newer();
                assertEquals(name, i - 1, steps.current);
            }
        }
    }

    /** The words of string {@code name} in values/strings.xml, as written. */
    private static String resourceString(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/res/", "app/src/main/res/"})
        {
            final File f = new File(root + "values/strings.xml");
            if (f.isFile())
            {
                try
                {
                    final String strings = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                    final String open = "<string name=\"" + name + "\">";
                    final int start = strings.indexOf(open);
                    assertTrue("values has no " + name, start >= 0);
                    return strings.substring(start + open.length(), strings.indexOf("</string>", start));
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError("values/strings.xml not found from " + new File("").getAbsolutePath());
    }

    @Test
    public void a_search_that_is_cancelled_on_the_way_finds_nothing()
    {
        final List<String> folded = new ArrayList<>();
        for (int i = 0; i < 1000; i++)
        {
            folded.add(ChatSearchFolding.fold("the route " + i));
        }
        assertNull(ChatSearch.found(folded, "route", () -> true));
        assertEquals(1000, ChatSearch.found(folded, "route", () -> false).length);
    }
}
