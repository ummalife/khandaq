package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (03.12.2026, owner task 17): the band under a group's name is the line of its members and how many of them
 * are online, and a tap on it opens the dossier. The strip "Get it now", the tiles of the members online beside the
 * words, is gone from the layout, the words of every language and the panel; the line under the field still says who
 * gets a message. Read from the sources, as the other audit tests do.
 */
public class AirGroupBandNoStripTest
{
    private static final String MAIN = "src/main/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    @Test
    public void the_band_of_a_group_is_its_line_of_members_and_nothing_more()
    {
        final String layout = read(MAIN + "res/layout/activity_group_message_list.xml");
        final String band = between(layout, "android:id=\"@+id/air_group_band\"", "android:id=\"@+id/air_group_rule\"");
        assertTrue(band.contains("android:id=\"@+id/air_group_counts\""));
        for (final String gone : new String[]{"air_group_reach_row", "air_group_get_now", "air_group_tiles"})
        {
            assertFalse(gone, layout.contains(gone));
        }

        for (final String locale : LOCALES)
        {
            final String strings = read(MAIN + "res/" + locale + "/strings_air.xml");
            assertFalse(locale, strings.contains("name=\"air_group_get_now"));
            // The line under the field stays.
            assertTrue(locale, strings.contains("name=\"air_group_hint_one_other\""));
        }

        final String panel = read(MAIN + "java/com/zoffcc/applications/trifa/AirGroupPanel.java");
        assertFalse(panel.contains("showTiles("));
        assertFalse(panel.contains("getNowSpoken("));
        assertFalse(read(MAIN + "java/com/zoffcc/applications/trifa/AirGroupModel.java").contains("reachableNow("));
        // What TalkBack says of the band: the group's name and the line, no names of members.
        final String show = between(panel, "void show(final Snapshot s)", "static String headerText(");
        assertTrue(show.contains("appendSentence(spoken, header);\n        setDescription(band, spoken.toString());"));
        assertTrue(show.contains("setText(counts, header);"));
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
