package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 54 to 61): where the person's own bootstrap nodes meet the passes,
 * the start, the settings and the screens.
 */
public class OwnBootstrapWiringTest
{
    private static String code(final String name) throws IOException
    {
        return bare(AntispamOnRequestTest.code(source(name)));
    }

    private static int count(final String text, final String part)
    {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    public void every_pass_reads_the_list_and_under_only_my_nodes_no_row_of_the_tables() throws IOException
    {
        final String service = code("TrifaToxService.java");
        final String nodes = body(service, "privatestaticList<BootstrapPlanner.Node>bootstrap_nodes(finallongnow_ms)");
        assertTrue(nodes, nodes.contains("own=OwnBootstrapNodesStore.nodes(settings);"
                                         + "only_mine=OwnBootstrapNodesStore.onlyMine(settings);"));
        // Whether Only my nodes is on cannot be told: no node, rather than the built-in ones.
        assertTrue(nodes, nodes.contains("catch(Exceptione){NetworkDiagnosticsLog.log(\"bootstrap_pass\","
                                         + "\"ownnodesunreadable:\"+e.getClass().getSimpleName());"
                                         + "returnCollections.emptyList();}"));
        for (final String udp : new String[]{"udp", "tcp"})
        {
            assertTrue(nodes, nodes.contains("finalList<BootstrapPlanner.Row>" + udp + "=only_mine?Collections."
                                             + "<BootstrapPlanner.Row>emptyList():bootstrap_rows(BootstrapNodeEntryDB"
                                             + ".rows_from_db(" + "udp".equals(udp) + "),lookup,now_ms);"));
        }
        assertTrue(nodes, nodes.endsWith(
                "returnOwnBootstrapPass.nodes(BootstrapNodeEntryDB.DEFAULT_NODE_INFO,BootstrapNodeEntryDB.FAST_NODES,"
                + "udp,tcp,own,only_mine,own_nodes_network(),name->bootstrap_hosts.addresses(name,lookup,now_ms),"
                + "bootstrap_ip());}"));
        // The one way to the nodes of a pass; the old keys are read nowhere but in their move.
        assertEquals(1, count(service, "bootstrap_nodes(started_ms)"));
        assertEquals(2, count(service, "bootstrap_nodes("));
        assertFalse(service.contains("PREF_KEY_CUSTOM_BOOTSTRAP"));
        assertFalse(service.contains("custom_bootstrap"));
    }

    @Test
    public void the_network_of_a_pass_is_the_one_tox_runs_with() throws IOException
    {
        final String network = body(code("TrifaToxService.java"),
                                    "staticOwnBootstrapPass.Networkown_nodes_network()");
        assertTrue(network, network.contains("if(MainActivity.PREF__own_proxy!=null||NetworkHold.held())"
                                             + "{proxy=OwnBootstrapNodes.Proxy.OWN;}"
                                             + "elseif(PREF__orbot_enabled){proxy=OwnBootstrapNodes.Proxy.TOR;}"));
        assertTrue(network, network.contains("returnnewOwnBootstrapPass.Network(MainActivity.PREF__udp_enabled==1,"
                                             + "PREF__ipv6_enabled,proxy,direct_connections_only());"));
    }

    @Test
    public void a_pass_tells_the_watch_what_it_saw_and_another_network_forgets_it() throws IOException
    {
        final String service = code("TrifaToxService.java");
        final String pass = body(service, "privatestaticvoidbootstrap_pass(finalbooleanfast_only_asked)");
        assertTrue(pass, pass.contains("finalBootstrapPlanner.Passpass=bootstrap_planner.plan(nodes,report,started_ms,"
                                       + "fast_only,!direct_connections_only(),online);"
                                       + "own_nodes_saw(report,pass.relays,started_ms);"));
        assertTrue(service.contains("if(reason==ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE)"
                                    + "{bootstrap_hosts.forget();own_nodes_watch.forget();}"));
        // A screen reads the report again on the tox thread, as a pass does (rule 20).
        final String look = body(service, "staticvoidown_nodes_look()");
        assertTrue(look, look.startsWith("{tox_thread_tasks.run(\"own_nodes_look\",()->{"));
        // The states and the addresses look nothing up: a name stands for what was found so far.
        assertTrue(body(service, "privatestaticMap<String,List<String>>own_relay_endpoints(")
                           .contains("OwnBootstrapPass.relayEndpoints(own,bootstrap_hosts::known)"));
        assertTrue(body(service, "staticList<OwnBootstrapNodes.State>own_node_states(")
                           .contains("bootstrap_hosts.lookupOf(n.address)"));
    }

    @Test
    public void the_start_moves_the_old_keys_and_tells_create_tox_of_only_my_nodes_before_init() throws IOException
    {
        assertTrue(code("AppSettings.java").contains(
                "OwnBootstrapNodesStore.moveOldKeys(settings);NetworkDefaults.takeSwitchesOnce(settings);"));
        final String main = code("MainActivity.java");
        assertTrue(main.contains("publicstaticnativevoidkhandaq_set_own_nodes_only(inton);"));
        final String heal = body(main, "privatestaticbooleaninit_tox_with_heal(");
        final int told = heal.indexOf("own_nodes_only_to_native(prefs);");
        final int init = heal.indexOf("natives.init(");
        assertTrue(heal, told > 0 && init > told);
        assertEquals(1, count(main, "own_nodes_only_to_native(prefs);"));
        final String tell = body(main, "privatestaticvoidown_nodes_only_to_native(");
        assertTrue(tell, tell.contains("finalbooleanonly_mine=prefs!=null&&OwnBootstrapNodesStore.onlyMine(prefs);"
                                       + "try{khandaq_set_own_nodes_only(only_mine?1:0);}"
                                       + "catch(UnsatisfiedLinkErrore){"));
    }

    @Test
    public void restore_turns_only_my_nodes_off() throws IOException
    {
        assertTrue(body(code("NetworkDefaults.java"), "staticSharedPreferences.Editorrestore(")
                           .startsWith("{returnOwnBootstrapNodesStore.restore(editor.putBoolean(UDP,true)"));
    }

    @Test
    public void bootstrap_nodes_is_row_6_of_network_on_a_card_of_its_own_and_opens_its_screen() throws IOException
    {
        final String key = SettingsActivity.GeneralPreferenceFragment.OWN_NODES_KEY;
        assertEquals(SettingsSection.NETWORK, SettingsActivity.GeneralPreferenceFragment.sectionOf(key));
        assertTrue(SettingsActivity.GeneralPreferenceFragment.opensCard(key));
        assertEquals(0, SettingsActivity.GeneralPreferenceFragment.cardHeading(key));
        final String settings = code("SettingsActivity.java");
        final String keys = body(settings, "privatestaticfinalString[][]SECTION_KEYS=");
        assertTrue(keys, keys.contains("SocksProxy.PREF_OWN_PORT,OWN_NODES_KEY,\"network_diagnostics\""));
        assertTrue(body(settings, "privateViewrowFor(").contains(
                "if(OWN_NODES_KEY.equals(preference.getKey())){returnownNodesRow(context,preference);}"));
        final String row = body(settings, "privateViewownNodesRow(");
        assertTrue(row, row.contains("row.setOnClickListener(v->AirOwnNodesActivity.open(context));"));
        assertTrue(row, row.contains("finalCharSequence[]now=AirOwnNodesActivity.rowNow(context);"
                                     + "row.setValue(now[0]);row.detail(now[1]);"));
        final String prefs = read(RES + "xml/pref_general.xml");
        assertTrue(prefs.contains("android:key=\"own_bootstrap_nodes_row\"\n"
                                  + "            android:title=\"@string/air_own_nodes_title\" />"));
        assertTrue(prefs.indexOf("own_bootstrap_nodes_row") < prefs.indexOf("network_diagnostics"));
    }

    @Test
    public void the_debug_dialog_and_its_words_are_gone() throws IOException
    {
        assertFalse(code("SettingsActivity.java").contains("custom_bootstrap"));
        assertFalse(read(RES + "xml/pref_general.xml").contains("custom_bootstrap"));
        assertFalse(read(RES + "xml/pref_general.xml").contains("cat_dev_network"));
        assertFalse(new File("src/main/res/layout/custom_bootstrap_prompt.xml").exists());
        assertFalse(new File("app/src/main/res/layout/custom_bootstrap_prompt.xml").exists());
        for (final String folder : LANGUAGES)
        {
            assertNull(folder, string(folder, "pref_title_custom_bootstrap_nodes"));
            assertNotNull(folder, string(folder, "air_own_nodes_title"));
        }
        assertFalse(code("TRIFAGlobals.java").contains("PREF_KEY_CUSTOM_BOOTSTRAP"));
    }

    @Test
    public void the_screens_show_the_switch_only_with_a_node_and_follow_the_states() throws IOException
    {
        final String list = code("AirOwnNodesActivity.java");
        final String show = body(list, "privatevoidshowList()");
        assertTrue(show, show.contains("onlyMineSection.setVisibility(nodes.isEmpty()?View.GONE:View.VISIBLE);"));
        assertTrue(show, show.contains("fullLine.setVisibility(full?View.VISIBLE:View.GONE);"));
        assertTrue(list.contains("TrifaToxService.own_nodes_look();showStates();"
                                 + "handler.postDelayed(this,AirNetworkActivity.POLL_MS);"));
        assertTrue(body(list, "protectedvoidonPause()").contains("handler.removeCallbacks(poll);"));
        // The network screen: the row while the list holds a node, with the line of none answering under it.
        final String network = code("AirNetworkActivity.java");
        assertTrue(network.contains("AirScreenKit.plateOf(this,internetRow,linkRow,proxyRow,ownNodesRow)"));
        final String row = body(network, "privatevoidshowOwnNodes()");
        assertTrue(row, row.contains("ownNodesRow.setVisibility(any?View.VISIBLE:View.GONE);"));
        // A node's page: the switch of the proxy decides whether a name is taken (rule 53).
        assertTrue(body(code("AirOwnNodeActivity.java"), "privatevoidsave()").contains(
                "settings.getBoolean(SocksProxy.PREF_OWN_ENABLED,false)"));
        final String manifest = read("src/main/AndroidManifest.xml");
        for (final String screen : new String[]{"AirOwnNodesActivity", "AirOwnNodeActivity"})
        {
            final int at = manifest.indexOf("android:name=\"com.zoffcc.applications.trifa." + screen + "\"");
            assertTrue(screen, at > 0);
            assertTrue(screen,
                       manifest.substring(at, manifest.indexOf("/>", at)).contains("android:exported=\"false\""));
        }
    }
}
