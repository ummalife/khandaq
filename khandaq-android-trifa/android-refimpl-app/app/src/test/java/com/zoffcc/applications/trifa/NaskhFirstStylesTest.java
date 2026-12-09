package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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
}
