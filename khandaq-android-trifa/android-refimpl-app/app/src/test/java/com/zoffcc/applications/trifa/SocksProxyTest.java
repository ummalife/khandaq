package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (RU 2026-11, C7): the user's own SOCKS5 proxy. Only an IP literal and a port from 1 to 65535 make one, so
 * nothing is looked up on the phone; Tox, the wakes and the push registration go through it as through Orbot, and
 * the Network screen asks it whether it takes us.
 */
public class SocksProxyTest
{
    @Test
    public void only_an_ip_literal_is_an_address_so_no_name_is_looked_up()
    {
        assertEquals("127.0.0.1", SocksProxy.host("127.0.0.1"));
        assertEquals("10.0.0.2", SocksProxy.host(" 10.0.0.2 "));
        assertEquals("::1", SocksProxy.host("::1"));
        assertEquals("::1", SocksProxy.host("[::1]"));
        assertEquals("2001:db8::1", SocksProxy.host("[2001:DB8:0:0::1]"));

        for (final String refused : new String[]{null, "", "  ", "localhost", "proxy.example.org", "127.0.0.1.nip.io",
                                                 "127.0.0.1:1080", "1.2.3", "256.1.1.1", "fe80::1%wlan0", "[::1",
                                                 "0.0.0.0", "::", "224.0.0.1", "ff02::1", "socks5://127.0.0.1"})
        {
            assertNull(String.valueOf(refused), SocksProxy.host(refused));
        }
    }

    @Test
    public void a_port_is_one_to_65535_in_digits_of_any_script()
    {
        assertEquals(1080, SocksProxy.port("1080"));
        assertEquals(9050, SocksProxy.port(" 9050 "));
        assertEquals(1, SocksProxy.port("1"));
        assertEquals(65535, SocksProxy.port("65535"));
        assertEquals(10808, SocksProxy.port("١٠٨٠٨"));
        for (final String refused : new String[]{null, "", "0", "00000", "65536", "99999", "123456", "-1", "+80",
                                                 "10 80", "1080a", "0x438"})
        {
            assertEquals(String.valueOf(refused), -1, SocksProxy.port(refused));
        }
    }

    @Test
    public void the_settings_make_a_proxy_only_when_on_with_an_address_and_a_port()
    {
        assertNull(SocksProxy.own(false, "127.0.0.1", "1080"));
        assertNull(SocksProxy.own(true, "", "1080"));
        assertNull(SocksProxy.own(true, "localhost", "1080"));
        assertNull(SocksProxy.own(true, "127.0.0.1", ""));
        assertNull(SocksProxy.own(true, "127.0.0.1", null));

        final SocksProxy own = SocksProxy.own(true, " [::1] ", "10808");
        assertNotNull(own);
        assertEquals("::1", own.host);
        assertEquals(10808, own.port);
        assertTrue(own.own);
        assertTrue(own.loopback());
        assertFalse(SocksProxy.own(true, "203.0.113.9", "1080").loopback());

        final SocksProxy tor = SocksProxy.orbot();
        assertEquals(TRIFAGlobals.ORBOT_PROXY_HOST, tor.host);
        assertEquals(TRIFAGlobals.ORBOT_PROXY_PORT, tor.port);
        assertFalse(tor.own);
    }

    @Test
    public void the_switch_turns_on_with_tor_and_direct_connections_only_off_an_address_and_a_port()
    {
        assertNull(SocksProxy.refusalToTurnOn(false, false, "127.0.0.1", "1080"));
        assertEquals(SocksProxy.Refusal.TOR_ON, SocksProxy.refusalToTurnOn(true, false, "127.0.0.1", "1080"));
        assertEquals(SocksProxy.Refusal.TOR_ON, SocksProxy.refusalToTurnOn(true, true, "", ""));
        // A proxy carries relay connections only: with "Direct connections only" Tox would reach nothing.
        assertEquals(SocksProxy.Refusal.DIRECT_ONLY, SocksProxy.refusalToTurnOn(false, true, "127.0.0.1", "1080"));
        assertEquals(SocksProxy.Refusal.NO_ADDRESS, SocksProxy.refusalToTurnOn(false, false, null, "1080"));
        assertEquals(SocksProxy.Refusal.NO_ADDRESS,
                     SocksProxy.refusalToTurnOn(false, false, "my.vps.example", "1080"));
        assertEquals(SocksProxy.Refusal.NO_PORT, SocksProxy.refusalToTurnOn(false, false, "127.0.0.1", "0"));
    }

