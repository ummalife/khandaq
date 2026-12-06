package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): the port of tools/emoji/emoji_reference.py ({@link KhandaqEmojiRules}) and
 * its tables against every vector of tools/emoji/emoji_vectors.json, and the filter of the field.
 */
public class KhandaqEmojiRulesTest
{
    private static final String VECTORS = "../../../tools/emoji/emoji_vectors.json";

    static JsonObject vectors() throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static List<String> strings(final JsonElement array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement element : array.getAsJsonArray())
        {
            out.add(element.getAsString());
        }
        return out;
    }

    @Test
    public void theTablesAreTheRulesOfTheVectors() throws IOException
    {
        assertEquals(vectors().get("rules_sha256").getAsString(), KhandaqEmojiTables.RULES_SHA256);
    }

    @Test
    public void units() throws IOException
    {
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("units"))
        {
            final JsonObject item = element.getAsJsonObject();
            final String text = item.get("text").getAsString();
            assertEquals("units of " + text, strings(item.get("units")), KhandaqEmojiRules.unitsOf(text));
            checked++;
        }
        assertEquals(20, checked);
    }

    @Test
    public void everyEmojiOfEveryClass() throws IOException
    {
        int checked = 0;
        for (final Map.Entry<String, JsonElement> kind : vectors().getAsJsonObject("classes").entrySet())
        {
            final KhandaqEmojiRules.Kind expected =
                    KhandaqEmojiRules.Kind.valueOf(kind.getKey().toUpperCase(Locale.ROOT));
            for (final String item : strings(kind.getValue()))
            {
                assertEquals("one unit: " + item, 1, KhandaqEmojiRules.unitsOf(item).size());
                assertEquals("class of " + item, expected, KhandaqEmojiRules.classify(item));
                assertEquals("offered " + item, expected != KhandaqEmojiRules.Kind.REMOVED,
                             KhandaqEmojiRules.offered(item, false));
                assertEquals("offered on " + item, expected == KhandaqEmojiRules.Kind.SHOWN,
                             KhandaqEmojiRules.offered(item, true));
                checked++;
            }
        }
        assertEquals(4018, checked);
    }

    @Test
    public void drawnWithTheSettingOffAndOn() throws IOException
    {
        for (final JsonElement element : vectors().getAsJsonArray("drawn"))
        {
            final JsonObject item = element.getAsJsonObject();
            final String text = item.get("text").getAsString();
            assertEquals("off: " + text, item.get("off").getAsString(), KhandaqEmojiRules.drawn(text, false));
            assertEquals("on: " + text, item.get("on").getAsString(), KhandaqEmojiRules.drawn(text, true));
        }
    }

    @Test
    public void typedAndTheFilterOfTheField() throws IOException
    {
        final KhandaqEmojiShown.FieldFilter filter = new KhandaqEmojiShown.FieldFilter();
        for (final JsonElement element : vectors().getAsJsonArray("typed"))
        {
            final JsonObject item = element.getAsJsonObject();
            final String text = item.get("text").getAsString();
            final String typed = item.get("typed").getAsString();
            assertEquals("typed: " + text, typed, KhandaqEmojiRules.typed(text));
            final CharSequence kept = filter.filter(text, 0, text.length(), null, 0, 0);
            assertEquals("field: " + text, typed, kept == null ? text : kept.toString());
        }
        assertNull(filter.filter("Salam 😂", 0, 8, null, 0, 0));
    }

    @Test
    public void theLineEmojiHidden() throws IOException
    {
        for (final JsonElement element : vectors().getAsJsonArray("hidden_note"))
        {
            final JsonObject item = element.getAsJsonObject();
            final String text = item.get("text").getAsString();
            assertEquals("off: " + text, item.get("off").getAsBoolean(), KhandaqEmojiRules.hiddenNote(text, false));
            assertEquals("on: " + text, item.get("on").getAsBoolean(), KhandaqEmojiRules.hiddenNote(text, true));
        }
    }

    @Test
    public void offered() throws IOException
    {
        for (final JsonElement element : vectors().getAsJsonArray("offered"))
        {
            final JsonObject item = element.getAsJsonObject();
            final String text = item.get("item").getAsString();
            assertEquals("off: " + text, item.get("off").getAsBoolean(), KhandaqEmojiRules.offered(text, false));
            assertEquals("on: " + text, item.get("on").getAsBoolean(), KhandaqEmojiRules.offered(text, true));
        }
    }

    @Test
    public void quickReactions() throws IOException
    {
        final JsonObject quick = vectors().getAsJsonObject("quick_reactions");
        assertEquals(strings(quick.get("off")), KhandaqEmojiRules.quickReactions(false));
        assertEquals(strings(quick.get("on")), KhandaqEmojiRules.quickReactions(true));
    }
}
