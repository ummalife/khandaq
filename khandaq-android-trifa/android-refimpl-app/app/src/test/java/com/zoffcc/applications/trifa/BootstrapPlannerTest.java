package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.BootstrapPlanner.Ip.DUAL;
import static com.zoffcc.applications.trifa.BootstrapPlanner.Ip.PROXY;
import static com.zoffcc.applications.trifa.BootstrapPlanner.Ip.V4;
import static com.zoffcc.applications.trifa.BootstrapPlanner.Ip.V6_ONLY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (RU 2026-11): BootstrapPlanner against the contract in docs/NETWORK.md, "Bootstrap list, tiers and the fast
 * set", on the generated lists of BootstrapNodeEntryDB and on small lists made for one rule each.
 */
public class BootstrapPlannerTest
{
    private static final String RU_KEY = "B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A";
    private static final String RU_V4 = "95.181.230.108";
    private static final String RU_V6 = "2a03:c980:db:5d::";
    private static final String HOSTING_KEY = "F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55";
    private static final String CUSTOM_KEY = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";

    private static final String[][] INFO = BootstrapNodeEntryDB.DEFAULT_NODE_INFO;
    private static final String[][] FAST = BootstrapNodeEntryDB.FAST_NODES;
    private static final List<BootstrapPlanner.Row> NONE = Collections.emptyList();

    // =============================================================================================
    // order (rules 1 and 9)
    // =============================================================================================

    @Test
    public void the_users_own_node_comes_first_then_the_fast_set_then_the_list()
    {
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        // A node of the list that is not in the fast set, and a key no list knows (a node list fetched by hand).
        tcp.add(new BootstrapPlanner.Row("144.217.167.73", 3389, INFO[15][0]));
        tcp.add(new BootstrapPlanner.Row("10.1.2.3", 33445, "AB" + CUSTOM_KEY.substring(2)));
        tcp.add(new BootstrapPlanner.Row("49.12.229.145", 3389, INFO[12][0]));
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                INFO, FAST, NONE, tcp, NONE, rows(new BootstrapPlanner.Row("192.0.2.7", 443, CUSTOM_KEY)), DUAL);

