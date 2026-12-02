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
 * KHANDAQ (UX-1, 02.12.2026): the line under the field speaks for our own node first, in a person's chat and in a
 * group, while it is offline or connecting (AirConversationModel.ComposeHint.ownNode, the rule of iOS). The person
 * was said to be offline when this phone was the one without a network. The panels need an activity, so their
 * wiring is read from the sources, as the other audit tests do; the unit tests run without the resources of the
 * app (no includeAndroidResources), so the words are read from the strings themselves. AirConversationModelTest
 * covers the rule.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirOwnNodeHintTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    private static final String OWN_NODE = "AirConversationModel.ComposeHint.ownNode(AirNetworkActivity.stateNow())";

    @Test
    public void the_words_follow_the_state_of_our_own_node()
    {
        assertEquals(R.string.air_compose_hint_self_connecting, words(AirModel.NetworkState.CONNECTING));
        assertEquals(R.string.air_compose_hint_self_connecting, words(AirModel.NetworkState.RESTRICTED));
        assertEquals(R.string.air_compose_hint_self_offline, words(AirModel.NetworkState.OFFLINE));
    }

    @Test
    public void a_person_s_chat_asks_our_own_node_first_but_not_in_saved_messages_nor_for_a_removed_contact()
    {
        final String panel = read(JAVA + "AirChatPanel.java");
        final String bind = between(panel, "private void bindComposeHint(", "static int ownNodeText(");
        final int own = bind.indexOf(OWN_NODE);
        final int person = bind.indexOf("AirConversationModel.ComposeHint.make(saved, s.exists, s.reach,");
        assertTrue(own > 0);
        assertTrue(person > own);
        // Saved Messages never leave the phone, and nothing goes to a removed contact.
        assertTrue(bind.contains("ownNode = saved || !s.exists ? null"));
        assertTrue(bind.contains("composeHint = ownNode != null ? ownNode"));
        assertTrue(bind.contains("case SELF_CONNECTING:"));
        assertTrue(bind.contains("case SELF_OFFLINE:"));
        assertTrue(bind.contains("text = activity.getString(ownNodeText(composeHint));"));
    }

    @Test
    public void a_group_asks_our_own_node_before_its_members_with_the_dot_of_waiting()
    {
        final String panel = read(JAVA + "AirGroupPanel.java");
        final String showHint = between(panel, "private void showHint(", "private void showDot(");
        final int own = showHint.indexOf(OWN_NODE);
        final int members = showHint.indexOf("hintText(activity, reach)");
        assertTrue(own > 0);
        assertTrue(members > own);
        final String ownLine = showHint.substring(own, members);
        assertTrue(ownLine.contains("activity.getString(AirChatPanel.ownNodeText(ownNode))"));
        assertTrue(ownLine.contains("showDot(R.color.kq_transit);"));
        assertTrue(ownLine.contains("return;"));
        // A notice keeps the line until it ends, our node's words too.
        assertTrue(showHint.indexOf("notice.isShown()") < own);
    }

    @Test
    public void the_words_are_those_of_ios_in_every_language_the_app_ships()
    {
        assertEquals("Waits in transit: the app is connecting. It will go on its own",
                     string("values", "air_compose_hint_self_connecting"));
        assertEquals("Waits in transit: this phone has no network. It will go on its own",
                     string("values", "air_compose_hint_self_offline"));
        for (final String locale : LOCALES)
        {
            final String connecting = string(locale, "air_compose_hint_self_connecting");
            final String offline = string(locale, "air_compose_hint_self_offline");
            assertFalse(locale, connecting.trim().isEmpty());
            assertFalse(locale, offline.trim().isEmpty());
            assertNotEquals(locale, connecting, offline);
            if (!"values".equals(locale))
            {
                assertNotEquals(locale, string("values", "air_compose_hint_self_connecting"), connecting);
                assertNotEquals(locale, string("values", "air_compose_hint_self_offline"), offline);
            }
        }
    }

    private static int words(final AirModel.NetworkState state)
    {
        return AirChatPanel.ownNodeText(AirConversationModel.ComposeHint.ownNode(state));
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