    @Test
    public void the_registration_hands_the_relays_name_to_the_proxy_and_reads_its_answer() throws Exception
    {
        final AtomicReference<String> target = new AtomicReference<>();
        final AtomicReference<String> request = new AtomicReference<>();
        final String[] answer = new String[1];
        final int code;
        try (ServerSocket server = local())
        {
            final Thread proxy = proxyAndServer(server, target, request, "{\"nonce\":\"n1\"}");
            code = KhandaqPushCapability.postJson("http://localhost:8080/register/challenge", "{\"cid\":\"c1\"}",
                                                  answer, at(server).javaProxy());
            proxy.join(5000);
        }
        assertEquals(200, code);
        assertEquals("{\"nonce\":\"n1\"}", answer[0]);
        // The name, not an address looked up here: through a proxy, nothing of the relay is resolved on the phone.
        assertEquals("localhost:8080", target.get());
        assertTrue(request.get(), request.get().startsWith("POST /register/challenge HTTP/1.1\r\n"));
        assertTrue(request.get(), request.get().toLowerCase(java.util.Locale.ROOT)
                                         .contains("\r\ncontent-type: application/json; charset=utf-8\r\n"));
        assertTrue(request.get(), request.get().endsWith("\r\n\r\n{\"cid\":\"c1\"}"));
    }

    @Test
    public void http_goes_to_the_literal_address_unresolved_names_go_to_the_proxy()
    {
        final Proxy proxy = SocksProxy.own(true, "127.0.0.1", "10808").javaProxy();
        assertEquals(Proxy.Type.SOCKS, proxy.type());
        final InetSocketAddress address = (InetSocketAddress) proxy.address();
        assertFalse("parsed from the literal, not looked up", address.isUnresolved());
        assertEquals("127.0.0.1", address.getHostString());
        assertEquals(10808, address.getPort());
    }

    @Test
    public void a_socks5_proxy_without_a_password_answers_ok_to_the_greeting_toxcore_sends() throws Exception
    {
        final AtomicReference<byte[]> greeting = new AtomicReference<>();
        try (ServerSocket server = local())
        {
            final Thread proxy = serve(server, in -> {
                greeting.set(readFully(in, 3));
                return new byte[]{5, 0};
            });
            assertEquals(SocksProxy.Answer.OK, at(server).probe(2000));
            proxy.join(2000);
        }
        assertArrayEquals(new byte[]{5, 1, 0}, greeting.get());
    }

