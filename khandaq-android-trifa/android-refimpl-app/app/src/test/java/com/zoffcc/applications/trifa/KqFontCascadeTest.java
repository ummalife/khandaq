package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Appearance", the font cascade): KqFontCascade against the vectors every client
 * shares (tools/appearance/script_runs.json, checked by script_runs_check.py), read from the repository, never from a
 * copy. The faces are the files the app carries (res/font); Naskh is the repository's, as Android's own Naskh stands
 * in for it on the device; ui, the system's interface face, is what the reference counts (UI_BLOCKS). Both parts of
 * the vectors: the cases of Plex Latin and those of the system's (latin-system), and those of our own words ("own":
 * the choice of their interface language, naskh in a Sindhi one, 09.12.2026). On Android 8 and 9 the spans of
 * {@link KqFontCascade#runs} must draw the same faces.
 */
public class KqFontCascadeTest
{
    private static final String ROOT = "../../../";
    private static final String FONTS = "src/main/res/font/";

    private static JsonObject json(final String path) throws IOException
    {
        final File file = new File(ROOT + path);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static KqCmap cmap(final String path) throws IOException
    {
        try (InputStream in = new FileInputStream(path))
        {
            return KqCmap.read(in);
        }
    }

    private static KqFontCascade.Coverage coverage() throws IOException
    {
        final KqCmap text = cmap(FONTS + "ibm_plex_sans_regular.ttf");
        final KqCmap arabic = cmap(FONTS + "ibm_plex_sans_arabic_regular.ttf");
        final KqCmap naskh = cmap(ROOT + "design/system/fonts/naskh/NotoNaskhArabic-Regular.ttf");
        return (face, point) -> face == KqFontCascade.Face.TEXT ? text.has(point)
                                : face == KqFontCascade.Face.ARABIC ? arabic.has(point)
                                  : face == KqFontCascade.Face.NASKH ? naskh.has(point)
                                    : face == KqFontCascade.Face.UI && KqFontCascade.uiHas(point);
    }

    /** The cases of Plex Latin and of the system's, each with its choice for Latin. */
    private static List<Object[]> parts() throws IOException
    {
        final JsonObject vectors = json("tools/appearance/script_runs.json");
        final List<Object[]> out = new ArrayList<>();
        out.add(new Object[]{KqFontCascade.Latin.PLEX, vectors});
        out.add(new Object[]{KqFontCascade.Latin.SYSTEM, vectors.getAsJsonObject("latin-system")});
        return out;
    }

    /**
     * Every case of both parts, each with its choice for Latin, then the cases of our own words with the choice for
     * Arabic their interface language gives them (KqFontCascade.ownArabic).
     */
    private static List<Object[]> cases() throws IOException
    {
        final List<Object[]> out = new ArrayList<>();
        for (final Object[] part : parts())
        {
            for (final JsonElement element : ((JsonObject) part[1]).getAsJsonArray("cases"))
            {
                out.add(new Object[]{part[0], element.getAsJsonObject()});
            }
        }
        for (final JsonElement element : json("tools/appearance/script_runs.json").getAsJsonObject("own")
                                                                                 .getAsJsonArray("cases"))
        {
            final JsonObject spec = element.getAsJsonObject().deepCopy();
            spec.addProperty("arabic", KqFontCascade.ownArabic(spec.get("ui").getAsString()).name()
                                                    .toLowerCase(Locale.ROOT));
            out.add(new Object[]{KqFontCascade.Latin.PLEX, spec});
        }
        return out;
    }

    private static List<KqFontCascade.Face> chainOf(final KqFontCascade.Latin latin, final JsonObject spec)
    {
        return KqFontCascade.chain(latin,
                KqFontCascade.Arabic.valueOf(spec.get("arabic").getAsString().toUpperCase(Locale.ROOT)),
                spec.get("ui").getAsString());
    }

    private static KqFontCascade.Face face(final String name)
    {
        return KqFontCascade.Face.valueOf(name.toUpperCase(Locale.ROOT));
    }

    private static List<String> names(final List<KqFontCascade.Face> chain)
    {
        final List<String> out = new ArrayList<>();
        for (final KqFontCascade.Face face : chain)
        {
            out.add(face.name().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement element : array)
        {
            out.add(element.getAsString());
        }
        return out;
    }

    private static boolean asserted(final int point)
    {
        return !Character.isWhitespace(point) && !Character.isSpaceChar(point) && !KqFontCascade.isJoiner(point);
    }

    @Test
    public void the_chains_are_those_of_the_tokens_and_the_vectors() throws Exception
    {
        final JsonObject cascade = json("design/system/tokens.json").getAsJsonObject("cascade");
        assertEquals(strings(cascade.getAsJsonArray("arabic-first")), KqFontCascade.ARABIC_FIRST);
        assertEquals(strings(cascade.getAsJsonArray("naskh-first")), KqFontCascade.NASKH_FIRST);
        final JsonObject chains = cascade.getAsJsonObject("chains");
        for (final KqFontCascade.Arabic arabic : KqFontCascade.Arabic.values())
        {
            final JsonObject orders = chains.getAsJsonObject(arabic.name().toLowerCase(Locale.ROOT));
            assertEquals(arabic + " default", strings(orders.getAsJsonArray("default")),
                         names(KqFontCascade.chain(arabic, "en")));
            assertEquals(arabic + " arabic-first", strings(orders.getAsJsonArray("arabic-first")),
                         names(KqFontCascade.chain(arabic, "ar")));
        }
        final JsonObject latinSystem = cascade.getAsJsonObject("latin-system");
        assertEquals(chains.keySet(), latinSystem.keySet());
        for (final KqFontCascade.Arabic arabic : KqFontCascade.Arabic.values())
        {
            for (final String language : new String[]{"en", "ar"})
            {
                assertEquals(arabic + " " + language,
                             strings(latinSystem.getAsJsonArray(arabic.name().toLowerCase(Locale.ROOT))),
                             names(KqFontCascade.chain(KqFontCascade.Latin.SYSTEM, arabic, language)));
            }
        }
        for (final Object[] part : parts())
        {
            final KqFontCascade.Latin latin = (KqFontCascade.Latin) part[0];
            final JsonObject vectors = ((JsonObject) part[1]).getAsJsonObject("chains");
            for (final String name : vectors.keySet())
            {
                final String[] parts = name.split("/");
                assertEquals(latin + " " + name, strings(vectors.getAsJsonArray(name)), names(KqFontCascade.chain(
                        latin, KqFontCascade.Arabic.valueOf(parts[1].toUpperCase(Locale.ROOT)), parts[0])));
            }
        }
    }

    @Test
    public void our_own_words_take_the_choice_of_their_interface_language() throws Exception
    {
        final JsonObject own = json("tools/appearance/script_runs.json").getAsJsonObject("own");
        final JsonObject choices = own.getAsJsonObject("choices");
        assertTrue(choices.has("sd") && choices.has("en"));
        for (final String ui : choices.keySet())
        {
            assertEquals(ui, choices.get(ui).getAsString(),
                         KqFontCascade.ownArabic(ui).name().toLowerCase(Locale.ROOT));
        }
        // A naskh-first interface is an arabic-first one (script_runs_check.own_problems), whose Naskh chain leads.
        for (final String language : KqFontCascade.NASKH_FIRST)
        {
            assertTrue(language, KqFontCascade.ARABIC_FIRST.contains(language));
            assertEquals(language, KqFontCascade.Face.NASKH,
                         KqFontCascade.chain(KqFontCascade.ownArabic(language), language).get(0));
        }
        assertEquals(KqFontCascade.Arabic.PLEX, KqFontCascade.ownArabic(null));
        assertEquals(KqFontCascade.Arabic.NASKH, KqFontCascade.ownArabic("SD"));
        assertEquals(3, own.getAsJsonArray("cases").size());
    }

    @Test
    public void every_piece_of_the_vectors_is_drawn_by_its_face() throws Exception
    {
        final KqFontCascade.Coverage coverage = coverage();
        int checked = 0;
        for (final Object[] item : cases())
        {
            final JsonObject spec = (JsonObject) item[1];
            final String name = spec.get("name").getAsString();
            final String text = spec.get("text").getAsString();
            final List<KqFontCascade.Face> chain = chainOf((KqFontCascade.Latin) item[0], spec);
            final KqFontCascade.Face[] faces = KqFontCascade.faces(text, chain, coverage);
            for (final JsonElement expectation : spec.getAsJsonArray("expect"))
            {
                final String piece = expectation.getAsJsonArray().get(0).getAsString();
                final KqFontCascade.Face expected = face(expectation.getAsJsonArray().get(1).getAsString());
                final int start = text.indexOf(piece);
                assertTrue(name + ": " + piece + " is in the text", start >= 0);
                for (int i = start; i < start + piece.length(); )
                {
                    final int point = text.codePointAt(i);
                    if (asserted(point))
                    {
                        assertEquals(name + ": U+" + Integer.toHexString(point) + " in " + piece, expected, faces[i]);
                        checked++;
                    }
                    i += Character.charCount(point);
                }
            }
        }
        assertTrue("the vectors assert characters", checked > 200);
    }

    /**
     * Android 8 and 9: the view draws with the first face of the chain and the system after it; a span puts another
     * face, with the system after it, on its run. Every asserted character must come out in the vector's face.
     */
    @Test
    public void the_spans_of_android_8_and_9_draw_the_same_faces() throws Exception
    {
        final KqFontCascade.Coverage coverage = coverage();
        for (final Object[] item : cases())
        {
            final JsonObject spec = (JsonObject) item[1];
            final String name = spec.get("name").getAsString();
            final String text = spec.get("text").getAsString();
            final List<KqFontCascade.Face> chain = chainOf((KqFontCascade.Latin) item[0], spec);
            final KqFontCascade.Face own = chain.get(0);
            final KqFontCascade.Face[] spanned = new KqFontCascade.Face[text.length()];
            for (final KqFontCascade.Run run : KqFontCascade.runs(text, chain, coverage))
            {
                assertTrue(name + ": a span is never of the view's own face or the system's: " + run,
                           run.face != own && run.face != KqFontCascade.Face.SYSTEM);
                for (int i = run.start; i < run.end; i++)
                {
                    assertEquals(name + ": spans do not overlap", null, spanned[i]);
                    spanned[i] = run.face;
                }
            }
            final KqFontCascade.Face[] faces = KqFontCascade.faces(text, chain, coverage);
            for (int i = 0; i < text.length(); )
            {
                final int point = text.codePointAt(i);
                final KqFontCascade.Face base = spanned[i] != null ? spanned[i] : own;
                final KqFontCascade.Face drawn = coverage.has(base, point) ? base : KqFontCascade.Face.SYSTEM;
                if (asserted(point))
                {
                    assertEquals(name + ": U+" + Integer.toHexString(point) + " at " + i, faces[i], drawn);
                }
                i += Character.charCount(point);
            }
        }
    }

    @Test
    public void a_joiner_stays_in_the_run_before_it_and_spaces_join_one_face() throws Exception
    {
        final KqFontCascade.Coverage coverage = coverage();
        final List<KqFontCascade.Face> chain = KqFontCascade.chain(KqFontCascade.Arabic.PLEX, "ru");
        // Persian with a ZWNJ inside a word, then two Arabic words: one span over all of it.
        final String text = "Ok می‌خواهم إن شاء!";
        final List<KqFontCascade.Run> runs = KqFontCascade.runs(text, chain, coverage);
        assertEquals(runs.toString(), 1, runs.size());
        assertEquals(KqFontCascade.Face.ARABIC, runs.get(0).face);
        assertEquals(3, runs.get(0).start);
        assertEquals(text.length() - 1, runs.get(0).end);
        assertTrue(KqFontCascade.runs("Привет, world", chain, coverage).isEmpty());
    }

    @Test
    public void the_weights_of_a_family_have_the_same_characters() throws Exception
    {
        final int[] probe = {'A', 0x0416, 0x0130, 0x015E, 0x011E, 0x0628, 0x064B, 0x06CC, 0x0660, 0xFDFA, 0x200C};
        for (final String family : new String[]{"ibm_plex_sans_", "ibm_plex_sans_arabic_"})
        {
            final KqCmap regular = cmap(FONTS + family + "regular.ttf");
            for (final String weight : new String[]{"medium", "semibold"})
            {
                final KqCmap other = cmap(FONTS + family + weight + ".ttf");
                for (final int point : probe)
                {
                    assertEquals(family + weight + " U+" + Integer.toHexString(point), regular.has(point),
                                 other.has(point));
                }
            }
        }
        final KqCmap text = cmap(FONTS + "ibm_plex_sans_regular.ttf");
        assertTrue(text.has('A') && text.has(0x0416) && text.has(0x0130));
        assertFalse(text.has(0x0628));
        final KqCmap arabic = cmap(FONTS + "ibm_plex_sans_arabic_regular.ttf");
        assertTrue(arabic.has(0x0628) && arabic.has('A'));
        assertFalse("Plex Sans Arabic has no Cyrillic", arabic.has(0x0416));
        assertFalse("nor the Turkish dotted I", arabic.has(0x0130));
    }
}
