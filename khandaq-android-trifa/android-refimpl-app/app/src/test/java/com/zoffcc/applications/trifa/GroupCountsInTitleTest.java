package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, GRP-14): a group's header says "128 members, 37 online" on the line under its name, in the
 * title, with no band under the bar and no "now". Under the field only what keeps a message from going now stays:
 * no connection to the group, alone in it, nobody online. The live words ("4 of 8 get it now", "The other member is
 * online and gets it now") go: who gets a message is the group dossier's. The kinds stay computed (MEMBERS.md, its
 * vectors unchanged): the dossier's note says the waiting ones.
 */
public class GroupCountsInTitleTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    /** "now" in each language, as the header said it. */
    private static final String[][] NOW = {{"values", "now"}, {"values-ru", "сейчас"}, {"values-ar", "الآن"},
                                           {"values-zh-rCN", "当前"}};

    @Test
    public void the_counts_are_the_line_under_the_name_and_the_band_is_gone()
    {
        final Element root = PresenceInTitleTest.xml(RES + "layout/activity_group_message_list.xml")
                .getDocumentElement();
        assertFalse(PresenceInTitleTest.hasId(root, "air_group_band"));
        final Element tap = PresenceInTitleTest.byId(root, "ml_header_group_info_tap");
        assertNotNull(tap);
        final Element counts = PresenceInTitleTest.byId(tap, "air_group_counts");
        assertNotNull("the counts are part of the title", counts);
        assertEquals("no", counts.getAttribute("android:importantForAccessibility"));

        final String panel = PresenceInTitleTest.read(JAVA + "AirGroupPanel.java");
        assertFalse(panel.contains("R.id.air_group_band"));
        // One tap opens the dossier: the title's.
        assertFalse(panel.contains("band.setOnClickListener"));
        assertTrue(panel.contains("setText(counts, s.left || !nodeOnline ? header"));
    }

    @Test
    public void the_header_says_members_and_online_without_now()
    {
        assertEquals("128 members, 37 online",
                     String.format(Locale.ROOT, string("values", "air_group_header_format"), "128 members", 37));
        assertEquals("128 members, only you online",
                     String.format(Locale.ROOT, string("values", "air_group_header_none_format"), "128 members"));
        assertEquals("only you online", string("values", "air_group_header_open_none"));
        for (final String[] language : NOW)
        {
            for (final String name : new String[]{"air_group_header_format", "air_group_header_none_format",
                                                  "air_group_header_open_none", "air_reach_group_online"})
            {
                final String words = string(language[0], name);
                assertFalse(language[0] + ": " + name + ": " + words, words.contains(language[1]));
            }
        }
    }

    @Test
    public void under_the_field_only_the_waiting_kinds_have_words()
    {
        final String panel = PresenceInTitleTest.read(JAVA + "AirGroupPanel.java");
        for (final String live : new String[]{"air_group_hint_one_other", "air_group_hint_all_format",
                                              "air_group_hint_format", "air_group_hint_open_format"})
        {
            assertFalse(live, panel.contains("R.string." + live) || panel.contains("R.plurals." + live));
        }
        for (final String waiting : new String[]{"air_group_hint_offline", "air_group_hint_alone",
                                                 "air_group_hint_none"})
        {
            assertTrue(waiting, panel.contains("R.string." + waiting));
        }
        for (final String locale : LOCALES)
        {
            final String strings = PresenceInTitleTest.read(RES + locale + "/strings_air.xml");
            for (final String live : new String[]{"air_group_hint_one_other", "air_group_hint_all_format",
                                                  "air_group_hint_format", "air_group_hint_open_format"})
            {
                assertFalse(locale + ": " + live, strings.contains("name=\"" + live + "\""));
            }
            for (final String waiting : new String[]{"air_group_hint_offline", "air_group_hint_alone",
                                                     "air_group_hint_none"})
            {
                assertTrue(locale + ": " + waiting, strings.contains("name=\"" + waiting + "\""));
            }
        }
    }

    private static String string(final String locale, final String name)
    {
        final String strings = PresenceInTitleTest.read(RES + locale + "/strings_air.xml");
        final int at = strings.indexOf("name=\"" + name + "\">");
        assertTrue(locale + ": " + name, at >= 0);
        final int from = strings.indexOf('>', at) + 1;
        return strings.substring(from, strings.indexOf("</string>", from));
    }
}
