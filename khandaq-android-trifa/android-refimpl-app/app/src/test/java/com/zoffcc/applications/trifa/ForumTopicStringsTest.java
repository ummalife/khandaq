package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md section 7, rules 54 and 55): the words a founder and a moderator manage
 * the topics with are in each of the 37 languages of the app, New topic in the four of section 7 as it says.
 */
public class ForumTopicStringsTest
{
    private static final String RES = "src/main/res/";
    private static final String[] NAMES = {"forum_topic_new", "forum_topic_rename", "forum_topic_close",
                                           "forum_topic_reopen", "forum_topic_name", "forum_topic_icon",
                                           "forum_topic_no_icon"};

    private static String word(final String folder, final String name)
    {
        final Matcher m = Pattern.compile("<string name=\"" + name + "\">([^<]+)</string>")
                                 .matcher(BubbleTokens.read(RES + folder + "/strings_forum_topics.xml"));
        assertTrue(folder + " " + name, m.find());
        return m.group(1);
    }

    @Test
    public void the_words_of_managing_topics_are_in_every_language_of_the_app()
    {
        int folders = 0;
        for (final String root : new String[]{"", "app/"})
        {
            final File[] all = new File(root + RES).listFiles();
            if (all == null)
            {
                continue;
            }
            for (final File folder : all)
            {
                if (!new File(folder, "strings_forum_topics.xml").isFile())
                {
                    continue;
                }
                folders++;
                for (final String name : NAMES)
                {
                    assertTrue(folder.getName() + " " + name, !word(folder.getName(), name).trim().isEmpty());
                }
            }
            break;
        }
        assertEquals(37, folders);
        assertEquals("New topic", word("values", "forum_topic_new"));
        assertEquals("\u041d\u043e\u0432\u0430\u044f \u0442\u0435\u043c\u0430", word("values-ru", "forum_topic_new"));
        assertEquals("\u0645\u0648\u0636\u0648\u0639 \u062c\u062f\u064a\u062f", word("values-ar", "forum_topic_new"));
        assertEquals("\u65b0\u8bdd\u9898", word("values-zh-rCN", "forum_topic_new"));
    }
}
