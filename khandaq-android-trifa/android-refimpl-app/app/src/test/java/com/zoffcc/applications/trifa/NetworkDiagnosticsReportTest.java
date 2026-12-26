package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (RU 2026-11, C10): "Copy diagnostics" on the Network screen. The relays connected with their tier and port,
 * the last passes and their timings, the states; never an address, as the desktop's support report.
 */
public class NetworkDiagnosticsReportTest
{
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    /** 2026-11-28 16:44:00 UTC. */
    private static final long NOW = 1795884240000L;

    /** As toxcore's print_all_tcp_relays writes it: the friends' section, then the groups'. */
    private static final String REPORT = "FRS:=================\n"
                                         + "port= 3389 ip=95.181.230.108\n"
                                         + "port=  443 ip=203.0.113.9\n"
                                         + "port=33445 ip=2a03:c980:db:5d::\n"
                                         + "FRS:NUM:3\n"
                                         + "GRP:=================\n"
                                         + "port= 3389 ip=95.181.230.108\n"
                                         + "port=  443 ip=198.51.100.77\n"
                                         + "GRP:NUM:2\n"
                                         + "END:=================\n";

    private static BootstrapPlanner.Endpoint at(final String host, final int port, final String key)
    {
        return new BootstrapPlanner.Endpoint(host, port, key);
    }

    private static List<BootstrapPlanner.Node> nodes()
    {
        return Arrays.asList(
                new BootstrapPlanner.Node("A1", BootstrapPlanner.TIER_RU, "AS1", true,
                                          Collections.singletonList(at("95.181.230.108", 33445, "A1")),
                                          Arrays.asList(at("95.181.230.108", 3389, "A1"),
                                                        at("95.181.230.108", 443, "A1"))),
                new BootstrapPlanner.Node("B2", BootstrapPlanner.TIER_OTHER, "AS2", false,
                                          Collections.singletonList(at("203.0.113.9", 33445, "B2")),
                                          Collections.singletonList(at("203.0.113.9", 443, "B2"))),
                new BootstrapPlanner.Node("C3", BootstrapPlanner.TIER_HOSTING, "AS3", false,
                                          Collections.singletonList(at("2a03:c980:db:5d::", 33445, "C3")),
                                          Collections.singletonList(at("2a03:c980:db:5d::", 33445, "C3"))));
    }

    @Test
    public void relays_are_listed_once_with_their_tier_and_port_and_a_relay_of_no_list_as_unlisted()
    {
        final List<NetworkDiagnosticsReport.Relay> relays = NetworkDiagnosticsReport.relays(REPORT, nodes());
        assertEquals(4, relays.size());
        assertRelay(relays.get(0), 3389, BootstrapPlanner.TIER_RU, true, true, true);
        assertRelay(relays.get(1), 443, BootstrapPlanner.TIER_OTHER, false, true, false);
        assertRelay(relays.get(2), 33445, BootstrapPlanner.TIER_HOSTING, false, true, false);
        // Named by a contact's node or a group's peer, not by our lists.
        assertRelay(relays.get(3), 443, NetworkDiagnosticsReport.TIER_UNLISTED, false, false, true);

        // Before any pass knew the lists, or with nothing connected.
        assertEquals(NetworkDiagnosticsReport.TIER_UNLISTED, NetworkDiagnosticsReport.relays(REPORT, null).get(0).tier);
        assertTrue(NetworkDiagnosticsReport.relays(null, nodes()).isEmpty());
        assertTrue(NetworkDiagnosticsReport.relays("unavailable", nodes()).isEmpty());
    }

