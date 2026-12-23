package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.BootstrapPlanner.Ip.DUAL;
import static com.zoffcc.applications.trifa.BootstrapPlanner.Ip.V4;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 54, 56, 58 and 59): what a pass takes of the person's own bootstrap
 * nodes, what the screen says of them, and that no address of theirs goes into a log.
 */
public class OwnBootstrapPassTest
{
    private static final String KEY_A = String.format("%064X", 0xA1);
    private static final String KEY_B = String.format("%064X", 0xB2);
    private static final String KEY_N = String.format("%064X", 0xC3);
    private static final String[][] INFO = BootstrapNodeEntryDB.DEFAULT_NODE_INFO;
    private static final String[][] FAST = BootstrapNodeEntryDB.FAST_NODES;

    private static final OwnBootstrapPass.Network PLAIN =
            new OwnBootstrapPass.Network(true, true, OwnBootstrapNodes.Proxy.NONE, false);
    private static final OwnBootstrapPass.Network NO_UDP =
            new OwnBootstrapPass.Network(false, true, OwnBootstrapNodes.Proxy.NONE, false);

    // =============================================================================================
    // Only my nodes (rule 54)
    // =============================================================================================

    @Test
    public void only_my_nodes_leaves_every_built_in_node_out_of_every_pass()
    {
        final List<OwnBootstrapNodes.Node> own = Collections.singletonList(v4("192.0.2.7", 33445, KEY_A, 0));
        final List<BootstrapPlanner.Node> nodes = OwnBootstrapPass.nodes(INFO, FAST, builtInRows(), builtInRows(), own,
                                                                         true, PLAIN, names(), DUAL);
        assertEquals(1, nodes.size());
        assertEquals(KEY_A, nodes.get(0).key);
        assertEquals(BootstrapPlanner.TIER_CUSTOM, nodes.get(0).tier);
        // A full pass, a fast one (the restricted mode, a wake), relays or none, online or not: no built-in key.
        for (final boolean fastOnly : new boolean[]{false, true})
        {
            for (final boolean relays : new boolean[]{false, true})
            {
                for (final boolean online : new boolean[]{false, true})
                {
                    final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, fastOnly, relays,
                                                                                   online);
                    for (final BootstrapPlanner.Endpoint e : endpoints(pass))
                    {
                        assertEquals(e.host, KEY_A, e.key);
                    }
                    assertFalse(endpoints(pass).isEmpty());
                }
            }
        }
    }

    @Test
    public void only_my_nodes_with_no_node_of_use_leaves_the_pass_empty_and_takes_no_fallback()
    {
        // Rule 9's fallback takes the first relays of the list when it has no fast set: under Only my nodes there is no
        // list, so nothing, also when none of the person's nodes can be used now (an IPv6 address, Use IPv6 off).
        final OwnBootstrapPass.Network noIpv6 =
                new OwnBootstrapPass.Network(true, false, OwnBootstrapNodes.Proxy.NONE, false);
        final List<OwnBootstrapNodes.Node> own = Collections.singletonList(
                new OwnBootstrapNodes.Node("2001:db8::7", OwnBootstrapNodes.Kind.IPV6, 33445, KEY_A, 0));
        final List<BootstrapPlanner.Node> nodes = OwnBootstrapPass.nodes(INFO, null, builtInRows(), builtInRows(),
                                                                         own, true, noIpv6, names(), V4);
        assertTrue(nodes.isEmpty());
        assertTrue(endpoints(new BootstrapPlanner().plan(nodes, null, 0L, false, true, false)).isEmpty());
        // The same list without Only my nodes falls back to the built-in nodes, as before.
        assertFalse(OwnBootstrapPass.nodes(INFO, null, builtInRows(), builtInRows(), own, false, noIpv6, names(), V4)
                                    .isEmpty());
    }

    @Test
    public void without_only_my_nodes_the_persons_come_first_and_the_built_in_list_follows()
    {
        final List<OwnBootstrapNodes.Node> own = Arrays.asList(v4("192.0.2.7", 33445, KEY_A, 0),
                                                               v4("192.0.2.8", 443, KEY_B, 0));
        final List<BootstrapPlanner.Node> nodes = OwnBootstrapPass.nodes(INFO, FAST, builtInRows(), builtInRows(), own,
                                                                         false, PLAIN, names(), DUAL);
        assertEquals(KEY_A, nodes.get(0).key);
        assertEquals(KEY_B, nodes.get(1).key);
        assertEquals(BootstrapPlanner.TIER_CUSTOM, nodes.get(1).tier);
        assertTrue(nodes.size() > 2);
        for (final BootstrapPlanner.Node n : nodes.subList(2, nodes.size()))
        {
            assertFalse(n.key, BootstrapPlanner.TIER_CUSTOM.equals(n.tier));
        }
        // No node of the person's: the pass is the built-in one, as it was.
        assertEquals(BootstrapPlanner.nodes(INFO, FAST, builtInRows(), builtInRows(), null, null, DUAL).size(),
                     OwnBootstrapPass.nodes(INFO, FAST, builtInRows(), builtInRows(),
                                            Collections.<OwnBootstrapNodes.Node>emptyList(), true, PLAIN, names(),
                                            DUAL).size());
    }

    // =============================================================================================
    // what a pass takes of a node (rule 56)
    // =============================================================================================

    @Test
    public void tox_bootstrap_goes_to_the_port_and_the_relay_to_the_tcp_port()
    {
        final List<BootstrapPlanner.Node> nodes = OwnBootstrapPass.nodes(
                null, null, null, null,
                Arrays.asList(v4("192.0.2.7", 33445, KEY_A, 3389), v4("192.0.2.8", 443, KEY_B, 0)), true, PLAIN,
                names(), DUAL);
        assertEquals(Collections.singletonList(new BootstrapPlanner.Endpoint("192.0.2.7", 33445, KEY_A)),
                     nodes.get(0).udp);
        assertEquals(Collections.singletonList(new BootstrapPlanner.Endpoint("192.0.2.7", 3389, KEY_A)),
                     nodes.get(0).relay);
        // Empty means the same port.
        assertEquals(Collections.singletonList(new BootstrapPlanner.Endpoint("192.0.2.8", 443, KEY_B)),
                     nodes.get(1).relay);
        // tox_bootstrap without UDP too: it gives the onion its first nodes, which go through a relay then.
        final List<BootstrapPlanner.Node> noUdp = OwnBootstrapPass.nodes(
                null, null, null, null, Collections.singletonList(v4("192.0.2.7", 33445, KEY_A, 3389)), true, NO_UDP,
                names(), DUAL);
        assertEquals(1, noUdp.get(0).udp.size());
        assertEquals(1, noUdp.get(0).relay.size());
    }

    @Test
    public void direct_connections_only_holds_the_relay_back_only_while_udp_is_in_effect()
    {
        final List<OwnBootstrapNodes.Node> own = Collections.singletonList(v4("192.0.2.7", 33445, KEY_A, 0));
        final List<BootstrapPlanner.Node> direct = OwnBootstrapPass.nodes(
                null, null, null, null, own, true,
                new OwnBootstrapPass.Network(true, true, OwnBootstrapNodes.Proxy.NONE, true), names(), DUAL);
        assertEquals(1, direct.get(0).udp.size());
        assertTrue(direct.get(0).relay.isEmpty());
        // Through Tor UDP is not in effect, and Direct connections only holds nothing back (NET-03).
        final List<BootstrapPlanner.Node> tor = OwnBootstrapPass.nodes(
                null, null, null, null, own, true,
                new OwnBootstrapPass.Network(true, true, OwnBootstrapNodes.Proxy.TOR, true), names(), DUAL);
        assertEquals(1, tor.get(0).relay.size());
    }

    @Test
    public void use_ipv6_off_leaves_an_ipv6_node_out_and_a_name_gives_its_ipv4_addresses_alone()
    {
        final OwnBootstrapPass.Network noIpv6 =
                new OwnBootstrapPass.Network(true, false, OwnBootstrapNodes.Proxy.NONE, false);
        final List<OwnBootstrapNodes.Node> own = Arrays.asList(
                new OwnBootstrapNodes.Node("2001:db8::7", OwnBootstrapNodes.Kind.IPV6, 33445, KEY_A, 0),
                name("node.example.org", 33445, KEY_N));
        final List<BootstrapPlanner.Node> nodes = OwnBootstrapPass.nodes(
                null, null, null, null, own, true, noIpv6, names("198.51.100.4", "2001:db8::8"), V4);
        assertEquals(1, nodes.size());
        assertEquals(KEY_N, nodes.get(0).key);
        assertEquals(Collections.singletonList(new BootstrapPlanner.Endpoint("198.51.100.4", 33445, KEY_N)),
                     nodes.get(0).udp);
        // With IPv6 on, both addresses of the name.
        final List<BootstrapPlanner.Node> dual = OwnBootstrapPass.nodes(
                null, null, null, null, own, true, PLAIN, names("198.51.100.4", "2001:db8::8"), DUAL);
        assertEquals(2, dual.size());
    }

    @Test
    public void a_name_is_never_looked_up_through_the_own_proxy()
    {
        final List<String> asked = new ArrayList<>();
        final OwnBootstrapPass.Names counting = n -> {
            asked.add(n);
            return Collections.singletonList("198.51.100.4");
        };
        final List<OwnBootstrapNodes.Node> own = Arrays.asList(name("node.example.org", 33445, KEY_N),
                                                               v4("192.0.2.7", 33445, KEY_A, 0));
        final List<BootstrapPlanner.Node> proxied = OwnBootstrapPass.nodes(
                null, null, null, null, own, true,
                new OwnBootstrapPass.Network(true, true, OwnBootstrapNodes.Proxy.OWN, false), counting,
                BootstrapPlanner.Ip.PROXY);
        assertTrue(asked.isEmpty());
        assertEquals(1, proxied.size());
        assertEquals(KEY_A, proxied.get(0).key);
        // Through Tor, Tor looks it up (rule 57): the name is asked for.
        OwnBootstrapPass.nodes(null, null, null, null, own, true,
                               new OwnBootstrapPass.Network(true, true, OwnBootstrapNodes.Proxy.TOR, false), counting,
                               BootstrapPlanner.Ip.PROXY);
        assertEquals(Collections.singletonList("node.example.org"), asked);
    }

    @Test
    public void a_name_not_found_yet_gives_no_row_and_the_pass_goes_on()
    {
        final List<OwnBootstrapNodes.Node> own = Arrays.asList(name("node.example.org", 33445, KEY_N),
                                                               v4("192.0.2.7", 33445, KEY_A, 0));
        final List<BootstrapPlanner.Node> nodes = OwnBootstrapPass.nodes(null, null, null, null, own, true, PLAIN,
                                                                         names(), DUAL);
        assertEquals(1, nodes.size());
        assertEquals(KEY_A, nodes.get(0).key);
        // What a lookup gives that is no IP literal is not taken.
        assertTrue(OwnBootstrapPass.addresses(own.get(0), true, names("not an address", "")).isEmpty());
    }

    // =============================================================================================
    // the states (rule 58)
    // =============================================================================================

    @Test
    public void a_relay_in_the_report_says_connected()
    {
        final OwnBootstrapNodes.Node a = v4("192.0.2.7", 33445, KEY_A, 3389);
        final Map<String, List<String>> endpoints = OwnBootstrapPass.relayEndpoints(Collections.singletonList(a),
                                                                                    names());
        final OwnBootstrapPass.Watch watch = new OwnBootstrapPass.Watch();
        watch.took(endpoints, Collections.singletonList(new BootstrapPlanner.Endpoint("192.0.2.7", 3389, KEY_A)), 0L);
        watch.report(endpoints, BootstrapPlanner.parseConnected(report("192.0.2.7 3389")), 1_000L);
        assertTrue(watch.connected(a));
        assertEquals(OwnBootstrapNodes.State.CONNECTED, state(a, watch, false));
        // On a port of toxcore's own memory: the address alone tells it, one node having it.
        final OwnBootstrapPass.Watch other = new OwnBootstrapPass.Watch();
        other.report(endpoints, BootstrapPlanner.parseConnected(report("192.0.2.7 443")), 1_000L);
        assertTrue(other.connected(a));
        // A relay of a group chat is none of our node's.
        final OwnBootstrapPass.Watch group = new OwnBootstrapPass.Watch();
        group.report(endpoints, BootstrapPlanner.parseConnected(
                "FRS:=================\nFRS:NUM:0\nGRP:=================\nport= 3389 ip=192.0.2.7\nGRP:NUM:1\n"),
                     1_000L);
        assertFalse(group.connected(a));
    }

    @Test
    public void two_takes_without_an_answer_say_does_not_answer_and_with_udp_used_for_udp()
    {
        final OwnBootstrapNodes.Node a = v4("192.0.2.7", 33445, KEY_A, 0);
        final Map<String, List<String>> endpoints = OwnBootstrapPass.relayEndpoints(Collections.singletonList(a),
                                                                                    names());
        final List<BootstrapPlanner.Endpoint> took =
                Collections.singletonList(new BootstrapPlanner.Endpoint("192.0.2.7", 33445, KEY_A));
        final OwnBootstrapPass.Watch watch = new OwnBootstrapPass.Watch();
        final long settle = BootstrapPlanner.SETTLE_MS;
        watch.took(endpoints, took, 0L);
        // A pass right after: still in its handshake, and its take keeps its time.
        watch.report(endpoints, BootstrapPlanner.parseConnected(report()), settle - 1);
        watch.took(endpoints, took, settle - 1);
        assertEquals(0, watch.unanswered(a));
        assertEquals(OwnBootstrapNodes.State.TRYING, state(a, watch, false));
        watch.report(endpoints, BootstrapPlanner.parseConnected(report()), settle);
        assertEquals(1, watch.unanswered(a));
        assertEquals(OwnBootstrapNodes.State.TRYING, state(a, watch, false));
        watch.took(endpoints, took, settle);
        watch.report(endpoints, BootstrapPlanner.parseConnected(report()), 2 * settle);
        assertEquals(2, watch.unanswered(a));
        assertEquals(OwnBootstrapNodes.State.NO_ANSWER, state(a, watch, false));
        assertEquals(OwnBootstrapNodes.State.USED_FOR_UDP, state(a, watch, true));
        // It connects: the count starts again.
        watch.report(endpoints, BootstrapPlanner.parseConnected(report("192.0.2.7 33445")), 3 * settle);
        assertEquals(0, watch.unanswered(a));
        // Another network: nothing seen holds.
        watch.forget();
        assertFalse(watch.connected(a));
        // A node no more in the list is forgotten with the next report.
        watch.report(endpoints, BootstrapPlanner.parseConnected(report("192.0.2.7 33445")), 4 * settle);
        watch.report(Collections.<String, List<String>>emptyMap(), BootstrapPlanner.parseConnected(report()),
                     5 * settle);
        assertFalse(watch.connected(a));
    }

    @Test
    public void the_line_of_none_answering_needs_only_my_nodes_offline_and_every_node_silent()
    {
        final List<OwnBootstrapNodes.State> silent = Arrays.asList(OwnBootstrapNodes.State.NO_ANSWER,
                                                                   OwnBootstrapNodes.State.NAME_NOT_FOUND);
        assertTrue(OwnBootstrapNodes.noneAnswers(true, false, silent));
        assertFalse(OwnBootstrapNodes.noneAnswers(false, false, silent));
        assertFalse(OwnBootstrapNodes.noneAnswers(true, true, silent));
        assertFalse(OwnBootstrapNodes.noneAnswers(true, false, Arrays.asList(OwnBootstrapNodes.State.NO_ANSWER,
                                                                            OwnBootstrapNodes.State.TRYING)));
    }

    // =============================================================================================
    // kept on the device (rule 59)
    // =============================================================================================

    @Test
    public void redact_says_custom_for_the_persons_addresses_and_for_nothing_else()
    {
        final String text = "port=33445 ip=192.0.2.7\nport=33445 ip=192.0.2.70\nport= 3389 ip=[2001:DB8::7]\n"
                            + "udp 2001:db8::77 to node.example.org and mynode.example.org from "
                            + "198.51.100.1.192.0.2.7\n";
        final String said = OwnBootstrapPass.redact(text, Arrays.asList("192.0.2.7", "2001:db8::7",
                                                                         "node.example.org"));
        assertEquals("port=33445 ip=custom\nport=33445 ip=192.0.2.70\nport= 3389 ip=[custom]\n"
                     + "udp 2001:db8::77 to custom and mynode.example.org from 198.51.100.1.192.0.2.7\n", said);
        assertEquals(text, OwnBootstrapPass.redact(text, Collections.<String>emptyList()));
        assertNull(OwnBootstrapPass.redact(null, Collections.singletonList("192.0.2.7")));
    }

    @Test
    public void a_node_of_ones_own_is_said_by_its_port_alone()
    {
        final OwnBootstrapNodes.Node a = v4("192.0.2.7", 33445, KEY_A, 3389);
        assertEquals("custom:33445", a.toString());
        final List<BootstrapPlanner.Node> nodes = OwnBootstrapPass.nodes(null, null, null, null,
                                                                         Collections.singletonList(a), true, PLAIN,
                                                                         names(), DUAL);
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, false, true, false);
        final String said = BootstrapPlanner.describe(pass.relays, nodes);
        assertEquals("[custom:3389]", said);
        assertFalse(said.contains("192.0.2.7"));
    }

    // =============================================================================================
    // helpers
    // =============================================================================================

    private static OwnBootstrapNodes.Node v4(final String address, final int port, final String key, final int tcpPort)
    {
        return new OwnBootstrapNodes.Node(address, OwnBootstrapNodes.Kind.IPV4, port, key, tcpPort);
    }

    private static OwnBootstrapNodes.Node name(final String name, final int port, final String key)
    {
        return new OwnBootstrapNodes.Node(name, OwnBootstrapNodes.Kind.NAME, port, key, 0);
    }

    /** A resolver that found {@code found} for every name; nothing when none is given. */
    private static OwnBootstrapPass.Names names(final String... found)
    {
        return n -> Arrays.asList(found);
    }

    private static OwnBootstrapNodes.State state(final OwnBootstrapNodes.Node node, final OwnBootstrapPass.Watch watch,
                                                 final boolean udp)
    {
        final OwnBootstrapPass.Network network = new OwnBootstrapPass.Network(udp, true, OwnBootstrapNodes.Proxy.NONE,
                                                                              false);
        return OwnBootstrapNodes.stateOf(network.useOf(node), node.kind, OwnBootstrapNodes.Lookup.FOUND,
                                         watch.connected(node), watch.unanswered(node));
    }

    /** A row of the tables for each node of the built-in list, as the tables hold them. */
    private static List<BootstrapPlanner.Row> builtInRows()
    {
        final List<BootstrapPlanner.Row> out = new ArrayList<>();
        for (final String[] f : FAST)
        {
            out.add(new BootstrapPlanner.Row(f[0], Integer.parseInt(f[1]), f[2]));
        }
        return out;
    }

    private static List<BootstrapPlanner.Endpoint> endpoints(final BootstrapPlanner.Pass pass)
    {
        final List<BootstrapPlanner.Endpoint> out = new ArrayList<>(pass.udp);
        out.addAll(pass.relays);
        return out;
    }

    /** A tox_get_all_tcp_relays() report with "ip port" relays connected for the node's own connections. */
    private static String report(final String... relays)
    {
        final StringBuilder sb = new StringBuilder("FRS:=================\n");
        for (final String r : relays)
        {
            final String[] parts = r.split(" ");
            sb.append(String.format("port=%5d ip=%s\n", Integer.parseInt(parts[1]), parts[0]));
        }
        return sb.append("FRS:NUM:").append(relays.length).append("\nGRP:=================\nGRP:NUM:0\n")
                 .append("END:=================\n").toString();
    }
}
