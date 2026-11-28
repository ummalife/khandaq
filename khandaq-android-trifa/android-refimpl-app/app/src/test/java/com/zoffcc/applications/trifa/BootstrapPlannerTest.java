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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
                INFO, FAST, NONE, tcp, NONE, rows(new BootstrapPlanner.Row("192.0.2.7", 443, CUSTOM_KEY)), true);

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
        final BootstrapPlanner.Node ru = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, true), RU_KEY);
        // tcp_ports "3389,33445": add n takes port n % 2, and the second round swaps the families, so all four come.
        assertEquals(Arrays.asList(RU_V4 + ":3389", "[" + RU_V6 + "]:33445", "[" + RU_V6 + "]:3389",
                                   RU_V4 + ":33445"), strings(ru.relay));
        // UDP to both addresses.
        assertEquals(Arrays.asList(RU_V4 + ":33445", "[" + RU_V6 + "]:33445"), strings(ru.udp));

        // Without IPv6 the node keeps its IPv4 address and still goes through its ports.
        final BootstrapPlanner.Node ru4 = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, false),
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
        final BootstrapPlanner.Node n = node(BootstrapPlanner.nodes(INFO, new String[0][], NONE, tcp, NONE, NONE, true),
                                             RU_KEY);
        assertEquals(Arrays.asList("198.51.100.1:443", "[2001:db8::1]:3389", "198.51.100.1:33445",
                                   "[2001:db8::1]:443", "198.51.100.1:3389", "[2001:db8::1]:33445"),
                     strings(n.relay));
    }

    @Test
    public void a_hosting_node_keeps_one_address_and_its_port_order()
    {
        final BootstrapPlanner.Node hosting = node(BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, true),
                                                   HOSTING_KEY);
        assertEquals(BootstrapPlanner.TIER_HOSTING, hosting.tier);
        assertEquals(Arrays.asList("139.162.110.188:443", "139.162.110.188:3389", "139.162.110.188:33445"),
                     strings(hosting.relay));
        assertEquals(Collections.singletonList("139.162.110.188:33445"), strings(hosting.udp));
    }

    @Test
    public void the_nth_add_of_a_relay_takes_its_nth_endpoint()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, false);
        final List<String> seen = new ArrayList<>();
        long now = 0L;
        for (int pass = 0; pass < 2; pass++)
        {
            for (final BootstrapPlanner.Endpoint e : planner.plan(nodes, null, now, false, true).relays)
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
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(null, null, tcp, tcp, NONE, NONE, true);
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
                new BootstrapPlanner().plan(BootstrapPlanner.nodes(info, null, NONE, tcp, NONE, NONE, false), null, 0L,
                                            false, true);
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
                BootstrapPlanner.nodes(null, null, NONE, NONE, NONE, custom, false), null, 0L, false, true);
        assertEquals(4, pass.relays.size());
    }

    @Test
    public void a_relay_in_its_handshake_is_neither_added_again_nor_failed_and_counts_against_the_cap()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, false);
        final BootstrapPlanner.Pass first = planner.plan(nodes, null, 0L, true, true);
        assertEquals(6, first.relays.size());

        // A full pass right after (a reconnect after a group join): no seventh handshake.
        final BootstrapPlanner.Pass second = planner.plan(nodes, null, 1_000L, false, true);
        assertTrue(second.relays.isEmpty());
        assertEquals(6, second.settling);
        assertEquals(0, second.resting);
        assertFalse(second.udp.isEmpty());

        // Once the handshakes had their time, the same relays come again, on their next endpoint.
        final BootstrapPlanner.Pass third = planner.plan(nodes, null, BootstrapPlanner.SETTLE_MS, false, true);
        assertEquals(endpointKeys(first.relays), endpointKeys(third.relays));
        assertEquals(RU_V4 + ":33445", third.relays.get(0).toString());
    }

    @Test
    public void a_relay_that_failed_two_passes_rests_five_minutes()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY)), NONE, NONE, false);
        final long settle = BootstrapPlanner.SETTLE_MS;
        assertEquals(1, planner.plan(nodes, null, 0L, false, true).relays.size());
        assertEquals(1, planner.plan(nodes, null, settle, false, true).relays.size());

        final long failed = 2 * settle;
        final BootstrapPlanner.Pass resting = planner.plan(nodes, null, failed, false, true);
        assertTrue(resting.relays.isEmpty());
        assertEquals(1, resting.resting);
        assertTrue(planner.plan(nodes, null, failed + BootstrapPlanner.REST_MS - 1, false, true).relays.isEmpty());
        assertEquals(1, planner.plan(nodes, null, failed + BootstrapPlanner.REST_MS, false, true).relays.size());
    }

    @Test
    public void starting_over_lifts_the_rests()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY)), NONE, NONE, false);
        final long settle = BootstrapPlanner.SETTLE_MS;
        planner.plan(nodes, null, 0L, false, true);
        planner.plan(nodes, null, settle, false, true);
        assertTrue(planner.plan(nodes, null, 2 * settle, false, true).relays.isEmpty());

        planner.startOver();
        assertEquals(1, planner.plan(nodes, null, 2 * settle + 1, false, true).relays.size());
    }

    @Test
    public void a_connected_relay_is_not_added_and_its_failures_clear()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(
                null, null, NONE, rows(new BootstrapPlanner.Row(RU_V4, 3389, RU_KEY)), NONE, NONE, false);
        final long settle = BootstrapPlanner.SETTLE_MS;
        planner.plan(nodes, null, 0L, false, true);
        // It connected, on a port of toxcore's own memory: known by its address.
        assertTrue(planner.plan(nodes, report(RU_V4 + " 33445"), settle, false, true).relays.isEmpty());
        // Lost again: one failure later it is still no rest, as the connection cleared the first one.
        assertEquals(1, planner.plan(nodes, null, 2 * settle, false, true).relays.size());
        assertEquals(1, planner.plan(nodes, null, 3 * settle, false, true).relays.size());
        assertTrue(planner.plan(nodes, null, 4 * settle, false, true).relays.isEmpty());
    }

    @Test
    public void no_new_relay_while_toxcore_has_three_connected()
    {
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, false);
        final BootstrapPlanner.Pass three = new BootstrapPlanner().plan(
                nodes, report("203.0.113.1 443", "203.0.113.2 443", "203.0.113.3 3389"), 0L, false, true);
        assertTrue(three.relays.isEmpty());
        assertEquals(3, three.connected);
        assertFalse(three.udp.isEmpty());

        // Relays of group chats are their own; they do not count.
        final String groups = "FRS:=================\nFRS:NUM:0\nGRP:=================\n"
                              + "port=  443 ip=203.0.113.1\nport=  443 ip=203.0.113.2\nport= 3389 ip=203.0.113.3\n"
                              + "GRP:NUM:3\nEND:=================\n";
        assertEquals(6, new BootstrapPlanner().plan(nodes, groups, 0L, false, true).relays.size());
    }

    @Test
    public void udp_goes_to_ru_and_other_first_and_to_two_hosting_nodes_in_turn()
    {
        final BootstrapPlanner planner = new BootstrapPlanner();
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, true);
        final List<String> hostingKeys = new ArrayList<>();
        final Set<String> firstPass = new HashSet<>();
        for (int pass = 0; pass < 2; pass++)
        {
            final List<BootstrapPlanner.Endpoint> udp = planner.plan(nodes, null, pass * 1000L, false, false).udp;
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
                INFO, FAST, tcp, tcp, NONE, rows(new BootstrapPlanner.Row("192.0.2.7", 443, CUSTOM_KEY)), false);
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, true, true);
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
        final List<BootstrapPlanner.Node> nodes = BootstrapPlanner.nodes(INFO, FAST, NONE, NONE, NONE, NONE, false);
        final BootstrapPlanner.Pass pass = new BootstrapPlanner().plan(nodes, null, 0L, false, false);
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