    @Test
    public void two_nodes_on_one_address_are_told_apart_by_their_ports()
    {
        final List<BootstrapPlanner.Node> nodes = Arrays.asList(
                new BootstrapPlanner.Node("D4", BootstrapPlanner.TIER_RU, "AS4", true, Collections.emptyList(),
                                          Collections.singletonList(at("192.0.2.50", 443, "D4"))),
                new BootstrapPlanner.Node("E5", BootstrapPlanner.TIER_HOSTING, "AS5", false, Collections.emptyList(),
                                          Collections.singletonList(at("192.0.2.50", 3389, "E5"))));
        final String report = "FRS:=================\nport=  443 ip=192.0.2.50\nport= 3389 ip=192.0.2.50\n"
                              + "port=33445 ip=192.0.2.50\nFRS:NUM:3\nGRP:=================\nGRP:NUM:0\n"
                              + "END:=================\n";
        final List<NetworkDiagnosticsReport.Relay> relays = NetworkDiagnosticsReport.relays(report, nodes);
        assertRelay(relays.get(0), 443, BootstrapPlanner.TIER_RU, true, true, false);
        assertRelay(relays.get(1), 3389, BootstrapPlanner.TIER_HOSTING, false, true, false);
        // A port neither has: the address alone cannot say whose it is.
        assertRelay(relays.get(2), 33445, NetworkDiagnosticsReport.TIER_UNLISTED, false, true, false);
    }

    @Test
    public void ipv6_says_only_on_a_network_without_an_ipv4_route() throws IOException
    {
        final NetworkDiagnosticsReport.Snapshot s = snapshot();
        s.ipv6 = true;
        assertTrue(NetworkDiagnosticsReport.format(s, UTC).contains("\nipv6=yes\n"));
        s.ipv6Only = true;
        assertTrue(NetworkDiagnosticsReport.format(s, UTC).contains("\nipv6=only\n"));
        s.ipv6 = false;
        assertTrue(NetworkDiagnosticsReport.format(s, UTC).contains("\nipv6=no\n"));
        assertTrue(bare(AntispamOnRequestTest.code(source("NetworkDiagnosticsCollector.java")))
                           .contains("s.ipv6Only=NetworkConnectivityMonitor.ipv6Only();"));
    }

    @Test
    public void the_report_says_the_states_relays_and_passes_but_no_address()
    {
        final NetworkDiagnosticsReport.Snapshot s = snapshot();
        s.selfConnection = 1;
        s.sinceWallMs = NOW - 185000L;
        final String said = NetworkDiagnosticsReport.format(s, UTC);

        assertTrue(said, said.startsWith("--- khandaq network diagnostics ---\ntime=2026-11-28 16:44:00 +0000\n"));
        assertTrue(said, said.contains("\napp=0.2.82 (82)\nandroid=14 (API 34)\ndevice=Google Pixel 7\n"));
        // A library's text stays on its line, whatever it holds.
        assertTrue(said, said.contains("\ntoxcore=0.2.20 jni=0.99.1 build 3 sodium=unavailable\n"));
        assertTrue(said, said.contains("\nuptime=1h02m\n"));
        assertTrue(said, said.contains("\n--- network ---\nself_connection=tcp\nonline_for=3m05s\ninternet=yes\n"
                                       + "default_network_lost=no\ntransport=cellular\nvalidated=no\nipv6=no\n"
                                       + "proxy=none\nown_nodes=0 only_mine=off\n"
                                       + "restricted=yes for=4m10s episodes=1 pace=slow"
                                       + " next_pass_in=1m30s\nreconnect_attempt=2\n"));
        assertTrue(said, said.contains("\n--- relays ---\nrelays=4\n"
                                       + "relay tier=ru port=3389 fast=yes use=node+groups\n"
                                       + "relay tier=other port=443 fast=no use=node\n"
                                       + "relay tier=hosting port=33445 fast=no use=node\n"
                                       + "relay tier=unlisted port=443 fast=no use=groups\n"));
        assertTrue(said, said.contains("\n--- passes, the last 3 ---\n"
                                       + "pass=16:30:00 gap=- kind=full took_ms=40 udp=6/6 relays_added=6 connected=0"
                                       + " settling=0 resting=0\n"
                                       + "pass=16:33:10 gap=3m10s kind=fast took_ms=12 udp=2/3 relays_added=2"
                                       + " connected=1 settling=2 resting=1\n"
                                       + "pass=16:43:10 gap=10m00s kind=fast took_ms=9 udp=0/3 relays_added=0"
                                       + " connected=4 settling=0 resting=2\n"));
        assertTrue(said, said.endsWith("\n"));

        for (final String address : new String[]{"95.181.230.108", "203.0.113.9", "198.51.100.77", "2a03:"})
        {
            assertFalse(address, said.contains(address));
        }
        assertFalse(said, Pattern.compile("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b").matcher(said).find());
    }