    @Test
    public void a_proxy_that_wants_a_password_or_speaks_no_socks5_is_unusable() throws Exception
    {
        // "No acceptable methods": it wants a user name and password, which toxcore cannot give.
        assertUnusable(in -> {
            readFully(in, 3);
            return new byte[]{5, (byte) 0xFF};
        });
        // An HTTP proxy's port, or anything else.
        assertUnusable(in -> {
            readFully(in, 3);
            return "HTTP/1.1 400 Bad Request\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        });
        // Takes the connection and closes it at once.
        assertUnusable(in -> new byte[0]);
        // SOCKS4 answers with version 0.
        assertUnusable(in -> {
            readFully(in, 3);
            return new byte[]{0, 0x5B};
        });
    }

    @Test
    public void a_port_that_takes_the_connection_but_says_nothing_is_unusable() throws Exception
    {
        try (ServerSocket server = local())
        {
            final Thread proxy = serve(server, in -> {
                readFully(in, 3);
                try
                {
                    Thread.sleep(1500L);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                }
                return new byte[0];
            });
            final long start = System.nanoTime();
            assertEquals(SocksProxy.Answer.UNUSABLE, at(server).probe(300));
            assertTrue("waits for the answer no longer than it was told",
                       (System.nanoTime() - start) / 1000000L < 1400L);
            proxy.join(3000);
        }
    }

    @Test
    public void nothing_at_the_address_is_no_answer() throws Exception
    {
        final int port;
        try (ServerSocket server = local())
        {
            port = server.getLocalPort();
        }
        assertEquals(SocksProxy.Answer.NONE, SocksProxy.own(true, "127.0.0.1", String.valueOf(port)).probe(2000));
    }

    @Test
    public void tox_the_wakes_and_the_registration_go_through_the_proxy_and_nothing_is_looked_up() throws IOException
    {
        final String main = bare(AntispamOnRequestTest.code(source("MainActivity.java")));
        // Read at start as Tor is; with it, Orbot is neither waited for nor used.
        assertTrue(main.contains("finalbooleanown_proxy_enabled=settings.getBoolean(SocksProxy.PREF_OWN_ENABLED,false);"
                                 + "finalStringown_proxy_host=settings.getString(SocksProxy.PREF_OWN_HOST,\"\");"
                                 + "finalStringown_proxy_port=settings.getString(SocksProxy.PREF_OWN_PORT,"
                                 + "SocksProxy.DEFAULT_OWN_PORT);"
                                 + "PREF__own_proxy=SocksProxy.own(own_proxy_enabled,own_proxy_host,own_proxy_port);"
                                 + "PREF__own_proxy_fault=SocksProxy.fault(own_proxy_enabled,own_proxy_host,"
                                 + "own_proxy_port);PREF__orbot_enabled=settings.getBoolean(\"orbot_enabled\",false)"
                                 + "&&(PREF__own_proxy==null)&&(PREF__own_proxy_fault==null);if(PREF__orbot_enabled){"));
        // Both places that start Tox pass the proxy's address with the proxy flag, and only Orbot is waited for.
        final String choice = "Stringproxy_host=ORBOT_PROXY_HOST;longproxy_port=ORBOT_PROXY_PORT;"
                              + "if(PREF__own_proxy!=null){PREF__orbot_enabled_to_int=1;"
                              + "proxy_host=PREF__own_proxy.host;proxy_port=PREF__own_proxy.port;}"
                              + "elseif(PREF__orbot_enabled){PREF__orbot_enabled_to_int=1;";
        // KHANDAQ (NET-02): through the hold, which gives toxcore no proxy, UDP or local network for an own proxy that
        // cannot be used (NetworkHoldTest).
        final String start = "finalNetworkHold.Startstart=NetworkHold.begin(PREF__own_proxy_fault,"
                             + "PREF__orbot_enabled_to_int,proxy_host,proxy_port,PREF__udp_enabled,"
                             + "PREF__local_discovery_enabled_to_int);init_tox_with_heal(start.udp,start.lan,"
                             + "start.proxy,start.host,start.port,";
        int from = 0;
        int sites = 0;
        int waits = 0;
        while ((from = main.indexOf(choice, from)) >= 0)
        {
            final int init = main.indexOf(start, from);
            assertTrue(init > from);
            final String site = main.substring(from, init);
            final String tor = body(site, "elseif(PREF__orbot_enabled){");
            assertFalse("only Orbot is waited for", site.replace(tor, "").contains("isOrbotRunning"));
            waits += tor.contains("while(!OrbotHelper.isOrbotRunning(context_s))") ? 1 : 0;
            sites++;
            from = init;
        }
        assertEquals("both places that start Tox", 2, sites);
        assertEquals("the tox thread waits for Orbot as before; global_start_tox never did", 1, waits);
        assertFalse(main.contains("PREF__orbot_enabled_to_int,ORBOT_PROXY_HOST,ORBOT_PROXY_PORT"));

        final String wake = body(bare(AntispamOnRequestTest.code(source("HelperFriend.java"))),
                                 "staticintsend_wake_request(finalStringpushurl_for_friend,"
                                 + "finalPushPreviewSender.Previewpreview)");
        assertTrue(wake, wake.contains("finalProxyproxy=KhandaqPushCapability.relayProxy();if(proxy!=null){"
                                       + "client=newOkHttpClient.Builder().proxy(proxy)."));
        final String push = bare(AntispamOnRequestTest.code(source("KhandaqPushCapability.java")));
        assertTrue(body(push, "staticProxyrelayProxy()").contains(
                "finalSocksProxyown=MainActivity.PREF__own_proxy;"
                + "return(own!=null)?own.javaProxy():relayProxy(MainActivity.PREF__orbot_enabled);"));
        assertTrue(body(push, "privatestaticintpostJson(").contains("returnpostJson(url,body,out,relayProxy());"));
        assertTrue(body(push, "staticintpostJson(finalStringurl,finalStringbody,finalString[]out,finalProxyproxy)")
                           .contains("if(proxy!=null){client.proxy(proxy);}"));
        assertFalse(push, push.contains("HttpURLConnection"));

        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        assertTrue(body(service, "privatestaticBootstrapHostResolver.Lookupbootstrap_lookup()")
                           .startsWith("{if(MainActivity.PREF__own_proxy!=null){returnnull;}"));
        // Rule 7: through a proxy IPv4 for every node that has it, whatever the network, an IPv6-only one too.
        assertTrue(body(service, "privatestaticBootstrapPlanner.Ipbootstrap_ip()").startsWith(
                "{if(!PREF__ipv6_enabled){returnBootstrapPlanner.Ip.V4;}"
                + "if(bootstrap_through_proxy()){returnBootstrapPlanner.Ip.PROXY;}"
                + "if(!NetworkConnectivityMonitor.globalIpv6()){returnBootstrapPlanner.Ip.V4;}"));
        // A proxy carries relay connections only, so "Direct connections only" counts only without one: a pair
        // saved before Settings kept them apart would otherwise reach nothing. Nor without UDP (NET-03).
        assertTrue(body(service, "staticbooleandirect_connections_only()").contains(
                "returnNetworkDefaults.directOnly(PREF__force_udp_only,udp_in_effect());"));
        assertTrue(body(service, "staticbooleanudp_in_effect()").contains(
                "returnNetworkDefaults.udp(MainActivity.PREF__udp_enabled==1,bootstrap_through_proxy());"));
        int direct = 0;
        for (int at = main.indexOf("intPREF__force_udp_only_to_int=0;"); at >= 0;
             at = main.indexOf("intPREF__force_udp_only_to_int=0;", at + 1))
        {
            assertTrue(main.startsWith("intPREF__force_udp_only_to_int=0;"
                                       + "if(TrifaToxService.direct_connections_only()){", at));
            direct++;
        }
        assertEquals("both places that start Tox", 2, direct);
        assertTrue(body(service, "staticbooleanbootstrap_through_proxy()").contains(
                "returnPREF__orbot_enabled||(MainActivity.PREF__own_proxy!=null)||NetworkHold.held();"));
        assertTrue(bare(AntispamOnRequestTest.code(source("MaintenanceActivity.java"))).contains(
                "if(MainActivity.PREF__own_proxy!=null){newBuilder.proxy(MainActivity.PREF__own_proxy.javaProxy());}"));
    }

    @Test
    public void settings_hold_the_switch_the_address_and_the_port_and_check_them() throws IOException
    {
        final String prefs = resource("xml/pref_general.xml");
        final int tor = prefs.indexOf("android:key=\"orbot_enabled\"");
        int previous = tor;
        for (final String key : new String[]{SocksProxy.PREF_OWN_ENABLED, SocksProxy.PREF_OWN_TYPE,
                                             SocksProxy.PREF_OWN_HOST, SocksProxy.PREF_OWN_PORT})
        {
            final int at = prefs.indexOf("android:key=\"" + key + "\"");
            assertTrue(key + " after the one before it", at > previous);
            previous = at;
        }
        final String port = prefs.substring(prefs.lastIndexOf("<EditTextPreference", previous), previous);
        assertTrue(port, port.contains("android:defaultValue=\"" + SocksProxy.DEFAULT_OWN_PORT + "\""));
        assertTrue(port, port.contains("android:inputType=\"number\""));

        final String settings = bare(AntispamOnRequestTest.code(source("SettingsActivity.java")));
        assertTrue(settings.contains("\"orbot_enabled\",SocksProxy.PREF_OWN_ENABLED,SocksProxy.PREF_OWN_TYPE,"
                                     + "SocksProxy.PREF_OWN_HOST,SocksProxy.PREF_OWN_PORT,\"network_diagnostics\"}"));
        // NET-03: Direct connections only counts while it acts, with Use UDP on (SettingsActivity.inEffect).
        assertTrue(settings.contains("SocksProxy.refusalToTurnOn(prefTor.isChecked(),inEffect(prefDirectOnly),"
                                     + "prefOwnProxyHost.getText(),prefOwnProxyPort.getText());"));
        assertTrue(settings.contains("if(SocksProxy.host(text)!=null||(text.trim().isEmpty()"
                                     + "&&!prefOwnProxy.isChecked())){returntrue;}"));
        assertTrue(settings.contains("if(SocksProxy.port(newValue==null?null:newValue.toString())>0){returntrue;}"));
        assertTrue(settings.contains("if(Boolean.TRUE.equals(newValue)&&prefOwnProxy.isChecked()){"
                                     + "refuseProxySetting(preference,R.string.air_pref_tor_own_proxy_on);"
                                     + "returnfalse;}"));
        // Neither proxy turns on with "Direct connections only", nor that one with either.
        assertTrue(settings.contains("if(Boolean.TRUE.equals(newValue)&&inEffect(prefDirectOnly)){"
                                     + "refuseProxySetting(preference,R.string.air_pref_proxy_direct_only_on);"
                                     + "returnfalse;}"));
        assertTrue(settings.contains("prefDirectOnly.setOnPreferenceChangeListener((preference,newValue)->{"
                                     + "if(Boolean.TRUE.equals(newValue)&&(prefTor.isChecked()"
                                     + "||prefOwnProxy.isChecked())){"
                                     + "refuseProxySetting(preference,R.string.air_pref_direct_only_proxy_on);"
                                     + "returnfalse;}returntrue;});"));
        assertTrue(settings.contains("caseDIRECT_ONLY:returnR.string.air_pref_proxy_direct_only_on;"));
    }

    @Test
    public void the_network_screen_shows_the_proxy_and_asks_it_off_the_main_thread() throws IOException
    {
        final String screen = bare(AntispamOnRequestTest.code(source("AirNetworkActivity.java")));
        assertTrue(screen.contains("AirScreenKit.plateOf(this,internetRow,linkRow,proxyRow)"));
        assertTrue(screen.contains("handler.removeCallbacks(probe);handler.post(probe);}"));
        assertTrue(body(screen, "protectedvoidonPause()").contains("handler.removeCallbacks(probe);"));
        final String probe = body(screen, "privatevoidprobeProxy()");
        final int thread = probe.indexOf("newThread(()->{");
        final int ask = probe.indexOf("proxy.probe(SocksProxy.PROBE_TIMEOUT_MS)");
        final int back = probe.indexOf("handler.post(()->{probing=false;");
        assertTrue(probe, thread >= 0 && thread < ask && ask < back);
        assertTrue(body(screen, "privatevoidshowProxy(").contains(
                "proxyRow.setVisibility(proxy==null?View.GONE:View.VISIBLE);"));
        assertTrue(body(screen, "staticintanswerText(").contains(
                "if(answer==null){returnR.string.air_network_proxy_checking;}switch(answer){"
                + "caseOK:returnR.string.air_network_proxy_ok;caseNONE:returnR.string.air_network_proxy_none;"
                + "caseUNUSABLE:default:returnR.string.air_network_proxy_unusable;}"));
    }

    @Test
    public void every_word_is_in_every_language_the_app_ships() throws IOException
    {
        final String[] screen = {"air_network_proxy", "air_network_proxy_tor", "air_network_proxy_own",
                                 "air_network_proxy_checking", "air_network_proxy_ok", "air_network_proxy_none",
                                 "air_network_proxy_unusable"};
        final String[] settings = {"air_pref_own_proxy_title", "air_pref_own_proxy_summary",
                                   "air_pref_own_proxy_host_title", "air_pref_own_proxy_host_summary",
                                   "air_pref_own_proxy_port_title", "air_pref_own_proxy_port_summary",
                                   "air_pref_own_proxy_needs_address", "air_pref_own_proxy_bad_host",
                                   "air_pref_own_proxy_bad_port", "air_pref_own_proxy_tor_on",
                                   "air_pref_tor_own_proxy_on", "air_pref_direct_only_proxy_on",
                                   "air_pref_proxy_direct_only_on"};
        for (final String locale : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final String air = resource(locale + "/strings_air.xml");
            for (final String name : screen)
            {
                assertTrue(locale + " " + name, air.contains("<string name=\"" + name + "\">"));
            }
            final String prefs = resource(locale + "/strings_air_settings.xml");
            for (final String name : settings)
            {
                assertTrue(locale + " " + name, prefs.contains("<string name=\"" + name + "\">"));
            }
        }
    }

    // =============================================================================================

    private interface Reply
    {
        byte[] to(InputStream in) throws IOException;
    }

    private static void assertUnusable(final Reply reply) throws Exception
    {
        try (ServerSocket server = local())
        {
            final Thread proxy = serve(server, reply);
            assertEquals(SocksProxy.Answer.UNUSABLE, at(server).probe(2000));
            proxy.join(2000);
        }
    }

    private static ServerSocket local() throws IOException
    {
        return new ServerSocket(0, 1, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
    }

    private static SocksProxy at(final ServerSocket server)
    {
        return SocksProxy.own(true, "127.0.0.1", String.valueOf(server.getLocalPort()));
    }

    /** One connection, answered as {@code reply} says, then closed. */
    private static Thread serve(final ServerSocket server, final Reply reply)
    {
        final Thread t = new Thread(() -> {
            try (Socket client = server.accept())
            {
                final byte[] answer = reply.to(client.getInputStream());
                final OutputStream out = client.getOutputStream();
                out.write(answer);
                out.flush();
            }
            catch (IOException ignored)
            {
                // The probe gave up first.
            }
        }, "fake-socks5");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /**
     * A SOCKS5 proxy without a password that is the web server too, for one request: what it was asked to connect to
     * ("name:port" or "address:port"), the request as it came, and {@code json} as a 200 answer.
     */
    private static Thread proxyAndServer(final ServerSocket server, final AtomicReference<String> target,
                                         final AtomicReference<String> request, final String json)
    {
        final Thread t = new Thread(() -> {
            try (Socket client = server.accept())
            {
                client.setSoTimeout(5000);
                final InputStream in = client.getInputStream();
                final OutputStream out = client.getOutputStream();
                final byte[] greeting = readFully(in, 2);
                readFully(in, greeting[1]);
                out.write(new byte[]{5, 0});
                out.flush();
                final byte[] connect = readFully(in, 4);
                final String host;
                if (connect[3] == 3)
                {
                    host = new String(readFully(in, in.read()), StandardCharsets.US_ASCII);
                }
                else
                {
                    host = InetAddress.getByAddress(readFully(in, connect[3] == 1 ? 4 : 16)).getHostAddress();
                }
                final byte[] port = readFully(in, 2);
                target.set(host + ":" + (((port[0] & 0xff) << 8) | (port[1] & 0xff)));
                out.write(new byte[]{5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
                out.flush();

                final StringBuilder head = new StringBuilder();
                while (!head.toString().endsWith("\r\n\r\n"))
                {
                    final int c = in.read();
                    if (c < 0)
                    {
                        return;
                    }
                    head.append((char) c);
                }
                int length = 0;
                for (final String line : head.toString().split("\r\n"))
                {
                    if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:"))
                    {
                        length = Integer.parseInt(line.substring("content-length:".length()).trim());
                    }
                }
                request.set(head + new String(readFully(in, length), StandardCharsets.UTF_8));
                final byte[] body = json.getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                           + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
            }
            catch (IOException ignored)
            {
                // The client gave up first.
            }
        }, "fake-socks5-http");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static byte[] readFully(final InputStream in, final int n) throws IOException
    {
        final byte[] out = new byte[n];
        int got = 0;
        while (got < n)
        {
            final int r = in.read(out, got, n - got);
            if (r < 0)
            {
                break;
            }
            got += r;
        }
        return out;
    }

    private static String resource(final String name) throws IOException
    {
        for (final String root : new String[]{"src/main/res", "app/src/main/res"})
        {
            final File file = new File(root, name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
