package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (UX-1, 02.12.2026): while our own node is offline, connecting or behind a restricted network, the status
 * line of a conversation's header says the state of our node in the words of the Network screen, in place of
 * presence: no "online", no time away and no count, no link mark, no tile of who gets a message now
 * (head-and-field, "Our own node is off or connecting"). toxcore keeps a group connected for a while after the
 * network goes, so a group said "6 online now" with no network. The panels need an activity, so their wiring is
 * read from the sources, as the other audit tests do; the unit tests run without the resources of the app, so the
 * words are read from the strings themselves. AirConversationModelTest covers the rule.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirOwnNodeHeaderTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    @Test
    public void the_words_are_the_titles_of_the_network_screen()
    {
        assertEquals(R.string.air_network_title_offline, AirNetworkActivity.titleOf(AirModel.NetworkState.OFFLINE));
        assertEquals(R.string.air_network_title_restricted,
                     AirNetworkActivity.titleOf(AirModel.NetworkState.RESTRICTED));
        assertEquals(R.string.air_network_title_connecting,
                     AirNetworkActivity.titleOf(AirModel.NetworkState.CONNECTING));
        assertEquals("No network", string("values", "air_network_title_offline"));
        assertEquals("No connection through this internet", string("values", "air_network_title_restricted"));
        assertEquals("Connecting", string("values", "air_network_title_connecting"));
        for (final String locale : LOCALES)
        {
            final String offline = string(locale, "air_network_title_offline");
            final String restricted = string(locale, "air_network_title_restricted");
            final String connecting = string(locale, "air_network_title_connecting");
            assertFalse(locale, offline.trim().isEmpty());
            assertFalse(locale, restricted.trim().isEmpty());
            assertFalse(locale, connecting.trim().isEmpty());
            assertNotEquals(locale, offline, connecting);
            assertNotEquals(locale, offline, restricted);
            assertNotEquals(locale, restricted, connecting);
        }
    }

    @Test
    public void a_person_s_header_speaks_for_our_node_before_presence()
    {
        final String panel = read(JAVA + "AirChatPanel.java");

        final String presence = between(panel, "private String presenceText(", "private String awayText(");
        final int own = presence.indexOf("if (!AirConversationModel.nodeOnline(own))");
        final int words = presence.indexOf("AirConversationModel.PresenceLine.of(");
        assertTrue(own > 0);
        assertTrue(words > own);
        assertTrue(presence.substring(own, words).contains("return activity.getString(AirNetworkActivity.titleOf(own));"));
        // Saved Messages and a removed contact have no presence line at all, our node on or off.
        assertTrue(presence.indexOf("if (saved || !s.exists)") < own);

        final String band = between(panel, "private void bindBand(", "private String presenceText(");
        assertTrue(band.contains("final AirModel.NetworkState own = AirNetworkActivity.stateNow();"));
        assertTrue(band.contains("nodeOnline ? AirConversationModel.LinkState.of(s.reach)"));
        assertTrue(band.contains(": AirConversationModel.LinkState.NONE;"));
        // The strip says "Online now" only while live.
        assertTrue(band.contains("final boolean live = nodeOnline && s.reach.isLive();"));
        assertTrue(band.contains("presenceText(s, own)"));

        // What TalkBack says for the title: the same words.
        final String header = between(panel, "private void bindHeader(", "private static String photoKey(");
        assertTrue(header.contains("presenceText(s, AirNetworkActivity.stateNow())"));
    }

    @Test
    public void a_group_s_header_has_no_count_and_no_tile_while_our_node_is_off()
    {
        final String panel = read(JAVA + "AirGroupPanel.java");
        final String show = between(panel, "void show(final Snapshot s)", "static String headerText(");
        final int own = show.indexOf("final AirModel.NetworkState own = AirNetworkActivity.stateNow();");
        assertTrue(own > 0);
        assertTrue(show.contains("nodeOnline ? headerText(activity, s.reach)"));
        assertTrue(show.contains(": activity.getString(AirNetworkActivity.titleOf(own));"));
        assertTrue(show.contains("nodeOnline && s.reach.connected"));
        assertTrue(show.indexOf("setText(counts, header);") > own);
        // The tiles of who gets a message now are drawn from that list only.
        assertTrue(show.indexOf("showTiles(s.groupId, reachable);") > show.indexOf("nodeOnline && s.reach.connected"));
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

    private static String string(final String locale, final String name)
    {
        try
        {
            final Document strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    new File("src/main/res/" + locale + "/strings_air.xml"));
            final NodeList all = strings.getElementsByTagName("string");
            for (int i = 0; i < all.getLength(); i++)
            {
                final Element one = (Element) all.item(i);
                if (name.equals(one.getAttribute("name")))
                {
                    return one.getTextContent();
                }
            }
        }
        catch (final Exception e)
        {
            throw new AssertionError(locale, e);
        }
        throw new AssertionError(locale + " has no " + name);
    }
}
