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
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 8, MSG-32): every case of tools/text-formatting/format_vectors.json, read
 * from the repository, through TextFormat: the runs each choice draws (Off, Keep the marks, Hide the marks), the limits
 * of the words and of a block, the ink of a member's name, and the tables of section 3.1.
 */
public class TextFormatVectorsTest
{
    private static final String VECTORS = "../../../tools/text-formatting/format_vectors.json";
    private static final String[] MODES = {"off", "keep", "hide"};
    private static final String[] STYLE_NAMES = {"bold", "italic", "underline", "strike", "code"};
    private static final int[] STYLE_BITS = {TextFormat.BOLD, TextFormat.ITALIC, TextFormat.UNDERLINE, TextFormat.STRIKE,
                                             TextFormat.CODE};

    @Test
    public void every_format_case_draws_the_runs_of_the_contract() throws Exception
    {
        final JsonArray cases = doc().getAsJsonObject("cases").getAsJsonArray("format");
        assertEquals(119, cases.size());
        final List<String> failures = new ArrayList<>();
        int checks = 0;
        for (final JsonElement e : cases)
        {
            final JsonObject c = e.getAsJsonObject();
            final String text = c.get("text").getAsString();
            final List<int[]> links = new ArrayList<>();
            final List<String> hrefs = new ArrayList<>();
            for (final JsonElement l : c.getAsJsonArray("links"))
            {
                final JsonArray link = l.getAsJsonArray();
                links.add(new int[]{link.get(0).getAsInt(), link.get(1).getAsInt()});
                hrefs.add(link.get(2).getAsString());
            }
            final List<int[]> mentions = new ArrayList<>();
            if (c.has("mentions"))
            {
                for (final JsonElement m : c.getAsJsonArray("mentions"))
                {
                    mentions.add(new int[]{m.getAsJsonArray().get(0).getAsInt(), m.getAsJsonArray().get(1).getAsInt()});
                }
            }
            for (int mode = 0; mode < MODES.length; mode++)
            {
                checks++;
                final List<String> expected = expected(c.getAsJsonArray(MODES[mode]));
                final List<String> drawn = runs(TextFormat.shown(text, links, mentions, mode), links, hrefs, mentions);
                if (!expected.equals(drawn))
                {
                    failures.add(c.get("name").getAsString() + " " + MODES[mode] + ": " + expected + " but " + drawn);
                }
            }
        }
        assertEquals(357, checks);
        assertEquals(Collections.emptyList(), failures);
    }

    @Test
    public void the_limits_of_the_words_and_of_a_block() throws Exception
    {
        final JsonArray cases = doc().getAsJsonObject("cases").getAsJsonArray("limits");
        assertEquals(5, cases.size());
        for (final JsonElement e : cases)
        {
            final JsonObject c = e.getAsJsonObject();
            final StringBuilder words = new StringBuilder();
            for (int i = 0; i < c.get("times").getAsInt(); i++)
            {
                words.append(c.get("unit").getAsString());
            }
            final String text = c.has("fenced") && c.get("fenced").getAsBoolean() ? "```" + words + "```"
                                                                                   : words.toString();
            final TextFormat.Shown keep = TextFormat.shown(text, null, null, TextFormat.KEEP);
            boolean formatted = false;
            for (final int style : keep.styles)
            {
                formatted |= style != 0;
            }
            assertEquals(c.get("name").getAsString(), c.get("formatted").getAsBoolean(), formatted);
        }
        assertEquals(doc().get("blockMax").getAsInt(), TextFormat.BLOCK_MAX);
        assertEquals(doc().get("wordsMax").getAsInt(), TextFormat.WORDS_MAX);
    }

    @Test
    public void the_ink_of_a_name_in_a_group_and_in_a_chat() throws Exception
    {
        final JsonArray cases = doc().getAsJsonObject("cases").getAsJsonArray("names");
        assertEquals(14, cases.size());
        final String[] inks = {"tone", "ink", "meta"};
        for (final JsonElement e : cases)
        {
            final JsonObject c = e.getAsJsonObject();
            final int ink = TextFormat.nameInk("group".equals(c.get("chat").getAsString()),
                                               c.get("coloredNames").getAsBoolean(),
                                               "nobody".equals(c.get("author").getAsString()));
            assertEquals(c.get("name").getAsString(), c.get("ink").getAsString(), inks[ink]);
        }
    }

