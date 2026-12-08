package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (design/DESIGN.md "Our own words in Sindhi take Naskh", tokens.json cascade.naskh-first, 09.12.2026): our
 * own words, every label, button and title of the type scale (kq_type.xml, written by design/system/build.py) and of
 * the Air weights (air_type.xml), are drawn in Noto Naskh Arabic in a Sindhi interface: IBM Plex Sans Arabic has the
 * Sindhi kaf (U+06AA) without its joined forms and the Sindhi noon (U+06BB) without its initial and medial ones.
 * Every style of values/ has its Naskh face there, the weight Naskh lacks (Medium) taking the nearest below, as
 * KqType.NASKH_FONTS; the faces of codes (Plex Mono) stay. No other folder of a language takes Naskh for our words.
 * Unit tests have no app resources, so the files are read.
 */
public class OwnWordsNaskhTypeTest
{
    private static final String[] FILES = {"kq_type.xml", "air_type.xml"};
    private static final Pattern STYLE = Pattern.compile(
            "<style name=\"([^\"]+)\"[^>]*>(.*?)</style>", Pattern.DOTALL);
    private static final Pattern FAMILY = Pattern.compile("<item name=\"android:fontFamily\">@font/([a-z_]+)</item>"
                                                          + "\\s*<item name=\"fontFamily\">@font/([a-z_]+)</item>");

    /** The face of every style of a file: its android:fontFamily, the same as its fontFamily. */
    private static Map<String, String> faces(final String path)
    {
        final Map<String, String> out = new LinkedHashMap<>();
        final Matcher style = STYLE.matcher(read(path));
        while (style.find())
        {
            final Matcher family = FAMILY.matcher(style.group(2));
            assertTrue(path + " " + style.group(1) + " names its face", family.find());
            assertEquals(path + " " + style.group(1), family.group(1), family.group(2));
            out.put(style.group(1), family.group(1));
        }
        assertTrue(path, out.size() >= 5);
        return out;
    }

    /** The face our own words take in a naskh-first interface for a face of values/. */
    private static String naskh(final String face)
    {
        if (!face.startsWith("ibm_plex_sans_"))
        {
            return face;
        }
        return face.endsWith("_semibold") ? "noto_naskh_arabic_semibold" : "noto_naskh_arabic_regular";
    }

    private static String folderOf(final String code)
    {
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            if (AppLanguageList.LANGUAGES[i].equals(code))
            {
                return "values-" + AppLanguageList.QUALIFIERS[i];
            }
        }
        throw new AssertionError(code + " is no language of the set");
    }

    @Test
    public void our_words_in_a_naskh_first_interface_are_drawn_in_naskh()
    {
        assertTrue(KqFontCascade.NASKH_FIRST.contains("sd"));
        for (final String code : KqFontCascade.NASKH_FIRST)
        {
            for (final String file : FILES)
            {
                final Map<String, String> latin = faces(RES + "values/" + file);
                final Map<String, String> expected = new LinkedHashMap<>();
                for (final Map.Entry<String, String> style : latin.entrySet())
                {
                    expected.put(style.getKey(), naskh(style.getValue()));
                }
                assertEquals(code + " " + file, expected, faces(RES + folderOf(code) + "/" + file));
            }
        }
        // The Naskh faces named are the files the app carries.
        for (final String face : new String[]{"noto_naskh_arabic_regular", "noto_naskh_arabic_semibold"})
        {
            assertTrue(face, new File("src/main/res/font/" + face + ".ttf").isFile());
        }
    }

    @Test
    public void no_other_language_takes_naskh_for_our_words()
    {
        final List<String> naskh = new ArrayList<>();
        final File[] folders = new File(RES).listFiles((d, n) -> n.startsWith("values"));
        assertTrue(folders != null && folders.length > 30);
        for (final File folder : folders)
        {
            for (final String file : FILES)
            {
                final String path = RES + folder.getName() + "/" + file;
                if (new File(folder, file).isFile() && read(path).contains("@font/noto_naskh"))
                {
                    naskh.add(folder.getName() + "/" + file);
                }
            }
        }
        final List<String> expected = new ArrayList<>();
        for (final String code : KqFontCascade.NASKH_FIRST)
        {
            for (final String file : FILES)
            {
                expected.add(folderOf(code) + "/" + file);
            }
        }
        java.util.Collections.sort(naskh);
        java.util.Collections.sort(expected);
        assertEquals(expected, naskh);
    }
}