        final List<String> keys = keys(nodes);
        assertEquals(CUSTOM_KEY, keys.get(0));
        assertEquals(BootstrapPlanner.TIER_CUSTOM, nodes.get(0).tier);
        final List<String> fastKeys = fastKeys();
        assertEquals(fastKeys, keys.subList(1, 1 + fastKeys.size()));
        // Then the list's own order (DEFAULT_NODE_INFO), not the order the rows came in; unknown keys last.
        assertEquals(Arrays.asList(INFO[12][0], INFO[15][0], "AB" + CUSTOM_KEY.substring(2)),
                     keys.subList(1 + fastKeys.size(), keys.size()));
        assertEquals(BootstrapPlanner.TIER_HOSTING, nodes.get(nodes.size() - 1).tier);
    }

    @Test
    public void the_fast_set_is_the_lists_first_relays_with_ipv4_two_per_asn_at_most()
    {
        final List<String> fastKeys = fastKeys();
        assertEquals(8, fastKeys.size());
        final Map<String, Integer> perAsn = new HashMap<>();
        for (final String[] f : FAST)
        {
            assertTrue(f[0], BootstrapPlanner.isIpLiteral(f[0]));
            perAsn.put(f[5], 0);
        }
        for (final String key : fastKeys)
        {
            final String asn = asnOf(key);
            perAsn.put(asn, perAsn.get(asn) + 1);
        }
        for (final Map.Entry<String, Integer> e : perAsn.entrySet())
        {
            assertTrue(e.getKey(), e.getValue() <= 2);
        }
    }

    // =============================================================================================
    // ports and families (rules 2 and 7)
    // =============================================================================================

    @Test
    public void a_relay_takes_the_next_port_on_each_add_and_alternates_its_families()
    {
        final BootstrapPlanner.Node ru = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, DUAL), RU_KEY);
        // tcp_ports "3389,33445": add n takes port n % 2, and the second round swaps the families, so all four come.
        assertEquals(Arrays.asList(RU_V4 + ":3389", "[" + RU_V6 + "]:33445", "[" + RU_V6 + "]:3389",
                                   RU_V4 + ":33445"), strings(ru.relay));
        // UDP to both addresses.
        assertEquals(Arrays.asList(RU_V4 + ":33445", "[" + RU_V6 + "]:33445"), strings(ru.udp));

        // Without IPv6 the node keeps its IPv4 address and still goes through its ports.
        final BootstrapPlanner.Node ru4 = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, V4),
                                               RU_KEY);
        assertEquals(Arrays.asList(RU_V4 + ":3389", RU_V4 + ":33445"), strings(ru4.relay));
        assertEquals(Collections.singletonList(RU_V4 + ":33445"), strings(ru4.udp));
    }

    @Test
    public void an_odd_number_of_ports_alternates_families_plainly_and_still_covers_all()
    {
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (final String host : new String[]{"198.51.100.1", "2001:db8::1"})
        {
            for (final int port : new int[]{443, 3389, 33445})
            {
                tcp.add(new BootstrapPlanner.Row(host, port, RU_KEY));
            }
        }
        final BootstrapPlanner.Node n = node(BootstrapPlanner.nodes(INFO, new String[0][], NONE, tcp, NONE, NONE, DUAL),
                                             RU_KEY);
        assertEquals(Arrays.asList("198.51.100.1:443", "[2001:db8::1]:3389", "198.51.100.1:33445",
                                   "[2001:db8::1]:443", "198.51.100.1:3389", "[2001:db8::1]:33445"),
                     strings(n.relay));
    }

    @Test
    public void a_hosting_node_keeps_one_address_and_its_port_order()
    {
        final BootstrapPlanner.Node hosting = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, DUAL),
                                                   HOSTING_KEY);
        assertEquals(BootstrapPlanner.TIER_HOSTING, hosting.tier);
        assertEquals(Arrays.asList("139.162.110.188:443", "139.162.110.188:3389", "139.162.110.188:33445"),
                     strings(hosting.relay));
        assertEquals(Collections.singletonList("139.162.110.188:33445"), strings(hosting.udp));
    }

    @Test
    public void on_an_ipv6_only_network_every_node_tries_its_ipv6_address_first_hosting_ones_too()
    {
        final BootstrapPlanner.Node ru = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, V6_ONLY),
                                              RU_KEY);
        assertEquals(Arrays.asList("[" + RU_V6 + "]:3389", RU_V4 + ":33445", RU_V4 + ":3389",
                                   "[" + RU_V6 + "]:33445"), strings(ru.relay));
        assertEquals(Arrays.asList("[" + RU_V6 + "]:33445", RU_V4 + ":33445"), strings(ru.udp));

        final String[][] info = {{key(0), BootstrapPlanner.TIER_HOSTING, "63949"},
                                 {key(1), BootstrapPlanner.TIER_HOSTING, "16276"}};
        final List<BootstrapPlanner.Row> rows = rows(new BootstrapPlanner.Row("198.51.100.20", 443, key(0)),
                                                     new BootstrapPlanner.Row("2001:db8::20", 443, key(0)),
                                                     new BootstrapPlanner.Row("198.51.100.21", 443, key(1)));
        // Both families: a hosting node keeps its IPv4 address alone, as without IPv6.
        for (final BootstrapPlanner.Ip ip : new BootstrapPlanner.Ip[]{DUAL, V4})
        {
            final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, null, rows, rows, NONE, NONE, ip);
            assertEquals(Collections.singletonList("198.51.100.20:443"), strings(node(nodes, key(0)).relay));
            assertEquals(Collections.singletonList("198.51.100.20:443"), strings(node(nodes, key(0)).udp));
        }
        // IPv6-only: its IPv6 address instead; one without IPv6 keeps its IPv4 address, which 464XLAT may carry.
        final List<BootstrapPlanner.Node> only = BootstrapPlanner.nodes(info, null, rows, rows, NONE, NONE, V6_ONLY);
        assertEquals(Collections.singletonList("[2001:db8::20]:443"), strings(node(only, key(0)).relay));
        assertEquals(Collections.singletonList("[2001:db8::20]:443"), strings(node(only, key(0)).udp));
        assertEquals(Collections.singletonList("198.51.100.21:443"), strings(node(only, key(1)).relay));
    }

    @Test
    public void through_a_proxy_every_node_takes_its_ipv4_address_and_ipv6_only_without_one()
    {
        // A node of both families goes through its ports on IPv4 alone: a SOCKS5 proxy reaches IPv6 only when it has
        // IPv6 itself, and an IPv6 add it cannot carry would cost the relay a pass before its next port came.
        final BootstrapPlanner.Node ru = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, PROXY),
                                              RU_KEY);
        assertEquals(Arrays.asList(RU_V4 + ":3389", RU_V4 + ":33445"), strings(ru.relay));
        assertEquals(Collections.singletonList(RU_V4 + ":33445"), strings(ru.udp));

        // A node without IPv4, the user's own given by an IPv6 address say, keeps its IPv6 one: it has no other.
        final List<BootstrapPlanner.Row> own = rows(new BootstrapPlanner.Row("2001:db8::7", 443, CUSTOM_KEY));
        final BootstrapPlanner.Node proxied = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, own, own, PROXY),
                                                   CUSTOM_KEY);
        assertEquals(Collections.singletonList("[2001:db8::7]:443"), strings(proxied.relay));
        assertEquals(Collections.singletonList("[2001:db8::7]:443"), strings(proxied.udp));
        // Without a proxy and without IPv6 it has none.
        assertTrue(node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, own, own, V4), CUSTOM_KEY).relay.isEmpty());
    }

    @Test
    public void a_list_without_a_fast_set_takes_its_first_eight_tcp_nodes_two_of_an_asn_at_most()
    {
        final String[][] info = new String[12][];
        final List<BootstrapPlanner.Row> udp = new ArrayList<>();
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 12; i++)
        {
            // Three nodes of ASN 100 come first; node 4 is no relay.
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, i < 3 ? "100" : String.valueOf(200 + i)};
            udp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 33445, key(i)));
            if (i != 4)
            {
                tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
            }
        }
        final List<BootstrapPlanner.Row> own = rows(new BootstrapPlanner.Row("192.0.2.7", 443, CUSTOM_KEY));
        for (final String[][] fast : new String[][][]{null, new String[0][]})
        {
            final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, fast, udp, tcp, NONE, own, V4);
            final List<String> fastKeys = new ArrayList<>();
            for (final BootstrapPlanner.Node n : nodes)
            {
                if (n.fast)
                {
                    fastKeys.add(n.key);
                }
            }
            // Two of ASN 100, and not the one without a relay; the user's own node comes first anyway.
            assertEquals(Arrays.asList(key(0), key(1), key(3), key(5), key(6), key(7), key(8), key(9)), fastKeys);
            assertEquals(CUSTOM_KEY, nodes.get(0).key);
            assertEquals(fastKeys, keys(nodes).subList(1, 1 + fastKeys.size()));
            // What a restricted pass or a group join takes.
            final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, true, true, false);
            final Set<String> allowed = new HashSet<>(fastKeys);
            allowed.add(CUSTOM_KEY);
            assertEquals(6, pass.relays.size());
            for (final BootstrapPlanner.Endpoint e : pass.relays)
            {
                assertTrue(e.key, allowed.contains(e.key));
            }
        }
    }

    @Test
    public void the_nth_add_of_a_relay_takes_its_nth_endpoint()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, V4);
        final List<String> seen = new ArrayList<>();
        long now = 0L;
        for (int pass = 0; pass < 2; pass++)
        {
            for (final BootstrapPlanner.Endpoint e : planner.plan(nodes, null, now, false, true, false).relays)
            {
                if (e.key.equals(RU_KEY))
                {
                    seen.add(e.toString());
                }
            }
            now += BootstrapPlanner.SETTLE_MS;
        }
        assertEquals(Arrays.asList(RU_V4 + ":3389", RU_V4 + ":33445"), seen);
    }

    @Test
    public void a_name_in_a_row_never_reaches_toxcore()
    {
        final List<BootstrapPlanner.Row> tcp = rows(new BootstrapPlanner.Row("tox.example.org", 33445, CUSTOM_KEY),
                                                    new BootstrapPlanner.Row("[2001:DB8:0:0::5]", 33445, CUSTOM_KEY));
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(null, null, tcp, tcp, NONE, NONE, DUAL);
        assertEquals(1, nodes.size());
        // The name is gone; the IPv6 literal is in the form toxcore reports it.
        assertEquals(Collections.singletonList("[2001:db8::5]:33445"), strings(nodes.get(0).relay));
        assertEquals(Collections.singletonList("[2001:db8::5]:33445"), strings(nodes.get(0).udp));
    }

    // =============================================================================================
    // caps (rule 3), rests (rule 5), UDP (rule 6)
    // =============================================================================================

    @Test
    public void a_pass_adds_six_relays_at_most_and_two_of_one_asn()
    {
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        final String[][] info = new String[10][];
        for (int i = 0; i < 10; i++)
        {
            final String key = key(i);
            info[i] = new String[]{key, BootstrapPlanner.TIER_OTHER, i < 5 ? "100" : "2" + i};
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key));
        }
        final BootstrapPlanner.Pass pass =
                new BootstrapPlanner().plan(BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4), null, 0L,
                                            false, true, false);
        assertEquals(6, pass.relays.size());
        // Two of ASN 100 (keys 0 and 1), then the next ASNs in list order.
        assertEquals(Arrays.asList(key(0), key(1), key(5), key(6), key(7), key(8)), endpointKeys(pass.relays));
    }

    @Test
    public void nodes_without_an_asn_are_an_asn_each()
    {
        final List<BootstrapPlanner.Row> custom = new ArrayList<>();
        for (int i = 0; i < 4; i++)
        {
            custom.add(new BootstrapPlanner.Row("203.0.113." + (i + 1), 443, key(i)));
        }
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(
                BootstrapPlanner.nodes(null, null, NONE, NONE, NONE, custom, V4), null, 0L, false, true, false);
        assertEquals(4, pass.relays.size());
    }

    @Test
    public void a_relay_in_its_handshake_is_neither_added_again_nor_failed_and_counts_against_the_cap()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, V4);
        final BootstrapPlanner.Pass first = planner.plan(nodes, null, 0L, true, true, false);
        assertEquals(6, first.relays.size());

        // A full pass right after (a reconnect after a group join): no seventh handshake.
        final BootstrapPlanner.Pass second = planner.plan(nodes, null, 1_000L, false, true, false);
        assertTrue(second.relays.isEmpty());
        assertEquals(6, second.settling);
        assertEquals(0, second.resting);
        assertFalse(second.udp.isEmpty());

        // Once the handshakes had their time, the same relays come again, on their next endpoint.
        final BootstrapPlanner.Pass third = planner.plan(nodes, null, BootstrapPlanner.SETTLE_MS, false, true, false);
        assertEquals(endpointKeys(first.relays), endpointKeys(third.relays));
        assertEquals(RU_V4 + ":33445", third.relays.get(0).toString());
    }

    @Test
    public void a_relay_that_failed_two_passes_rests_five_minutes()
    {
        // Online, through the DHT say: offline, rule 11 would take a relay that rests (see below).
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY)), NONE, NONE, V4);
        final long settle = BootstrapPlanner.SETTLE_MS;
        assertEquals(1, planner.plan(nodes, null, 0L, false, true, true).relays.size());
        assertEquals(1, planner.plan(nodes, null, settle, false, true, true).relays.size());

        final long failed = 2 * settle;
        final BootstrapPlanner.Pass resting = planner.plan(nodes, null, failed, false, true, true);
        assertTrue(resting.relays.isEmpty());
        assertEquals(1, resting.resting);
        final long rested = failed + BootstrapPlanner.REST_MS;
        assertTrue(planner.plan(nodes, null, rested - 1, false, true, true).relays.isEmpty());
        assertEquals(1, planner.plan(nodes, null, rested, false, true, true).relays.size());
    }

    @Test
    public void starting_over_lifts_the_rests()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY)), NONE, NONE, V4);
        final long settle = BootstrapPlanner.SETTLE_MS;
        planner.plan(nodes, null, 0L, false, true, true);
        planner.plan(nodes, null, settle, false, true, true);
        assertTrue(planner.plan(nodes, null, 2 * settle, false, true, true).relays.isEmpty());

        planner.startOver(2 * settle + 1, false);
        assertEquals(1, planner.plan(nodes, null, 2 * settle + 1, false, true, true).relays.size());
    }

    @Test
    public void a_connected_relay_is_not_added_and_its_failures_clear()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY)), NONE, NONE, V4);
        final long settle = BootstrapPlanner.SETTLE_MS;
        planner.plan(nodes, null, 0L, false, true, true);
        // It connected, on a port of toxcore's own memory: known by its address.
        assertTrue(planner.plan(nodes, report(RU_V4 + " 33445"), settle, false, true, true).relays.isEmpty());
        // Lost again: one failure later it is still no rest, as the connection cleared the first one.
        assertEquals(1, planner.plan(nodes, null, 2 * settle, false, true, true).relays.size());
        assertEquals(1, planner.plan(nodes, null, 3 * settle, false, true, true).relays.size());
        assertTrue(planner.plan(nodes, null, 4 * settle, false, true, true).relays.isEmpty());
    }

    @Test
    public void three_connected_relays_stop_new_ones_only_while_the_node_itself_is_online()
    {
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, V4);
        final String three = report("203.0.113.1 443", "203.0.113.2 443", "203.0.113.3 3389");
        final BootstrapPlanner.Pass online = new BootstrapPlanner().plan(nodes, three, 0L, false, true, true);
        assertTrue(online.relays.isEmpty());
        assertEquals(3, online.connected);
        assertFalse(online.udp.isEmpty());

        // Rule 10: offline, those three may have frozen after their handshake, so a pass still adds 2.
        final BootstrapPlanner.Pass offline = new BootstrapPlanner().plan(nodes, three, 0L, false, true, false);
        assertEquals(Arrays.asList(fastKeys().get(0), fastKeys().get(1)), endpointKeys(offline.relays));

        // Relays of group chats are their own; they do not count.
        final String groups = "FRS:=================\nFRS:NUM:0\nGRP:=================\n"
                              + "port=  443 ip=203.0.113.1\nport=  443 ip=203.0.113.2\nport= 3389 ip=203.0.113.3\n"
                              + "GRP:NUM:3\nEND:=================\n";
        assertEquals(6, new BootstrapPlanner().plan(nodes, groups, 0L, false, true, true).relays.size());
    }

    @Test
    public void offline_the_new_relays_come_from_asns_none_of_the_connected_ones_is_in()
    {
        // Two nodes in each of four ASNs, in list order.
        final String[][] info = new String[8][];
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 8; i++)
        {
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, String.valueOf(100 + i / 2)};
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
        }
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
        // One of ASN 100, one of 101 and one of 102 connected: ASN 103 alone is left.
        final String three = report("198.51.100.1 3389", "198.51.100.3 3389", "198.51.100.5 3389");
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, three, 0L, false, true, false);
        assertEquals(3, pass.connected);
        assertEquals(Arrays.asList(key(6), key(7)), endpointKeys(pass.relays));

        // Fewer connected: the usual pass, still from other ASNs while offline, and from any once online.
        final String one = report("198.51.100.1 3389");
        assertEquals(Arrays.asList(key(2), key(3), key(4), key(5), key(6), key(7)),
                     endpointKeys(new BootstrapPlanner().plan(nodes, one, 0L, false, true, false).relays));
        assertEquals(Arrays.asList(key(1), key(2), key(3), key(4), key(5), key(6)),
                     endpointKeys(new BootstrapPlanner().plan(nodes, one, 0L, false, true, true).relays));
    }

    @Test
    public void after_a_return_a_pass_plans_as_offline_for_15_s_then_online_counts_again()
    {
        // KHANDAQ (Android NET-09, docs/NETWORK.md rule 67): back from battery saving with the screen on, the relays
        // toxcore lists connected may have died in the sleep, and its word that our node is online is as old as it.
        final String[][] info = new String[8][];
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 8; i++)
        {
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, String.valueOf(100 + i / 2)};
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
        }
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
        // One of ASN 100, one of 101 and one of 102 connected.
        final String three = report("198.51.100.1 3389", "198.51.100.3 3389", "198.51.100.5 3389");
        assertEquals(15_000L, BootstrapPlanner.RETURN_CHECK_MS);
        assertTrue(new BootstrapPlanner().plan(nodes, three, 1_000L, false, true, true).relays.isEmpty());

        // Within 15 s of the return a pass plans as offline (rule 10): 2, of the ASN none of the three is in.
        final BootstrapPlanner doubted = new BootstrapPlanner();
        doubted.doubtConnectedRelays(1_000L);
        assertEquals(Arrays.asList(key(6), key(7)),
                     endpointKeys(doubted.plan(nodes, three, 15_999L, false, true, true).relays));
        // Then online counts again.
        final BootstrapPlanner over = new BootstrapPlanner();
        over.doubtConnectedRelays(1_000L);
        assertTrue(over.plan(nodes, three, 16_000L, false, true, true).relays.isEmpty());
        // Offline is offline either way; without relays there is none to add.
        final BootstrapPlanner offline = new BootstrapPlanner();
        offline.doubtConnectedRelays(1_000L);
        assertEquals(2, offline.plan(nodes, three, 2_000L, false, true, false).relays.size());
        final BootstrapPlanner direct = new BootstrapPlanner();
        direct.doubtConnectedRelays(1_000L);
        assertTrue(direct.plan(nodes, three, 2_000L, false, false, true).relays.isEmpty());

        // A later return keeps its own end; an earlier one never shortens it.
        final BootstrapPlanner later = new BootstrapPlanner();
        later.doubtConnectedRelays(5_000L);
        later.doubtConnectedRelays(1_000L);
        assertEquals(2, later.plan(nodes, three, 19_999L, false, true, true).relays.size());
        final BootstrapPlanner laterOver = new BootstrapPlanner();
        laterOver.doubtConnectedRelays(5_000L);
        laterOver.doubtConnectedRelays(1_000L);
        assertTrue(laterOver.plan(nodes, three, 20_000L, false, true, true).relays.isEmpty());

        // Rule 11 as well: with every relay resting, a pass of the check never ends with none to try.
        final BootstrapPlanner resting = new BootstrapPlanner();
        final List<BootstrapPlanner.Row> rows = new ArrayList<>();
        for (int i = 0; i < 3; i++)
        {
            rows.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
        }
        long now = 0L;
        for (int i = 0; i < 3; i++)
        {
            final List<BootstrapPlanner.Node> alone = BootstrapPlanner.nodes(null, null, NONE, rows(rows.get(i)), NONE,
                                                                             NONE, V4);
            for (int pass = 0; pass < 3; pass++)
            {
                resting.plan(alone, null, now, false, true, true);
                now += BootstrapPlanner.SETTLE_MS;
            }
        }
        final List<BootstrapPlanner.Node> all = BootstrapPlanner.nodes(
                null, null, NONE, Arrays.asList(rows.get(2), rows.get(1), rows.get(0)), NONE, NONE, V4);
        resting.doubtConnectedRelays(now);
        assertEquals(Arrays.asList(key(0), key(1)),
                     endpointKeys(resting.plan(all, null, now, false, true, true).relays));
    }

    @Test
    public void offline_when_every_relay_rests_a_pass_takes_the_two_whose_rest_ends_first()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final long settle = BootstrapPlanner.SETTLE_MS;
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 3; i++)
        {
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
        }
        // One node after the other fails its two passes and rests: key 0 first, then 1, then 2.
        long now = 0L;
        for (int i = 0; i < 3; i++)
        {
            final List<BootstrapPlanner.Node> alone = BootstrapPlanner.nodes(null, null, NONE, rows(tcp.get(i)), NONE,
                                                                             NONE, V4);
            for (int pass = 0; pass < 3; pass++)
            {
                planner.plan(alone, null, now, false, true, true);
                now += settle;
            }
        }
        // All three rest; the list has them the other way round.
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, Arrays.asList(tcp.get(2), tcp.get(1), tcp.get(0)), NONE, NONE, V4);
        final BootstrapPlanner.Pass online = planner.plan(nodes, null, now, false, true, true);
        assertTrue("online, through the DHT say, a pass may end without one", online.relays.isEmpty());
        assertEquals(3, online.resting);

        // Rule 11: offline it never does.
        final BootstrapPlanner.Pass offline = planner.plan(nodes, null, now, false, true, false);
        assertEquals(Arrays.asList(key(0), key(1)), endpointKeys(offline.relays));
        // They keep their rest, and their handshake is waited for like any other.
        final BootstrapPlanner.Pass next = planner.plan(nodes, null, now + 1000L, false, true, false);
        assertTrue(next.relays.isEmpty());
        assertEquals(2, next.settling);
        assertEquals(1, next.resting);
        // Without relays ("Direct connections only") there is none to take.
        assertTrue(new BootstrapPlanner().plan(nodes, null, now, false, false, false).relays.isEmpty());
    }

    @Test
    public void beside_three_frozen_relays_fallback_passes_reach_every_resting_relay_a_pair_at_a_time()
    {
        // Every relay rests, all until the same moment, and three more froze after their handshake. A rule 11 pick
        // that ends without connecting rests again from then, and that new rest hands the fallback to the next pair;
        // keeping the old one took the same pair every pass until it ended.
        final List<BootstrapPlanner.Node> nodes = nineRelays();
        final String frozen = report("198.51.100.7 443", "198.51.100.8 443", "198.51.100.9 443");
        final long settle = BootstrapPlanner.SETTLE_MS;
        final BootstrapPlanner planner = new BootstrapPlanner();
        restTheFirstSix(planner, nodes);
        final List<List<String>> passes = new ArrayList<>();
        for (int pass = 0; pass < 5; pass++)
        {
            final BootstrapPlanner.Pass p = planner.plan(nodes, frozen, (3 + pass) * settle, false, true, false);
            assertEquals(3, p.connected);
            assertEquals(6, p.resting);
            passes.add(endpointKeys(p.relays));
        }
        assertEquals(Arrays.asList(Arrays.asList(key(0), key(1)), Arrays.asList(key(2), key(3)),
                                   Arrays.asList(key(4), key(5)), Arrays.asList(key(0), key(1)),
                                   Arrays.asList(key(2), key(3))), passes);
        // The picks leave the spare relays' turn alone: once rests end, a pass beside the three starts at the head of
        // the list, not after the last pick.
        assertEquals(Arrays.asList(key(0), key(1)),
                     endpointKeys(planner.plan(nodes, frozen, 28 * settle, false, true, false).relays));

        // Whatever the connected count: with none connected the fallback goes round the same way.
        final BootstrapPlanner alone = new BootstrapPlanner();
        restTheFirstSix(alone, nodes);
        final List<List<String>> none = new ArrayList<>();
        for (int pass = 0; pass < 3; pass++)
        {
            none.add(endpointKeys(alone.plan(nodes.subList(0, 6), null, (3 + pass) * settle, false, true, false)
                                          .relays));
        }
        assertEquals(Arrays.asList(Arrays.asList(key(0), key(1)), Arrays.asList(key(2), key(3)),
                                   Arrays.asList(key(4), key(5))), none);
    }

    @Test
    public void a_relay_is_judged_no_sooner_than_fifteen_seconds_and_starting_over_keeps_its_handshake()
    {
        assertEquals(15_000L, BootstrapPlanner.SETTLE_MS);
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY),
                                       new BootstrapPlanner.Row(RU_V4, 33445, RU_KEY)), NONE, NONE, V4);
        assertEquals(Collections.singletonList(RU_V4 + ":3389"),
                     strings(planner.plan(nodes, null, 0L, false, true, false).relays));
        // Rule 12: toxcore gives up on it after 10 s, still holds its key a while, and drops an add of it.
        final BootstrapPlanner.Pass ten = planner.plan(nodes, null, 10_000L, false, true, false);
        assertTrue(ten.relays.isEmpty());
        assertEquals(1, ten.settling);
        // Starting over (the app in front, say) lifts the rests, not a handshake still going.
        planner.startOver(12_000L, false);
        final BootstrapPlanner.Pass over = planner.plan(nodes, null, 12_000L, false, true, false);
        assertTrue(over.relays.isEmpty());
        assertEquals(1, over.settling);
        // Its time up, it comes again on its next port.
        assertEquals(Collections.singletonList(RU_V4 + ":33445"),
                     strings(planner.plan(nodes, null, 15_000L, false, true, false).relays));
    }

    @Test
    public void relays_added_beside_three_connected_count_no_failure()
    {
        // toxcore gives an onion slot only while fewer than 3 are taken and closes a connected relay carrying no friend
        // 10 s after it connected (kill_nonused_tcp), so one added beside 3 connected may be closed though it works.
        final String[][] info = new String[8][];
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 8; i++)
        {
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, String.valueOf(100 + i / 2)};
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
        }
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
        final long settle = BootstrapPlanner.SETTLE_MS;
        final String three = report("198.51.100.1 3389", "198.51.100.3 3389", "198.51.100.5 3389");
        final BootstrapPlanner planner = new BootstrapPlanner();
        long now = 0L;
        // The 2 of the one ASN left come pass after pass, and never rest however often they do not connect.
        for (int pass = 0; pass <= 2 * BootstrapPlanner.FAILED_PASSES_BEFORE_REST; pass++)
        {
            final BootstrapPlanner.Pass p = planner.plan(nodes, three, now, false, true, false);
            assertEquals(Arrays.asList(key(6), key(7)), endpointKeys(p.relays));
            assertEquals(0, p.resting);
            now += settle;
        }
        // Beside fewer, an add that does not connect is a failure again: 2 passes later they rest.
        final String one = report("198.51.100.1 3389");
        assertEquals(6, planner.plan(nodes, one, now, false, true, false).relays.size());
        planner.plan(nodes, one, now + settle, false, true, false);
        assertEquals(6, planner.plan(nodes, one, now + 2 * settle, false, true, false).resting);
    }

    @Test
    public void beside_three_frozen_relays_the_passes_take_every_candidate_in_turn()
    {
        // Three relays froze after their handshake and hold toxcore's onion slots, and the first two candidates are
        // blocked. What comes beside the three counts no failure and never rests, so the passes take the list in turn:
        // 2 a pass, each from the relay after the last one taken, around the list, and each relay on its next port the
        // next time round (rule 2).
        final List<BootstrapPlanner.Node> nodes = tenRelaysOnTwoPorts();
        final String frozen = report("198.51.100.3 443", "198.51.100.6 443", "198.51.100.9 443");
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<List<String>> passes = new ArrayList<>();
        final Set<String> firstFour = new HashSet<>();
        for (int pass = 0; pass < 7; pass++)
        {
            final BootstrapPlanner.Pass p = planner.plan(nodes, frozen, pass * BootstrapPlanner.SETTLE_MS, false, true,
                                                         false);
            assertEquals(3, p.connected);
            assertEquals(0, p.resting);
            passes.add(strings(p.relays));
            if (pass < 4)
            {
                firstFour.addAll(endpointKeys(p.relays));
            }
        }
        assertEquals(new HashSet<>(Arrays.asList(key(0), key(1), key(3), key(4), key(6), key(7), key(9))), firstFour);
        assertEquals(Arrays.asList(Arrays.asList("198.51.100.1:443", "198.51.100.2:443"),
                                   Arrays.asList("198.51.100.4:443", "198.51.100.5:443"),
                                   Arrays.asList("198.51.100.7:443", "198.51.100.8:443"),
                                   Arrays.asList("198.51.100.10:443", "198.51.100.1:3389"),
                                   Arrays.asList("198.51.100.2:3389", "198.51.100.4:3389"),
                                   Arrays.asList("198.51.100.5:3389", "198.51.100.7:3389"),
                                   Arrays.asList("198.51.100.8:3389", "198.51.100.10:3389")), passes);
    }

    @Test
    public void another_network_or_reconnect_takes_the_spare_relays_from_the_head_again_and_a_wake_does_not()
    {
        final List<BootstrapPlanner.Node> nodes = tenRelaysOnTwoPorts();
        final String frozen = report("198.51.100.3 443", "198.51.100.6 443", "198.51.100.9 443");
        final long settle = BootstrapPlanner.SETTLE_MS;
        final List<String> head = Arrays.asList(key(0), key(1));
        final List<String> next = Arrays.asList(key(3), key(4));
        final BootstrapPlanner planner = new BootstrapPlanner();
        assertEquals(head, endpointKeys(planner.plan(nodes, frozen, 0L, false, true, false).relays));
        // The app in front: a wake that starts over leaves the turn where it was.
        assertTrue(planner.wake(settle));
        assertEquals(next, endpointKeys(planner.plan(nodes, frozen, settle, false, true, false).relays));
        // "Reconnect" takes the list from its head again, and so does another network.
        planner.startOver(2 * settle, false);
        assertEquals(head, endpointKeys(planner.plan(nodes, frozen, 2 * settle, false, true, false).relays));
        assertEquals(next, endpointKeys(planner.plan(nodes, frozen, 3 * settle, false, true, false).relays));
        planner.startOver(4 * settle, true);
        assertEquals(head, endpointKeys(planner.plan(nodes, frozen, 4 * settle, false, true, false).relays));
    }

    @Test
    public void after_a_network_change_the_handshakes_begun_before_it_leave_the_budget_to_the_new_network()
    {
        final String[][] info = new String[12][];
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 12; i++)
        {
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, String.valueOf(100 + i)};
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
        }
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
        final List<String> firstSix = Arrays.asList(key(0), key(1), key(2), key(3), key(4), key(5));
        final List<String> nextSix = Arrays.asList(key(6), key(7), key(8), key(9), key(10), key(11));

        // The app in front 2 s after a pass, on the same network: its 6 handshakes go on, and fill the budget.
        final BootstrapPlanner same = new BootstrapPlanner();
        assertEquals(firstSix, endpointKeys(same.plan(nodes, null, 0L, false, true, false).relays));
        same.startOver(2_000L, false);
        final BootstrapPlanner.Pass front = same.plan(nodes, null, 2_000L, false, true, false);
        assertTrue(front.relays.isEmpty());
        assertEquals(6, front.settling);

        // Another network 2 s after it: those went with the old network, so the new one gets 6 at once, not 14 s
        // later. They are not added again before their time is up (rule 12).
        final BootstrapPlanner moved = new BootstrapPlanner();
        assertEquals(firstSix, endpointKeys(moved.plan(nodes, null, 0L, false, true, false).relays));
        moved.startOver(2_000L, true);
        final BootstrapPlanner.Pass after = moved.plan(nodes, null, 2_000L, false, true, false);
        assertEquals(nextSix, endpointKeys(after.relays));
        assertEquals(0, after.settling);
        // The new network's own handshakes count as ever.
        final BootstrapPlanner.Pass next = moved.plan(nodes, null, 3_000L, false, true, false);
        assertTrue(next.relays.isEmpty());
        assertEquals(6, next.settling);
    }

    @Test
    public void a_handshake_begun_before_a_network_change_counts_no_failure()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY)), NONE, NONE, V4);
        final long settle = BootstrapPlanner.SETTLE_MS;
        assertEquals(1, planner.plan(nodes, null, 0L, false, true, false).relays.size());
        planner.startOver(2_000L, true);
        // Its time up it comes again, its handshake on the old network no failure; so one more is no rest yet.
        assertEquals(1, planner.plan(nodes, null, settle, false, true, false).relays.size());
        final BootstrapPlanner.Pass next = planner.plan(nodes, null, 2 * settle, false, true, false);
        assertEquals(0, next.resting);
        assertEquals(1, next.relays.size());
        assertEquals(1, planner.plan(nodes, null, 3 * settle, false, true, false).resting);
    }

    @Test
    public void wakes_21_s_apart_still_walk_past_the_head_of_the_list()
    {
        final String[][] info = new String[12][];
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 12; i++)
        {
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, String.valueOf(100 + i)};
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 3389, key(i)));
        }
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
        final List<String> firstSix = Arrays.asList(key(0), key(1), key(2), key(3), key(4), key(5));
        final List<String> nextSix = Arrays.asList(key(6), key(7), key(8), key(9), key(10), key(11));
        final BootstrapPlanner planner = new BootstrapPlanner();

        // A message waits: a push wake every 21 s, each with its pass at once. Only the first one starts over, so
        // the head of the list fails twice, rests, and the third pass goes on to the next six.
        final List<List<String>> passes = new ArrayList<>();
        final List<Boolean> startedOver = new ArrayList<>();
        for (int wake = 0; wake < 4; wake++)
        {
            final long now = wake * 21_000L;
            startedOver.add(planner.wake(now));
            passes.add(endpointKeys(planner.plan(nodes, null, now, false, true, false).relays));
        }
        assertEquals(Arrays.asList(firstSix, firstSix, nextSix, nextSix), passes);
        assertEquals(Arrays.asList(true, false, false, false), startedOver);

        // Five minutes on, a wake starts over again, and the head of the list has its chance again.
        final long later = BootstrapPlanner.WAKE_START_OVER_MS;
        assertTrue(planner.wake(later));
        assertEquals(firstSix, endpointKeys(planner.plan(nodes, null, later, false, true, false).relays));

        // Another network or "Reconnect" starts over every time, and a wake within 5 minutes of it does not.
        final long moved = later + BootstrapPlanner.WAKE_START_OVER_MS;
        planner.startOver(moved, true);
        assertFalse(planner.wake(moved + 21_000L));
        assertTrue(planner.wake(moved + BootstrapPlanner.WAKE_START_OVER_MS));
    }

    // =============================================================================================
    // relays that stall (wave 2, C2: rules 17 and 19)
    // =============================================================================================

    @Test
    public void a_dropped_relay_rests_five_minutes_is_not_waited_for_and_comes_back_on_its_next_address()
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rule 17): toxcore dropped two relays that kept stalling, one the last
        // pass found connected and one still in its handshake as far as a pass knows. Each rests 5 minutes from then,
        // as one that failed 2 passes, and no pass waits for either: toxcore holds them no more. Then each comes back
        // on its next address.
        final List<BootstrapPlanner.Node> nodes = threeRelays();
        final BootstrapPlanner planner = new BootstrapPlanner();
        assertEquals(Arrays.asList("198.51.100.1:443", "198.51.100.2:443", "198.51.100.3:443"),
                     strings(planner.plan(nodes, null, 0L, false, true, false).relays));
        final BootstrapPlanner.Pass before = planner.plan(nodes, report("198.51.100.1 443"), 1_000L, false, true,
                                                          false);
        assertEquals(2, before.settling);
        assertTrue(before.relays.isEmpty());

        final long droppedAtMs = 2_000L;
        planner.dropped(Arrays.asList(key(0), key(1)), droppedAtMs, planner.startOvers());
        // The report read after the drop names neither: the first is not added again at once, the second is not
        // waited for, and the third, still in its handshake, is.
        final BootstrapPlanner.Pass next = planner.plan(nodes, null, droppedAtMs, false, true, false);
        assertEquals(1, next.settling);
        assertEquals(2, next.resting);
        assertTrue(next.relays.isEmpty());

        // From then on the node is online through the third: no pass takes a resting relay early (rule 11 is for a
        // node offline).
        final String third = report("198.51.100.3 443");
        final long restEndMs = droppedAtMs + BootstrapPlanner.REST_MS;
        final BootstrapPlanner.Pass resting = planner.plan(nodes, third, restEndMs - 1L, false, true, true);
        assertTrue(resting.relays.isEmpty());
        assertEquals(2, resting.resting);
        final BootstrapPlanner.Pass rested = planner.plan(nodes, third, restEndMs, false, true, true);
        assertEquals(0, rested.resting);
        assertEquals(Arrays.asList("198.51.100.1:3389", "198.51.100.2:443"), strings(rested.relays));
    }

    @Test
    public void a_dropped_relay_fails_two_passes_anew_before_it_rests_again()
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rule 17): the rest of a dropped relay is that of one that failed 2
        // passes, so a failure before it is forgotten: after the rest the relay rests again only once it failed 2
        // passes anew.
        final List<BootstrapPlanner.Node> nodes = threeRelays();
        // The second and third are connected all along, and the node online through them: no pass takes a resting
        // relay (rule 11 is for a node offline).
        final String links = report("198.51.100.2 443", "198.51.100.3 443");
        final long settle = BootstrapPlanner.SETTLE_MS;
        final BootstrapPlanner planner = new BootstrapPlanner();
        long now = 0L;
        assertEquals(Collections.singletonList("198.51.100.1:443"),
                     strings(planner.plan(nodes, links, now, false, true, true).relays));
        // It failed a pass, and is added again on its next port.
        now += settle;
        assertEquals(Collections.singletonList("198.51.100.1:3389"),
                     strings(planner.plan(nodes, links, now, false, true, true).relays));
        // toxcore connected it meanwhile, and dropped it for stalling.
        now += 10_000L;
        planner.dropped(Collections.singletonList(key(0)), now, planner.startOvers());
        now += BootstrapPlanner.REST_MS;
        assertEquals(Collections.singletonList("198.51.100.1:443"),
                     strings(planner.plan(nodes, links, now, false, true, true).relays));
        // One failure after the rest is not two: it goes on to its next port.
        now += settle;
        final BootstrapPlanner.Pass once = planner.plan(nodes, links, now, false, true, true);
        assertEquals(0, once.resting);
        assertEquals(Collections.singletonList("198.51.100.1:3389"), strings(once.relays));
        now += settle;
        final BootstrapPlanner.Pass twice = planner.plan(nodes, links, now, false, true, true);
        assertEquals(1, twice.resting);
        assertTrue(twice.relays.isEmpty());
    }

    @Test
    public void every_start_over_has_toxcore_forget_the_stalls_a_wake_at_most_once_per_five_minutes()
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rule 19): another network and "Reconnect" start over every time, the app
        // in front and a push wake at most once per 5 minutes (rule 13), and each start over has toxcore forget the
        // stalls of every relay: a new network breaks every socket at once, which says nothing of any relay.
        final AtomicInteger forgets = new AtomicInteger();
        final BootstrapPlanner planner = new BootstrapPlanner(forgets::incrementAndGet);
        planner.startOver(0L, true);
        assertEquals(1, forgets.get());
        planner.startOver(21_000L, false);
        assertEquals(2, forgets.get());
        // Wakes every 21 s while a message waits: none within 5 minutes of the last start over starts over.
        for (long t = 42_000L; t < 21_000L + BootstrapPlanner.WAKE_START_OVER_MS; t += 21_000L)
        {
            assertFalse(planner.wake(t));
        }
        assertEquals(2, forgets.get());
        final long due = 21_000L + BootstrapPlanner.WAKE_START_OVER_MS;
        assertTrue(planner.wake(due));
        assertEquals(3, forgets.get());
        assertFalse(planner.wake(due + 21_000L));
        // Passes, their judgements and a drop are no start over.
        final List<BootstrapPlanner.Node> nodes = threeRelays();
        planner.plan(nodes, null, due + 30_000L, false, true, false);
        planner.plan(nodes, report("198.51.100.1 443"), due + 60_000L, false, true, false);
        planner.dropped(Collections.singletonList(key(0)), due + 61_000L, planner.startOvers());
        assertEquals(3, forgets.get());
        // Another network within those 5 minutes still starts over, and forgets.
        planner.startOver(due + 62_000L, true);
        assertEquals(4, forgets.get());

        // The first wake of a planner that never started over starts over.
        final AtomicInteger first = new AtomicInteger();
        assertTrue(new BootstrapPlanner(first::incrementAndGet).wake(0L));
        assertEquals(1, first.get());
    }

    @Test
    public void a_drop_asked_for_before_a_start_over_rests_nothing()
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rules 13 and 19): a start over on the main thread may come while the tox
        // thread has toxcore drop relays. It lifts every rest, so the relays of that drop do not rest either: the first
        // pass that rule 12 lets take them takes them again. Only a drop asked for after it rests its relays.
        final List<BootstrapPlanner.Node> nodes = threeRelays();
        final BootstrapPlanner planner = new BootstrapPlanner();
        planner.plan(nodes, null, 0L, false, true, false);
        final long asked = planner.startOvers();
        planner.startOver(1_000L, true);
        assertEquals(asked + 1, planner.startOvers());
        planner.dropped(Arrays.asList(key(0), key(1)), 1_000L, asked);
        final String third = report("198.51.100.3 443");
        final long settled = BootstrapPlanner.SETTLE_MS;
        final BootstrapPlanner.Pass tried = planner.plan(nodes, third, settled, false, true, true);
        assertEquals(0, tried.resting);
        assertEquals(Arrays.asList("198.51.100.1:3389", "198.51.100.2:443"), strings(tried.relays));

        planner.dropped(Arrays.asList(key(0), key(1)), settled + 1_000L, planner.startOvers());
        final BootstrapPlanner.Pass after = planner.plan(nodes, third, settled + 2_000L, false, true, true);
        assertEquals(2, after.resting);
        assertTrue(after.relays.isEmpty());
        // A wake that does not start over leaves a drop asked for before it as it is.
        final long before = planner.startOvers();
        assertFalse(planner.wake(settled + 3_000L));
        assertEquals(before, planner.startOvers());
    }

    @Test
    public void two_nodes_on_one_address_are_told_apart_by_their_ports()
    {
        final String[][] info = {{key(0), BootstrapPlanner.TIER_RU, "100"},
                                 {key(1), BootstrapPlanner.TIER_OTHER, "200"}};
        final List<BootstrapPlanner.Row> tcp = rows(new BootstrapPlanner.Row("198.51.100.1", 443, key(0)),
                                                    new BootstrapPlanner.Row("198.51.100.1", 3389, key(1)),
                                                    new BootstrapPlanner.Row("198.51.100.2", 3389, key(2)));
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
        final Map<String, BootstrapPlanner.Node> byAddress = BootstrapPlanner.nodesByAddress(nodes);
        assertEquals(key(0), BootstrapPlanner.nodeAt(byAddress, "198.51.100.1", 443).key);
        assertEquals(key(1), BootstrapPlanner.nodeAt(byAddress, "198.51.100.1", 3389).key);
        // A port of toxcore's own memory: known by the address alone where one node alone has it.
        assertNull(BootstrapPlanner.nodeAt(byAddress, "198.51.100.1", 33445));
        assertEquals(key(2), BootstrapPlanner.nodeAt(byAddress, "198.51.100.2", 33445).key);
        assertNull(BootstrapPlanner.nodeAt(byAddress, "203.0.113.1", 443));

        // So the pass adds the one that is not connected.
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, report("198.51.100.1 443"), 0L, false,
                                                                       true, true);
        assertEquals(Arrays.asList(key(1), key(2)), endpointKeys(pass.relays));
    }

    @Test
    public void the_log_names_a_relay_by_tier_asn_and_port_never_by_its_address()
    {
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                INFO, FAST, NONE, NONE, NONE, rows(new BootstrapPlanner.Row("192.0.2.7", 443, CUSTOM_KEY)), V4);
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, false, true, false);
        final String said = BootstrapPlanner.describe(pass.relays, nodes);
        assertTrue(said, said.startsWith("[custom:443, ru/AS" + asnOf(RU_KEY) + ":3389, "));
        assertTrue(said, said.endsWith("]"));
        assertFalse(said, Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}").matcher(said).find());
        assertEquals("[unlisted:443]", BootstrapPlanner.describe(
                Collections.singletonList(new BootstrapPlanner.Endpoint("203.0.113.5", 443, key(9))), nodes));
        assertEquals("[]", BootstrapPlanner.describe(Collections.<BootstrapPlanner.Endpoint>emptyList(), nodes));
    }

    @Test
    public void udp_goes_to_ru_and_other_first_and_to_two_hosting_nodes_in_turn()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, DUAL);
        final List<String> hostingKeys = new ArrayList<>();
        final Set<String> firstPass = new HashSet<>();
        for (int pass = 0; pass < 2; pass++)
        {
            final List<BootstrapPlanner.Endpoint> udp =
                    planner.plan(nodes, null, pass * 1000L, false, false, false).udp;
            boolean hosting = false;
            final Set<String> hostingThisPass = new HashSet<>();
            for (final BootstrapPlanner.Endpoint e : udp)
            {
                final String tier = node(nodes, e.key).tier;
                if (BootstrapPlanner.TIER_HOSTING.equals(tier))
                {
                    hosting = true;
                    hostingThisPass.add(e.key);
                }
                else
                {
                    assertFalse("ru and other before hosting", hosting);
                }
                if (pass == 0)
                {
                    firstPass.add(e.toString());
                }
            }
            assertEquals(2, hostingThisPass.size());
            hostingKeys.addAll(hostingThisPass);
        }
        // Both addresses of the ru and other nodes (rule 7).
        assertTrue(firstPass.contains(RU_V4 + ":33445"));
        assertTrue(firstPass.contains("[" + RU_V6 + "]:33445"));
        // The second pass takes the next hosting node: three in the fast set, so one comes again.
        assertEquals(3, new HashSet<>(hostingKeys).size());
    }

    @Test
    public void restricted_mode_takes_the_fast_set_and_the_users_own_only()
    {
        final List<BootstrapPlanner.Row> tcp = rows(new BootstrapPlanner.Row("144.217.167.73", 3389, INFO[15][0]));
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                INFO, FAST, tcp, tcp, NONE, rows(new BootstrapPlanner.Row("192.0.2.7", 443, CUSTOM_KEY)), V4);
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, true, true, false);
        assertTrue(pass.fastOnly);
        final Set<String> allowed = new HashSet<>(fastKeys());
        allowed.add(CUSTOM_KEY);
        assertEquals(CUSTOM_KEY, pass.relays.get(0).key);
        for (final BootstrapPlanner.Endpoint e : pass.relays)
        {
            assertTrue(e.key, allowed.contains(e.key));
        }
        for (final BootstrapPlanner.Endpoint e : pass.udp)
        {
            assertTrue(e.key, allowed.contains(e.key));
        }
    }

    @Test
    public void direct_connections_only_gives_udp_only()
    {
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, V4);
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, false, false, false);
        assertTrue(pass.relays.isEmpty());
        assertFalse(pass.udp.isEmpty());
    }

    // =============================================================================================
    // timing (rule 4), toxcore's report, addresses
    // =============================================================================================

    @Test
    public void jitter_is_thirty_percent_either_way()
    {
        assertEquals(700L, BootstrapPlanner.jitter(1000L, 0d));
        assertEquals(1000L, BootstrapPlanner.jitter(1000L, 0.5d));
        assertEquals(1300L, BootstrapPlanner.jitter(1000L, 1d));
        assertEquals(10_500L, BootstrapPlanner.jitter(15_000L, 0d));
        assertEquals(19_500L, BootstrapPlanner.jitter(15_000L, 7d));
        assertEquals(10_500L, BootstrapPlanner.jitter(15_000L, -1d));
        for (int i = 0; i < 1000; i++)
        {
            final long ms = BootstrapPlanner.jitter(30_000L, Math.random());
            assertTrue(String.valueOf(ms), ms >= 21_000L && ms <= 39_000L);
        }
    }

    @Test
    public void reconnect_delays_carry_the_same_jitter()
    {
        for (int i = 0; i < 200; i++)
        {
            final long first = ReconnectBackoffCoordinator.computeDelayMs(0);
            assertTrue(String.valueOf(first), first >= 700L && first <= 1300L);
            final long last = ReconnectBackoffCoordinator.computeDelayMs(9);
            assertTrue(String.valueOf(last), last >= 21_000L && last <= 39_000L);
        }
    }

    @Test
    public void the_report_gives_each_relay_its_address_port_and_section()
    {
        final String report = "FRS:=================\n"
                              + "port= 3389 ip=95.181.230.108\n"
                              + "port=33445 ip=2a03:c980:db:5d::\n"
                              + "FRS:NUM:2\n"
                              + "GRP:=================\n"
                              + "port=  443 ip=139.162.110.188\n"
                              + "GRP:NUM:1\n"
                              + "END:=================\n";
        final List<BootstrapPlanner.Connected> relays = BootstrapPlanner.parseConnected(report);
        assertEquals(3, relays.size());
        assertEquals(RU_V4, relays.get(0).ip);
        assertEquals(3389, relays.get(0).port);
        assertFalse(relays.get(0).group);
        assertEquals(RU_V6, relays.get(1).ip);
        assertEquals(33445, relays.get(1).port);
        assertEquals("139.162.110.188", relays.get(2).ip);
        assertTrue(relays.get(2).group);

        assertTrue(BootstrapPlanner.parseConnected(null).isEmpty());
        assertTrue(BootstrapPlanner.parseConnected("").isEmpty());
    }

    @Test
    public void literals_are_told_from_names_and_spelled_as_toxcore_spells_them()
    {
        assertTrue(BootstrapPlanner.isIpLiteral(RU_V4));
        assertTrue(BootstrapPlanner.isIpLiteral(RU_V6));
        assertTrue(BootstrapPlanner.isIpLiteral("[" + RU_V6 + "]"));
        assertFalse(BootstrapPlanner.isIpLiteral("tox.initramfs.io"));
        assertFalse(BootstrapPlanner.isIpLiteral("95.181.230"));
        assertFalse(BootstrapPlanner.isIpLiteral(""));
        assertFalse(BootstrapPlanner.isIpLiteral(null));
        assertEquals(RU_V6, BootstrapPlanner.canonicalIp("2A03:C980:00DB:005D:0:0:0:0"));
        assertEquals("2001:db8::1:0:0:1", BootstrapPlanner.canonicalIp("2001:0db8:0000:0000:0001:0000:0000:0001"));
        assertEquals(RU_V4, BootstrapPlanner.canonicalIp(" " + RU_V4 + " "));
        assertEquals("tox.example.org", BootstrapPlanner.canonicalIp("tox.example.org"));
        assertEquals("[2a03::1]:443", BootstrapPlanner.address("2a03::1", 443));
    }

    @Test
    public void the_generated_rows_are_literals_and_every_key_has_its_tier()
    {
        for (final String[] f : FAST)
        {
            assertTrue(f[0], BootstrapPlanner.isIpLiteral(f[0]));
            assertEquals(f[0], BootstrapPlanner.canonicalIp(f[0]));
            assertEquals(f[2], tierOf(f[2]), f[4]);
        }
        for (final String[] i : INFO)
        {
            assertTrue(i[1], Arrays.asList(BootstrapPlanner.TIER_RU, BootstrapPlanner.TIER_OTHER,
                                           BootstrapPlanner.TIER_HOSTING).contains(i[1]));
        }
    }

    @Test
    public void tables_of_another_version_or_of_none_are_seeded_again()
    {
        final String now = String.valueOf(BootstrapNodeEntryDB.DEFAULTS_VERSION);
        assertFalse(BootstrapNodeEntryDB.defaults_stale(now));
        assertFalse(BootstrapNodeEntryDB.defaults_stale(" " + now + " "));
        // Every install from before versions existed stored none.
        assertTrue(BootstrapNodeEntryDB.defaults_stale(null));
        assertTrue(BootstrapNodeEntryDB.defaults_stale(String.valueOf(BootstrapNodeEntryDB.DEFAULTS_VERSION - 1)));
        assertTrue(BootstrapNodeEntryDB.defaults_stale(String.valueOf(BootstrapNodeEntryDB.DEFAULTS_VERSION + 1)));
        assertTrue(BootstrapNodeEntryDB.defaults_stale(""));
    }

    @Test
    public void only_a_global_ipv6_address_lets_a_pass_use_ipv6() throws Exception
    {
        assertTrue(NetworkConnectivityMonitor.isGlobalIpv6(java.net.InetAddress.getByName("2a03:c980:db:5d::1")));
        for (final String local : new String[]{"fe80::1", "fd12:3456::1", "fc00::1", "fec0::1", "::1", "::", "ff02::1",
                                               "192.0.2.1"})
        {
            assertFalse(local, NetworkConnectivityMonitor.isGlobalIpv6(java.net.InetAddress.getByName(local)));
        }
        assertFalse(NetworkConnectivityMonitor.isGlobalIpv6(null));
    }

    // =============================================================================================
    // helpers
    // =============================================================================================

    private static List<BootstrapPlanner.Row> rows(final BootstrapPlanner.Row... rows)
    {
        return Arrays.asList(rows);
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

    private static String key(final int i)
    {
        return String.format("%064X", i + 1);
    }

    /** Ten nodes of an ASN each in list order, key(i) on 198.51.100.(i + 1), each a relay on 443 and 3389. */
    private static List<BootstrapPlanner.Node> tenRelaysOnTwoPorts()
    {
        final String[][] info = new String[10][];
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 10; i++)
        {
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, String.valueOf(100 + i)};
            for (final int port : new int[]{443, 3389})
            {
                tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), port, key(i)));
            }
        }
        return BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
    }

    /**
     * Three nodes of an ASN each in list order: key(0) a relay on 198.51.100.1 at 443 then 3389, key(1) on
     * 198.51.100.2:443, key(2) on 198.51.100.3:443.
     */
    private static List<BootstrapPlanner.Node> threeRelays()
    {
        final String[][] info = {{key(0), BootstrapPlanner.TIER_OTHER, "100"},
                                 {key(1), BootstrapPlanner.TIER_OTHER, "101"},
                                 {key(2), BootstrapPlanner.TIER_OTHER, "102"}};
        final List<BootstrapPlanner.Row> tcp = rows(new BootstrapPlanner.Row("198.51.100.1", 443, key(0)),
                                                    new BootstrapPlanner.Row("198.51.100.1", 3389, key(0)),
                                                    new BootstrapPlanner.Row("198.51.100.2", 443, key(1)),
                                                    new BootstrapPlanner.Row("198.51.100.3", 443, key(2)));
        return BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
    }

    /** Nine nodes of an ASN each in list order, key(i) a relay on 198.51.100.(i + 1):443. */
    private static List<BootstrapPlanner.Node> nineRelays()
    {
        final String[][] info = new String[9][];
        final List<BootstrapPlanner.Row> tcp = new ArrayList<>();
        for (int i = 0; i < 9; i++)
        {
            info[i] = new String[]{key(i), BootstrapPlanner.TIER_OTHER, String.valueOf(100 + i)};
            tcp.add(new BootstrapPlanner.Row("198.51.100." + (i + 1), 443, key(i)));
        }
        return BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, V4);
    }

    /** The first six nodes fail two passes each and rest, every one until 2 * SETTLE_MS + REST_MS. */
    private static void restTheFirstSix(final BootstrapPlanner planner, final List<BootstrapPlanner.Node> nodes)
    {
        final List<BootstrapPlanner.Node> six = nodes.subList(0, 6);
        planner.plan(six, null, 0L, false, true, false);
        planner.plan(six, null, BootstrapPlanner.SETTLE_MS, false, true, false);
        // Online, so the pass that rests them takes none under rule 11.
        assertEquals(6, planner.plan(six, null, 2 * BootstrapPlanner.SETTLE_MS, false, true, true).resting);
    }

    private static List<String> fastKeys()
    {
        final List<String> out = new ArrayList<>();
        for (final String[] f : FAST)
        {
            if (!out.contains(f[2]))
            {
                out.add(f[2]);
            }
        }
        return out;
    }

    private static String asnOf(final String key)
    {
        for (final String[] i : INFO)
        {
            if (i[0].equals(key))
            {
                return i[2];
            }
        }
        throw new AssertionError(key);
    }

    private static String tierOf(final String key)
    {
        for (final String[] i : INFO)
        {
            if (i[0].equals(key))
            {
                return i[1];
            }
        }
        throw new AssertionError(key);
    }

    private static BootstrapPlanner.Node node(final List<BootstrapPlanner.Node> nodes, final String key)
    {
        for (final BootstrapPlanner.Node n : nodes)
        {
            if (n.key.equals(key))
            {
                return n;
            }
        }
        throw new AssertionError(key);
    }

    private static List<String> keys(final List<BootstrapPlanner.Node> nodes)
    {
        final List<String> out = new ArrayList<>();
        for (final BootstrapPlanner.Node n : nodes)
        {
            out.add(n.key);
        }
        return out;
    }

    private static List<String> endpointKeys(final List<BootstrapPlanner.Endpoint> endpoints)
    {
        final List<String> out = new ArrayList<>();
        for (final BootstrapPlanner.Endpoint e : endpoints)
        {
            out.add(e.key);
        }
        return out;
    }

    private static List<String> strings(final List<BootstrapPlanner.Endpoint> endpoints)
    {
        final List<String> out = new ArrayList<>();
        for (final BootstrapPlanner.Endpoint e : endpoints)
        {
            out.add(e.toString());
        }
        return out;
    }
}
