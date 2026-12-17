package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, MSG-22): a person's presence stands in one place, the line under their name in the title of the
 * conversation: "online", "typing", "offline for 25 minutes". No band under the bar (its link mark, presence line,
 * day strip and the hint beside it), no "since 9:40" and no ", direct link", nothing about presence under the field,
 * and no "Last 24 hours" in the dossier: the link stays there, its only place. The screens need an activity, so
 * their wiring is read from the sources and the layouts, as the other audit tests do; the unit tests run without the
 * app's resources, so the words are read from the strings themselves.
 */
public class PresenceInTitleTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    /** The words that went with the band, the day strip, "since" and the line under the field, in every language. */
    private static final String[] GONE_STRINGS = {
            "air_presence_direct", "air_presence_direct_since_format", "air_presence_relay",
            "air_presence_relay_since_format", "air_link_direct", "air_link_relay", "air_link_none", "air_day_title",
            "air_day_range_format", "air_day_a11y_format", "air_day_a11y_none", "air_day_now_online",
            "air_day_best_format", "air_day_empty", "air_day_hint_ranges_format", "air_day_note",
            "air_compose_hint_live_format", "air_compose_hint_wait_format", "air_compose_hint_wait_link_format",
            "air_dossier_day_title", "air_dossier_best_format"};

    /** What stays: the words of the line, our own node under the field, Saved Messages, the dossier's link. */
    private static final String[] KEPT_STRINGS = {
            "air_reach_live", "air_presence_typing", "air_presence_pending", "air_presence_in_group_format",
            "air_presence_away_long", "air_compose_hint_saved", "air_compose_hint_self_offline",
            "air_compose_hint_self_connecting", "air_dossier_link_direct", "air_dossier_link_relay",
            "air_dossier_link_none", "air_day_today", "air_day_yesterday"};

    @Test
    public void the_band_under_the_bar_is_gone_and_the_line_under_the_name_is_in_the_title()
    {
        final Document layout = xml(RES + "layout/activity_message_list.xml");
        for (final String id : new String[]{"air_chat_band", "air_chat_link", "air_chat_presence", "air_chat_strip",
                                            "air_chat_strip_hint"})
        {
            assertFalse(id, hasId(layout.getDocumentElement(), id));
        }
        final Element tap = byId(layout.getDocumentElement(), "ml_header_profile_tap");
        assertNotNull(tap);
        // Under the name, inside what a tap on the title opens the dossier with; TalkBack hears it with the name.
        final Element line = byId(tap, "ml_presence_status");
        assertNotNull("the presence line is part of the title", line);
        assertEquals("no", line.getAttribute("android:importantForAccessibility"));

        final String panel = read(JAVA + "AirChatPanel.java");
        assertTrue(panel.contains("R.id.ml_presence_status"));
        for (final String id : new String[]{"R.id.air_chat_band", "R.id.air_chat_link", "R.id.air_chat_presence",
                                            "R.id.air_chat_strip", "R.id.air_chat_strip_hint"})
        {
            assertFalse(id, panel.contains(id));
        }
        // One tap opens the dossier: the title's.
        assertFalse(panel.contains("band.setOnClickListener"));
    }

    @Test
    public void online_is_one_plain_word_with_no_time_and_no_link()
    {
        final String panel = read(JAVA + "AirChatPanel.java");
        final String presence = between(panel, "private String presenceText(", "private String awayText(");
        assertTrue(presence.contains("R.string.air_reach_live"));
        assertFalse(presence.contains("since"));
        assertFalse(presence.contains("air_presence_direct"));
        assertFalse(presence.contains("air_presence_relay"));
        assertFalse(panel.contains("onlineSince"));
        assertFalse(panel.contains("AirContactMarks.hours("));

        final String model = read(JAVA + "AirConversationModel.java");
        final String line = between(model, "static final class PresenceLine", "static boolean nodeOnline(");
        assertFalse(line.contains("DIRECT_SINCE"));
        assertFalse(line.contains("RELAY_SINCE"));
        assertFalse(line.contains("sinceMs"));
        assertFalse(model.contains("class DayStrip"));
        assertFalse(model.contains("static int[] bestHours("));
        assertFalse(new File(JAVA + "AirDayStripView.java").exists());
    }

    @Test
    public void nothing_about_presence_under_the_field()
    {
        final String model = read(JAVA + "AirConversationModel.java");
        // The kinds of the line; the dot LIVE stays, a group's (AirGroupModel.Reach.dot).
        final String hint = between(between(model, "static final class ComposeHint", "public boolean equals("),
                                    "enum Kind", "enum Dot");
        for (final String kind : new String[]{"LIVE,", "WAIT,", "WAIT_LINK,"})
        {
            assertFalse(kind, hint.contains("        " + kind));
        }
        final String panel = read(JAVA + "AirChatPanel.java");
        final String bind = between(panel, "private void bindComposeHint(", "static int ownNodeText(");
        assertFalse(bind.contains("air_compose_hint_live_format"));
        assertFalse(bind.contains("air_compose_hint_wait_format"));
        assertFalse(bind.contains("air_compose_hint_wait_link_format"));
        // What stays: our own node first, and the note of Saved Messages.
        assertTrue(bind.contains("AirConversationModel.ComposeHint.ownNode(AirNetworkActivity.stateNow())"));
        assertTrue(bind.contains("R.string.air_compose_hint_saved"));
    }

    @Test
    public void the_dossier_keeps_its_link_and_has_no_last_24_hours()
    {
        final Document dossier = xml(RES + "layout/air_dossier.xml");
        for (final String id : new String[]{"air_dossier_day_title", "air_dossier_strip", "air_dossier_best"})
        {
            assertFalse(id, hasId(dossier.getDocumentElement(), id));
        }
        // Redesign v2 (C08, W1): the link in words on its card; the path picture left the profile.
        assertFalse(hasId(dossier.getDocumentElement(), "air_dossier_path"));
        assertTrue(hasId(dossier.getDocumentElement(), "air_dossier_link_text"));
        final String source = read(JAVA + "AirDossier.java");
        assertFalse(source.contains("AirDayStripView"));
        assertFalse(source.contains("air_dossier_day_title"));
        assertTrue(source.contains("linkText.setText(content.linkText);"));
    }

    @Test
    public void the_words_that_went_are_gone_in_every_language_and_the_rest_stay()
    {
        for (final String locale : LOCALES)
        {
            final String strings = read(RES + locale + "/strings_air.xml");
            for (final String name : GONE_STRINGS)
            {
                assertFalse(locale + ": " + name, strings.contains("name=\"" + name + "\""));
            }
            for (final String name : KEPT_STRINGS)
            {
                assertTrue(locale + ": " + name, strings.contains("name=\"" + name + "\""));
            }
            // The toggle of the title no longer promises the last 24 hours.
            final String toggle = string(strings, "air_chat_dossier_hint");
            assertFalse(locale + ": " + toggle, toggle.contains("24"));
        }
    }

    // ---- helpers ----

    private static String string(final String strings, final String name)
    {
        final int at = strings.indexOf("name=\"" + name + "\">");
        assertTrue(name, at >= 0);
        final int from = strings.indexOf('>', at) + 1;
        return strings.substring(from, strings.indexOf("</string>", from));
    }

    static String between(final String source, final String from, final String to)
    {
        final int start = source.indexOf(from);
        assertTrue(from, start >= 0);
        final int end = source.indexOf(to, start);
        assertTrue(to, end > start);
        return source.substring(start, end);
    }

    static String read(final String path)
    {
        return ChatPinsTest.read(path);
    }

    static Document xml(final String path)
    {
        try
        {
            return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File(path));
        }
        catch (final Exception e)
        {
            throw new AssertionError(path, e);
        }
    }

    static boolean hasId(final Element root, final String id)
    {
        return byId(root, id) != null;
    }

    /** The element under {@code root} (itself included) whose android:id is {@code id}, null for none. */
    static Element byId(final Element root, final String id)
    {
        final String declared = root.getAttribute("android:id");
        if (declared.equals("@+id/" + id) || declared.equals("@id/" + id))
        {
            return root;
        }
        final NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++)
        {
            final Node child = children.item(i);
            if (child instanceof Element)
            {
                final Element found = byId((Element) child, id);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }
}