    @Test
    public void the_tables_of_section_3_1_are_those_of_the_vectors() throws Exception
    {
        final JsonObject doc = doc();
        final List<String> space = new ArrayList<>();
        for (final int cp : TextFormat.WHITE_SPACE)
        {
            space.add(String.format("%04X", cp));
        }
        final List<String> vectorsSpace = new ArrayList<>();
        for (final JsonElement e : doc.getAsJsonArray("whiteSpace"))
        {
            vectorsSpace.add(e.getAsString());
        }
        assertEquals(vectorsSpace, space);
        final JsonObject after = doc.getAsJsonObject("after");
        final JsonArray emoji = after.getAsJsonArray("emoji");
        assertEquals(emoji.size(), TextFormat.EMOJI_RANGES.length);
        for (int i = 0; i < emoji.size(); i++)
        {
            final JsonArray range = emoji.get(i).getAsJsonArray();
            assertEquals(Integer.parseInt(range.get(0).getAsString(), 16), TextFormat.EMOJI_RANGES[i][0]);
            assertEquals(Integer.parseInt(range.get(1).getAsString(), 16), TextFormat.EMOJI_RANGES[i][1]);
        }
        final StringBuilder keycaps = new StringBuilder();
        for (final JsonElement e : after.getAsJsonArray("keycapBases"))
        {
            keycaps.append(e.getAsString());
        }
        assertEquals(keycaps.toString(), TextFormat.KEYCAP_BASES);
        final StringBuilder signs = new StringBuilder();
        for (final JsonElement e : after.getAsJsonArray("but"))
        {
            signs.append(e.getAsString());
        }
        for (final char sign : signs.toString().toCharArray())
        {
            assertTrue(String.valueOf(sign), TextFormat.MARK_SIGNS.indexOf(sign) >= 0);
        }
        final JsonArray marks = doc.getAsJsonArray("marks");
        assertEquals(marks.size(), TextFormat.SIGNS.length);
        for (int i = 0; i < marks.size(); i++)
        {
            assertEquals(marks.get(i).getAsJsonObject().get("sign").getAsString(), TextFormat.SIGNS[i]);
            assertEquals(marks.get(i).getAsJsonObject().get("style").getAsString(), styleName(TextFormat.STYLES[i]));
        }
        final JsonArray quotes = doc.getAsJsonArray("quoteSigns");
        assertEquals(">", quotes.get(0).getAsString());
        assertEquals("＞", quotes.get(1).getAsString());
    }

    /** The runs of a case as text: each run's words, then its styles, link, mention and quote. */
    private static List<String> expected(final JsonArray runs)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : runs)
        {
            final JsonObject run = e.getAsJsonObject();
            final List<String> styles = new ArrayList<>();
            for (final JsonElement s : run.getAsJsonArray("styles"))
            {
                styles.add(s.getAsString());
            }
            out.add(describe(run.get("text").getAsString(), styles, run.has("link") ? run.get("link").getAsString() : null,
                             run.has("mention") ? run.get("mention").getAsInt() : -1,
                             run.has("quote") && run.get("quote").getAsBoolean()));
        }
        return out;
    }

    /** What TextFormat draws, joined into runs as the vectors join them. */
    private static List<String> runs(final TextFormat.Shown shown, final List<int[]> links, final List<String> hrefs,
                                     final List<int[]> mentions)
    {
        final List<String> out = new ArrayList<>();
        final StringBuilder text = new StringBuilder();
        int styles = -1;
        String link = null;
        int mention = -2;
        boolean quote = false;
        for (int i = 0; i < shown.text.length(); i++)
        {
            if (shown.hidden[i])
            {
                continue;
            }
            final String l = rangeOf(links, i) < 0 ? null : hrefs.get(rangeOf(links, i));
            final int m = rangeOf(mentions, i);
            if (text.length() > 0 && (styles != shown.styles[i] || !Objects.equals(link, l) || mention != m
                                      || quote != shown.quote[i]))
            {
                out.add(describe(text.toString(), names(styles), link, mention, quote));
                text.setLength(0);
            }
            text.append(shown.text.charAt(i));
            styles = shown.styles[i];
            link = l;
            mention = m;
            quote = shown.quote[i];
        }
        if (text.length() > 0)
        {
            out.add(describe(text.toString(), names(styles), link, mention, quote));
        }
        return out;
    }

    private static int rangeOf(final List<int[]> ranges, final int unit)
    {
        for (int r = 0; r < ranges.size(); r++)
        {
            if (unit >= ranges.get(r)[0] && unit < ranges.get(r)[1])
            {
                return r;
            }
        }
        return -1;
    }

    private static List<String> names(final int styles)
    {
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < STYLE_BITS.length; i++)
        {
            if ((styles & STYLE_BITS[i]) != 0)
            {
                out.add(STYLE_NAMES[i]);
            }
        }
        return out;
    }

    private static String styleName(final int bit)
    {
        for (int i = 0; i < STYLE_BITS.length; i++)
        {
            if (STYLE_BITS[i] == bit)
            {
                return STYLE_NAMES[i];
            }
        }
        return "?";
    }

    private static String describe(final String text, final List<String> styles, final String link, final int mention,
                                   final boolean quote)
    {
        return "[" + text + "]" + styles + (link == null ? "" : " L=" + link) + (mention < 0 ? "" : " M=" + mention)
               + (quote ? " Q" : "");
    }

    private static JsonObject doc() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }
}
