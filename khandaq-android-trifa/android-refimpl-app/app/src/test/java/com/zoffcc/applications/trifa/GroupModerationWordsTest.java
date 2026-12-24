package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): the lines of a group that removed or banned us, in
 * place of its field and under its name, in English as the contract says them and in each of the 36 languages of the
 * group screens, in words of their own.
 */
public class GroupModerationWordsTest
{
    private static final String RES = "src/main/res";
    private static final String[] LINES = {"air_group_moderation_removed", "air_group_moderation_banned"};

    @Test
    public void the_english_lines_are_the_contracts()
    {
        final Map<String, String> en = strings(new File(res(), "values"));
        assertEquals("You were removed from this group.", en.get("air_group_moderation_removed"));
        assertEquals("You were banned from this group.", en.get("air_group_moderation_banned"));
    }

    @Test
    public void every_language_of_the_group_screens_has_both_lines_in_words_of_its_own()
    {
        final File[] dirs = res().listFiles(
                (d, name) -> name.startsWith("values") && new File(d, name + "/strings_air_group_photo.xml").isFile());
        assertNotNull(dirs);
        final Map<String, String> en = strings(new File(res(), "values"));
        int languages = 0;
        for (final File dir : dirs)
        {
            final Map<String, String> s = strings(dir);
            final String folder = dir.getName();
            for (final String name : LINES)
            {
                final String text = s.get(name);
                assertNotNull(folder + " " + name, text);
                assertFalse(folder + " " + name, text.trim().isEmpty() || text.contains("%"));
                assertNotEquals(folder + " " + name + ": not the line of a leave", s.get("group_send_left_group"),
                                text);
                if (!"values".equals(folder))
                {
                    assertNotEquals(folder + " " + name, en.get(name), text);
                }
            }
            assertNotEquals(folder, s.get(LINES[0]), s.get(LINES[1]));
            languages++;
        }
        assertEquals("36 languages and English", 37, languages);
    }

    private static Map<String, String> strings(final File dir)
    {
        final Map<String, String> out = new HashMap<>();
        final File[] files = dir.listFiles((d, name) -> name.endsWith(".xml"));
        assertNotNull(dir.getPath(), files);
        for (final File file : files)
        {
            try
            {
                final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                        .getElementsByTagName("string");
                for (int i = 0; i < nodes.getLength(); i++)
                {
                    final Element e = (Element) nodes.item(i);
                    out.put(e.getAttribute("name"), e.getTextContent());
                }
            }
            catch (Exception e)
            {
                throw new AssertionError(file.getPath(), e);
            }
        }
        return out;
    }

    private static File res()
    {
        final File here = new File(RES);
        return here.isDirectory() ? here : new File("app/" + RES);
    }
}
