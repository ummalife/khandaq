package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C11 Network; DIFFS.md W1, main's decisions 17.12.2026): the kit's Network. Its block on top,
 * the network glyph on the hero disc over the state of our node ("Online", as the card of Settings says it), then
 * Connection with the kit's glyph and the link as its value; the expert switches stay below on a card of their own,
 * Tor and the own proxy together under the heading Proxy, and the log for support alone with the kit's notebook. Every
 * row, its line and Restore stay; the proxy rows stay on the Network screen (docs/PARITY-settings.md, The proxy).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SettingsNetworkKitTest
{
    // The app's words, read from its sources: the resources of the app are not in the tests.
    private final Context context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());

    @Test
    public void connection_says_the_link_while_online_and_the_state_otherwise()
    {
        assertEquals(context.getString(R.string.air_network_link_direct),
                     SettingsTabFragment.connectionValue(context, AirModel.NetworkState.DIRECT));
        assertEquals(context.getString(R.string.air_network_link_relay),
                     SettingsTabFragment.connectionValue(context, AirModel.NetworkState.RELAY));
        for (final AirModel.NetworkState state : new AirModel.NetworkState[]{AirModel.NetworkState.CONNECTING,
                                                                            AirModel.NetworkState.OFFLINE,
                                                                            AirModel.NetworkState.RESTRICTED})
        {
            assertEquals(state.name(), AirUi.networkText(context, state),
                         SettingsTabFragment.connectionValue(context, state));
        }
        // The block over it says Online for both links, as the kit and the card of Settings.
        assertEquals(context.getString(R.string.air_you_presence_online),
                     AirProfileCard.stateWords(context, AirModel.NetworkState.RELAY));
    }

    @Test
    public void the_heading_says_the_state_as_a_title_not_the_lower_case_line()
    {
        // QA 20.12.2026 (API 30, ru): on a network that let nothing through, the heading read the card's lower-case
        // line, "no connection through this internet".
        for (final AirModel.NetworkState state : new AirModel.NetworkState[]{AirModel.NetworkState.DIRECT,
                                                                            AirModel.NetworkState.RELAY})
        {
            assertEquals(state.name(), context.getString(R.string.air_you_presence_online),
                         SettingsTabFragment.networkHeading(context, state));
        }
        final AirModel.NetworkState[] away = {AirModel.NetworkState.CONNECTING, AirModel.NetworkState.OFFLINE,
                                              AirModel.NetworkState.RESTRICTED};
        final String[] titles = {"air_network_title_connecting", "air_network_title_offline",
                                 "air_network_title_restricted"};
        for (int i = 0; i < away.length; i++)
        {
            final AirModel.NetworkState state = away[i];
            final String heading = SettingsTabFragment.networkHeading(context, state);
            assertEquals(state.name(), context.getString(AirNetworkActivity.titleOf(state)), heading);
            assertEquals(state.name(), GroupRelayedHistoryTest.AppStrings.value(titles[i]), heading);
            assertFalse(state.name(), heading.equals(AirUi.networkText(context, state)));
            // The title starts as a heading in every language the parity tests read; a script without case passes.
            for (final String folder : SettingsParitySource.LANGUAGES)
            {
                final String title = SettingsParitySource.string(folder, titles[i]);
                assertTrue(folder + " " + titles[i], title != null && !title.isEmpty()
                                                     && !Character.isLowerCase(title.codePointAt(0)));
            }
        }
    }

    @Test
    public void the_block_and_connection_stand_on_top()
    {
        final String tab = java("SettingsTabFragment.java");
        final String rows = body(tab, "private void addNetworkRows(final Context context)");
        final int block = rows.indexOf("AirScreenKit.addSection(sectionTop, null, null, "
                                       + "AirScreenKit.heroDisc(context, R.drawable.kq_ic_network), networkState);");
        final int connection = rows.indexOf("AirScreenKit.addSection(sectionTop, null, null, "
                                            + "AirScreenKit.plateOf(context, connectionRow));");
        assertTrue(block > 0 && connection > block);
        assertTrue(rows.contains("networkState = AirScreenKit.pageTitle(context, networkHeading(context, "
                                 + "AirNetworkActivity.stateNow()));"));
        assertTrue(rows.contains("}).icon(R.drawable.kq_ic_network);"));
        // The poll writes both when the state moves, and the screen's rows drop them.
        final String poll = body(tab, "private final Runnable connectionPoll = new Runnable()");
        assertTrue(poll.contains("connectionRow.setValue(connectionValue(context, state));"));
        assertTrue(poll.contains("networkState.setText(networkHeading(context, state));"));
        final String drop = body(tab, "private void dropSectionRows()");
        assertTrue(drop.contains("connectionRow = null; shownConnectionState = null; networkState = null;"));
        assertFalse(tab.contains("shownConnectionTitle"));
    }

    @Test
    public void the_proxies_and_the_log_stand_on_cards_of_their_own()
    {
        assertTrue(SettingsActivity.GeneralPreferenceFragment.opensCard("orbot_enabled"));
        assertTrue(SettingsActivity.GeneralPreferenceFragment.opensCard("network_diagnostics"));
        for (final String key : new String[]{NetworkDefaults.UDP, NetworkDefaults.IPV6, NetworkDefaults.LAN,
                                             "force_udp_only", SocksProxy.PREF_OWN_ENABLED, SocksProxy.PREF_OWN_HOST})
        {
            assertFalse(key, SettingsActivity.GeneralPreferenceFragment.opensCard(key));
            assertEquals(key, 0, SettingsActivity.GeneralPreferenceFragment.rowGlyph(key));
        }
        assertEquals(R.string.air_network_proxy, SettingsActivity.GeneralPreferenceFragment.cardHeading("orbot_enabled"));
        assertEquals(0, SettingsActivity.GeneralPreferenceFragment.cardHeading("network_diagnostics"));
        assertEquals(R.drawable.kq_ic_notebook_text,
                     SettingsActivity.GeneralPreferenceFragment.rowGlyph("network_diagnostics"));
        // Tor comes first among the proxies, the own proxy after it, the log last: the order of the contract.
        final String keys = body(java("SettingsActivity.java"), "private static final String[][] SECTION_KEYS =");
        final int direct = keys.indexOf("\"force_udp_only\"");
        final int tor = keys.indexOf("\"orbot_enabled\"");
        final int own = keys.indexOf("SocksProxy.PREF_OWN_ENABLED");
        final int log = keys.indexOf("\"network_diagnostics\"");
        assertTrue(direct > 0 && tor > direct && own > tor && log > own);
        assertEquals(1, SettingsActivity.GeneralPreferenceFragment.platesIn(SettingsSection.NETWORK));

        final String build = body(java("SettingsActivity.java"), "private void buildAirRows()");
        assertTrue(build.contains("if (opensCard(key)) { addPlate(column, title, rows); rows.clear(); "
                                  + "title = cardHeading(key) == 0 ? null : getString(cardHeading(key)); }"));
        assertTrue(build.contains("if (row instanceof AirSettingRow && rowGlyph(key) != 0) { "
                                  + "((AirSettingRow) row).icon(rowGlyph(key)); }"));
    }
}
