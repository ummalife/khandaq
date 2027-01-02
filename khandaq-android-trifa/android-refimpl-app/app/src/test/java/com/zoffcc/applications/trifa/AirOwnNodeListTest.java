package com.zoffcc.applications.trifa;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (UX-1, NET-01): while our own node is offline, connecting or behind a restricted network, nothing of the
 * others' presence is known (head-and-field, "Our own node is off or connecting"): a row of the chat list says nothing
 * of presence (no "online", no "6 online"), the sections by presence give way to one section, Chats, and the dossier of
 * a person shows no link and nobody online now. AirModelTest covers the rules; the list, the adapter and the panel need
 * an activity, so their wiring is read from the sources, as AirOwnNodeHeaderTest reads the header's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirOwnNodeListTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    @Test
    public void a_row_says_nothing_of_presence_while_our_node_is_not_online()
    {
        final Context context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        for (final AirModel.NetworkState own : Arrays.asList(AirModel.NetworkState.OFFLINE,
                                                             AirModel.NetworkState.CONNECTING,
                                                             AirModel.NetworkState.RESTRICTED))
        {
            for (final AirModel.Reach reach : Arrays.asList(AirModel.Reach.DIRECT, AirModel.Reach.RELAY,
                                                            AirModel.Reach.CONNECTING, AirModel.Reach.away(60),
                                                            AirModel.Reach.group(3), AirModel.Reach.group(0)))
            {
                assertEquals(reach + " with our node " + own, "", AirUi.reachText(context, reach.known(own)));
            }
        }
        assertEquals("3 online", AirUi.reachText(context, AirModel.Reach.group(3).known(AirModel.NetworkState.DIRECT)));
        assertEquals("online", AirUi.reachText(context, AirModel.Reach.DIRECT.known(AirModel.NetworkState.RELAY)));
    }

    @Test
    public void the_list_reads_our_node_once_and_every_row_takes_it()
    {
        final String repository = read(JAVA + "AirRepository.java");
        final String build = between(repository, "private static Data build(final Context context, final long now)",
                                     "return new Data(entries, requests, network,");
        // KHANDAQ (PRS-03, the owner's task 36): read once, as the list shows it: held in the first seconds after it
        // came online, until the contacts' reports settle (AirPresenceSettling, AirPresenceSettlingTest).
        final int network = build.indexOf("final AirModel.NetworkState network = OWN_NODE_SHOWN.ownNode(");
        assertTrue(network > 0);
        // As the app reads it everywhere (AirNetworkActivity.stateNow; the check of a return: LoopPauseWiringTest).
        assertEquals(build.indexOf("AirNetworkActivity.stateNow()"),
                     build.lastIndexOf("AirNetworkActivity.stateNow()"));
        assertTrue(build.indexOf("AirNetworkActivity.stateNow()") > network);
        assertTrue(build.indexOf("settleLaterOnWorker();") > build.indexOf("AirNetworkActivity.stateNow()"));
        assertEquals(-1, build.indexOf("AirModel.NetworkState.from("));
        // The log says what the list shows of presence, from the rows as they go to the screen.
        assertTrue(build.trim().endsWith("logPresence(network, entries);"));
        final String load = between(build, "pinEntries(context, entries, sources, reads.whole());", "AirRequestStore.forget(");
        assertTrue(load.contains("entries.set(i, entries.get(i).known(network));"));
        // KHANDAQ (NET-01): a person's row takes it before its mark and its count in transit are made.
        final int row = build.indexOf("friendEntry(context, friend, publicKey, now, nowSeconds, selfLinkSettling,");
        assertTrue(row > network);
        assertTrue(build.contains("network, count(directTransit, publicKey), photos, nameUses);"));
        final String entry = between(repository, "private static AirModel.Entry friendEntry(",
                                     "private static AirModel.Reach friendReach(");
        final int known = entry.indexOf(
                "final AirModel.Reach reach = friendReach(friend, publicKey, nowSeconds, selfLinkSettling).known(network);");
        assertTrue(known > 0);
        assertTrue(entry.indexOf("directDelivery(last, reach.isLive())") > known);
        assertTrue(entry.indexOf("reach.messagesInTransit(transitCount)") > known);
        // The line of our node over the list and the rows read the same state.
        assertTrue(repository.contains("return new Data(entries, requests, network, name,"));

        final String fragment = read(JAVA + "AirFragment.java");
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): and the setting it was read with.
        assertTrue(fragment.contains("filter, needle, current.network,"));
        assertTrue(fragment.replaceAll("\\s+", "").contains("filter,needle,current.network,current.seenBy);"));

        final String adapter = read(JAVA + "AirAdapter.java");
        final String headings = between(adapter, "private int sectionTitle(", "final class RequestHolder");
        assertTrue(headings.contains("case CHATS:"));
        assertTrue(headings.substring(headings.indexOf("case CHATS:")).trim()
                           .contains("return R.string.tab_chats;"));
        assertEquals(headings.indexOf("return R.string.tab_chats;"),
                     headings.indexOf("return", headings.indexOf("case CHATS:")));

        // The heading is the word the tab of the chats has, in every language the app ships.
        for (final String locale : LOCALES)
        {
            assertFalse(locale, string(locale, "tab_chats").trim().isEmpty());
        }
        assertEquals("Chats", string("values", "tab_chats"));
    }

    @Test
    public void a_person_s_dossier_shows_no_link_while_our_node_is_not_online()
    {
        final String panel = read(JAVA + "AirChatPanel.java");
        final String content = between(panel, "private AirDossier.Content dossierContent(", "private String dayText(");
        final int own = content.indexOf("final AirModel.Reach reach = s.reach.known(own);");
        assertTrue(own > 0);
        assertTrue(content.indexOf("final AirModel.NetworkState own = AirNetworkActivity.stateNow();") < own);
        assertTrue(content.contains("AirConversationModel.LinkState.of(reach);"));
        // KHANDAQ (task 19A, MSG-22): "online now" went with the day strip; the link is all the dossier says of it.
        assertFalse(content.contains("s.reach.isLive()"));
        assertFalse(content.contains("LinkState.of(s.reach)"));

        // Our own node is in no snapshot: with nothing else changed, the open dossier follows it all the same.
        final String apply = between(panel, "private void apply(final Snapshot next)", "private void bindHeaderOnly()");
        final String same = between(apply, "if (same)", "boolean reloaded = false;");
        assertTrue(same.contains("AirConversationModel.nodeOnline(AirNetworkActivity.stateNow()) != dossierNodeOnline"));
        assertTrue(same.contains("dossier.bind(dossierContent(next));"));
        assertTrue(content.contains("dossierNodeOnline = AirConversationModel.nodeOnline(own);"));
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
            final NodeList all = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    new File("src/main/res/" + locale + "/strings.xml")).getElementsByTagName("string");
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
