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
 * group screens, in words of their own. KHANDAQ (GRP-33, section 13): so are the words of the sheet, the member menu,
 * the ban list, the founder's items and of what cannot be made, each with the name it says where the English has one.
 */
public class GroupModerationWordsTest
{
    private static final String RES = "src/main/res";
    private static final String[] LINES = {"air_group_moderation_removed", "air_group_moderation_banned"};
    /** Section 13: the words of the screens, by name, in English. */
    private static final String[][] WORDS = {
            {"air_group_moderation_more_actions", "More actions"},
            {"air_group_moderation_delete_all_from", "Delete all from %1$s"},
            {"air_group_moderation_ban_who", "Ban %1$s"},
            {"air_group_moderation_continue", "Continue"},
            {"air_group_moderation_banned_toast", "%1$s is banned"},
            {"air_group_moderation_ban", "Ban"},
            {"air_group_moderation_ban_question", "Ban %1$s?"},
            {"air_group_moderation_ban_message", "They are removed from the group, and removed again whenever they "
                                                 + "come back with this key. Their messages stay. Joining again with "
                                                 + "a new key is not stopped."},
            {"air_group_moderation_unban", "Unban"},
            {"air_group_moderation_unban_question", "Unban %1$s?"},
            {"air_group_moderation_unbanned_toast", "%1$s is no longer banned"},
            {"air_group_moderation_banned_list", "Banned"},
            {"air_group_moderation_no_one_banned", "No one is banned"},
            {"air_group_moderation_founder_no_answer", "The founder did not answer"},
            {"air_group_moderation_not_done", "Not done. Try again."}};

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

    @Test
    public void the_english_words_of_the_screens_are_the_contracts()
    {
        final Map<String, String> en = strings(new File(res(), "values"));
        for (final String[] word : WORDS)
        {
            assertEquals(word[0], word[1], en.get(word[0]));
        }
    }

    @Test
    public void every_language_of_the_group_screens_has_the_words_of_the_screens_with_the_names_they_say()
    {
        final File[] dirs = res().listFiles(
                (d, name) -> name.startsWith("values") && new File(d, name + "/strings_air_groups.xml").isFile());
        assertNotNull(dirs);
        int languages = 0;
        for (final File dir : dirs)
        {
            final Map<String, String> s = strings(dir);
            final String folder = dir.getName();
            for (final String[] word : WORDS)
            {
                final String text = s.get(word[0]);
                assertNotNull(folder + " " + word[0], text);
                assertFalse(folder + " " + word[0], text.trim().isEmpty());
                // The name it says, once, where the English says one; no other placeholder.
                final int names = word[1].contains("%1$s") ? 1 : 0;
                assertEquals(folder + " " + word[0], names, text.split("%1\\$s", -1).length - 1);
                assertEquals(folder + " " + word[0], names, text.length() - text.replace("%", "").length());
                if (!"values".equals(folder))
                {
                    assertNotEquals(folder + " " + word[0], word[1], text);
                }
            }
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
