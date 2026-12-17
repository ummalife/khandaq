package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.JAVA;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (design/DESIGN.md "Our own words in Sindhi take Naskh", 09.12.2026): people's words keep their faces in
 * every interface language. On Android one type style draws our labels and people's words alike (kq_type.xml, written
 * by design/system/build.py, and air_type.xml: the names and previews of the chat list, the title of a chat, the
 * request card, the fields people type in), and a style holds one font file. A Sindhi set of them in Noto Naskh Arabic,
 * which has no Latin, drew the Latin of names and previews in the system's face and made the rows taller; so a Sindhi
 * interface takes the styles of values/ as Urdu does (their Arabic script from the system's Arabic face, which joins
 * every Sindhi letter), and Naskh draws the own words that the cascade draws, the time, the edited mark and the forward
 * line of an entry (KqType.ownFace). Unit tests have no app resources, so the files are read.
 */
public class NaskhFirstStylesTest
{
    private static final String[] FILES = {"kq_type.xml", "air_type.xml"};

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

    /** The folders of res that hold a type style file. */
    private static List<String> styled()
    {
        final List<String> out = new ArrayList<>();
        final File[] folders = new File(RES).listFiles((d, n) -> n.startsWith("values"));
        assertTrue(folders != null && folders.length > 30);
        for (final File folder : folders)
        {
            for (final String file : FILES)
            {
                if (new File(folder, file).isFile())
                {
                    out.add(folder.getName() + "/" + file);
                }
            }
        }
        Collections.sort(out);
        return out;
    }

    @Test
    public void a_sindhi_interface_takes_the_styles_urdu_takes()
    {
        // Only Arabic has styles of its own (Plex Sans Arabic, which carries Latin too); every other language,
        // Urdu and Sindhi among them, takes those of values/, so its names and rows are drawn as everywhere else.
        assertEquals(Arrays.asList("values-ar/air_type.xml", "values-ar/kq_type.xml", "values/air_type.xml",
                                   "values/kq_type.xml"), styled());
        assertTrue(KqFontCascade.NASKH_FIRST.contains("sd"));
        for (final String code : KqFontCascade.NASKH_FIRST)
        {
            for (final String file : FILES)
            {
                assertTrue(code, !new File(RES + folderOf(code), file).exists());
                assertTrue("ur", !new File(RES + folderOf("ur"), file).exists());
            }
        }
    }

    @Test
    public void naskh_is_never_the_face_of_a_style()
    {
        final List<String> naskh = new ArrayList<>();
        final File[] folders = new File(RES).listFiles((d, n) -> n.startsWith("values"));
        assertTrue(folders != null);
        for (final File folder : folders)
        {
            final File[] files = folder.listFiles((d, n) -> n.endsWith(".xml"));
            for (final File f : files == null ? new File[0] : files)
            {
                if (read(RES + folder.getName() + "/" + f.getName()).contains("@font/noto_naskh"))
                {
                    naskh.add(folder.getName() + "/" + f.getName());
                }
            }
        }
        assertEquals(new ArrayList<String>(), naskh);
        // Our own words the cascade draws take Naskh first in a Sindhi interface (KqType.ownChain), the uses of the
        // message size around an entry that are ours.
        final String transcript = read(JAVA + "AirTranscript.java");
        for (final String use : new String[]{"useOwnFace(views.time, KqType.REGULAR);",
                                             "useOwnFace(views.edited, KqType.REGULAR);",
                                             "useOwnFace(views.forward, KqType.MEDIUM);"})
        {
            assertTrue(use, transcript.contains(use));
        }
        assertEquals(KqFontCascade.Face.NASKH,
                     KqFontCascade.chain(KqFontCascade.ownArabic("sd"), "sd").get(0));
    }

    /**
     * KHANDAQ (redesign v2): a style of values/ in a Latin face of Plex Sans has its twin in values-ar in the same
     * weight of Plex Sans Arabic; without it an Arabic interface draws the style's Arabic in the system's face (the
     * title of the kit's Android bar did, until 17.12.2026). Plex Mono has no Arabic and stays. The word Khandaq of the
     * top bar of Chats is Latin in every language and is the one style left out.
     */
    @Test
    public void every_style_in_a_latin_face_has_its_arabic_twin()
    {
        final List<String> wrong = new ArrayList<>();
        for (final String file : FILES)
        {
            final Map<String, String[]> latin = faces(read(RES + "values/" + file));
            final Map<String, String[]> arabic = faces(read(RES + "values-ar/" + file));
            for (final Map.Entry<String, String[]> style : latin.entrySet())
            {
                final String name = style.getKey();
                final String face = style.getValue()[0];
                if (face == null || name.equals("TextAppearance.KQ.Air.Wordmark"))
                {
                    continue;
                }
                final String twin = face.startsWith("ibm_plex_sans_") ? face.replace("ibm_plex_sans_",
                                                                                     "ibm_plex_sans_arabic_") : face;
                final String[] found = arabic.get(name);
                if (face.startsWith("ibm_plex_mono_") && found == null)
                {
                    continue;
                }
                if (found == null || !twin.equals(found[0]) || !twin.equals(found[1]))
                {
                    wrong.add(file + " " + name + ": " + (found == null ? "none" : found[0] + "/" + found[1]));
                }
            }
        }
        assertEquals(new ArrayList<String>(), wrong);
        assertTrue("the word Khandaq stays Latin", !read(RES + "values-ar/air_type.xml").contains(
                "<style name=\"TextAppearance.KQ.Air.Wordmark\""));
    }

    /** Each style of a type file: its android:fontFamily and its fontFamily (null for none). */
    private static Map<String, String[]> faces(final String xml)
    {
        final Map<String, String[]> out = new LinkedHashMap<>();
        final Matcher style = Pattern.compile("<style name=\"([^\"]+)\"[^>]*>(.*?)</style>", Pattern.DOTALL)
                                     .matcher(xml);
        while (style.find())
        {
            out.put(style.group(1), new String[]{font(style.group(2), "android:fontFamily"),
                                                 font(style.group(2), "fontFamily")});
        }
        return out;
    }

    private static String font(final String body, final String item)
    {
        final Matcher m = Pattern.compile("<item name=\"" + item + "\">@font/([a-z_]+)</item>").matcher(body);
        return m.find() ? m.group(1) : null;
    }
}
