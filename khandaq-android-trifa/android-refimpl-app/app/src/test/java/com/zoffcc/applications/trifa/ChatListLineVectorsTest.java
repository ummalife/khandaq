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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 4): the words of the line under a chat's name (ChatListLine)
 * by the vectors of tools/chatlist-line, which the tests of iOS and the desktop read too: the sets of the line and
 * every case of it.
 */
public class ChatListLineVectorsTest
{
    private static final String VECTORS = "../../../tools/chatlist-line/line_vectors.json";

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    @Test
    public void the_sets_of_the_line_are_those_of_the_vectors()
    {
        assertEquals("docs/CHATLIST-LINE.md", vectors.get("contract").getAsString());
        assertEquals(1, vectors.get("version").getAsInt());
        assertEquals("15.1.0", vectors.get("unicode").getAsString());
        assertArrayEquals("lineBreaks", points(vectors.getAsJsonArray("lineBreaks")), ChatListLine.LINE_BREAKS);
        assertArrayEquals("noWords", ranges(vectors.getAsJsonArray("noWords")), ChatListLine.NO_WORDS);
        assertArrayEquals("joining", ranges(vectors.getAsJsonArray("joining")), ChatListLine.JOINING);
        assertArrayEquals("direction", ranges(vectors.getAsJsonArray("direction")), ChatListLine.DIRECTION);
    }

    @Test
    public void each_text_has_the_line_of_the_vectors()
    {
        final JsonArray cases = vectors.getAsJsonArray("line");
        assertEquals(42, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject one = element.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final JsonElement line = one.get("line");
            // JSON's null: the text has no words.
            final String expected = line.isJsonNull() ? null : line.getAsString();
            final String actual = ChatListLine.words(one.get("text").getAsString());
            // Code point by code point, so that a failure says which one.
            assertArrayEquals(name, (expected == null) ? null : expected.codePoints().toArray(),
                              (actual == null) ? null : actual.codePoints().toArray());
        }
    }

    private static int[] points(final JsonArray array)
    {
        final int[] points = new int[array.size()];
        for (int i = 0; i < points.length; i++)
        {
            points[i] = array.get(i).getAsInt();
        }
        return points;
    }

    private static int[][] ranges(final JsonArray array)
    {
        final int[][] ranges = new int[array.size()][];
        for (int i = 0; i < ranges.length; i++)
        {
            ranges[i] = points(array.get(i).getAsJsonArray());
            assertEquals(2, ranges[i].length);
        }
        return ranges;
    }
}
