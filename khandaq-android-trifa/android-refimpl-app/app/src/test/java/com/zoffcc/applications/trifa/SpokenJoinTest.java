package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility B, 22.12.2026, docs/SPOKEN.md): what TalkBack hears between the parts of one text is the
 * punctuation of the language of the interface, the comma, the colon and the full stop its own lines already show.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SpokenJoinTest
{
    /** A format of the separators, then a line of the same language that already shows that separator. */
    private static final String[][] SAME = {
            {"air_spoken_parts_format", "air_group_member_status_format"},
            {"air_spoken_label_format", "chat_list_preview_sender"},
            {"air_spoken_sentences_format", "air_signin_window_title"},
    };

    @Test
    public void every_language_has_the_three_separators_its_own_lines_show()
    {
        final List<String> languages = new ArrayList<>();
        final File[] folders = res().listFiles((dir, name) -> name.startsWith("values"));
        assertNotNull(folders);
        for (final File folder : folders)
        {
            final File[] own = folder.listFiles((dir, name) -> name.startsWith("strings") && name.endsWith(".xml"));
            if ((own == null) || (own.length == 0))
            {
                // values-night, values-w380dp and the like: no words of their own.
                continue;
            }
            final Map<String, String> words = AirNamesIsolatedTest.strings(folder.getName());
            for (final String[] pair : SAME)
            {
                final String format = words.get(pair[0]);
                assertNotNull(folder.getName() + " " + pair[0], format);
                assertTrue(folder.getName() + " " + format, format.startsWith("%1$s") && format.endsWith("%2$s"));
                final String separator = format.substring(4, format.length() - 4);
                assertFalse(folder.getName() + " " + format, separator.isEmpty() || separator.contains("%"));
                assertEquals(folder.getName() + " " + pair[0], words.get(pair[1]), format);
            }
            languages.add(folder.getName());
        }
        assertTrue(languages.toString(),
                   languages.containsAll(Arrays.asList("values", "values-ar", "values-fa", "values-ur", "values-ja")));
    }

    @Test
    public void the_language_of_the_interface_gives_its_comma_colon_and_full_stop()
    {
        said("values", ", ", ": ", ". ");
        said("values-ru", ", ", ": ", ". ");
        said("values-ar", "\u060c ", ": ", ". ");
        said("values-fa", "\u060c ", ": ", ". ");
        said("values-ur", "\u060c ", ": ", "\u06d4 ");
        said("values-ja", "\u3001", "\uff1a", "\u3002");
        said("values-zh-rCN", "\uff0c", "\uff1a", "\u3002");
        said("values-am", "\u1363 ", "\u1366 ", "\u1362 ");
        said("values-bn", ", ", ": ", "\u0964 ");
        said("values-fr", ", ", "\u00a0: ", ". ");
        // A language without words of its own says the English ones.
        said("values-bg", ", ", ": ", ". ");
    }

    @Test
    public void a_format_that_is_not_two_places_around_a_separator_leaves_the_english_one()
    {
        assertEquals(", ", SpokenJoin.ENGLISH.parts);
        assertEquals(": ", SpokenJoin.ENGLISH.label);
        assertEquals(". ", SpokenJoin.ENGLISH.sentences);
        // "|" stands for the English separator, so that a format read anyway shows.
        assertEquals("\u060c ", SpokenJoin.between("%1$s\u060c %2$s", "|"));
        assertEquals("\u3001", SpokenJoin.between("%1$s\u3001%2$s", "|"));
        assertEquals("|", SpokenJoin.between(null, "|"));
        assertEquals("|", SpokenJoin.between("", "|"));
        assertEquals("|", SpokenJoin.between("%1$s%2$s", "|"));
        assertEquals("|", SpokenJoin.between("%2$s, %1$s", "|"));
        assertEquals("|", SpokenJoin.between("%1$s, %2$s.", "|"));
        assertEquals("|", SpokenJoin.between("(%1$s, %2$s", "|"));
        assertEquals("|", SpokenJoin.between("%1$s, %3$s, %2$s", "|"));
        assertEquals("|", SpokenJoin.between("%1$s %% %2$s", "|"));
    }

    /** What SpokenJoin.of reads in the language of {@code folder} (the folder's strings over values/). */
    private static void said(final String folder, final String parts, final String label, final String sentences)
    {
        final SpokenJoin join = SpokenJoin.of(AirNamesIsolatedTest.language(folder));
        assertEquals(folder, parts, join.parts);
        assertEquals(folder, label, join.label);
        assertEquals(folder, sentences, join.sentences);
    }

    private static File res()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/res");
            if (f.isDirectory())
            {
                return f;
            }
        }
        throw new AssertionError("no src/main/res");
    }
}
