package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #55, 29.11.2026; as iOS #331): the dossier of a group keeps its search by name, and the words in
 * it, while the screen is open. It took both away as soon as its list fell under 20 members: a member who left a
 * group of 20, or one the list lost for a moment while toxcore's roster was being read.
 */
public class AirGroupDossierSearchWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_dossier_offers_its_search_as_the_model_says_and_never_empties_the_field_itself()
    {
        final String dossier = bare(AntispamOnRequestTest.code(read(JAVA + "AirGroupDossierActivity.java")));
        // What the screen offered goes into the question, and the answer is what the screen offers from then on: of
        // the rows the list shows (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 20).
        assertEquals(1, count(dossier, "searchOffered=AirGroupModel.offersSearch(listed.size(),searchOffered);"));
        assertEquals(1, count(dossier, "finalList<AirGroupModel.Member>listed=listedMembers(s.group,members);"));
        assertEquals(1, count(dossier, "privatebooleansearchOffered;"));
        assertFalse(dossier.contains("searchOffered=false"));
        // The rule is the model's alone, and the words in the field are the member's: no line of the screen sets them.
        assertFalse(dossier.contains("AirGroupModel.SEARCH_THRESHOLD"));
        assertFalse(dossier.contains("search.setText("));
        assertTrue(dossier.contains("search.setVisibility(searchable?View.VISIBLE:View.GONE);"));
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