    @Test
    public void a_pass_says_the_relays_it_dropped_by_the_first_eight_digits_of_their_keys()
    {
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rule 16): an offline pass first has toxcore drop the relays that keep
        // stalling. Its line says how many it dropped, and names them by the first 8 digits of their keys, as the logs
        // and the desktop do; a pass of a node online asks for no drop, and says none.
        final NetworkDiagnosticsReport.Pass online = new NetworkDiagnosticsReport.Pass(NOW - 45000L, false, 7L, 2, 2, 0,
                                                                                       3, 0, 0);
        final NetworkDiagnosticsReport.Pass none = new NetworkDiagnosticsReport.Pass(
                NOW - 30000L, false, 8L, 0, 2, 1, 0, 0, 0, 0, Collections.<String>emptyList());
        final NetworkDiagnosticsReport.Pass two = new NetworkDiagnosticsReport.Pass(
                NOW - 15000L, true, 9L, 0, 2, 0, 0, 1, 2, 2, Arrays.asList("1A2B3C4D", "5E6F7A8B"));
        // toxcore dropped 3, and the pass knew the key of 1 of them.
        final NetworkDiagnosticsReport.Pass beyond = new NetworkDiagnosticsReport.Pass(
                NOW - 5000L, true, 9L, 0, 2, 0, 0, 0, 1, 3, Collections.singletonList("90ABCDEF"));
        final NetworkDiagnosticsReport.Snapshot s = snapshot();
        s.passes = Arrays.asList(online, none, two, beyond);
        final String said = NetworkDiagnosticsReport.format(s, UTC);
        assertTrue(said, said.contains("\n--- passes, the last 4 ---\n"
                                       + "pass=16:43:15 gap=- kind=full took_ms=7 udp=2/2 relays_added=0 connected=3"
                                       + " settling=0 resting=0\n"
                                       + "pass=16:43:30 gap=15s kind=full took_ms=8 udp=0/2 relays_added=1 connected=0"
                                       + " settling=0 resting=0 dropped=0\n"
                                       + "pass=16:43:45 gap=15s kind=fast took_ms=9 udp=0/2 relays_added=0 connected=0"
                                       + " settling=1 resting=2 dropped=2 dropped_keys=1A2B3C4D,5E6F7A8B\n"
                                       + "pass=16:43:55 gap=10s kind=fast took_ms=9 udp=0/2 relays_added=0 connected=0"
                                       + " settling=0 resting=1 dropped=3 dropped_keys=90ABCDEF\n"));
        assertFalse(said, Pattern.compile("[0-9A-Fa-f]{32}").matcher(said).find());
        // The bootstrap_pass line of the log ends as the line of the pass here does.
        assertEquals(" dropped=2 dropped_keys=1A2B3C4D,5E6F7A8B", NetworkDiagnosticsReport.droppedOf(two));
        assertEquals(" dropped=0", NetworkDiagnosticsReport.droppedOf(none));
        assertEquals("", NetworkDiagnosticsReport.droppedOf(online));
        assertEquals(-1, online.dropped);
        assertTrue(online.droppedKeys.isEmpty());
    }

    @Test
    public void offline_it_says_since_when_or_since_the_start()
    {
        final NetworkDiagnosticsReport.Snapshot s = snapshot();
        s.selfConnection = 0;
        s.sinceWallMs = -1L;
        assertTrue(NetworkDiagnosticsReport.format(s, UTC)
                                           .contains("\nself_connection=none\noffline_for=since start\n"));
        s.sinceWallMs = NOW - 60000L;
        assertTrue(NetworkDiagnosticsReport.format(s, UTC).contains("\nself_connection=none\noffline_for=1m00s\n"));
        s.selfConnection = 2;
        s.sinceWallMs = NOW - 2L * 86400000L - 3L * 3600000L;
        assertTrue(NetworkDiagnosticsReport.format(s, UTC).contains("\nself_connection=udp\nonline_for=2d03h\n"));
    }

    @Test
    public void the_last_passes_are_kept_the_oldest_first()
    {
        final int recorded = NetworkDiagnosticsReport.MAX_PASSES + 3;
        for (int i = 0; i < recorded; i++)
        {
            NetworkDiagnosticsReport.recordPass(new NetworkDiagnosticsReport.Pass(NOW + i, true, i, 0, 0, 0, 0, 0, 0));
        }
        final List<NetworkDiagnosticsReport.Pass> kept = NetworkDiagnosticsReport.recentPasses();
        assertEquals(NetworkDiagnosticsReport.MAX_PASSES, kept.size());
        assertEquals(NOW + 3, kept.get(0).wallMs);
        assertEquals(NOW + recorded - 1, kept.get(kept.size() - 1).wallMs);
    }

    @Test
    public void the_pauses_of_the_loop_end_the_report_once_there_is_one() throws IOException
    {
        // KHANDAQ (Android NET-09, docs/NETWORK.md rule 66): how long ago, not when; durations, states and counts only.
        final NetworkDiagnosticsReport.Snapshot s = snapshot();
        assertFalse(NetworkDiagnosticsReport.format(s, UTC).contains("--- pauses"));
        final PauseMeter meter = new PauseMeter();
        meter.paused(LoopPause.Kind.BATTERY, NOW - 600_000L, 900_000L, 870_000L, 1, 0L);
        meter.dropped(-1L);
        meter.ownNode(0, 2_500L);
        meter.ownNode(2, 9_000L);
        meter.friendLink(true, 12_000L);
        meter.paused(LoopPause.Kind.LOOP, NOW - 65_000L, 31_000L, 31_000L, -1, 500_000L);
        meter.dropped(2L);
        s.pauses = meter.pauses(560_000L);
        final String said = NetworkDiagnosticsReport.format(s, UTC);
        assertTrue(said, said.endsWith("\n--- pauses, the last 2 ---\n"
                                       + "pause ago=10m00s kind=battery away=15m00s slept=14m30s status=tcp dropped=-"
                                       + " offline_ms=2500 online_ms=9000 friend_drop_ms=- friend_up_ms=12000"
                                       + " watched=3m00s\n"
                                       + "pause ago=1m05s kind=loop away=31s slept=31s status=- dropped=2"
                                       + " offline_ms=- online_ms=- friend_drop_ms=- friend_up_ms=- watched=1m00s\n"));
        // The collector takes them from the meter of the service.
        assertTrue(bare(AntispamOnRequestTest.code(source("NetworkDiagnosticsCollector.java"))).contains(
                "s.passes=NetworkDiagnosticsReport.recentPasses();"
                + "s.pauses=TrifaToxService.pause_meter.pauses(SystemClock.elapsedRealtime());"));
    }

    @Test
    public void spans_read_as_people_say_them()
    {
        assertEquals("0s", NetworkDiagnosticsReport.duration(999L));
        assertEquals("45s", NetworkDiagnosticsReport.duration(45000L));
        assertEquals("3m10s", NetworkDiagnosticsReport.duration(190000L));
        assertEquals("1h02m", NetworkDiagnosticsReport.duration(3720000L));
        assertEquals("2d03h", NetworkDiagnosticsReport.duration(183600000L));
        assertEquals("unknown", NetworkDiagnosticsReport.duration(-1L));
    }

    @Test
    public void the_proxy_line_says_which_proxy_and_its_answer_but_not_its_address()
    {
        assertEquals("none", NetworkDiagnosticsReport.proxy(null, null));
        assertEquals("orbot answer=ok", NetworkDiagnosticsReport.proxy(SocksProxy.orbot(), SocksProxy.Answer.OK));
        assertEquals("own local=yes port=10808 answer=none", NetworkDiagnosticsReport.proxy(
                SocksProxy.own(true, "127.0.0.1", "10808"), SocksProxy.Answer.NONE));
        final String remote = NetworkDiagnosticsReport.proxy(SocksProxy.own(true, "203.0.113.9", "1080"),
                                                             SocksProxy.Answer.UNUSABLE);
        assertEquals("own local=no port=1080 answer=unusable", remote);
        assertEquals("own local=yes port=1080 answer=unknown",
                     NetworkDiagnosticsReport.proxy(SocksProxy.own(true, "[::1]", "1080"), null));

        final NetworkDiagnosticsReport.Snapshot s = snapshot();
        s.proxy = remote;
        final String text = NetworkDiagnosticsReport.format(s, UTC);
        assertTrue(text, text.contains("\nproxy=own local=no port=1080 answer=unusable\n"));
        assertFalse(text, text.contains("203.0.113.9"));
    }

    @Test
    public void the_persons_own_nodes_are_counted_and_their_relays_said_as_custom_with_no_address()
    {
        // KHANDAQ (task 45, docs/NETWORK.md rule 59): how many, and Only my nodes; a relay of theirs by its tier.
        final NetworkDiagnosticsReport.Snapshot s = snapshot();
        s.ownNodes = 2;
        s.onlyMine = true;
        s.relays = NetworkDiagnosticsReport.relays("FRS:=================\nport= 3389 ip=192.0.2.7\nFRS:NUM:1\n",
                                                   Collections.singletonList(new BootstrapPlanner.Node(
                                                           "D4", BootstrapPlanner.TIER_CUSTOM, "", true,
                                                           Collections.singletonList(at("192.0.2.7", 33445, "D4")),
                                                           Collections.singletonList(at("192.0.2.7", 3389, "D4")))));
        final String said = NetworkDiagnosticsReport.format(s, UTC);
        assertTrue(said, said.contains("\nproxy=none\nown_nodes=2 only_mine=on\nrestricted="));
        assertTrue(said, said.contains("\nrelays=1\nrelay tier=custom port=3389 fast=yes use=node\n"));
        assertFalse(said, said.contains("192.0.2.7"));
    }

    @Test
    public void the_log_for_support_says_custom_for_every_address_of_the_persons_own_nodes() throws IOException
    {
        // KHANDAQ (task 45, rule 59): toxcore's three lists name every node by its address, on the screen and in the
        // file the log shares: the person's own nodes, and what their names were found to stand for, go as "custom".
        final String collector = bare(AntispamOnRequestTest.code(source("NetworkDiagnosticsCollector.java")));
        final String collect = body(collector, "staticsynchronizedStringcollect(finalContextcontext)");
        assertTrue(collect, collect.contains("finalList<String>own=TrifaToxService.own_node_addresses();"
                                             + "sb.append(\"\\n---TCPrelays---\\n\").append(OwnBootstrapPass.redact("
                                             + "tox_get_all_tcp_relays(),own))"));
        assertTrue(collect, collect.contains(".append(OwnBootstrapPass.redact("
                                             + "MainActivity.tox_get_all_udp_connections(),own))"));
        assertTrue(collect, collect.contains(".append(OwnBootstrapPass.redact(get_network_connections(),own))"));
        assertEquals(3, collect.split("OwnBootstrapPass\\.redact\\(", -1).length - 1);
        assertEquals(1, collector.split("tox_get_all_udp_connections\\(", -1).length - 1);
        final String report = body(collector, "staticStringreport(finalContextcontext)");
        assertTrue(report, report.contains("s.ownNodes=OwnBootstrapNodesStore.nodes(settings).size();"
                                           + "s.onlyMine=OwnBootstrapNodesStore.onlyMine(settings);"));
        // Every address a pass can take of theirs: the address, and what a name stands for, found so far.
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        assertTrue(body(service, "staticList<String>own_node_addresses()").contains(
                "for(finalOwnBootstrapNodes.Noden:own_nodes()){out.add(n.address);"
                + "out.addAll(OwnBootstrapPass.addresses(n,true,bootstrap_hosts::known));}"));
    }

    @Test
    public void the_screen_reads_the_node_off_the_main_thread_and_every_pass_is_kept() throws IOException
    {
        final String screen = bare(AntispamOnRequestTest.code(source("AirNetworkActivity.java")));
        assertTrue(screen.contains("newAirSettingRow(this,getString(R.string.about_copy_diagnostics),false)"));
        assertTrue(screen.contains("AirScreenKit.plateOf(this,log,copy)"));
        final String copy = body(screen, "privatevoidcopyDiagnostics(finalViewanchor)");
        final int thread = copy.indexOf("newThread(()->{");
        final int read = copy.indexOf("NetworkDiagnosticsCollector.report(app)");
        final int back = copy.indexOf("handler.post(()->{");
        assertTrue(copy, thread >= 0 && thread < read && read < back);
        assertTrue(copy, copy.indexOf("putOnClipboard(anchor,report)") > back);
        assertFalse(copy, copy.contains("setPrimaryClip"));
        assertTrue(body(screen, "privatevoidputOnClipboard(finalViewanchor,finalStringreport)")
                           .contains("clipboard.setPrimaryClip(ClipData.newPlainText("));

        final String pass = body(bare(AntispamOnRequestTest.code(source("TrifaToxService.java"))),
                                 "privatestaticvoidbootstrap_pass(finalbooleanfast_only_asked)");
        assertTrue(pass, pass.contains("last_bootstrap_nodes=nodes;"));
        assertTrue(pass, pass.contains("NetworkDiagnosticsReport.recordPass("));
        assertTrue(bare(AntispamOnRequestTest.code(source("MainActivity.java")))
                           .contains("NetworkDiagnosticsReport.wentOffline(System.currentTimeMillis());"));
        // C7: the proxy in use, asked now; the collector runs off the main thread as the whole report. KHANDAQ (NET-02):
        // held, the own proxy that cannot be used, never asked.
        assertTrue(bare(AntispamOnRequestTest.code(source("NetworkDiagnosticsCollector.java"))).contains(
                "finalSocksProxyproxy=SocksProxy.inUse();finalSocksProxy.Faultheld=NetworkHold.fault();"
                + "s.proxy=held!=null?NetworkDiagnosticsReport.heldProxy(held):NetworkDiagnosticsReport.proxy(proxy,"
                + "proxy==null?null:proxy.probe(SocksProxy.PROBE_TIMEOUT_MS));"));
    }

    private static NetworkDiagnosticsReport.Snapshot snapshot()
    {
        final NetworkDiagnosticsReport.Snapshot s = new NetworkDiagnosticsReport.Snapshot();
        s.nowWallMs = NOW;
        s.app = "0.2.82 (82)";
        s.android = "14 (API 34)";
        s.device = "Google Pixel 7";
        s.toxcore = "0.2.20";
        s.jni = "0.99.1\nbuild 3";
        s.sodium = "unavailable";
        s.uptimeMs = 3720000L;
        s.internet = true;
        s.transport = "cellular";
        s.proxy = "none";
        s.restricted = "yes for=4m10s episodes=1 pace=slow next_pass_in=1m30s";
        s.reconnectAttempt = 2;
        s.relays = NetworkDiagnosticsReport.relays(REPORT, nodes());
        s.passes = Arrays.asList(
                new NetworkDiagnosticsReport.Pass(NOW - 840000L, false, 40L, 6, 6, 6, 0, 0, 0),
                new NetworkDiagnosticsReport.Pass(NOW - 650000L, true, 12L, 2, 3, 2, 1, 2, 1),
                new NetworkDiagnosticsReport.Pass(NOW - 50000L, true, 9L, 0, 3, 0, 4, 0, 2));
        return s;
    }

    static String source(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final File file = new File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    /** The braces of the method that {@code head} opens, matched. */
    static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head, at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}' && --depth == 0)
            {
                return text.substring(open, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }

    private static void assertRelay(final NetworkDiagnosticsReport.Relay r, final int port, final String tier,
                                    final boolean fast, final boolean node, final boolean groups)
    {
        assertEquals(port, r.port);
        assertEquals(tier, r.tier);
        assertEquals(fast, r.fast);
        assertEquals(node, r.node);
        assertEquals(groups, r.groups);
    }
}
