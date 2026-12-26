package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (NET-02, docs/NETWORK.md "A proxy that cannot be used", rules 47 to 52): the user's own proxy switched on
 * with an address or a port stored that cannot be used holds the network. Before, SocksProxy.own() gave no proxy for
 * it, and Tox started through Orbot when Orbot's switch was on, else directly, UDP and the local network as set; the
 * wakes and the push registration went directly too.
 */
@RunWith(RobolectricTestRunner.class)
public class NetworkHoldTest
{
    @After
    public void runAgain()
    {
        NetworkHold.begin(null, 0, TRIFAGlobals.ORBOT_PROXY_HOST, TRIFAGlobals.ORBOT_PROXY_PORT, 1, 1);
        MainActivity.PREF__own_proxy_fault = null;
    }

    @Test
    public void rule47_decides_which_own_proxy_cannot_be_used()
    {
        assertNull("off", SocksProxy.fault(false, "", ""));
        assertNull(SocksProxy.fault(true, "127.0.0.1", "1080"));
        assertNull(SocksProxy.fault(true, "[::1]", "65535"));
        assertNull(SocksProxy.fault(true, " 10.0.0.2 ", "1"));
        assertEquals(SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, "", "1080"));
        assertEquals(SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, null, "1080"));
        assertEquals(SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, "my.vps.example", "1080"));
        assertEquals(SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, "0.0.0.0", "1080"));
        assertEquals(SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, "::", "1080"));
        assertEquals(SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, "224.0.0.1", "1080"));
        assertEquals(SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, "ff02::1", "1080"));
        assertEquals("the address first", SocksProxy.Fault.ADDRESS, SocksProxy.fault(true, "", "0"));
        assertEquals(SocksProxy.Fault.PORT, SocksProxy.fault(true, "127.0.0.1", "0"));
        assertEquals(SocksProxy.Fault.PORT, SocksProxy.fault(true, "127.0.0.1", ""));
        assertEquals(SocksProxy.Fault.PORT, SocksProxy.fault(true, "127.0.0.1", "65536"));
        assertEquals(SocksProxy.Fault.PORT, SocksProxy.fault(true, "127.0.0.1", "port"));
    }

    @Test
    public void held_toxcore_gets_no_proxy_no_udp_and_no_local_network_whatever_was_asked()
    {
        // As MainActivity found them: no own proxy (it cannot be used), Orbot's switch on all the same.
        final NetworkHold.Start held = NetworkHold.start(SocksProxy.Fault.ADDRESS, 1, "127.0.0.1", 9050L, 1, 1);
        assertEquals("never Orbot in its place", 0, held.proxy);
        assertEquals(0, held.udp);
        assertEquals(0, held.lan);
        final NetworkHold.Start port = NetworkHold.start(SocksProxy.Fault.PORT, 0, "127.0.0.1", 9050L, 1, 1);
        assertEquals(0, port.proxy);
        assertEquals(0, port.udp);
        assertEquals(0, port.lan);
        // Otherwise as asked, through a proxy or not.
        final NetworkHold.Start through = NetworkHold.start(null, 1, "127.0.0.1", 10808L, 1, 1);
        assertEquals(1, through.proxy);
        assertEquals("127.0.0.1", through.host);
        assertEquals(10808L, through.port);
        assertEquals(1, through.udp);
        assertEquals(1, through.lan);
        final NetworkHold.Start direct = NetworkHold.start(null, 0, "127.0.0.1", 9050L, 0, 1);
        assertEquals(0, direct.proxy);
        assertEquals(0, direct.udp);
        assertEquals(1, direct.lan);
    }

    @Test
    public void the_hold_is_said_once_by_type_and_field_and_belongs_to_the_run()
    {
        assertEquals("network held: the SOCKS5 proxy cannot be used (address)",
                     NetworkHold.logLine(SocksProxy.Fault.ADDRESS));
        assertEquals("network held: the SOCKS5 proxy cannot be used (port)", NetworkHold.logLine(SocksProxy.Fault.PORT));
        assertFalse(NetworkHold.held());
        NetworkHold.begin(SocksProxy.Fault.PORT, 0, "127.0.0.1", 9050L, 1, 1);
        assertTrue(NetworkHold.held());
        assertEquals(SocksProxy.Fault.PORT, NetworkHold.fault());
        assertTrue(NetworkDiagnosticsLog.snapshot().contains(
                "[network] network held: the SOCKS5 proxy cannot be used (port)"));
        // "Copy diagnostics" says it as the desktop does, never an address or a port.
        assertEquals("own held=port", NetworkDiagnosticsReport.heldProxy(SocksProxy.Fault.PORT));
        assertEquals("own held=address", NetworkDiagnosticsReport.heldProxy(SocksProxy.Fault.ADDRESS));
        NetworkHold.begin(null, 0, "127.0.0.1", 9050L, 1, 1);
        assertFalse("the next start with what is then stored", NetworkHold.held());
    }

    @Test
    public void held_no_registration_and_no_wake_reach_the_relay_directly() throws IOException
    {
        try (ServerSocket relay = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[]{127, 0, 0, 1})))
        {
            final String url = "http://127.0.0.1:" + relay.getLocalPort() + "/register";
            // The settings as MainActivity read them: the own proxy on, its address empty.
            MainActivity.PREF__own_proxy_fault = SocksProxy.Fault.ADDRESS;
            assertTrue(KhandaqPushCapability.relayHeld());
            assertEquals(-1, KhandaqPushCapability.postJson(url, "{}"));
            // postJson returns once its request is out or refused: a connection would wait in the backlog by now.
            assertFalse("nothing reached the relay", connected(relay, 1500));
            // This run of Tox held, whatever the settings say now.
            MainActivity.PREF__own_proxy_fault = null;
            NetworkHold.begin(SocksProxy.Fault.ADDRESS, 0, "127.0.0.1", 9050L, 1, 1);
            assertTrue(KhandaqPushCapability.relayHeld());
            assertEquals(-1, KhandaqPushCapability.postJson(url, "{}"));
            assertFalse("nothing reached the relay", connected(relay, 1500));
            // The same request, not held: it goes (here directly, as without a proxy).
            NetworkHold.begin(null, 0, "127.0.0.1", 9050L, 1, 1);
            assertFalse(KhandaqPushCapability.relayHeld());
            final Thread asked = new Thread(() -> KhandaqPushCapability.postJson(url, "{}"));
            asked.setDaemon(true);
            asked.start();
            // On its own thread, which a loaded machine may start late.
            assertTrue("the request is seen when it is sent", connected(relay, 20000));
        }
    }

    @Test
    public void the_loop_and_the_passes_of_a_held_run_do_not_turn() throws IOException
    {
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        // Every tox_iterate of the app goes through one gate, the hold first (the pause of the loop after it:
        // LoopPauseWiringTest).
        final String gate = body(service, "staticvoidtox_iterate_unless_held()");
        assertTrue(gate, gate.startsWith("{if(NetworkHold.held()){return;}"));
        assertEquals(gate, 1, count(gate, "MainActivity.tox_iterate();"));
        int natives = 0;
        for (final String file : new String[]{"TrifaToxService.java", "HelperGroup.java", "MainActivity.java",
                                              "HelperGeneric.java", "HelperFriend.java", "HelperConference.java"})
        {
            final String code = bare(AntispamOnRequestTest.code(source(file)));
            natives += count(code, "tox_iterate();") - count(code, "staticnativelongtox_iterate();");
        }
        assertEquals("the gate alone calls toxcore's loop", 1, natives);
        assertEquals(3, count(service, "tox_iterate_unless_held();"));
        assertTrue(body(bare(AntispamOnRequestTest.code(source("HelperGroup.java"))),
                        "staticvoidflush_pending_group_leaves()").contains("TrifaToxService.tox_iterate_unless_held();"));
        // No pass, whoever asks: the guard comes first.
        assertTrue(body(service, "privatestaticvoidbootstrap_pass(finalbooleanfast_only_asked)").startsWith(
                "{if(NetworkHold.held()){return;}"));
        // Held counts as a proxy: no UDP shown or planned.
        assertTrue(body(service, "staticbooleanbootstrap_through_proxy()").contains(
                "returnPREF__orbot_enabled||(MainActivity.PREF__own_proxy!=null)||NetworkHold.held();"));
    }

    @Test
    public void both_starts_of_tox_hold_and_orbot_is_not_used_in_its_place() throws IOException
    {
        final String main = bare(AntispamOnRequestTest.code(source("MainActivity.java")));
        // What the settings give, the switch of Orbot on as well (LocationMapProxyTest holds load).
        assertTrue(main.contains("SocksProxy.load(settings);if(PREF__orbot_enabled){"));
        final String begin = "finalNetworkHold.Startstart=NetworkHold.begin(PREF__own_proxy_fault,"
                             + "PREF__orbot_enabled_to_int,proxy_host,proxy_port,PREF__udp_enabled,"
                             + "PREF__local_discovery_enabled_to_int);";
        final String init = "init_tox_with_heal(start.udp,start.lan,start.proxy,start.host,start.port,";
        // KHANDAQ (SYS-03, commit 8): the thread of the start keeps what the init brought (loaded).
        assertEquals("both places that start Tox", 2,
                     count(main, begin + init) + count(main, begin + "loaded=" + init));
        assertEquals("and no other", 2, count(main, "init_tox_with_heal(start."));
        assertEquals("the two and the method itself", 3, count(main, "init_tox_with_heal("));
        assertEquals(1, count(main, "privatestaticbooleaninit_tox_with_heal("));
    }

    @Test
    public void nothing_goes_over_http_while_held() throws IOException
    {
        final String push = bare(AntispamOnRequestTest.code(source("KhandaqPushCapability.java")));
        assertTrue(body(push, "staticbooleanrelayHeld()").contains(
                "returnNetworkHold.held()||MainActivity.PREF__own_proxy_fault!=null;"));
        assertTrue(body(push, "privatestaticintpostJson(").startsWith("{if(relayHeld()){"));
        final String wake = body(bare(AntispamOnRequestTest.code(source("HelperFriend.java"))),
                                 "staticintsend_wake_request(finalStringpushurl_for_friend,"
                                 + "finalPushPreviewSender.Previewpreview)");
        assertTrue(wake, wake.indexOf("if(KhandaqPushCapability.relayHeld()){") >= 0);
        assertTrue(wake, wake.indexOf("if(KhandaqPushCapability.relayHeld()){")
                         < wake.indexOf("KhandaqPushCapability.relayProxy()"));
        final String maintenance = bare(AntispamOnRequestTest.code(source("MaintenanceActivity.java")));
        assertTrue(maintenance.indexOf("if(KhandaqPushCapability.relayHeld()){") >= 0);
        assertTrue(maintenance.indexOf("if(KhandaqPushCapability.relayHeld()){")
                   < maintenance.indexOf("StrongOkHttpClientBuilder2bb="));
    }

    @Test
    public void the_fields_and_the_state_say_why_in_the_words_of_the_fields() throws IOException
    {
        // Rule 50: under the address, the words it gives when such a value is typed; its own line otherwise.
        assertEquals(R.string.air_pref_own_proxy_needs_address, SocksProxy.hostLine(true, ""));
        assertEquals(R.string.air_pref_own_proxy_needs_address, SocksProxy.hostLine(true, null));
        assertEquals(R.string.air_pref_own_proxy_bad_host, SocksProxy.hostLine(true, "my.vps.example"));
        assertEquals(R.string.air_pref_own_proxy_bad_host, SocksProxy.hostLine(true, "0.0.0.0"));
        assertEquals(R.string.air_pref_own_proxy_host_summary, SocksProxy.hostLine(true, "127.0.0.1"));
        assertEquals("off, nothing to say", R.string.air_pref_own_proxy_host_summary, SocksProxy.hostLine(false, ""));
        assertEquals(R.string.air_pref_own_proxy_bad_port, SocksProxy.portLine(true, "0"));
        assertEquals(R.string.air_pref_own_proxy_port_summary, SocksProxy.portLine(true, "1080"));
        assertEquals(R.string.air_pref_own_proxy_port_summary, SocksProxy.portLine(false, "0"));
        // Under the state of a held node: what the fields lack now, or that the next start takes them.
        assertEquals(R.string.air_pref_own_proxy_needs_address, SocksProxy.heldLine(true, "", "1080"));
        assertEquals(R.string.air_pref_own_proxy_bad_port, SocksProxy.heldLine(true, "127.0.0.1", "0"));
        assertEquals(R.string.air_pref_network_next_start, SocksProxy.heldLine(true, "127.0.0.1", "1080"));
        assertEquals(R.string.air_pref_network_next_start, SocksProxy.heldLine(false, "", ""));

        final String settings = bare(AntispamOnRequestTest.code(source("SettingsActivity.java")));
        final String follow = body(settings, "privatevoidfollowProxy()");
        assertTrue(follow, follow.contains("ownProxyHost.setSummary(SocksProxy.hostLine(own,ownProxyHost.getText()));"));
        assertTrue(follow, follow.contains("ownProxyPort.setSummary(SocksProxy.portLine(own,ownProxyPort.getText()));"));
        // As the screen opens: the fields are known before the first followProxy.
        assertTrue(settings.indexOf("ownProxyPort=prefOwnProxyPort;followProxy();") >= 0);

        final String screen = bare(AntispamOnRequestTest.code(source("AirNetworkActivity.java")));
        assertTrue(body(screen, "privatevoidshowHeldProxy()").contains(
                "proxyRow.detail(getString(R.string.air_network_proxy_own));"
                + "proxyRow.setValue(getString(R.string.air_network_proxy_unusable));"));
        assertTrue(body(screen, "privatevoidprobeProxy()").startsWith("{if(NetworkHold.held()){showHeldProxy();return;}"));
        final String refresh = body(screen, "privatevoidrefresh(finalbooleananimated)");
        assertTrue(refresh, refresh.contains("meaning.setText(heldLine!=0?heldLine:meaningRes);"));
        assertTrue(refresh, refresh.contains("reconnectSection.setVisibility(heldLine==0&&("));
    }

    private static boolean connected(final ServerSocket server, final int waitMs) throws IOException
    {
        server.setSoTimeout(waitMs);
        try (Socket ignored = server.accept())
        {
            return true;
        }
        catch (SocketTimeoutException e)
        {
            return false;
        }
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
