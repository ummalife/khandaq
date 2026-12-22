package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (03.12.2026, owner task 17): the line of a group's members and how many of them are online says nothing
 * more. The strip "Get it now", the tiles of the members online beside the words, is gone from the layout, the words
 * of every language and the panel. KHANDAQ (task 19A, GRP-14): the line is now the title's, under the group's name,
 * with no band under the bar; the line under the field keeps only what keeps a message from going
 * (GroupCountsInTitleTest). Read from the sources, as the other audit tests do.
 */
public class AirGroupBandNoStripTest
{
    private static final String MAIN = "src/main/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    @Test
    public void the_line_of_a_group_is_its_members_and_nothing_more()
    {
        final String layout = read(MAIN + "res/layout/activity_group_message_list.xml");
        final String title = between(layout, "android:id=\"@+id/ml_header_group_info_tap\"",
                                     "android:id=\"@+id/air_group_rule\"");
        assertTrue(title.contains("android:id=\"@+id/air_group_counts\""));
        assertFalse(layout.contains("air_group_band"));
        for (final String gone : new String[]{"air_group_reach_row", "air_group_get_now", "air_group_tiles"})
        {
            assertFalse(gone, layout.contains(gone));
        }

        for (final String locale : LOCALES)
        {
            final String strings = read(MAIN + "res/" + locale + "/strings_air.xml");
            assertFalse(locale, strings.contains("name=\"air_group_get_now"));
            // The line under the field stays for the waiting kinds.
            assertTrue(locale, strings.contains("name=\"air_group_hint_none\""));
            assertFalse(locale, strings.contains("name=\"air_group_hint_one_other\""));
        }

        final String panel = read(MAIN + "java/com/zoffcc/applications/trifa/AirGroupPanel.java");
        assertFalse(panel.contains("showTiles("));
        assertFalse(panel.contains("getNowSpoken("));
        assertFalse(read(MAIN + "java/com/zoffcc/applications/trifa/AirGroupModel.java").contains("reachableNow("));
        // What TalkBack says of the title: the group's name and the line, no names of members.
        final String show = between(panel, "void show(final Snapshot s)", "static String headerText(");
        assertTrue(show.contains("appendSentence(title, header, SpokenJoin.of(activity));\n"
                                 + "        setDescription(infoTap, title.toString());"));
        assertTrue(show.contains("setText(counts, s.left || !nodeOnline ? header"));
    }

    private static String between(final String source, final String from, final String to)
    {
        final int start = source.indexOf(from);
        assertTrue(from, start >= 0);
        final int end = source.indexOf(to, start);
        assertTrue(to, end > start);
        return source.substring(start, end);
    }

    private static String read(final String path)
    {
        try
        {
            return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
        }
        catch (final Exception e)
        {
            throw new AssertionError(path, e);
        }
    }
}
