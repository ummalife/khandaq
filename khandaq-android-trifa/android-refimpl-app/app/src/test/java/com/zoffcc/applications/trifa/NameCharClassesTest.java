package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (docs/NAMES.md §2): the generated NameCharClasses is tools/names/name_char_classes.json, range for range,
 * so that the phone classifies every code point as the reference and the other clients do, whatever Unicode its OS
 * has. Regenerate with python3 -I tools/names/gen_name_classes_java.py.
 */
public class NameCharClassesTest
{
    @Test
    public void the_class_is_generated_from_the_contract_table() throws Exception
    {
        final byte[] json = Files.readAllBytes(NameRulesVectorsTest.repoFile("tools/names/name_char_classes.json")
                                                                   .toPath());
        assertEquals("NameCharClasses.java is not generated from tools/names/name_char_classes.json: "
                     + "run tools/names/gen_name_classes_java.py", NameRulesVectorsTest.sha256(json),
                     NameCharClasses.SOURCE_SHA256);

        final JsonObject doc = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals(NameRules.CONTRACT_VERSION, doc.get("contract_version").getAsInt());
        assertEquals(NameCharClasses.UNICODE_VERSION, doc.get("unicode_version").getAsString());
        final JsonArray ranges = doc.getAsJsonArray("ranges");
        assertEquals(NameCharClasses.RANGE_COUNT, ranges.size());
        int next = 0;
        for (final JsonElement e : ranges)
        {
            final JsonArray r = e.getAsJsonArray();
            final int first = r.get(0).getAsInt();
            final int last = r.get(1).getAsInt();
            final char cls = r.get(2).getAsString().charAt(0);
            final String script = r.get(3).getAsString();
            assertEquals(next, first);
            for (final int cp : new int[]{first, last, first + (last - first) / 2})
            {
                assertEquals(String.format("class of U+%04X", cp), cls, NameRules.classify(cp));
                assertEquals(String.format("script of U+%04X", cp), script, NameRules.scriptOf(cp));
            }
            next = last + 1;
        }
        assertEquals(0x110000, next);
    }

    @Test
    public void a_few_code_points_by_hand()
    {
        assertEquals(NameRules.SPACE, NameRules.classify(' '));
        assertEquals(NameRules.LETTER, NameRules.classify('A'));
        assertEquals("Latin", NameRules.scriptOf('A'));
        assertEquals(NameRules.LETTER, NameRules.classify(0x0418)); // Cyrillic I
        assertEquals("Cyrillic", NameRules.scriptOf(0x0418));
        assertEquals(NameRules.INVISIBLE, NameRules.classify(0x200B)); // ZWSP
        assertEquals(NameRules.INVISIBLE, NameRules.classify(0x202E)); // RLO
        assertEquals(NameRules.INVISIBLE, NameRules.classify(0x3164)); // Hangul filler, a letter that draws nothing
        assertEquals(NameRules.WHITESPACE, NameRules.classify(0x2028));
        assertEquals(NameRules.UNSUPPORTED, NameRules.classify(0xFFFD));
        assertEquals(NameRules.UNSUPPORTED, NameRules.classify(0xD800));
        assertEquals(NameRules.EMOJI, NameRules.classify(0x1F600));
        assertEquals(NameRules.COMPAT, NameRules.classify(0x1D400)); // math bold A
        assertEquals(NameRules.LETTER, NameRules.classify(0x0E33));  // Thai SARA AM stays a letter
        assertEquals(NameRules.MARK, NameRules.classify(0x0301));
        // Decimal digits with the script of their system; a styled one is class C, any other number N.
        assertEquals(NameRules.DIGIT, NameRules.classify('7'));
        assertEquals("Common", NameRules.scriptOf('7'));
        assertEquals(NameRules.DIGIT, NameRules.classify(0x0667)); // Arabic-Indic seven
        assertEquals("Arabic", NameRules.scriptOf(0x0667));
        assertEquals(NameRules.DIGIT, NameRules.classify(0x09E6)); // Bengali zero
        assertEquals("Bengali", NameRules.scriptOf(0x09E6));
        assertEquals(NameRules.COMPAT, NameRules.classify(0xFF17)); // full-width seven
        assertEquals(NameRules.NUMBER, NameRules.classify(0x00B2)); // superscript two
        assertEquals(NameRules.NUMBER, NameRules.classify(0x2168)); // Roman numeral nine
        assertEquals("", NameRules.scriptOf(0x2168));
        // The connectors are punctuation as before: the rules, not the table, keep them between letters.
        assertEquals(NameRules.PUNCTUATION, NameRules.classify('-'));
        assertEquals(NameRules.PUNCTUATION, NameRules.classify(0x2010));
        assertEquals(NameRules.PUNCTUATION, NameRules.classify('\''));
        assertEquals(NameRules.PUNCTUATION, NameRules.classify(0x2019));
        assertEquals(NameRules.SYMBOL, NameRules.classify('<'));
    }
}
