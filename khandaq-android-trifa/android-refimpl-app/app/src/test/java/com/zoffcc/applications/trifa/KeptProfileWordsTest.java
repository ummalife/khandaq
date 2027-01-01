package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the words of a profile set aside are in each of the 37 languages
 * of the app, under names of their own: the words of before said the profile was deleted, so no language may keep
 * them. The page of a profile that does not open begins with "Update Khandaq and try again".
 */
public class KeptProfileWordsTest
{
    private static final String RES = "src/main/res/";
    private static final String FILE = "strings_kept_profiles.xml";
    private static final String[] NAMES = {"air_signin_set_aside", "air_signin_not_opened_update",
                                           "air_signin_set_aside_message", "air_signin_forgot_set_aside",
                                           "kept_profile_row", "kept_profile_detail", "kept_profile_words",
                                           "kept_profile_open", "kept_profile_open_failed"};
    /** The words of before, which said the profile goes: in no language any more. */
    private static final String[] GONE = {"air_signin_start_over", "air_signin_not_opened",
                                          "air_signin_not_opened_message", "air_signin_forgot_message"};

    private static String word(final String folder, final String name)
    {
        final Matcher m = Pattern.compile("<string name=\"" + name + "\">([^<]+)</string>")
                                 .matcher(BubbleTokens.read(RES + folder + "/" + FILE));
        assertTrue(folder + " " + name, m.find());
        return m.group(1);
    }

    private static List<File> folders()
    {
        final List<File> folders = new ArrayList<>();
        for (final String root : new String[]{"", "app/"})
        {
            final File[] all = new File(root + RES).listFiles();
            if (all == null)
            {
                continue;
            }
            for (final File folder : all)
            {
                if (folder.getName().startsWith("values") && new File(folder, "strings_air_start.xml").isFile())
                {
                    folders.add(folder);
                }
            }
            break;
        }
        return folders;
    }

    @Test
    public void the_words_of_a_profile_set_aside_are_in_every_language_of_the_app()
    {
        final List<File> folders = folders();
        assertEquals(37, folders.size());
        for (final File folder : folders)
        {
            assertTrue(folder.getName() + " has " + FILE, new File(folder, FILE).isFile());
            for (final String name : NAMES)
            {
                assertFalse(folder.getName() + " " + name, word(folder.getName(), name).trim().isEmpty());
            }
            final String detail = word(folder.getName(), "kept_profile_detail");
            assertEquals(folder.getName() + ": the name once", 1, detail.split("%1\\$s", -1).length - 1);
            assertEquals(folder.getName() + ": the time once", 1, detail.split("%2\\$s", -1).length - 1);
        }
    }

    @Test
    public void no_language_keeps_the_words_of_deleting()
    {
        for (final File folder : folders())
        {
            final File[] files = folder.listFiles();
            assertTrue(files != null);
            for (final File file : files)
            {
                final String text = BubbleTokens.read(RES + folder.getName() + "/" + file.getName());
                for (final String name : GONE)
                {
                    assertFalse(folder.getName() + "/" + file.getName() + " " + name,
                                text.contains("<string name=\"" + name + "\">"));
                }
            }
        }
    }

    @Test
    public void the_english_words()
    {
        assertEquals("Set aside and create new", word("values", "air_signin_set_aside"));
        assertTrue(word("values", "air_signin_not_opened_update").startsWith("Update Khandaq and try again."));
        assertEquals("Set-aside profile", word("values", "kept_profile_row"));
        assertEquals("Open", word("values", "kept_profile_open"));
        for (final String name : new String[]{"air_signin_set_aside_message", "air_signin_forgot_set_aside"})
        {
            assertTrue(name, word("values", name).contains("set aside"));
            assertFalse(name, word("values", name).contains("deleted"));
        }
    }
}
