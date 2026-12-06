package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (task 18, A6): the four levels of notifications (docs/DESIGN-spaces.md 9.2) against the cases every client
 * reads, where the repository keeps them (tools/spaces/spaces_vectors.json, "notify"), as the desktop's
 * airnotifylevel_test does.
 */
public class NotifyLevelTest
{
    private static final Map<String, Integer> LEVELS = new HashMap<>();

    static
    {
        LEVELS.put("off", NotifyLevel.OFF);
        LEVELS.put("no_text", NotifyLevel.NO_TEXT);
        LEVELS.put("no_sender", NotifyLevel.NO_SENDER);
        LEVELS.put("normal", NotifyLevel.NORMAL);
    }

    private static JsonArray notifyCases() throws Exception
    {
        final String json = new String(Files.readAllBytes(new File("../../../tools/spaces/spaces_vectors.json").toPath()),
                                       StandardCharsets.UTF_8);
        return JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("notify");
    }

    /** "group_message" for GROUP_MESSAGE, as the vectors name them. */
    private static String named(final Enum<?> value)
    {
        return value.name().toLowerCase(Locale.ROOT);
    }

    @Test
    public void every_case_of_the_vectors_shows_what_it_says() throws Exception
    {
        final JsonArray cases = notifyCases();
        // Every level with every event, in the main space and the second.
        assertEquals(4 * 7 * 2, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject item = element.getAsJsonObject();
            final String name = item.get("level").getAsString() + "/" + item.get("event").getAsString() + "/"
                                + item.get("second_space").getAsBoolean();
            final Integer level = LEVELS.get(item.get("level").getAsString());
            assertNotNull(name, level);
            final NotifyLevel.Event event =
                    NotifyLevel.Event.valueOf(item.get("event").getAsString().toUpperCase(Locale.ROOT));
            final NotifyLevel.Shown made = NotifyLevel.shown(level, event, item.get("second_space").getAsBoolean());
            if (item.get("shown").isJsonNull())
            {
                assertNull(name, made);
                continue;
            }
            final JsonObject want = item.getAsJsonObject("shown");
            assertNotNull(name, made);
            assertEquals(name, want.get("title").getAsString(), named(made.title));
            assertEquals(name, want.get("body").getAsString(), named(made.body));
            assertEquals(name, want.get("author").getAsBoolean(), made.author);
            assertEquals(name, !want.get("avatar").isJsonNull(), made.avatar);
            if (made.avatar)
            {
                assertEquals(name, "sender", want.get("avatar").getAsString());
            }
            assertEquals(name, !want.get("public").isJsonNull(), made.publicVersion);
            if (made.publicVersion)
            {
                assertEquals(name, "khandaq", want.getAsJsonObject("public").get("title").getAsString());
                assertEquals(name, "new_message", want.getAsJsonObject("public").get("body").getAsString());
            }
        }
    }

    /** What is kept reads back as itself; a number of no level, of a newer build or a broken file, is Normal. */
    @Test
    public void a_kept_level_reads_back_and_another_is_normal()
    {
        for (final int level : new int[]{NotifyLevel.OFF, NotifyLevel.NO_TEXT, NotifyLevel.NO_SENDER,
                                         NotifyLevel.NORMAL})
        {
            assertEquals(level, NotifyLevel.of(level));
        }
        assertEquals(NotifyLevel.NORMAL, NotifyLevel.of(-1));
        assertEquals(NotifyLevel.NORMAL, NotifyLevel.of(4));
    }

    /** DESIGN-spaces.md 9.2: Show message text on is Normal, off is No text. */
    @Test
    public void show_message_text_maps_to_normal_or_no_text()
    {
        assertEquals(NotifyLevel.NORMAL, NotifyLevel.ofShowText(true));
        assertEquals(NotifyLevel.NO_TEXT, NotifyLevel.ofShowText(false));
    }
}
