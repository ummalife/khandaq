package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.BeforeClass;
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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 29): the port of tools/play-next/build_play_next_vectors.py (PlayNext) against every vector of
 * play_next_vectors.json (docs/PLAY-NEXT.md section 12), read from the repository, never from a copy. The speeds go
 * through the one speed of voice notes the app keeps (VoicePlaybackSpeed.current), as a tap on the pill changes it.
 */
public class PlayNextVectorsTest
{
    private static final String VECTORS = "../../../tools/play-next/play_next_vectors.json";

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @After
    public void normalSpeed()
    {
        VoicePlaybackSpeed.current = VoicePlaybackSpeed.NORMAL;
    }

    @Test
    public void the_constants_are_the_contracts()
    {
        final JsonObject c = vectors.getAsJsonObject("constants");
        assertEquals(c.get("wait-ms").getAsLong(), PlayNext.WAIT_MS);
        assertEquals(c.get("hand-seek-tail-ms").getAsLong(), PlayNext.HAND_SEEK_TAIL_MS);
        assertEquals(c.get("circle-speed").getAsFloat(), PlayNext.CIRCLE_SPEED, 0f);
        assertEquals("docs/PLAY-NEXT.md", vectors.get("rule").getAsString());
    }

    @Test
    public void every_end_case()
    {
        final JsonArray all = vectors.getAsJsonArray("ends");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final Long seekLeft = v.get("seekLeftMs").isJsonNull() ? null : v.get("seekLeftMs").getAsLong();
            assertEquals(v.get("letter").getAsString(), v.getAsJsonObject("expect").get("goesOn").getAsBoolean(),
                         PlayNext.goesOn(how(v.get("how").getAsString()), seekLeft, v.get("stayedOpen").getAsBoolean()));
        }
    }

    @Test
    public void every_next_case()
    {
        final JsonArray all = vectors.getAsJsonArray("next");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            // The vectors' ids are words ("m1"); the log's are numbers: each word its own number.
            final Map<String, Long> ids = new HashMap<>();
            final Map<Long, String> words = new HashMap<>();
            final List<PlayNext.Row> log = new ArrayList<>();
            for (final JsonElement r : v.getAsJsonArray("log"))
            {
                final JsonObject row = r.getAsJsonObject();
                final long id = idOf(row.get("id").getAsString(), ids, words);
                log.add(new PlayNext.Row(id, kind(row.get("kind").getAsString()), row.get("ours").getAsBoolean(),
                                         bytes(row.get("bytes").getAsString()), flag(row, "hidden"),
                                         flag(row, "deleted")));
            }
            final long ended = idOf(v.get("ended").getAsString(), ids, words);
            final PlayNext.Next next = PlayNext.nextStep(log, ended);
            final JsonObject expect = v.getAsJsonObject("expect");
            final String letter = v.get("letter").getAsString();
            assertEquals(letter, expect.get("step").getAsString(), next.step.name().toLowerCase(Locale.ROOT));
            final String msg = (next.message == PlayNext.Next.NO_MESSAGE) ? null : words.get(next.message);
            assertEquals(letter, expect.get("msg").isJsonNull() ? null : expect.get("msg").getAsString(), msg);
            if (msg != null)
            {
                assertEquals(letter, next.message, log.get(next.index).id);
            }
        }
    }

    @Test
    public void every_wait_case()
    {
        final JsonArray all = vectors.getAsJsonArray("wait");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final Long event = v.get("event").isJsonNull() ? null
                               : v.getAsJsonObject("event").get("atMs").getAsLong();
            if (!v.get("event").isJsonNull())
            {
                // every event of a wait is one that ends a chain
                assertFalse(PlayNext.goesOn(how(v.getAsJsonObject("event").get("how").getAsString()), null, true));
            }
            final PlayNext.Waited w = PlayNext.afterWait(number(v, "wholeAtMs"), number(v, "stoppedAtMs"), event);
            final JsonObject expect = v.getAsJsonObject("expect");
            final String letter = v.get("letter").getAsString();
            assertEquals(letter, expect.get("step").getAsString(), w.plays ? "play" : "end");
            assertEquals(letter, expect.get("atMs").getAsLong(), w.atMs);
        }
    }

    @Test
    public void every_follow_case()
    {
        final JsonArray all = vectors.getAsJsonArray("follow");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final JsonObject view = v.getAsJsonObject("view");
            final JsonObject ended = v.getAsJsonObject("ended");
            final JsonObject next = v.getAsJsonObject("next");
            final PlayNext.Follow f = PlayNext.follow(view.get("top").getAsInt(), view.get("bottom").getAsInt(),
                                                      ended.get("top").getAsInt(), ended.get("bottom").getAsInt(),
                                                      next.get("top").getAsInt(), next.get("bottom").getAsInt(),
                                                      kind(v.get("kind").getAsString()), v.get("byHand").getAsBoolean(),
                                                      v.get("reduceMotion").getAsBoolean());
            final JsonObject expect = v.getAsJsonObject("expect");
            final String letter = v.get("letter").getAsString();
            assertEquals(letter, expect.get("move").getAsBoolean(), f.move);
            if (f.move)
            {
                assertEquals(letter, expect.get("top").getAsInt(), f.top);
            }
            else
            {
                assertTrue(letter, expect.get("top").isJsonNull());
            }
            assertEquals(letter, expect.get("animate").getAsBoolean(), f.animate);
            assertEquals(letter, expect.get("plays").getAsBoolean(), f.plays);
        }
    }

    @Test
    public void every_speed_case()
    {
        final JsonArray all = vectors.getAsJsonArray("speed");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject v = e.getAsJsonObject();
            final Map<Integer, Float> changes = new HashMap<>();
            for (final JsonElement c : v.getAsJsonArray("changes"))
            {
                changes.put(c.getAsJsonArray().get(0).getAsInt(), c.getAsJsonArray().get(1).getAsFloat());
            }
            // The one speed of voice notes, as the first one was started at, changed on the way as the pill does.
            VoicePlaybackSpeed.current = v.get("first").getAsFloat();
            final JsonArray kinds = v.getAsJsonArray("kinds");
            final JsonArray expect = v.getAsJsonObject("expect").getAsJsonArray("speeds");
            assertEquals(kinds.size(), expect.size());
            for (int i = 0; i < kinds.size(); i++)
            {
                final PlayNext.Kind kind = kind(kinds.get(i).getAsString());
                assertEquals(v.get("letter").getAsString() + " #" + i, expect.get(i).getAsFloat(),
                             PlayNext.speedOf(kind, VoicePlaybackSpeed.current), 0f);
                if (changes.containsKey(i))
                {
                    VoicePlaybackSpeed.current = changes.get(i);
                }
            }
        }
    }

    // ---- the vectors' words ----

    private static long idOf(final String word, final Map<String, Long> ids, final Map<Long, String> words)
    {
        Long id = ids.get(word);
        if (id == null)
        {
            id = 1000L + ids.size();
            ids.put(word, id);
            words.put(id, word);
        }
        return id;
    }

    private static boolean flag(final JsonObject row, final String name)
    {
        return row.has(name) && row.get(name).getAsBoolean();
    }

    private static Long number(final JsonObject v, final String name)
    {
        return v.get(name).isJsonNull() ? null : v.get(name).getAsLong();
    }

    private static PlayNext.How how(final String word)
    {
        return PlayNext.How.valueOf(word.toUpperCase(Locale.ROOT));
    }

    private static PlayNext.Kind kind(final String word)
    {
        return PlayNext.Kind.valueOf(word.toUpperCase(Locale.ROOT));
    }

    private static PlayNext.Bytes bytes(final String word)
    {
        return PlayNext.Bytes.valueOf(word.toUpperCase(Locale.ROOT));
    }
}
